"""The public demo mode through the real stack: off by default; when on, only
the bundled synthetic samples are accepted (enforced by the server), accounts
expire seven days after registration and stop working at that moment, the
scheduled cleanup deletes them with everything they own, a dry run deletes
nothing, and the backend refuses to start in demo mode with AI analysis on.
Synthetic accounts only - expiry is moved into the past directly in this
stack's throwaway MySQL. Ends with the demo off again."""
import os
import sys
import time
from datetime import datetime, timedelta, timezone

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "lib"))
from harness import (BACKEND_JD, check, claims_of, compose, login, mysql, recreate_backend,  # noqa: E402
                     register, request, unique_email, upload)

AREA = "demo"
PW = "Synth-demo-Passw0rd"
GENEROUS = {k: "1000" for k in ("RATE_LIMIT_AUTH_REGISTER_RPM", "RATE_LIMIT_AUTH_LOGIN_RPM",
                                "RATE_LIMIT_AUTH_LOGIN_PER_ACCOUNT_RPM", "RATE_LIMIT_GENERAL_RPM",
                                "RATE_LIMIT_OPENAI_RPM")}
NORMAL = GENEROUS | {"MATCHING_SEMANTIC_ENABLED": "false", "ANALYSIS_ENABLED": "false",
                     "PUBLIC_DEMO_ENABLED": "false", "PUBLIC_DEMO_CLEANUP_MODE": "delete"}
UPLOADS_OFF = "Uploads are turned off in this public demo. Choose one of the sample resumes instead."
SAMPLES_ONLY = "This public demo only accepts its sample job descriptions. Choose one of them instead."
OTHER_JD = ("Senior Java Engineer at Example Corp. Requirements: Java, Spring Boot, MySQL, Docker. "
            "Contact the hiring team to apply.")

recreate_backend(NORMAL)
r = request("GET", "/api/demo")
check("D1", AREA, "Demo mode is off by default: /api/demo says so, with no samples",
      r.status == 200 and r.json == {"enabled": False, "retentionDays": None, "sampleResumes": [],
                                     "sampleJobDescriptions": []}, r.short())

recreate_backend(NORMAL | {"PUBLIC_DEMO_ENABLED": "true"})
r = request("GET", "/api/demo")
demo = r.json if r.status == 200 else {}
check("D2", AREA, "Demo on: public /api/demo lists 3 sample resumes (id and title only) and 3 sample job descriptions",
      demo.get("enabled") is True and demo.get("retentionDays") == 7
      and [sorted(s) for s in demo.get("sampleResumes", [])] == [["id", "title"]] * 3
      and len(demo.get("sampleJobDescriptions", [])) == 3, r.short())
jd_texts = [s["text"] for s in demo.get("sampleJobDescriptions", [])]

def account_rows(user_id):
    return int(mysql(f"SELECT COUNT(*) FROM users WHERE id = '{user_id}'")[0][0])

def resume_rows(user_id):
    return int(mysql(f"SELECT COUNT(*) FROM resumes WHERE owner_id = '{user_id}'")[0][0])

def expire(user_id):
    mysql(f"UPDATE users SET expires_at = UTC_TIMESTAMP(6) - INTERVAL 1 SECOND WHERE id = '{user_id}'")

def parse(ts):
    return datetime.fromisoformat(ts.replace("Z", "+00:00"))

before = datetime.now(timezone.utc)
email_a = unique_email("demo-a")
tok_a = register(email_a, PW).json["token"]
after = datetime.now(timezone.utc)
user_a = claims_of(tok_a)["sub"]
r = request("GET", "/api/account", token=tok_a)
expires_a = parse(r.json["expiresAt"]) if r.status == 200 and r.json.get("expiresAt") else None
check("D3", AREA, "A demo account expires 7 days after registration, in UTC",
      expires_a is not None and before + timedelta(days=7) - timedelta(seconds=2) <= expires_a
      <= after + timedelta(days=7) + timedelta(seconds=2) and r.json["expiresAt"].endswith("Z"),
      f"{r.short()} registered between {before.isoformat()} and {after.isoformat()}")

