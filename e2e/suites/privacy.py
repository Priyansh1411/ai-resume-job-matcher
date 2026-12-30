"""Listing and deleting one's own resumes, and deleting one's own account,
through the real stack: only the owner sees or deletes a resume, deletion
removes the text, profile and skills from MySQL, account deletion removes the
account with all of it and ends every session of the account, and the
uploaded file itself is never written anywhere lasting. Synthetic accounts
and documents only - this suite deletes nothing it did not create in this run."""
import json
import os
import sys
import threading
import uuid

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "lib"))
from harness import (BACKEND_JD, check, claims_of, compose, login, mysql, record, recreate_backend,  # noqa: E402
                     register, request, unique_email, upload)

AREA = "privacy"
PW = "Synth-privacy-Passw0rd"
recreate_backend({k: "1000" for k in ("RATE_LIMIT_AUTH_REGISTER_RPM", "RATE_LIMIT_AUTH_LOGIN_RPM",
                                      "RATE_LIMIT_AUTH_LOGIN_PER_ACCOUNT_RPM", "RATE_LIMIT_GENERAL_RPM",
                                      "RATE_LIMIT_OPENAI_RPM")}
                 | {"MATCHING_SEMANTIC_ENABLED": "false", "ANALYSIS_ENABLED": "false"})

tok_a = register(unique_email("privacy-a"), PW).json["token"]
tok_b = register(unique_email("privacy-b"), PW).json["token"]


def rows(table, resume_id):
    col = "id" if table == "resumes" else "resume_id"
    return int(mysql(f"SELECT COUNT(*) FROM {table} WHERE {col} = '{resume_id}'")[0][0])


r = request("GET", "/api/resumes", token=tok_a)
check("PV1", AREA, "New user: empty list, total 0, cap 100",
      r.status == 200 and r.json == {"resumes": [], "totalCount": 0, "limit": 100}, r.short())

first = upload(tok_a, "resume_relevant.pdf").json["id"]
second = upload(tok_a, "resume_partial.docx").json["id"]
r = request("GET", "/api/resumes", token=tok_a)
listed = r.json.get("resumes", []) if r.status == 200 else []
check("PV2", AREA, "Own resumes listed newest first", [x["id"] for x in listed] == [second, first]
      and r.json.get("totalCount") == 2, f"order={[x['originalFilename'] for x in listed]}")
fields = sorted(listed[0]) if listed else []
body = json.dumps(r.json)
check("PV3", AREA, "List carries only id, filename, type, size, status, upload time - no text, profile or owner",
      fields == ["contentType", "fileSizeBytes", "id", "originalFilename", "processingStatus", "uploadedAt"]
      and "Alex Example" not in body and "alex.example@example.test" not in body and "ownerId" not in body,
      f"fields={fields}")

r = request("GET", "/api/resumes", token=tok_b)
check("PV4", AREA, "Another user's list does not include them", r.status == 200 and r.json["resumes"] == [], r.short())

missing = str(uuid.uuid4())
r_other = request("DELETE", f"/api/resumes/{first}", token=tok_b)
r_missing = request("DELETE", f"/api/resumes/{missing}", token=tok_b)
check("PV5", AREA, "Deleting another user's resume -> 404, identical to a missing id",
      r_other.status == r_missing.status == 404
      and r_other.err().replace(first, "<id>") == r_missing.err().replace(missing, "<id>"),
      f"{r_other.short()} vs {r_missing.short()}")
check("PV6", AREA, "... and the owner's resume, profile and skills are untouched",
      rows("resumes", first) == 1 and rows("resume_profiles", first) == 1 and rows("resume_skills", first) > 0,
      f"resumes={rows('resumes', first)} profiles={rows('resume_profiles', first)} skills={rows('resume_skills', first)}")

skills_before = rows("resume_skills", first)
r = request("DELETE", f"/api/resumes/{first}", token=tok_a)
check("PV7", AREA, "Owner deletes a resume -> 204", r.status == 204, f"{r.status}")
check("PV8", AREA, "Resume row (with extracted text), profile and skills gone from MySQL",
      rows("resumes", first) == 0 and rows("resume_profiles", first) == 0 and rows("resume_skills", first) == 0,
      f"skills before={skills_before}; after: resumes={rows('resumes', first)} profiles={rows('resume_profiles', first)} "
      f"skills={rows('resume_skills', first)}")
p = request("GET", f"/api/resumes/{first}/profile", token=tok_a)
m = request("POST", f"/api/resumes/{first}/match", {"jobDescription": BACKEND_JD}, token=tok_a)
a = request("POST", f"/api/resumes/{first}/analysis", {"jobDescription": BACKEND_JD}, token=tok_a)
check("PV9", AREA, "Deleted resume: profile and match -> 404 (analysis disabled here -> 503 before lookup)",
      p.status == 404 and m.status == 404 and a.status in (404, 503), f"profile={p.status} match={m.status} analysis={a.status}")
r = request("GET", "/api/resumes", token=tok_a)
check("PV10", AREA, "Other resume of the same user untouched, total updated",
      r.status == 200 and [x["id"] for x in r.json["resumes"]] == [second] and r.json["totalCount"] == 1, r.short())
