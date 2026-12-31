"""Batch 3 hardening through the real stack: job description limits, resource
existence not disclosed, token handling, security headers, request ids, no
default user and no secrets in logs. Synthetic data only."""
import json
import os
import re
import sys
import time
import uuid

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "lib"))
from harness import (BACKEND_JD, b64url, check, claims_of, compose, forge, header_of, record,  # noqa: E402
                     recreate_backend, register, request, unique_email, upload)

recreate_backend({k: "1000" for k in ("RATE_LIMIT_AUTH_REGISTER_RPM", "RATE_LIMIT_AUTH_LOGIN_RPM",
                                      "RATE_LIMIT_AUTH_LOGIN_PER_ACCOUNT_RPM", "RATE_LIMIT_GENERAL_RPM",
                                      "RATE_LIMIT_OPENAI_RPM")} | {"MATCHING_SEMANTIC_ENABLED": "false",
                                                                   "ANALYSIS_ENABLED": "false"})
PW = "Synth-security-Passw0rd"
owner = register(unique_email("sec-owner"), PW).json["token"]
other = register(unique_email("sec-other"), PW).json["token"]
rid = upload(owner, "resume_relevant.pdf").json["id"]
match = lambda jd, tok=owner, r=rid: request("POST", f"/api/resumes/{r}/match", {"jobDescription": jd}, token=tok)

# ---------------- job description limits (frontend and backend agree)
A = "jd-limits"
cases = [
    ("JL1", "a" * 5000, 200, None, "exactly 5000 characters"),
    ("JL2", "a" * 5001, 400, "Job description must be at most 5000 characters", "5001 characters"),
    ("JL3", "a" * 100, 200, None, "exactly 100 characters"),
    ("JL4", "   " + "a" * 99 + "\n\n\t ", 400, "Job description must be at least 100 characters",
     "99 characters padded with whitespace"),
    ("JL5", "\u00a0\u2007\u3000" + "a" * 99 + "\ufeff\u2028", 400, "Job description must be at least 100 characters",
     "99 characters padded with Unicode spaces JS trim() removes"),
    ("JL6", "\U0001F600" * 50, 200, None, "50 emoji = 100 UTF-16 units"),
    ("JL7", "\U0001F600" * 2500 + "a", 400, "Job description must be at most 5000 characters",
     "2500 emoji + 1 = 5001 UTF-16 units"),
    ("JL8", "\u00a0" * 200, 400, "Job description must not be blank", "only no-break spaces"),
    ("JL9", "a" * 100 + " " * 4901, 400, "Job description must be at most 5000 characters",
     "100 characters + padding past 5000"),
]
for cid, jd, status, msg, why in cases:
    r = match(jd)
    check(cid, A, f"Match JD {why} -> {status}", r.status == status and (msg is None or r.err() == msg), r.short())
r = request("POST", f"/api/resumes/{rid}/analysis", {"jobDescription": "a" * 5001}, token=owner)
check("JL10", A, "Analysis endpoint applies the same limit (validated before AI is consulted)",
      r.status == 400 and r.err() == "Job description must be at most 5000 characters", r.short())

# ---------------- another user's resume looks exactly like a missing one
A = "existence"
missing = str(uuid.uuid4())
for cid, method, path, body in [
    ("EX1", "GET", "/api/resumes/{}/profile", None),
    ("EX2", "POST", "/api/resumes/{}/match", {"jobDescription": BACKEND_JD}),
    ("EX3", "POST", "/api/resumes/{}/analysis", {"jobDescription": BACKEND_JD}),
]:
    a = request(method, path.format(rid), body, token=other)
    b = request(method, path.format(missing), body, token=other)
    same = (a.status == b.status and a.raw.decode().replace(rid, "{id}") == b.raw.decode().replace(missing, "{id}")
            and a.ctype == b.ctype)
    check(cid, A, f"{method} {path.format('<id>')}: other user's resume == nonexistent resume", same and a.status in (404, 503),
          f"other's: {a.short()[:70]} | missing: {b.short()[:70]}")
r = request("GET", f"/api/resumes/{rid}/profile", token=owner)
check("EX4", A, "The owner still has access", r.status == 200, r.short())

