#!/usr/bin/env bash
# Checks the built frontend image's nginx rules against a stand-in backend:
# a second container from the same image whose nginx answers every request
# with the forwarding headers it received, as JSON. That proves which bodies
# the proxy lets through (200 from the stand-in vs nginx's own 413), what the
# backend would actually be told about the client (spoofed forwarding headers
# must be overwritten or dropped), and which security headers nginx adds.
#
# Usage: frontend/scripts/verify-nginx-proxy.sh <frontend-image>
set -euo pipefail

image="${1:?usage: $0 <frontend-image>}"
suffix="$$-$RANDOM"
network="verify-nginx-proxy-$suffix"
backend=""
frontend=""
workdir="$(mktemp -d)"
cleanup() {
	for c in "$frontend" "$backend"; do
		if [ -n "$c" ]; then
			docker rm -f "$c" >/dev/null 2>&1 || true
		fi
	done
	docker network rm "$network" >/dev/null 2>&1 || true
	rm -rf "$workdir"
}
trap cleanup EXIT

# Stand-in backend on port 8080 under the "backend" alias the real config
# proxies to. Unlimited body size so only the frontend's own limits apply.
# $http_x_forwarded_for joins repeated headers with commas, so a client copy
# passed through alongside nginx's own value would show up here.
echo_conf='server {
	listen 8080;
	client_max_body_size 0;
	location / {
		default_type application/json;
		return 200 "{\"uri\":\"$request_uri\",\"xff\":\"$http_x_forwarded_for\",\"real_ip\":\"$http_x_real_ip\",\"proto\":\"$http_x_forwarded_proto\",\"fhost\":\"$http_x_forwarded_host\",\"fport\":\"$http_x_forwarded_port\",\"fserver\":\"$http_x_forwarded_server\",\"fprefix\":\"$http_x_forwarded_prefix\",\"forwarded\":\"$http_forwarded\"}";
	}
}'

docker network create "$network" >/dev/null
backend="$(docker run -d --network "$network" --network-alias backend -e ECHO_CONF="$echo_conf" "$image" \
	sh -c 'printf "%s\n" "$ECHO_CONF" > /etc/nginx/conf.d/default.conf && exec nginx -g "daemon off;"')"
frontend="$(docker run -d --network "$network" -p 127.0.0.1::80 "$image")"
port="$(docker port "$frontend" 80/tcp | head -n 1 | sed 's/.*://')"
base="http://127.0.0.1:${port}"

for _ in $(seq 1 30); do
	if curl -fs -o /dev/null "$base/" && curl -fs -o /dev/null "$base/api/health"; then
		break
	fi
	sleep 1
done

failures=0
pass() { echo "ok   - $1"; }
fail() { echo "FAIL - $1"; failures=$((failures + 1)); }

# check <description> <expected status> <expected content type prefix or "-"> <curl args...>
# Leaves the response body in $workdir/body and headers in $workdir/headers.
check() {
	local description="$1" expected_status="$2" expected_type="$3"
	shift 3
	local result status content_type
	# A transport error (e.g. nginx closing the connection on an oversized
	# upload) must still be reported as a failed check, not abort the script.
	result="$(curl -sS -D "$workdir/headers" -o "$workdir/body" -w '%{http_code} %{content_type}' "$@" || true)"
	status="${result%% *}"
	content_type="${result#* }"
	if [ "$status" = "$expected_status" ] && { [ "$expected_type" = "-" ] || [[ "$content_type" == "$expected_type"* ]]; }; then
		pass "$description ($status $content_type)"
	else
		fail "$description: expected $expected_status ${expected_type}, got $status $content_type"
	fi
}

# header_value <name>: value of a response header from the last check, or empty.
header_value() {
	{ grep -i "^$1:" "$workdir/headers" || true; } | head -n 1 | cut -d: -f2- | tr -d '\r' | sed 's/^ *//'
}

expect_header() {
	local name="$1" expected="$2" actual
	actual="$(header_value "$name")"
	if [ "$actual" = "$expected" ]; then
		pass "$name: $actual"
	else
		fail "$name: expected '$expected', got '${actual:-<absent>}'"
	fi
}

expect_no_header() {
	local name="$1" actual
	actual="$(header_value "$name")"
	if [ -z "$actual" ]; then
		pass "no $name header ($2)"
	else
		fail "$name should be absent ($2), got '$actual'"
	fi
}

# forwarded_field <field>: a field of the stand-in backend's JSON echo.
forwarded_field() {
	python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))[sys.argv[2]])' "$workdir/body" "$1"
}