r = upload(tok_a, "resume_relevant.pdf")
check("D4", AREA, "Upload refused in the demo (403, its message), nothing stored",
      r.status == 403 and r.err() == UPLOADS_OFF and resume_rows(user_a) == 0, r.short())
r = upload(None, "resume_relevant.pdf")
check("D5", AREA, "... and an upload without a session is still 401", r.status == 401, r.short())

r = request("POST", "/api/resumes/samples/backend-engineer", token=tok_a)
sample_id = r.json.get("id") if r.status == 201 else None
check("D6", AREA, "A sample resume is added to the account (201, text/plain, COMPLETED)",
      r.status == 201 and r.json.get("contentType") == "text/plain" and r.json.get("processingStatus") == "COMPLETED"
      and resume_rows(user_a) == 1, r.short())
r = request("GET", f"/api/resumes/{sample_id}/profile", token=tok_a)
check("D7", AREA, "Its profile is the synthetic person's", r.status == 200
      and r.json.get("fullName") == "Alex Example" and r.json.get("email") == "alex.example@example.test", r.short())

r = request("POST", f"/api/resumes/{sample_id}/match", {"jobDescription": BACKEND_JD}, token=tok_a)
check("D8", AREA, "Matching it against a sample job description works, keyword-only",
      r.status == 200 and isinstance(r.json.get("matchScorePercentage"), int)
      and r.json.get("matchingMode") == "KEYWORD", r.short())
r_other = request("POST", f"/api/resumes/{sample_id}/match", {"jobDescription": OTHER_JD}, token=tok_a)
r_crlf = request("POST", f"/api/resumes/{sample_id}/match",
                 {"jobDescription": (jd_texts[1] if len(jd_texts) > 1 else "").replace("\n", "\r\n")}, token=tok_a)
check("D9", AREA, "Any other job description -> 403 with its message; a sample with other line endings -> 200",
      r_other.status == 403 and r_other.err() == SAMPLES_ONLY and r_crlf.status == 200,
      f"{r_other.short()} / crlf {r_crlf.status}")
r_any = request("POST", f"/api/resumes/{sample_id}/analysis", {"jobDescription": OTHER_JD}, token=tok_a)
r_sample = request("POST", f"/api/resumes/{sample_id}/analysis", {"jobDescription": BACKEND_JD}, token=tok_a)
check("D10", AREA, "AI analysis: other job description 403, sample 503 (analysis is off)",
      r_any.status == 403 and r_sample.status == 503, f"{r_any.status} / {r_sample.status}")
r = request("POST", "/api/resumes/samples/no-such-sample", token=tok_a)
check("D11", AREA, "An unknown sample -> 404", r.status == 404, r.short())

# Signing in again never extends the expiry.
login(email_a, PW)
r = request("GET", "/api/account", token=tok_a)
check("D12", AREA, "Signing in again leaves the expiry unchanged",
      r.status == 200 and expires_a is not None and parse(r.json["expiresAt"]) == expires_a, r.short())

# Expiry: the account stops working at once, then the cleanup deletes it.
email_b = unique_email("demo-b")
tok_b = register(email_b, PW).json["token"]
user_b = claims_of(tok_b)["sub"]
request("POST", "/api/resumes/samples/data-engineer", token=tok_b)
expire(user_a)
r_list = request("GET", "/api/resumes", token=tok_a)
r_login = login(email_a, PW)
check("D13", AREA, "An expired account's token -> 401 and its password -> 401 invalid credentials",
      r_list.status == 401 and r_login.status == 401 and r_login.err() == "Invalid email or password",
      f"{r_list.short()} / {r_login.short()}")
deadline = time.time() + 30
while time.time() < deadline and account_rows(user_a):
    time.sleep(1)
