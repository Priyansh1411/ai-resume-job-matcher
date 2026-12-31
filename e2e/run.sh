#!/usr/bin/env bash
# Builds and runs the isolated E2E stack, runs the suites, tears it all down.
#
#   e2e/run.sh            everything: build, all suites, summary, teardown
#   e2e/run.sh up         build and start only (stack is left running)
#   e2e/run.sh suites [name ...]   run suites against a running stack
#   e2e/run.sh down       remove this stack's containers, volumes, networks and images
#
# Safety: runs from a temporary export of the repository's files that git
# does not ignore (so a real .env is never present), with freshly generated
# throwaway credentials, synthetic documents only, and a mock AI provider on
# a network with no route out. Touches only Docker objects of the compose
# project "rjm-e2e" and images tagged rjm-e2e-*; never prunes anything.
set -euo pipefail

E2E_DIR=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$E2E_DIR/.." && pwd)
WORK=${E2E_WORK:-${TMPDIR:-/tmp}/rjm-e2e-work}
WORK=${WORK%/}
PROJECT=rjm-e2e
BASELINE_REF=${E2E_BASELINE_REF:-main}
ALL_SUITES=(upgrade ratelimit api security persistence ai privacy demo)

compose() { "$WORK/compose.sh" "$@"; }

prepare() {
  command -v docker >/dev/null && command -v python3 >/dev/null && command -v git >/dev/null
  if lsof -nP -iTCP:"${E2E_HTTP_PORT:-18081}" -sTCP:LISTEN >/dev/null 2>&1; then
    echo "port ${E2E_HTTP_PORT:-18081} is already in use" >&2; exit 1
  fi
  rm -rf "$WORK"; mkdir -p "$WORK"; chmod 700 "$WORK"
  mkdir -p "$WORK/repo" "$WORK/out" "$WORK/baseline"

  # The working tree as git sees it - tracked plus untracked-but-not-ignored
  # files - which never includes .env (gitignored).
  (cd "$REPO" && git ls-files -z --cached --others --exclude-standard | xargs -0 tar -cf - 2>/dev/null) \
    | tar -xf - -C "$WORK/repo"
  if [ -e "$WORK/repo/.env" ]; then echo "refusing: .env ended up in the export" >&2; exit 1; fi
  git -C "$REPO" archive "$BASELINE_REF" backend frontend | tar -xf - -C "$WORK/baseline"

  python3 -I "$E2E_DIR/lib/make_docs.py" "$WORK/out/docs" >/dev/null

  ( umask 077
    rnd() { python3 -I -c 'import secrets; print(secrets.token_hex(24))'; }
    cat > "$WORK/e2e.env" <<ENV
MYSQL_ROOT_PASSWORD=e2e-root-$(rnd)
MYSQL_DATABASE=rjm_e2e
MYSQL_USER=rjm_e2e_user
MYSQL_PASSWORD=e2e-user-$(rnd)
JWT_SECRET=e2e-jwt-$(rnd)$(rnd)
JWT_EXPIRATION_HOURS=24
APP_NETWORK_SUBNET=10.213.85.0/24
APP_NETWORK_IP_RANGE=10.213.85.0/25
NGINX_PROXY_IP=10.213.85.200
E2E_CLIENT_DIRECT_IP=10.213.85.201
E2E_EDGE_SUBNET=10.213.86.0/24
E2E_EDGE_IP_RANGE=10.213.86.0/25
E2E_CLIENT_A_IP=10.213.86.201
E2E_CLIENT_B_IP=10.213.86.202
E2E_HTTP_PORT=${E2E_HTTP_PORT:-18081}
MATCHING_SEMANTIC_ENABLED=false
ANALYSIS_ENABLED=false
EMBEDDING_API_BASE_URL=http://mock-ai:8000/v1
CHAT_API_BASE_URL=http://mock-ai:8000/v1
EMBEDDING_API_KEY=e2e-mock-key-not-a-real-key
CHAT_API_KEY=e2e-mock-key-not-a-real-key
ENV
  )
  cat > "$WORK/compose.sh" <<SH
#!/usr/bin/env bash
exec docker compose -p $PROJECT --project-directory "$WORK/repo" \\
  -f "$WORK/repo/compose.yaml" -f "$WORK/repo/e2e/compose.e2e.yaml" \\
  --env-file "$WORK/e2e.env" "\$@"
SH
  chmod 700 "$WORK/compose.sh"
}

build() {
  E2E_BACKEND_TAG=new E2E_FRONTEND_TAG=new compose build backend frontend
  # The previous release, for the upgrade suite and the rate-limit baseline.
  docker build -q -t rjm-e2e-backend:main "$WORK/baseline/backend" >/dev/null
  docker build -q -t rjm-e2e-frontend:main "$WORK/baseline/frontend" >/dev/null
}

up() {
  compose up -d mysql backend frontend mock-ai client-a client-b client-direct
  wait_ready
}

wait_ready() {
  for _ in $(seq 1 90); do
    if curl -fsS -o /dev/null --max-time 3 "http://127.0.0.1:${E2E_HTTP_PORT:-18081}/api/health"; then return 0; fi
    sleep 2
  done
  echo "stack did not become ready" >&2; compose ps; exit 1
}

run_suites() {
  # A new run id per invocation: scenario ids must be unique within it (summary.py).
  export E2E_BASE="http://127.0.0.1:${E2E_HTTP_PORT:-18081}" E2E_OUT="$WORK/out" E2E_DOCS="$WORK/out/docs" \
         E2E_COMPOSE_SH="$WORK/compose.sh" E2E_ENV_FILE="$WORK/e2e.env" \
         E2E_RUN_ID="$(date -u +%Y%m%dT%H%M%SZ)-$$-$RANDOM"
  local suites=("$@")
  [ ${#suites[@]} -gt 0 ] || suites=("${ALL_SUITES[@]}")
  for s in "${suites[@]}"; do
    echo "=== suite: $s"
    python3 -I "$WORK/repo/e2e/suites/$s.py"
  done
  python3 -I "$WORK/repo/e2e/suites/summary.py" "$WORK/out/results.jsonl" | tee "$WORK/out/summary.md"
  mkdir -p "$REPO/e2e/out"
  cp "$WORK/out/results.jsonl" "$WORK/out/summary.md" "$REPO/e2e/out/"
}

down() {
  if [ -x "$WORK/compose.sh" ]; then
    compose down -v --remove-orphans || true
  fi
  for image in rjm-e2e-backend:new rjm-e2e-backend:main rjm-e2e-frontend:new rjm-e2e-frontend:main; do
    docker image rm "$image" >/dev/null 2>&1 || true
  done
  rm -rf "$WORK"
}

case "${1:-all}" in
  up) prepare; build; up ;;
  suites) shift; run_suites "$@" ;;
  down) down ;;
  all)
    prepare; build
    trap down EXIT
    up; run_suites ;;
  *) echo "usage: $0 [all|up|suites [name ...]|down]" >&2; exit 2 ;;
esac
