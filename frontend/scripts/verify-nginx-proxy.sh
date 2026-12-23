#!/usr/bin/env bash
# Checks the built frontend image's nginx proxy rules without a backend:
# "backend" is pointed at a closed local port, so a request nginx accepts and
# forwards comes back 502, while one nginx itself rejects comes back 413.
# That difference is enough to prove which bodies the proxy lets through.
#
# Usage: frontend/scripts/verify-nginx-proxy.sh <frontend-image>
set -euo pipefail

image="${1:?usage: $0 <frontend-image>}"
container=""
workdir="$(mktemp -d)"
cleanup() {
	if [ -n "$container" ]; then
		docker rm -f "$container" >/dev/null 2>&1 || true
	fi
	rm -rf "$workdir"
}
trap cleanup EXIT

container="$(docker run -d --add-host backend:127.0.0.1 -p 127.0.0.1::80 "$image")"
port="$(docker port "$container" 80/tcp | head -n 1 | sed 's/.*://')"
base="http://127.0.0.1:${port}"

for _ in $(seq 1 30); do
	if curl -fs -o /dev/null "$base/"; then
		break
	fi
	sleep 1
done

failures=0
# check <description> <expected status> <expected content type prefix or "-"> <curl args...>
check() {
	local description="$1" expected_status="$2" expected_type="$3"
	shift 3
	local result status content_type
	# A transport error (e.g. nginx closing the connection on an oversized
	# upload) must still be reported as a failed check, not abort the script.
	result="$(curl -sS -o "$workdir/body" -w '%{http_code} %{content_type}' "$@" || true)"
	status="${result%% *}"
	content_type="${result#* }"
	if [ "$status" = "$expected_status" ] && { [ "$expected_type" = "-" ] || [[ "$content_type" == "$expected_type"* ]]; }; then
		echo "ok   - $description ($status $content_type)"
	else
		echo "FAIL - $description: expected $expected_status ${expected_type}, got $status $content_type"
		failures=$((failures + 1))
	fi
}

head -c $((5 * 1024 * 1024)) /dev/zero > "$workdir/5mb"
head -c $((12 * 1024 * 1024)) /dev/zero > "$workdir/12mb"
head -c $((2 * 1024 * 1024)) /dev/zero > "$workdir/2mb"

check "SPA index is served" 200 text/html "$base/"
check "unknown paths fall back to the SPA index" 200 text/html "$base/some/deep/link"
check "small API requests are proxied to the backend" 502 - \
	-X POST -H 'Content-Type: application/json' --data '{}' "$base/api/auth/login"
check "a 5 MB resume upload is passed through to the backend" 502 - \
	-X POST -H 'Content-Type: application/pdf' --data-binary "@$workdir/5mb" "$base/api/resumes/upload"
check "a 12 MB resume upload is rejected by nginx with a JSON 413" 413 application/json \
	-X POST -H 'Content-Type: application/pdf' --data-binary "@$workdir/12mb" "$base/api/resumes/upload"
check "the larger upload limit does not apply to other API endpoints" 413 application/json \
	-X POST -H 'Content-Type: application/json' --data-binary "@$workdir/2mb" "$base/api/resumes/some-id/match"

if [ "$failures" -ne 0 ]; then
	echo "$failures nginx proxy check(s) failed"
	docker logs "$container" 2>&1 | tail -n 20
	exit 1
fi
echo "all nginx proxy checks passed"