r = request("DELETE", f"/api/resumes/{first}", token=tok_a)
check("PV11", AREA, "Deleting again -> 404", r.status == 404, r.short())

# Concurrent deletes of the same resume: exactly one wins.
target = upload(tok_a, "resume_relevant.docx").json["id"]
codes, lock = [], threading.Lock()


def delete_once():
    resp = request("DELETE", f"/api/resumes/{target}", token=tok_a)
    with lock:
        codes.append(resp.status)


threads = [threading.Thread(target=delete_once) for _ in range(8)]
for t in threads:
    t.start()
for t in threads:
    t.join()
check("PV12", AREA, "8 concurrent deletes of one resume -> exactly one 204, the rest 404",
      sorted(codes) == [204] + [404] * 7 and rows("resumes", target) == 0, f"codes={sorted(codes)}")

r1 = request("GET", "/api/resumes")
r2 = request("DELETE", f"/api/resumes/{second}")
check("PV13", AREA, "Listing and deleting require authentication -> 401",
      r1.status == 401 and r2.status == 401 and rows("resumes", second) == 1, f"list={r1.status} delete={r2.status}")

# The uploaded file is not kept: nothing with the upload's bytes or name is
# left on the backend container's filesystem after the request.
upload(tok_a, "resume_unicode.docx")
found = compose("exec", "-T", "backend", "sh", "-c",
                "find / -xdev -type f \\( -name '*.docx' -o -name '*.pdf' -o -name 'upload_*' \\) "
                "-not -path '/proc/*' -not -path '/sys/*' 2>/dev/null | head -20", check_rc=False).stdout.split()
sanity = compose("exec", "-T", "backend", "sh", "-c", "find /app -name app.jar", check_rc=False).stdout.split()
if not sanity:
    record("PV14", AREA, "No uploaded file (or multipart temp file) left on the backend's filesystem", "BLOCKED",
           "find is not usable in the backend container, so this can't be checked")
else:
    check("PV14", AREA, "No uploaded file (or multipart temp file) left on the backend's filesystem", not found,
          f"files found: {found} (search verified: it finds {sanity[0]})")

# ---------------------------------------------------------------- account deletion

def delete_account(token, password=PW, confirmation="DELETE"):
    return request("DELETE", "/api/account", {"currentPassword": password, "confirmation": confirmation},
                   token=token)


def account_rows(user_id):
    return int(mysql(f"SELECT COUNT(*) FROM users WHERE id = '{user_id}'")[0][0])


def owned_rows(user_id):
    return {t: int(mysql(f"SELECT COUNT(*) FROM {t} WHERE "
                         + ("owner_id" if t == "resumes" else "resume_id IN (SELECT id FROM resumes WHERE owner_id")
                         + f" = '{user_id}'" + ("" if t == "resumes" else ")"))[0][0])
            for t in ("resumes", "resume_profiles", "resume_skills")}


email_c = unique_email("privacy-c")
tok_c = register(email_c, PW).json["token"]
user_c = claims_of(tok_c)["sub"]
resume_c = upload(tok_c, "resume_relevant.pdf").json["id"]
upload(tok_c, "resume_partial.docx")
tok_c2 = login(email_c, PW).json["token"]
tok_c3 = login(email_c, PW).json["token"]
before_c = owned_rows(user_c)
# Another account with a resume of its own, to check it survives C's deletion.
resume_b = upload(tok_b, "resume_relevant.pdf").json["id"]

r1 = request("DELETE", "/api/account", {"currentPassword": PW, "confirmation": "DELETE"})
r2 = request("DELETE", "/api/account", {"currentPassword": PW, "confirmation": "DELETE"}, token="not-a-real-token")
check("PV16", AREA, "Account deletion requires a valid token -> 401, nothing deleted",
      r1.status == 401 and r2.status == 401 and account_rows(user_c) == 1, f"none={r1.status} garbage={r2.status}")

r = delete_account(tok_c, password="not-the-password")
still = request("GET", "/api/resumes", token=tok_c)
check("PV17", AREA, "Incorrect current password -> 403 JSON, nothing deleted, the session keeps working",
      r.status == 403 and r.err() == "Current password is incorrect" and account_rows(user_c) == 1
      and owned_rows(user_c) == before_c and still.status == 200, f"{r.short()}; list={still.status}")

bad = [delete_account(tok_c, confirmation=c).status for c in ("", "delete", "DELETE ", "yes")]
missing = request("DELETE", "/api/account", {"currentPassword": PW}, token=tok_c).status
check("PV18", AREA, "Confirmation other than exactly DELETE, or missing -> 400, nothing deleted",
      bad == [400] * 4 and missing == 400 and owned_rows(user_c) == before_c, f"bad={bad} missing={missing}")

check("PV19-pre", AREA, "Account to delete has resumes, profiles and skills",
      before_c["resumes"] == 2 and before_c["resume_profiles"] == 2 and before_c["resume_skills"] > 0, f"{before_c}")