check("D14", AREA, "The scheduled cleanup deletes the expired account with its resumes, profile and skills",
      account_rows(user_a) == 0 and resume_rows(user_a) == 0
      and int(mysql(f"SELECT COUNT(*) FROM resume_profiles WHERE resume_id = '{sample_id}'")[0][0]) == 0,
      f"account rows={account_rows(user_a)}")
check("D15", AREA, "... and leaves an account that has not expired alone",
      account_rows(user_b) == 1 and resume_rows(user_b) == 1, f"rows={account_rows(user_b)}/{resume_rows(user_b)}")
logs = compose("logs", "--no-color", "backend").stdout
check("D16", AREA, "Cleanup logs counts only, never the account's id or email",
      "Retention cleanup: 1 expired account(s) and their 1 resume(s) deleted" in logs
      and all(v not in logs for v in (user_a, email_a)), f"lines={logs.count('Retention cleanup')}")

# Registering an expired account's email again starts a fresh, empty account.
email_c = unique_email("demo-c")
tok_c = register(email_c, PW).json["token"]
user_c = claims_of(tok_c)["sub"]
request("POST", "/api/resumes/samples/pastry-chef", token=tok_c)
expire(user_c)
r = register(email_c, "A-different-Passw0rd")
new_c = claims_of(r.json["token"])["sub"] if r.status == 201 else None
r_list = request("GET", "/api/resumes", token=r.json["token"]) if new_c else None
check("D17", AREA, "Re-registering an expired account's email -> 201, a new empty account, the old one gone",
      r.status == 201 and new_c != user_c and account_rows(user_c) == 0 and resume_rows(user_c) == 0
      and r_list is not None and r_list.json.get("totalCount") == 0, r.short())

# Dry run: counts, deletes nothing.
recreate_backend(NORMAL | {"PUBLIC_DEMO_ENABLED": "true", "PUBLIC_DEMO_CLEANUP_MODE": "dry-run"})
expire(user_b)
time.sleep(8)
logs = compose("logs", "--no-color", "backend").stdout
check("D18", AREA, "Dry-run cleanup reports the expired account and deletes nothing",
      account_rows(user_b) == 1 and resume_rows(user_b) == 1
      and "Retention cleanup (dry run): 1 expired account(s) and their 1 resume(s) would be deleted" in logs,
      f"rows={account_rows(user_b)} dry-run lines={logs.count('(dry run)')}")
r = request("GET", "/api/resumes", token=tok_b)
check("D19", AREA, "... while the expired account still cannot be used", r.status == 401, r.short())

# Demo mode refuses to start with AI analysis on.
for k, v in (NORMAL | {"PUBLIC_DEMO_ENABLED": "true", "ANALYSIS_ENABLED": "true"}).items():
    os.environ[k] = v
compose("up", "-d", "--no-deps", "--force-recreate", "backend")
deadline = time.time() + 120
refused = False
while time.time() < deadline and not refused:
    time.sleep(3)
    refused = "public-demo.enabled=true requires analysis.enabled" in compose("logs", "--no-color", "backend").stdout
try:
    health = request("GET", "/api/health", timeout=3).status
except OSError:
    health = None
check("D20", AREA, "The backend refuses to start in demo mode with AI analysis enabled",
      refused and health != 200, f"refusal logged={refused} health={health}")

# Back to normal: the default deployment is unaffected.
recreate_backend(NORMAL)
r = request("GET", "/api/demo")
tok_d = register(unique_email("demo-d"), PW).json["token"]
r_up = upload(tok_d, "resume_relevant.pdf")
r_acct = request("GET", "/api/account", token=tok_d)
check("D21", AREA, "Demo off again: uploads work and new accounts never expire",
      r.status == 200 and r.json.get("enabled") is False and r_up.status == 201
      and r_acct.status == 200 and r_acct.json.get("expiresAt") is None, f"{r_up.short()} / {r_acct.short()}")
check("D22", AREA, "... and the expired demo account still cannot sign in",
      login(email_b, PW).status == 401, "")
