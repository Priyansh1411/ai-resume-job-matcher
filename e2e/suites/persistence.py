"""Durability through restarts, and logout revocation (Batch 2 finding S2):
backend restart, MySQL + backend restart, two backend instances sharing the
database, database outage (fail closed), concurrent logout, cleanup."""
import concurrent.futures as cf
import os
import sys
import time
import uuid

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "lib"))
from harness import (BACKEND_JD, check, claims_of, client, compose, login, mysql, record,  # noqa: E402
                     recreate_backend, register, request, unique_email, upload, wait_healthy)

A = "persistence"
PW = "Synth-persist-Passw0rd"
recreate_backend({k: "1000" for k in ("RATE_LIMIT_AUTH_REGISTER_RPM", "RATE_LIMIT_AUTH_LOGIN_RPM",
                                      "RATE_LIMIT_AUTH_LOGIN_PER_ACCOUNT_RPM", "RATE_LIMIT_GENERAL_RPM",
                                      "RATE_LIMIT_OPENAI_RPM")} | {"MATCHING_SEMANTIC_ENABLED": "false",
                                                                   "ANALYSIS_ENABLED": "false"})

email_a, email_b = unique_email("persist-a"), unique_email("persist-b")
tok_a = register(email_a, PW).json["token"]
tok_b = register(email_b, PW).json["token"]
rid = upload(tok_a, "resume_relevant.pdf").json["id"]
rid_b = upload(tok_b, "resume_partial.docx").json["id"]
snap_profile = request("GET", f"/api/resumes/{rid}/profile", token=tok_a).json
snap_match = request("POST", f"/api/resumes/{rid}/match", {"jobDescription": BACKEND_JD}, token=tok_a).json
revoked = login(email_a, PW).json["token"]
lo = request("POST", "/api/auth/logout", token=revoked)
r = request("GET", f"/api/resumes/{rid}/profile", token=revoked)
check("P0", A, "Logged-out token rejected immediately", lo.status == 204 and r.status == 401, f"logout={lo.status} then {r.status}")
row = mysql("SELECT issuer, token_id, user_id, expires_at > revoked_at FROM revoked_tokens WHERE token_id = '%s'"
            % claims_of(revoked)["jti"])
check("P0b", A, "Revocation stored as (issuer, jti, user, expiry) - no token, no hash",
      len(row) == 1 and row[0][0] == "resume-matcher-backend" and row[0][2] == claims_of(revoked)["sub"] and row[0][3] == "1",
      f"row={[row[0][0], '<jti>', '<user>', row[0][3]] if row else None}")
cols = [c[0] for c in mysql("SELECT COLUMN_NAME FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() "
                            "AND TABLE_NAME = 'revoked_tokens' ORDER BY ORDINAL_POSITION")]
check("P0c", A, "revoked_tokens has no column that could hold a raw token",
      cols == ["issuer", "token_id", "user_id", "expires_at", "revoked_at"], f"columns={cols}")

# 1. Backend restart only.
compose("restart", "backend")
wait_healthy()
r = request("GET", f"/api/resumes/{rid}/profile", token=revoked)
check("P5", A, "Logged-out token still rejected after a backend restart (S2)", r.status == 401, r.short())
r = request("GET", f"/api/resumes/{rid}/profile", token=tok_a)
check("P4", A, "Valid pre-restart token still accepted (same secret)", r.status == 200, r.short())

# 2. MySQL + backend restart.
compose("stop", "backend", "mysql")
compose("start", "mysql")
compose("up", "-d", "--no-deps", "--wait", "mysql")
compose("start", "backend")
wait_healthy()
tok_a2 = login(email_a, PW)
check("P1", A, "Login works after MySQL + backend restart", tok_a2.status == 200, tok_a2.short())
prof = request("GET", f"/api/resumes/{rid}/profile", token=tok_a)
mat = request("POST", f"/api/resumes/{rid}/match", {"jobDescription": BACKEND_JD}, token=tok_a)
check("P2", A, "Profile identical after restart", prof.json == snap_profile, prof.short())
check("P3", A, "Match result identical after restart", mat.json == snap_match, mat.short())
r = request("GET", f"/api/resumes/{rid}/profile", token=revoked)
check("P5b", A, "Logged-out token still rejected after MySQL + backend restart (S2)", r.status == 401, r.short())
r = request("GET", f"/api/resumes/{rid_b}/profile", token=tok_a)
check("P6", A, "Cross-user isolation still enforced after restart (404)", r.status == 404, r.short())
r = request("GET", f"/api/resumes/{rid_b}/profile", token=tok_b)
check("P6b", A, "Unrelated user's token unaffected by restarts and others' logouts", r.status == 200, r.short())