# ---------------- tokens
A = "tokens"
claims = claims_of(owner)
alg = header_of(owner)["alg"]
check("TK1", A, "New tokens carry iss=resume-matcher-backend and a UUID jti",
      claims.get("iss") == "resume-matcher-backend" and re.fullmatch(r"[0-9a-f-]{36}", claims.get("jti", "")) is not None,
      f"claims: {sorted(claims)} alg={alg}")
now = int(time.time())
legacy = forge({"sub": claims["sub"], "jti": str(uuid.uuid4()), "iat": now, "exp": now + 600}, alg)
r = request("GET", f"/api/resumes/{rid}/profile", token=legacy)
check("TK2", A, "Legacy-style token without iss (pre-upgrade format) accepted", r.status == 200, r.short())
foreign = forge({"iss": "some-other-deployment", "sub": claims["sub"], "jti": str(uuid.uuid4()), "iat": now,
                 "exp": now + 600}, alg)
r = request("GET", f"/api/resumes/{rid}/profile", token=foreign)
check("TK3", A, "Validly signed token from a different issuer -> 401", r.status == 401, r.short())
huge_jti = forge({"iss": "resume-matcher-backend", "sub": claims["sub"], "jti": "x" * 65, "iat": now,
                  "exp": now + 600}, alg)
r = request("GET", f"/api/resumes/{rid}/profile", token=huge_jti)
check("TK4", A, "Token whose jti exceeds the revocation column -> 401", r.status == 401, r.short())
victim = register(unique_email("sec-reencode"), PW).json["token"]
vc = claims_of(victim)
lo = request("POST", "/api/auth/logout", token=victim)
# Re-encoded with "typ" only: the format guard (P0-5) refuses any other header
# name, such as the "kid" this used to add, before revocation is consulted, so
# "typ" is the variant that still tests jti-keyed revocation. The control shows
# the same re-encoding of a token that was NOT logged out is accepted.
re_encoded = forge(dict(vc), alg, header_extra={"typ": "JWT"})
r = request("GET", f"/api/resumes/{rid}/profile", token=re_encoded)
control = forge(dict(claims_of(owner)), alg, header_extra={"typ": "JWT"})
rc = request("GET", f"/api/resumes/{rid}/profile", token=control)
check("TK5", A, "Revoked token re-signed with a different header (new serialization) still rejected",
      lo.status == 204 and re_encoded != victim and r.status == 401 and rc.status == 200,
      f"logout={lo.status}; re-encoded revoked token -> {r.status}; re-encoded live token (control) -> {rc.status}")
oc = claims_of(owner)
for cid, extra, why in [("TK8a", {"kid": "other"}, "kid"), ("TK8b", {"zip": "DEF"}, "zip (compression)"),
                        ("TK8c", {"crit": ["exp"]}, "crit"), ("TK8d", {"jku": "https://attacker.test/k"}, "jku"),
                        ("TK8e", {"typ": "JWT", "cty": "JWT"}, "cty")]:
    bad = forge(dict(oc), alg, header_extra=extra)
    r = request("GET", f"/api/resumes/{rid}/profile", token=bad)
    check(cid, A, f"Validly signed token with a '{why}' header -> 401 JSON", r.status == 401 and r.err() is not None,
          r.short())
five = ".".join([b64url(json.dumps({"alg": "dir", "enc": "A256GCM"}).encode()), "", "aXY", "Y2lwaGVy", "dGFn"])
r = request("GET", f"/api/resumes/{rid}/profile", token=five)
check("TK8f", A, "Five-segment (JWE-shaped) token -> 401 JSON", r.status == 401 and r.err() is not None, r.short())
p = claims_of(owner)
p["sub"] = str(uuid.uuid4())
h, _, s = owner.split(".")
tampered = h + "." + b64url(json.dumps(p).encode()) + "." + s
r = request("GET", f"/api/resumes/{rid}/profile", token=tampered)
check("TK6", A, "Payload changed, original signature kept -> 401", r.status == 401, r.short())
for cid, bad in [("TK7a", "abc.def"), ("TK7b", "...."), ("TK7c", owner + ".extra"), ("TK7d", "x" * 4000)]:
    r = request("GET", f"/api/resumes/{rid}/profile", token=bad)
    check(cid, A, f"Malformed token ({bad[:12]}...) -> 401 JSON", r.status == 401 and r.err() is not None, r.short())

