"""AI paths against the local mock provider (internal network only - no real
provider is reachable). Semantic matching must fall back to keyword matching;
AI analysis must fail with a generic 503 whose diagnostic stays in the log.

The mock's embeddings are token hashes and its analyses are canned: these
checks are about failure handling, not about AI quality."""
import json
import os
import re
import sys
import time

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "lib"))
from harness import (BACKEND_JD, check, compose, login, record, recreate_backend, register, request,  # noqa: E402
                     unique_email, upload)

A = "ai"
PW = "Synth-ai-Passw0rd"
GENERIC = "AI analysis is temporarily unavailable. Please try again later."
DISABLED = "AI analysis is not available on this server."
relaxed = {k: "1000" for k in ("RATE_LIMIT_AUTH_REGISTER_RPM", "RATE_LIMIT_AUTH_LOGIN_RPM",
                               "RATE_LIMIT_AUTH_LOGIN_PER_ACCOUNT_RPM", "RATE_LIMIT_GENERAL_RPM", "RATE_LIMIT_OPENAI_RPM")}


def mock(path, method="GET"):
    code = ("import urllib.request;r=urllib.request.Request('http://localhost:8000%s',method='%s');"
            "print(urllib.request.urlopen(r,timeout=5).read().decode())") % (path, method)
    return json.loads(compose("exec", "-T", "mock-ai", "python", "-I", "-c", code).stdout)


recreate_backend(relaxed | {"MATCHING_SEMANTIC_ENABLED": "false", "ANALYSIS_ENABLED": "false"})
tok = register(unique_email("ai-a"), PW).json["token"]
tok_b = register(unique_email("ai-b"), PW).json["token"]
rid = upload(tok, "resume_relevant.pdf").json["id"]
failed_rid = upload(tok, "corrupted.pdf").json["id"]
keyword = request("POST", f"/api/resumes/{rid}/match", {"jobDescription": BACKEND_JD}, token=tok).json
r = request("POST", f"/api/resumes/{rid}/analysis", {"jobDescription": BACKEND_JD}, token=tok)
check("AI1", A, "AI analysis disabled -> 503 with its own generic message", r.status == 503 and r.err() == DISABLED, r.short())

recreate_backend(relaxed | {"MATCHING_SEMANTIC_ENABLED": "true", "ANALYSIS_ENABLED": "true"})
mock("/__reset", "POST")
M = lambda: request("POST", f"/api/resumes/{rid}/match", {"jobDescription": BACKEND_JD}, token=tok, timeout=90)
An = lambda t=tok, r_=rid, jd=BACKEND_JD: request("POST", f"/api/resumes/{r_}/analysis", {"jobDescription": jd},
                                                 token=t, timeout=90)

r = M()
st = mock("/__stats")
same_lists = r.status == 200 and {k: v for k, v in r.json.items() if k != "matchScorePercentage"} == \
    {k: v for k, v in keyword.items() if k != "matchScorePercentage"}
check("AI2", A, "Semantic match (mock ok): mock score, skill lists from keyword matching", same_lists and st["embeddings"] == 1,
      f"score semantic={r.json.get('matchScorePercentage')} vs keyword={keyword['matchScorePercentage']}; embedding calls={st['embeddings']}")
r = An()
st = mock("/__stats")
check("AI3", A, "AI analysis (mock ok) -> 200 with strengths/gaps/suggestions",
      r.status == 200 and all(isinstance(r.json.get(k), list) and r.json[k] for k in ("strengths", "gaps", "suggestions")), r.short())
check("AI3b", A, "Exactly one chat call per analysis request", st["chat"] == 1, f"chat calls={st['chat']}")

for mode, cid in [("http500", "AI4"), ("http429", "AI5"), ("malformed", "AI6"), ("badshape", "AI7"),
                  ("emptycontent", "AI8"), ("timeout", "AI9")]:
    mock(f"/__mode/{mode}", "POST")
    t0 = time.time()
    r = M()
    check(f"{cid}a", A, f'Match with provider "{mode}" -> keyword fallback (200, keyword result)',
          r.status == 200 and r.json == keyword, f"{r.status} score={(r.json or {}).get('matchScorePercentage')} in {time.time() - t0:.1f}s")
    t0 = time.time()
    r = An()
    req_id = r.headers.get("x-request-id", "")
    logs = compose("logs", "--no-color", "--since", "3m", "backend").stdout
    logged = re.search(r"\[" + re.escape(req_id) + r"\].*AI analysis unavailable: \S", logs) is not None
    check(f"{cid}b", A, f'Analysis with provider "{mode}" -> generic 503; reason only in the log, under the request id',
          r.status == 503 and r.err() == GENERIC and logged,
          f"{r.short()} in {time.time() - t0:.1f}s; log line with request id: {logged}")
mock("/__mode/ok", "POST")
r = An(t=tok_b)
check("AI10", A, "Analysis on another user's resume (AI enabled) -> 404 as if missing",
      r.status == 404 and r.err() == f"No resume found with id: {rid}", r.short())
r = An(r_=failed_rid)
check("AI11", A, "Analysis on a FAILED resume -> 400 not ready", r.status == 400, r.short())
r = An(jd="too short")
check("AI12", A, "Analysis with an invalid JD -> 400", r.status == 400, r.short())
st = mock("/__stats")
check("AI13", A, "Rejected analysis requests never reached the provider", st["by_mode"].get("chat:ok", 0) == 1,
      f"provider calls by mode: {st['by_mode']}")
r = M()
check("AI14", A, "Recovery: semantic path resumes once the provider is healthy", r.status == 200 and r.json != keyword,
      f"score={r.json.get('matchScorePercentage')}")
logs = compose("logs", "--no-color", "backend").stdout
check("AI15", A, "Provider diagnostics in the log contain no key, prompt, resume text or provider body",
      "e2e-mock-key-not-a-real-key" not in logs and "career coach" not in logs and "Alex Example" not in logs
      and "simulated upstream failure" not in logs and "Mock: relevant" not in logs,
      "checked for the mock API key, the system prompt, resume text, provider error body and provider output")
st = mock("/__stats")
check("AI16", A, "The provider received the configured bearer key (header present, value not logged)",
      st["auth_header_seen"] == st["embeddings"] + st["chat"], f"calls with Authorization header: {st['auth_header_seen']}")

# Leave the stack with AI on (mock) and relaxed limits for the browser checks.
