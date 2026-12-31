"""Stdlib-only helpers for the E2E suites. Never prints tokens or secrets.

Everything is configured by e2e/run.sh through environment variables:
  E2E_BASE        base URL of nginx as published on the host
  E2E_OUT         directory for results.jsonl and state.json (mode 700)
  E2E_DOCS        directory of generated synthetic documents
  E2E_COMPOSE_SH  wrapper that runs `docker compose` for this isolated project
  E2E_ENV_FILE    the generated env file (read only for JWT_SECRET, to forge
                  test tokens; values are never printed)
"""
import base64
import hashlib
import hmac
import http.client
import json
import os
import subprocess
import time
import urllib.parse
import uuid

BASE = os.environ.get("E2E_BASE", "http://127.0.0.1:18081")
OUT = os.environ.get("E2E_OUT", ".")
DOCS = os.environ.get("E2E_DOCS", os.path.join(OUT, "docs"))
RESULTS = os.path.join(OUT, "results.jsonl")
STATE = os.path.join(OUT, "state.json")
# One id per invocation of run.sh's suites step. A suite re-run against a
# running stack appends to the same results file under a new run id, and the
# summary then uses the latest run of each scenario; within one run, every
# scenario id must be unique (see summary.py).
RUN_ID = os.environ.get("E2E_RUN_ID", "local")
COMPOSE_SH = os.environ.get("E2E_COMPOSE_SH", "")

MIME = {
    ".pdf": "application/pdf",
    ".docx": "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    ".txt": "text/plain",
    ".png": "image/png",
    ".doc": "application/msword",
}

BACKEND_JD = """Senior Backend Engineer

We are hiring a backend engineer to build and operate our hiring platform services.

Requirements:
- Strong Java and Spring Boot experience
- MySQL and SQL schema design
- Docker and Kubernetes in production
- REST API design

Preferred:
- AWS
- React and TypeScript
- Terraform
"""


class Resp:
    def __init__(self, status, headers, raw):
        self.status = status
        # header name (lower) -> list of values, so duplicates stay visible
        self.header_list = {}
        for k, v in headers:
            self.header_list.setdefault(k.lower(), []).append(v)
        self.headers = {k: ", ".join(v) for k, v in self.header_list.items()}
        self.raw = raw
        try:
            self.json = json.loads(raw.decode("utf-8")) if raw else None
        except Exception:
            self.json = None

    @property
    def ctype(self):
        return self.headers.get("content-type", "")

    def err(self):
        return self.json.get("error") if isinstance(self.json, dict) else None

    def short(self):
        if self.json is not None:
            j = dict(self.json) if isinstance(self.json, dict) else self.json
            if isinstance(j, dict) and "token" in j:
                j["token"] = "<redacted>"
            s = json.dumps(j, ensure_ascii=False)
        else:
            s = self.raw[:80].decode("utf-8", "replace").replace("\n", " ")
        return f"{self.status} {self.ctype.split(';')[0]} {s[:160]}"


def raw_request(base, method, path, body=None, token=None, headers=None, raw_body=None, timeout=60):
    """headers may be a dict or a list of (name, value) pairs; a list can repeat a name."""
    pairs = list(headers.items()) if isinstance(headers, dict) else list(headers or [])
    data = raw_body
    if body is not None:
        data = json.dumps(body).encode("utf-8")
        if not any(k.lower() == "content-type" for k, _ in pairs):
            pairs.append(("Content-Type", "application/json"))
    if token:
        pairs.append(("Authorization", f"Bearer {token}"))
    u = urllib.parse.urlsplit(base)
    conn = http.client.HTTPConnection(u.hostname, u.port or 80, timeout=timeout)
    try:
        conn.putrequest(method, path, skip_accept_encoding=True)
        for k, v in pairs:
            conn.putheader(k, v)
        if data is not None:
            conn.putheader("Content-Length", str(len(data)))
        conn.endheaders()
        if data is not None:
            conn.send(data)
        r = conn.getresponse()
        return Resp(r.status, r.getheaders(), r.read())
    finally:
        conn.close()


def request(method, path, body=None, token=None, headers=None, raw_body=None, timeout=60):
    return raw_request(BASE, method, path, body, token, headers, raw_body, timeout)


def multipart(field, filename, content, ctype):
    boundary = "----e2e" + uuid.uuid4().hex
    parts = [
        f"--{boundary}\r\n".encode(),
        f'Content-Disposition: form-data; name="{field}"; filename="{filename}"\r\n'.encode("utf-8"),
        f"Content-Type: {ctype}\r\n\r\n".encode(),
        content,
        f"\r\n--{boundary}--\r\n".encode(),
    ]
    return b"".join(parts), f"multipart/form-data; boundary={boundary}"


def upload(token, docname=None, filename=None, content=None, ctype=None, field="file"):
    if docname:
        with open(os.path.join(DOCS, docname), "rb") as f:
            content = f.read()
        filename = filename or docname
        ctype = ctype or MIME[os.path.splitext(docname)[1]]
    body, ct = multipart(field, filename, content, ctype)
    return request("POST", "/api/resumes/upload", raw_body=body, token=token,
                   headers={"Content-Type": ct}, timeout=120)