r = delete_account(tok_c2)
jti = claims_of(tok_c2)["jti"]
revoked = int(mysql(f"SELECT COUNT(*) FROM revoked_tokens WHERE token_id = '{jti}'")[0][0])
email_rows = int(mysql(f"SELECT COUNT(*) FROM users WHERE email = '{email_c}'")[0][0])
check("PV19", AREA, "Owner deletes the account -> 204; user, resumes, profiles and skills gone from MySQL; token revoked",
      r.status == 204 and account_rows(user_c) == 0 and email_rows == 0
      and owned_rows(user_c) == {"resumes": 0, "resume_profiles": 0, "resume_skills": 0} and revoked == 1,
      f"{r.status}; rows after={owned_rows(user_c)} revoked={revoked}")

ended = {}
for name, tok in (("register", tok_c), ("used", tok_c2), ("other-login", tok_c3)):
    ended[name] = [request("GET", "/api/resumes", token=tok).status,
                   request("GET", f"/api/resumes/{resume_c}/profile", token=tok).status,
                   upload(tok, "resume_relevant.pdf").status,
                   request("POST", "/api/auth/logout", token=tok).status,
                   delete_account(tok).status]
check("PV20", AREA, "Every session of the deleted account is refused (list, profile, upload, logout, delete) -> 401",
      all(codes == [401] * 5 for codes in ended.values()) and owned_rows(user_c)["resumes"] == 0, f"{ended}")

rb = request("GET", "/api/resumes", token=tok_b)
pb = request("GET", f"/api/resumes/{resume_b}/profile", token=tok_b)
ra = request("GET", "/api/resumes", token=tok_a)
check("PV21", AREA, "Other users' accounts, sessions and resumes are untouched",
      rb.status == 200 and [x["id"] for x in rb.json["resumes"]] == [resume_b] and pb.status == 200
      and rows("resume_profiles", resume_b) == 1 and rows("resume_skills", resume_b) > 0
      and ra.status == 200 and second in [x["id"] for x in ra.json["resumes"]] and rows("resumes", second) == 1,
      f"B list={rb.short()} B profile={pb.status} A list={ra.status}")

again = register(email_c, PW)
new_user = claims_of(again.json["token"])["sub"] if again.status == 201 else None
lst = request("GET", "/api/resumes", token=again.json["token"]) if new_user else None
old = request("GET", "/api/resumes", token=tok_c3)
check("PV22", AREA, "Same email can register again as a new, empty account that old tokens can't reach",
      again.status == 201 and new_user != user_c and lst is not None and lst.status == 200
      and lst.json["totalCount"] == 0 and old.status == 401,
      f"register={again.status} new id differs={new_user != user_c} old token={old.status}")

email_d = unique_email("privacy-d")
tok_d = register(email_d, PW).json["token"]
user_d = claims_of(tok_d)["sub"]
upload(tok_d, "resume_relevant.pdf")
sessions_d = [tok_d] + [login(email_d, PW).json["token"] for _ in range(5)]
codes_d, lock_d = [], threading.Lock()


def delete_account_once(tok):
    resp = delete_account(tok)
    with lock_d:
        codes_d.append(resp.status)


threads = [threading.Thread(target=delete_account_once, args=(t,)) for t in sessions_d]
for t in threads:
    t.start()
for t in threads:
    t.join()
check("PV23", AREA, "6 concurrent deletions of one account from 6 sessions -> exactly one 204, the rest 401",
      sorted(codes_d) == [204] + [401] * 5 and account_rows(user_d) == 0 and owned_rows(user_d)["resumes"] == 0,
      f"codes={sorted(codes_d)}")

logs = compose("logs", "--no-color", "backend").stdout
check("PV24", AREA, "Backend log records account deletions without the account's id or email",
      "Account deleted by its owner" in logs and all(v not in logs for v in (user_c, email_c, user_d, email_d)),
      f"deletion lines={logs.count('Account deleted by its owner')}")

# The resume list counts against the general per-user budget like every other
# resume endpoint (default 60/min).
recreate_backend({"RATE_LIMIT_GENERAL_RPM": "60"})
statuses = [request("GET", "/api/resumes", token=tok_b).status for _ in range(61)]
check("PV15", AREA, "GET /api/resumes is rate limited by the general tier (61st -> 429)",
      statuses[:60] == [200] * 60 and statuses[60] == 429, f"first 429 at request {statuses.index(429) + 1 if 429 in statuses else None}")

# Deletion's password check spends the per-account login budget.
recreate_backend({"RATE_LIMIT_AUTH_LOGIN_PER_ACCOUNT_RPM": "3"})
email_e = unique_email("privacy-e")
tok_e = register(email_e, PW).json["token"]
guesses = [delete_account(tok_e, password=f"guess-{i}").status for i in range(4)]
after = login(email_e, PW).status
check("PV25", AREA, "Deletion password attempts share the per-account login budget (3/min: 403 x3, then 429)",
      guesses == [403, 403, 403, 429] and after == 429 and account_rows(claims_of(tok_e)["sub"]) == 1,
      f"guesses={guesses} login after={after}")