# 3. Two backend instances sharing the database.
compose("up", "-d", "--no-deps", "--scale", "backend=2", "backend")
time.sleep(1)
names = [n for n in compose("ps", "--format", "{{.Name}}", "backend").stdout.split() if n]
deadline = time.time() + 180
ready = []
def serving(name):
    try:
        return client("client-direct", "GET", "/api/health", target=f"http://{name}:8080", timeout=5).status == 200
    except RuntimeError:  # not listening yet
        return False


while time.time() < deadline and len(ready) < 2:
    ready = [n for n in names if serving(n)]
    time.sleep(2)
if len(ready) == 2:
    one, two = f"http://{names[0]}:8080", f"http://{names[1]}:8080"
    t = client("client-direct", "POST", "/api/auth/login", {"email": email_b, "password": PW}, target=one).json["token"]
    before = client("client-direct", "GET", f"/api/resumes/{rid_b}/profile", token=t, target=two).status
    lo = client("client-direct", "POST", "/api/auth/logout", token=t, target=one).status
    after = client("client-direct", "GET", f"/api/resumes/{rid_b}/profile", token=t, target=two).status
    check("P7", A, "Logout on instance 1 is honoured immediately by instance 2", (before, lo, after) == (200, 204, 401),
          f"instance2 before={before}, logout on instance1={lo}, instance2 after={after}")
    other = client("client-direct", "GET", f"/api/resumes/{rid_b}/profile", token=tok_b, target=two).status
    check("P7b", A, "Other sessions unaffected on instance 2", other == 200, f"status={other}")
else:
    record("P7", A, "Logout on instance 1 is honoured by instance 2", "BLOCKED", f"only {len(ready)} instance(s) ready: {names}")
compose("up", "-d", "--no-deps", "--scale", "backend=1", "backend")
wait_healthy()

# 4. Database outage: fail closed, recover.
live = login(email_b, PW).json["token"]
compose("stop", "mysql")
t0 = time.time()
r = request("GET", f"/api/resumes/{rid_b}/profile", token=live, timeout=120)
check("P8", A, "Database down: a valid token is refused with 503, never treated as authenticated",
      r.status == 503 and r.err() == "Authentication is temporarily unavailable. Please try again shortly.",
      f"{r.short()} after {time.time() - t0:.1f}s")
r = request("POST", "/api/auth/logout", token=live, timeout=120)
check("P8b", A, "Database down: logout is not reported as successful", r.status == 503, r.short())
r = request("GET", f"/api/resumes/{rid_b}/profile", timeout=30)
check("P8c", A, "Database down: unauthenticated requests still get a plain 401", r.status == 401, r.short())
compose("start", "mysql")
compose("up", "-d", "--no-deps", "--wait", "mysql")
deadline = time.time() + 120
while time.time() < deadline:
    r = request("GET", f"/api/resumes/{rid_b}/profile", token=live, timeout=60)
    if r.status != 503:
        break
    time.sleep(2)
check("P8d", A, "Database back: the same token works again without a restart", r.status == 200, r.short())

# 5. Concurrent and repeated logout of one token.
t = login(email_b, PW).json["token"]
with cf.ThreadPoolExecutor(8) as ex:
    codes = sorted(ex.map(lambda _: request("POST", "/api/auth/logout", token=t).status, range(8)))
rows = mysql("SELECT COUNT(*) FROM revoked_tokens WHERE token_id = '%s'" % claims_of(t)["jti"])[0][0]
check("P9", A, "8 concurrent logouts of one token: only 204/401, one revocation row",
      set(codes) <= {204, 401} and 204 in codes and rows == "1", f"codes={codes} rows={rows}")

# 6. Cleanup job removes only expired records (interval shortened for E2E).
tag = "e2e-cleanup-" + uuid.uuid4().hex[:8]
mysql("INSERT INTO revoked_tokens (issuer, token_id, user_id, expires_at, revoked_at) VALUES "
      f"('{tag}', 'expired', 'u', UTC_TIMESTAMP(6) - INTERVAL 1 HOUR, UTC_TIMESTAMP(6) - INTERVAL 2 HOUR),"
      f"('{tag}', 'live', 'u', UTC_TIMESTAMP(6) + INTERVAL 1 HOUR, UTC_TIMESTAMP(6))")
deadline = time.time() + 30
while time.time() < deadline and mysql(f"SELECT COUNT(*) FROM revoked_tokens WHERE issuer = '{tag}' AND token_id = 'expired'")[0][0] != "0":
    time.sleep(1)
left = [x[0] for x in mysql(f"SELECT token_id FROM revoked_tokens WHERE issuer = '{tag}'")]
check("P10", A, "Scheduled cleanup deletes the expired revocation and keeps the live one", left == ["live"], f"remaining={left}")
mysql(f"DELETE FROM revoked_tokens WHERE issuer = '{tag}'")