# expect_forwarding_overwritten <path label>: the client's spoofed values below
# must not reach the backend - X-Forwarded-For is exactly one address (the
# peer nginx saw, identical to X-Real-IP) and the other headers are dropped.
expect_forwarding_overwritten() {
	local label="$1" xff real_ip
	xff="$(forwarded_field xff)"
	real_ip="$(forwarded_field real_ip)"
	if [ -n "$xff" ] && [ "$xff" = "$real_ip" ] && [[ "$xff" != *,* ]] \
		&& [[ "$xff" != *203.0.113.* ]] && [[ "$xff" != *198.51.100.* ]]; then
		pass "$label: X-Forwarded-For replaced with the peer address nginx saw ($xff)"
	else
		fail "$label: X-Forwarded-For not overwritten (xff='$xff', x-real-ip='$real_ip')"
	fi
	if [ "$(forwarded_field proto)" = "http" ]; then
		pass "$label: X-Forwarded-Proto set by nginx (http), not the client's https"
	else
		fail "$label: X-Forwarded-Proto is '$(forwarded_field proto)'"
	fi
	local field
	for field in fhost fport fserver fprefix forwarded; do
		if [ -z "$(forwarded_field "$field")" ]; then
			pass "$label: client-supplied $field dropped"
		else
			fail "$label: client-supplied $field passed through: '$(forwarded_field "$field")'"
		fi
	done
}

spoof_headers=(
	-H 'X-Forwarded-For: 203.0.113.9'
	-H 'x-forwarded-for: 198.51.100.1'
	-H 'X-Real-IP: 203.0.113.10'
	-H 'X-Forwarded-Proto: https'
	-H 'X-Forwarded-Host: attacker.example'
	-H 'X-Forwarded-Port: 4444'
	-H 'X-Forwarded-Server: attacker.example'
	-H 'X-Forwarded-Prefix: /evil'
	-H 'Forwarded: for=203.0.113.11;proto=https;host=attacker.example'
)

head -c $((5 * 1024 * 1024)) /dev/zero > "$workdir/5mb"
head -c $((12 * 1024 * 1024)) /dev/zero > "$workdir/12mb"
head -c $((2 * 1024 * 1024)) /dev/zero > "$workdir/2mb"

# --- SPA and static security headers ---
check "SPA index is served" 200 text/html "$base/"
expect_header Server nginx
expect_header Content-Security-Policy "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self'; font-src 'self'; connect-src 'self'; object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'"
expect_header X-Content-Type-Options nosniff
expect_header X-Frame-Options DENY
expect_header Referrer-Policy strict-origin-when-cross-origin
expect_header Permissions-Policy "camera=(), microphone=(), geolocation=(), payment=(), usb=()"
expect_header Cross-Origin-Opener-Policy same-origin
expect_no_header Strict-Transport-Security "must come from the TLS terminator, not this HTTP-only container"
check "unknown paths fall back to the SPA index" 200 text/html "$base/some/deep/link"
expect_header X-Frame-Options DENY
asset="$(grep -o '/assets/[^"]*\.js' "$workdir/body" | head -n 1)"
check "built JS asset is served" 200 - "$base$asset"
expect_header X-Content-Type-Options nosniff

# --- Proxying, body limits and forwarding headers ---
check "small API requests are proxied to the backend" 200 application/json \
	"${spoof_headers[@]}" -X POST -H 'Content-Type: application/json' --data '{}' "$base/api/auth/login"
expect_forwarding_overwritten "/api/auth/login"
expect_no_header Content-Security-Policy "API responses keep the backend's own headers; nginx must not duplicate them"
expect_no_header X-Frame-Options "API responses keep the backend's own headers; nginx must not duplicate them"
check "a 5 MB resume upload is passed through to the backend" 200 application/json \
	"${spoof_headers[@]}" -X POST -H 'Content-Type: application/pdf' --data-binary "@$workdir/5mb" "$base/api/resumes/upload"
expect_forwarding_overwritten "/api/resumes/upload"
check "a 12 MB resume upload is rejected by nginx with a JSON 413" 413 application/json \
	-X POST -H 'Content-Type: application/pdf' --data-binary "@$workdir/12mb" "$base/api/resumes/upload"
expect_header Server nginx
check "the larger upload limit does not apply to other API endpoints" 413 application/json \
	-X POST -H 'Content-Type: application/json' --data-binary "@$workdir/2mb" "$base/api/resumes/some-id/match"

if [ "$failures" -ne 0 ]; then
	echo "$failures nginx proxy check(s) failed"
	docker logs "$frontend" 2>&1 | tail -n 20
	exit 1
fi
echo "all nginx proxy checks passed"
