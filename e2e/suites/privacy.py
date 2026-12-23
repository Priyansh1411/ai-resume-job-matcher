"""Listing and deleting one's own resumes through the real stack: only the
owner sees or deletes a resume, deletion removes the text, profile and skills
from MySQL, and the uploaded file itself is never written anywhere lasting.
Synthetic accounts and documents only - this suite deletes nothing it did not
create in this run."""
import json
import os
import sys
import threading
import uuid

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "lib"))
from harness import (BACKEND_JD, check, compose, mysql, record, recreate_backend, register, request,  # noqa: E402
                     unique_email, upload)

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

# The resume list counts against the general per-user budget like every other
# resume endpoint (default 60/min).
recreate_backend({"RATE_LIMIT_GENERAL_RPM": "60"})
statuses = [request("GET", "/api/resumes", token=tok_b).status for _ in range(61)]
check("PV15", AREA, "GET /api/resumes is rate limited by the general tier (61st -> 429)",
      statuses[:60] == [200] * 60 and statuses[60] == 429, f"first 429 at request {statuses.index(429) + 1 if 429 in statuses else None}")
