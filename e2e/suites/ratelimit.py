"""Per-client rate limits through nginx, with the real default limits.

Requests come from containers with distinct addresses (client-a, client-b on
the edge network; the host via the published port), so this exercises
nginx -> X-Forwarded-For -> RemoteIpValve -> rate limiter end to end.
client-direct calls the backend without nginx, as any other container on the
app network could.

E2E_RL_BASELINE=1 runs the same checks against the previous release's
images instead, to show which ones fail there (results go to whatever E2E_OUT
points at - run.sh keeps them apart from the main results).
"""
import os
import sys
import uuid

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "lib"))
from harness import (BACKEND_JD, check, client, compose, recreate_backend, register, request,  # noqa: E402
                     upload, wait_healthy, login)

BASELINE = os.environ.get("E2E_RL_BASELINE") == "1"
AREA = "ratelimit-baseline" if BASELINE else "ratelimit"
PW = "Synth-ratelimit-Passw0rd"
LIMIT_MSG = "Too many requests. Please try again later."

if BASELINE:
    os.environ.update({"E2E_BACKEND_TAG": "main", "E2E_FRONTEND_TAG": "main"})
    compose("up", "-d", "--no-deps", "--force-recreate", "frontend")
# Fresh in-memory buckets and the real default limits.
for k in [k for k in os.environ if k.startswith("RATE_LIMIT_")]:
    del os.environ[k]
recreate_backend({"RATE_LIMIT_ENABLED": "true"})
if BASELINE:
    wait_healthy()


def email(tag):
    return f"rl-{tag}.{uuid.uuid4().hex[:10]}@example.test"


def is_429(r):
    retry = r.headers.get("retry-after", "")
    return (r.status == 429 and r.ctype.startswith("application/json") and r.err() == LIMIT_MSG
            and retry.isdigit() and int(retry) > 0)


SPOOFS = [
    [("X-Forwarded-For", "203.0.113.%d" % i), ("X-Real-IP", "203.0.113.%d" % i)] for i in range(1, 4)
] + [
    [("X-Forwarded-For", "198.51.100.7"), ("x-forwarded-for", "198.51.100.8")],
    [("Forwarded", "for=192.0.2.60"), ("X-Forwarded-For", "10.213.85.200")],
]

# Registration: 3 per minute per client.
codes_a = [client("client-a", "POST", "/api/auth/register", {"email": email("a"), "password": PW}).status
           for _ in range(3)]
r4 = client("client-a", "POST", "/api/auth/register", {"email": email("a"), "password": PW})
check("RL1", AREA, "client-a: 3 registrations, 4th -> 429 JSON + Retry-After",
      codes_a == [201, 201, 201] and is_429(r4), f"codes={codes_a} then {r4.short()} retry-after={r4.headers.get('retry-after')}")
rb = client("client-b", "POST", "/api/auth/register", {"email": email("b"), "password": PW})
check("RL2", AREA, "client-b gets its own registration budget while client-a is limited",
      rb.status == 201, rb.short())
host_email = email("host")
rh = register(host_email, PW)
check("RL3", AREA, "A third client (the host) is unaffected too", rh.status == 201, rh.short())
host_token = rh.json["token"] if rh.status == 201 else None
spoofed = [client("client-a", "POST", "/api/auth/register", {"email": email("spoof"), "password": PW},
                  headers=h).status for h in SPOOFS]
check("RL4", AREA, "client-a cannot escape its limit with forged XFF/X-Real-IP/Forwarded headers",
      all(c == 429 for c in spoofed), f"codes with 5 different forged header sets: {spoofed}")

# Login: 5 per minute per client (each attempt a different unknown email, so
# the per-account limit never applies here).
codes_b = [client("client-b", "POST", "/api/auth/login", {"email": email("nobody"), "password": PW}).status
           for _ in range(5)]
r6 = client("client-b", "POST", "/api/auth/login", {"email": email("nobody"), "password": PW})
check("RL5", AREA, "client-b: 5 failed logins, 6th -> 429", codes_b == [401] * 5 and is_429(r6),
      f"codes={codes_b} then {r6.status}")
ra = client("client-a", "POST", "/api/auth/login", {"email": host_email, "password": PW})
check("RL6", AREA, "client-a can still log in while client-b is login-limited", ra.status == 200, ra.short())

# Per-account: 5 failures on one account from two different clients, then
# the correct password from a client with budget left is still refused.
fails = [client("client-a", "POST", "/api/auth/login", {"email": host_email, "password": PW + "x"}).status
         for _ in range(2)] + [login(host_email, PW + "x").status for _ in range(2)]
r_ok = login(host_email, PW)
check("RL7", AREA, "Per-account login limit still applies across client addresses",
      fails == [401] * 4 and is_429(r_ok),
      f"failures from 2 clients={fails} (+1 earlier success); correct password then -> {r_ok.status}")

# Direct to the backend, bypassing nginx, from an untrusted peer.
direct = [client("client-direct", "POST", "/api/auth/register", {"email": email("direct"), "password": PW},
                 headers=SPOOFS[i], target="http://backend:8080").status for i in range(4)]
check("RL8", AREA, "Direct backend access: forged forwarding headers ignored, limited by real peer",
      direct == [201, 201, 201, 429], f"codes with a different forged XFF each time: {direct}")

# Per-user tiers, with forged headers that would split the IP if trusted.
if host_token:
    up = upload(host_token, "resume_relevant.pdf")
    rid = up.json["id"] if up.status == 201 else str(uuid.uuid4())
    ai = [request("POST", f"/api/resumes/{rid}/match", {"jobDescription": BACKEND_JD}, token=host_token,
                  headers=SPOOFS[i % len(SPOOFS)]).status for i in range(11)]
    check("RL9", AREA, "AI-tier limit: 10 match requests per user, 11th -> 429 (headers forged)",
          ai[:10] == [200] * 10 and ai[10] == 429, f"codes={ai}")
    general = []
    for i in range(60):
        g = request("GET", f"/api/resumes/{rid}/profile", token=host_token,
                    headers=[("X-Forwarded-For", f"192.0.2.{i % 250}")])
        general.append(g.status)
        if g.status == 429:
            break
    used = 1 + 11 + len(general)
    check("RL10", AREA, "General per-user limit (60/min) not bypassed by rotating XFF",
          general[-1] == 429 and used <= 61, f"first 429 after {used} requests by this user this minute")
else:
    check("RL9", AREA, "AI-tier limit", False, "no host token (registration failed)")
    check("RL10", AREA, "General per-user limit", False, "no host token")

if BASELINE:
    os.environ.update({"E2E_BACKEND_TAG": "new", "E2E_FRONTEND_TAG": "new"})
    compose("up", "-d", "--no-deps", "--force-recreate", "frontend")
    recreate_backend()