def register(email, password):
    return request("POST", "/api/auth/register", {"email": email, "password": password})


def login(email, password):
    return request("POST", "/api/auth/login", {"email": email, "password": password})


def unique_email(prefix):
    return f"{prefix}.{uuid.uuid4().hex[:10]}@example.test"


def _recorded_in_this_run(rid):
    if not os.path.exists(RESULTS):
        return False
    with open(RESULTS) as f:
        for line in f:
            row = json.loads(line)
            if row.get("id") == rid and row.get("run", "legacy") == RUN_ID:
                return True
    return False


def record(rid, area, scenario, status, evidence):
    # Recorded either way, so neither result is lost; the summary then reports
    # the duplicate as a harness failure instead of keeping only one of them.
    if _recorded_in_this_run(rid):
        print(f"[DUPLICATE] scenario id {rid} was already recorded in this run", flush=True)
    with open(RESULTS, "a") as f:
        f.write(json.dumps({"id": rid, "area": area, "scenario": scenario, "status": status,
                            "evidence": evidence, "run": RUN_ID, "at": time.strftime("%H:%M:%S")},
                           ensure_ascii=False) + "\n")
    print(f"[{status:7}] {rid:7} {scenario[:62]:62} | {evidence[:170]}", flush=True)


def check(rid, area, scenario, cond, evidence):
    record(rid, area, scenario, "PASS" if cond else "FAIL", evidence)
    return bool(cond)


def load_state():
    return json.load(open(STATE)) if os.path.exists(STATE) else {}


def save_state(s):
    fd = os.open(STATE, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w") as f:
        json.dump(s, f)


# ---------------------------------------------------------------- docker side

def compose(*args, check_rc=True, capture=True):
    out = subprocess.run([COMPOSE_SH, *args], capture_output=capture, text=True)
    if check_rc and out.returncode != 0:
        raise RuntimeError(f"compose {' '.join(args)} failed: {(out.stderr or '')[-400:]}")
    return out


def wait_healthy(timeout=180):
    deadline = time.time() + timeout
    while time.time() < deadline:
        try:
            if request("GET", "/api/health", timeout=3).status == 200:
                return True
        except OSError:
            pass
        time.sleep(2)
    return False


def recreate_backend(env=None):
    """Recreates the backend container (fresh in-memory rate-limit buckets),
    optionally with overridden settings, and waits until it serves again."""
    for k, v in (env or {}).items():
        os.environ[k] = v
    compose("up", "-d", "--no-deps", "--force-recreate", "backend")
    # nginx resolves "backend" once at startup; a recreated container may come
    # back on a different address, so restart nginx to pick it up.
    compose("restart", "frontend")
    if not wait_healthy():
        raise RuntimeError("backend did not become healthy")


def mysql(sql):
    """Runs SQL as the app user inside the mysql container; credentials come
    from the container's own environment and are never printed."""
    cmd = ('MYSQL_PWD="$MYSQL_PASSWORD" mysql -N -B -u"$MYSQL_USER" "$MYSQL_DATABASE" -e "$0"')
    out = compose("exec", "-T", "mysql", "sh", "-c", cmd, sql)
    return [line.split("\t") for line in out.stdout.strip().splitlines() if line]


def client(name, method, path, body=None, headers=None, token=None, target="http://frontend:80", timeout=60):
    """Sends one request from inside container `name` (its own source IP)."""
    pairs = list(headers.items()) if isinstance(headers, dict) else list(headers or [])
    spec = {"base": target, "method": method, "path": path, "body": body, "headers": pairs,
            "token": token, "timeout": timeout}
    out = subprocess.run([COMPOSE_SH, "exec", "-T", name, "python", "-I", "/e2e/lib/oneshot.py"],
                         input=json.dumps(spec), capture_output=True, text=True)
    if out.returncode != 0:
        raise RuntimeError(f"client {name} failed: {out.stderr[-300:]}")
    d = json.loads(out.stdout)
    return Resp(d["status"], d["headers"], base64.b64decode(d["body"]))


# ---------------------------------------------------------------- tokens

def b64url(b):
    return base64.urlsafe_b64encode(b).rstrip(b"=").decode()


def _jwt_secret():
    with open(os.environ["E2E_ENV_FILE"]) as f:
        for line in f:
            if line.startswith("JWT_SECRET="):
                return line.split("=", 1)[1].strip().encode()
    raise RuntimeError("JWT_SECRET missing from the E2E env file")


def claims_of(token):
    return json.loads(base64.urlsafe_b64decode(token.split(".")[1] + "=="))


def header_of(token):
    return json.loads(base64.urlsafe_b64decode(token.split(".")[0] + "=="))


def forge(claims, alg="HS512", header_extra=None):
    """Signs arbitrary claims with the stack's real secret (tests only)."""
    digest = {"HS256": hashlib.sha256, "HS384": hashlib.sha384, "HS512": hashlib.sha512}[alg]
    header = {"alg": alg, **(header_extra or {})}
    signing_input = b64url(json.dumps(header).encode()) + "." + b64url(json.dumps(claims).encode())
    sig = hmac.new(_jwt_secret(), signing_input.encode(), digest).digest()
    return signing_input + "." + b64url(sig)