# ---------------- headers
A = "headers"
spa = request("GET", "/")
want = {
    "content-security-policy": "default-src 'self'",
    "x-content-type-options": "nosniff",
    "x-frame-options": "DENY",
    "referrer-policy": "strict-origin-when-cross-origin",
    "permissions-policy": "camera=()",
    "cross-origin-opener-policy": "same-origin",
}
missing_h = [k for k, v in want.items() if v not in spa.headers.get(k, "")]
check("HD1", A, "SPA: CSP, nosniff, X-Frame-Options, Referrer/Permissions/COOP policies present",
      spa.status == 200 and not missing_h, f"missing={missing_h}")
check("HD2", A, "nginx version not disclosed; no HSTS over plain HTTP",
      spa.headers.get("server") == "nginx" and "strict-transport-security" not in spa.headers,
      f"Server: {spa.headers.get('server')}")
deep = request("GET", "/some/deep/link")
check("HD3", A, "Deep link served the SPA with the same headers",
      deep.status == 200 and "content-security-policy" in deep.headers, deep.short()[:60])
asset = re.search(rb'src="(/assets/[^"]+\.js)"', spa.raw)
ar = request("GET", asset.group(1).decode()) if asset else None
check("HD4", A, "JS asset loads with nosniff", bool(ar) and ar.status == 200 and ar.headers.get("x-content-type-options") == "nosniff",
      ar.short()[:60] if ar else "no asset reference found")
api = request("GET", f"/api/resumes/{rid}/profile", token=owner)
dups = {k: len(v) for k, v in api.header_list.items() if len(v) > 1 and k != "set-cookie"}
check("HD5", A, "API: Spring's headers once each, no nginx CSP/X-Frame duplicates",
      api.status == 200 and not dups and api.header_list.get("x-content-type-options") == ["nosniff"]
      and "content-security-policy" not in api.headers,
      f"duplicated headers={dups}; X-Frame-Options={api.header_list.get('x-frame-options')}")
big = request("POST", f"/api/resumes/{rid}/match", raw_body=b"{" + b" " * (2 * 1024 * 1024) + b"}", token=owner,
              headers={"Content-Type": "application/json"})
check("HD6", A, "nginx's own 413 is JSON and version-free", big.status == 413 and big.err() is not None
      and big.headers.get("server") == "nginx", big.short())

# ---------------- request ids
A = "operational"
r = request("GET", "/api/health")
rid_hdr = r.headers.get("x-request-id", "")
check("OP1", A, "/api/health 200 with a generated X-Request-Id",
      r.status == 200 and re.fullmatch(r"[0-9a-f-]{36}", rid_hdr) is not None, f"{r.status} id={rid_hdr}")
given = str(uuid.uuid4())
r = request("GET", "/api/health", headers={"X-Request-Id": given})
check("OP2", A, "Well-formed X-Request-Id echoed", r.headers.get("x-request-id") == given, r.headers.get("x-request-id", ""))
r = request("GET", "/api/health", headers={"X-Request-Id": "not-a-uuid<script>"})
check("OP3", A, "Malformed X-Request-Id replaced", r.headers.get("x-request-id") not in (None, "not-a-uuid<script>"),
      r.headers.get("x-request-id", ""))
r = request("GET", "/actuator/health")
check("OP4", A, "/actuator is not proxied by nginx", b"\"status\"" not in r.raw, f"{r.status} {r.ctype.split(';')[0]}")

logs = compose("logs", "--no-color", "backend").stdout
check("OP5", A, "No generated default password in the backend log", "Using generated security password" not in logs,
      "UserDetailsServiceAutoConfiguration excluded")
leaks = {
    "JWT": bool(re.search(r"eyJ[A-Za-z0-9_-]{10,}\.eyJ", logs)),
    "Bearer header": "Bearer " in logs,
    "test password": PW in logs,
    "resume text": "laminated doughs" in logs or "Senior Backend Engineer\nSkills" in logs,
    "mock API key": "e2e-mock-key-not-a-real-key" in logs,
}
check("OP6", A, "No tokens, passwords, resume text or API keys in the backend log", not any(leaks.values()),
      f"found: {[k for k, v in leaks.items() if v]}")
