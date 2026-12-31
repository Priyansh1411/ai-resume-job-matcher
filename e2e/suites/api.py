"""API scenarios through nginx: registration, authentication, upload and
parsing, job descriptions, matching, data isolation. Ported from the Batch 2
suite; expectations changed only where this version deliberately changed the
contract (see the CONTRACT notes). Synthetic data only."""
import concurrent.futures as cf
import json
import os
import secrets
import sys
import time
import uuid

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "lib"))
from harness import (BACKEND_JD, DOCS, b64url, check, claims_of, forge, header_of, login, record,  # noqa: E402
                     recreate_backend, register, request, save_state, unique_email, upload)

# Functional runs use relaxed limits; the ratelimit suite covers the real ones.
recreate_backend({k: "1000" for k in ("RATE_LIMIT_AUTH_REGISTER_RPM", "RATE_LIMIT_AUTH_LOGIN_RPM",
                                      "RATE_LIMIT_AUTH_LOGIN_PER_ACCOUNT_RPM", "RATE_LIMIT_GENERAL_RPM",
                                      "RATE_LIMIT_OPENAI_RPM")} | {"MATCHING_SEMANTIC_ENABLED": "false",
                                                                   "ANALYSIS_ENABLED": "false"})
RUN = uuid.uuid4().hex[:8]
PW_A = "Synth-" + secrets.token_urlsafe(12)
PW_B = "Synth-" + secrets.token_urlsafe(12)
EMAIL_A = f"alice.{RUN}@example.test"
EMAIL_B = f"bob.{RUN}@example.test"



def forge_like(sub, exp_offset, token, tid=None):
    """A validly signed token in the same algorithm as `token`."""
    alg = header_of(token)["alg"]
    now = int(time.time())
    return forge({"iss": "resume-matcher-backend", "sub": sub, "jti": tid or str(uuid.uuid4()),
                  "iat": now - 7200, "exp": now + exp_offset}, alg), alg


state = {"run": RUN, "email_a": EMAIL_A, "email_b": EMAIL_B, "pw_a": PW_A, "pw_b": PW_B}

# ---------------- 1. Registration ----------------
r = register(EMAIL_A, PW_A)
tok_a = (r.json or {}).get("token")
check("R1", "registration", "Valid registration returns 201 + JWT", r.status == 201 and tok_a and tok_a.count(".") == 2, r.short())
r = register(EMAIL_B, PW_B)
tok_b = (r.json or {}).get("token")
check("R1b", "registration", "Second independent account registers", r.status == 201 and bool(tok_b), r.short())
r = register(EMAIL_A, PW_A)
check("R2", "registration", "Duplicate email rejected with 409", r.status == 409, r.short())
r = register(EMAIL_A.upper(), PW_A)
check("R3", "registration", "Duplicate email differing only in case rejected", r.status == 409, r.short())
for rid, email, why in [("R4a", "not-an-email", "no @"), ("R4b", "", "empty"), ("R4c", "a@@example.test", "double @"),
                        ("R4d", "user@", "no domain")]:
    r = register(email, PW_A)
    check(rid, "registration", f"Invalid email rejected ({why})", r.status == 400 and r.err() is not None, r.short())
r = request("POST", "/api/auth/register", {"password": PW_A})
check("R4e", "registration", "Missing email field rejected", r.status == 400, r.short())
r = register(f"short.{RUN}@example.test", "Ab1-xyz")
check("R5a", "registration", "7-character password rejected", r.status == 400, r.short())
r = register(f"blank.{RUN}@example.test", " " * 10)
check("R5b", "registration", "Whitespace-only password rejected", r.status == 400, r.short())
r = register(f"long.{RUN}@example.test", "L" * 100)
check("R6", "registration", "100-char password handled without 500 (BCrypt 72-byte limit)", r.status in (201, 400), r.short())
r = request("POST", "/api/auth/register", raw_body=b'{"email": "x@example.test", "password": ', headers={"Content-Type": "application/json"})
check("R7", "registration", "Malformed JSON -> 400 JSON error", r.status == 400 and r.err() is not None, r.short())
r = request("POST", "/api/auth/register", raw_body=b"email=x", headers={"Content-Type": "text/plain"})
check("R8", "registration", "Wrong content type -> 415 JSON error", r.status == 415 and r.err() is not None, r.short())
long_email = "l" * 250 + f".{RUN}@example.test"
r = register(long_email, PW_A)
check("R11", "registration", "Over-long email (>255 chars) rejected without 500", r.status == 400, r.short())
dup = f"race.{RUN}@example.test"
with cf.ThreadPoolExecutor(8) as ex:
    codes = sorted(x.status for x in ex.map(lambda _: register(dup, PW_A), range(8)))
check("R10", "registration", "8 concurrent duplicate registrations: one 201, rest 409, no 500",
      codes.count(201) == 1 and all(c in (201, 409) for c in codes), f"status codes: {codes}")

# ---------------- 2. Authentication ----------------
r = login(EMAIL_A, PW_A)
check("A1", "auth", "Login with valid credentials -> 200 + JWT", r.status == 200 and bool((r.json or {}).get("token")), r.short())
r1 = login(EMAIL_A, PW_A + "x")
r2 = login(f"nobody.{RUN}@example.test", PW_A)
check("A2", "auth", "Wrong password -> 401 generic message", r1.status == 401, r1.short())
check("A3", "auth", "Unknown email -> 401 with identical message (no enumeration)", r2.status == 401 and r1.err() == r2.err(), r2.short())
r = login(EMAIL_A.upper(), PW_A)
record("A4", "auth", "Login with differently-cased email", "PASS" if r.status == 200 else "FAIL", r.short())
r = request("POST", "/api/auth/login", {"email": "", "password": ""})
check("A5", "auth", "Blank login fields -> 400", r.status == 400, r.short())
# BCrypt compares only the first 72 bytes; login must not accept a longer value
# that merely starts with the password (P0-5).
pw72 = ("Pw72-" + RUN + "-" + "x" * 72)[:72]
email72 = f"pw72.{RUN}@example.test"
reg72 = register(email72, pw72)
exact = login(email72, pw72)
longer = login(email72, pw72 + "-suffix")
check("A18", "auth", "72-byte password: exact login 200; same password plus a suffix -> 401 generic message",
      reg72.status == 201 and exact.status == 200 and longer.status == 401 and longer.err() == r1.err(),
      f"register={reg72.status} exact={exact.status} longer={longer.status} ({longer.err()})")
r = request("GET", "/api/resumes/does-not-matter/profile")
check("A6", "auth", "Protected endpoint without token -> 401 JSON", r.status == 401 and r.err() is not None, r.short())
r = request("GET", "/api/resumes/x/profile", token="not.a.jwt")
check("A7", "auth", "Garbage token -> 401", r.status == 401, r.short())
tampered = tok_a[:-4] + ("AAAA" if not tok_a.endswith("AAAA") else "BBBB")
r = request("GET", "/api/resumes/x/profile", token=tampered)
check("A8", "auth", "Token with tampered signature -> 401", r.status == 401, r.short())
r = request("GET", "/api/resumes/x/profile", headers={"Authorization": "Basic dXNlcjpwYXNz"})
check("A9", "auth", "Non-Bearer Authorization header -> 401", r.status == 401, r.short())
sub_a = claims_of(tok_a)["sub"]
expired, alg = forge_like(sub_a, -60, tok_a)
r = request("GET", "/api/resumes/x/profile", token=expired)
check("A10", "auth", f"Expired JWT (validly signed, {alg}) -> 401", r.status == 401, r.short())
none_tok = b64url(b'{"alg":"none"}') + "." + b64url(json.dumps({"sub": sub_a, "jti": "x", "exp": int(time.time()) + 3600}).encode()) + "."
r = request("GET", "/api/resumes/x/profile", token=none_tok)
check("A11", "auth", "alg=none unsigned JWT -> 401", r.status == 401, r.short())
valid_forged, _ = forge_like(sub_a, 3600, tok_a)
r = request("GET", "/api/resumes/x/profile", token=valid_forged)
record("A12", "auth", "Control: validly signed non-expired JWT is accepted", "PASS" if r.status == 404 else "FAIL", r.short())
lo_tok = login(EMAIL_A, PW_A).json["token"]
r = request("POST", "/api/auth/logout", token=lo_tok)
check("A13", "auth", "Logout -> 204", r.status == 204, r.short())
r = request("GET", "/api/resumes/x/profile", token=lo_tok)
check("A14", "auth", "Token rejected after logout -> 401", r.status == 401, r.short())
r = request("POST", "/api/auth/logout", token=lo_tok)
check("A15", "auth", "Second logout with revoked token -> 401", r.status == 401, r.short())
r = request("POST", "/api/auth/logout")
check("A16", "auth", "Logout without token -> 401", r.status == 401, r.short())
r = request("GET", "/actuator/prometheus")
check("A17", "auth", "/actuator/prometheus not exposed through nginx (no metrics in response)",
      r.status in (200, 401, 404) and b"jvm_" not in r.raw and "text/plain" not in r.ctype,
      f"{r.status} {r.ctype.split(';')[0]} (nginx serves the SPA for unknown paths; /actuator is not proxied)")
state["revoked_token"] = lo_tok

# ---------------- 3. Resume upload & parsing ----------------
ids = {}
for rid, doc, expect_status in [("U1", "resume_relevant.pdf", "COMPLETED"), ("U2", "resume_relevant.docx", "COMPLETED"),
                                ("U2b", "resume_partial.docx", "COMPLETED"), ("U2c", "resume_unrelated.pdf", "COMPLETED"),
                                ("U2d", "resume_unicode.docx", "COMPLETED")]:
    r = upload(tok_a, doc)
    ok = r.status == 201 and (r.json or {}).get("processingStatus") == expect_status
    ids[doc] = (r.json or {}).get("id")
    check(rid, "upload", f"Upload {doc} -> 201 {expect_status}", ok, r.short())
r = request("GET", f"/api/resumes/{ids['resume_relevant.pdf']}/profile", token=tok_a)
p = r.json or {}
check("U3", "upload", "PDF profile: name/email/phone/skills extracted",
      r.status == 200 and p.get("fullName") == "Alex Example" and p.get("email") == "alex.example@example.test"
      and p.get("phone") and {"java", "spring boot", "mysql", "docker"} <= set(p.get("skills", [])), r.short())
r2 = request("GET", f"/api/resumes/{ids['resume_relevant.docx']}/profile", token=tok_a)
check("U4", "upload", "DOCX profile equals PDF profile for same content",
      r2.status == 200 and sorted(r2.json.get("skills", [])) == sorted(p.get("skills", [])) and r2.json.get("email") == p.get("email"), r2.short())
r = request("GET", f"/api/resumes/{ids['resume_unicode.docx']}/profile", token=tok_a)
check("U5", "upload", "Unicode/HTML/SQL-like content stored and returned intact",
      r.status == 200 and r.json.get("fullName", "").startswith("Zoë Exämple-Ñúñez 李明") and {"c++", "c#", ".net"} <= set(r.json.get("skills", [])), r.short())
r = upload(tok_a, "empty.pdf")
check("U6", "upload", "Empty (0-byte) file -> 400", r.status == 400, r.short())
# Since Batch 1 (P0-4) the content must match the declared type: bytes that are
# not a PDF or DOCX at all are refused (400, nothing stored) instead of being
# stored as FAILED. A real PDF that can't be read is still stored as FAILED.
CONTENT_MISMATCH = "The file's content does not match its type. Upload a PDF or DOCX document."
for rid, doc in [("U7a", "corrupted.pdf"), ("U7d", "not_really.docx")]:
    r = upload(tok_a, doc)
    check(rid, "upload", f"{doc}: content is not its type -> 400, nothing stored", r.status == 400 and r.err() == CONTENT_MISMATCH, r.short())
for rid, doc in [("U7b", "truncated.pdf"), ("U7c", "no_text.pdf")]:
    r = upload(tok_a, doc)
    ids[doc] = (r.json or {}).get("id")
    check(rid, "upload", f"{doc}: accepted, marked FAILED (not 500)", r.status == 201 and r.json.get("processingStatus") == "FAILED", r.short())
r = request("GET", f"/api/resumes/{ids['truncated.pdf']}/profile", token=tok_a)
check("U7e", "upload", "Profile of FAILED resume -> 404 JSON (no profile)", r.status == 404 and r.err() is not None, r.short())
for rid, doc, ctype in [("U8a", "resume.txt", None), ("U8b", "image.png", None), ("U8c", "legacy.doc", None),
                        ("U8d", "resume_relevant.pdf", "text/plain"), ("U8e", "resume_relevant.pdf", "application/octet-stream")]:
    r = upload(tok_a, doc, ctype=ctype)
    check(rid, "upload", f"Unsupported type {doc} ({ctype or 'native'}) -> 400", r.status == 400 and r.err() == "Unsupported file type", r.short())
r = upload(tok_a, "resume.txt", filename="resume.pdf", ctype="application/pdf")
check("U8f", "upload", "Text bytes disguised as PDF -> 400 content mismatch, nothing stored", r.status == 400 and r.err() == CONTENT_MISMATCH, r.short())
r = upload(tok_a, "resume_relevant.pdf", field="document")
check("U9", "upload", "Wrong multipart field name -> 400 JSON", r.status == 400 and r.err() is not None, r.short())
r = request("POST", "/api/resumes/upload", raw_body=b"x", token=tok_a, headers={"Content-Type": "application/json"})
check("U9b", "upload", "Non-multipart upload -> 415 JSON", r.status == 415 and r.err() is not None, r.short())
for rid, doc, expect in [("U10", "big_1_5mb.pdf", 201), ("U11", "big_9_5mb.pdf", 201), ("U12", "big_10_5mb.pdf", 413)]:
    r = upload(tok_a, doc)
    json_ok = r.err() is not None if expect == 413 else (r.json or {}).get("processingStatus") == "COMPLETED"
    check(rid, "upload", f"{doc} ({os.path.getsize(os.path.join(DOCS, doc)) // 1024} KiB) -> {expect}{' JSON' if expect == 413 else ' COMPLETED'}",
          r.status == expect and json_ok, r.short())
r = upload(tok_a, "resume_relevant.pdf", filename="../../etc/passwd.pdf")
check("U13a", "upload", "Path-traversal filename -> 400", r.status == 400, r.short())

# Upload limits (Batch 1, P0-4): each document below is synthetic and crafted to
# cross one limit; each is refused with its own message and stores nothing.
DOCX_TYPE = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
before = request("GET", "/api/resumes", token=tok_a)
count_before = len((before.json or {}).get("resumes", [])) if before.status == 200 else -1
for rid, doc, ctype, msg in [
        ("U14a", "pages_21.pdf", None, "The document has more than 20 pages, which is more than a resume needs."),
        ("U14b", "text_110k.pdf", None, "The document contains more than 100,000 characters of text, which is more than a resume needs."),
        ("U14c", "encrypted.pdf", None, "Password-protected or encrypted documents are not supported. Remove the protection and upload it again."),
        ("U14d", "flate_bomb.pdf", None, "The document is too large once unpacked."),
        ("U14e", "xml_bomb.docx", None, "The document is too large once unpacked."),
        ("U14f", "not_word.docx", None, CONTENT_MISMATCH),
        ("U14g", "legacy.doc", DOCX_TYPE, "Password-protected Word documents and the old .doc format are not supported. Save it as an unprotected .docx file and upload it again."),
        ("U14h", "resume_relevant.docx", "application/pdf", CONTENT_MISMATCH)]:
    name = doc if ctype is None else os.path.splitext(doc)[0] + (".docx" if ctype == DOCX_TYPE else ".pdf")
    r = upload(tok_a, doc, filename=name, ctype=ctype)
    check(rid, "upload", f"{doc}{' as ' + ctype if ctype else ''} -> 400 with its reason",
          r.status == 400 and r.err() == msg and len(r.json or {}) == 1, r.short())
after = request("GET", "/api/resumes", token=tok_a)
count_after = len((after.json or {}).get("resumes", [])) if after.status == 200 else -2
check("U14i", "upload", "The refused documents stored nothing", count_before >= 0 and count_after == count_before,
      f"{count_before} resumes before, {count_after} after")
r = upload(tok_a, "pages_20.pdf")
check("U14j", "upload", "20 pages (the limit) -> 201 COMPLETED", r.status == 201 and (r.json or {}).get("processingStatus") == "COMPLETED", r.short())
ids["pages_20.pdf"] = (r.json or {}).get("id")
with cf.ThreadPoolExecutor(6) as ex:
    burst = list(ex.map(lambda _: upload(tok_a, "resume_relevant.pdf"), range(6)))
statuses = sorted(r.status for r in burst)
busy_ok = all(r.headers.get("retry-after") for r in burst if r.status == 503)
for r in burst:
    if r.status == 201:
        ids[f"burst-{r.json['id']}"] = r.json["id"]
check("U14k", "upload", "6 concurrent uploads -> each 201, or 503 with Retry-After; never 500",
      all(st in (201, 503) for st in statuses) and busy_ok and 201 in statuses, f"statuses {statuses}")
r = upload(tok_a, "resume_relevant.pdf", filename="a" * 300 + ".pdf")
check("U13b", "upload", "300-char filename rejected or stored without 500", r.status in (201, 400), r.short())
r = upload(tok_a, "resume_relevant.pdf", filename="Résumé – Zoë 🚀.pdf")
check("U13c", "upload", "Unicode filename preserved", r.status == 201 and r.json.get("originalFilename") == "Résumé – Zoë 🚀.pdf", r.short())
r = upload(None, "resume_relevant.pdf")
check("U14", "upload", "Upload without token -> 401", r.status == 401, r.short())

# ---------------- 4. Job description processing ----------------
rid_rel = ids["resume_relevant.pdf"]
m = lambda jd, tok=tok_a, rid=rid_rel: request("POST", f"/api/resumes/{rid}/match", {"jobDescription": jd}, token=tok)
r = m(BACKEND_JD)
check("J1", "jd", "Valid job description -> 200", r.status == 200, r.short())
for jid, jd, why in [("J2a", "", "empty"), ("J2b", " " * 150, "whitespace only"), ("J2c", "x" * 99, "99 chars")]:
    r = m(jd)
    check(jid, "jd", f"Invalid JD ({why}) -> 400 JSON", r.status == 400 and r.err() is not None, r.short())
# CONTRACT: the minimum now counts trimmed text, as the frontend always has:
# "Java " * 20 is 100 characters but 99 once its trailing space is trimmed.
r = m("Java " * 20)
check("J2d", "jd", "100 chars that trim to 99 -> 400 (same rule as the frontend)",
      r.status == 400 and r.err() == "Job description must be at least 100 characters", r.short())
r = m("Java " * 19 + "Java.")
check("J2e", "jd", "Exactly 100 non-padded characters accepted", r.status == 200, r.short())
r = request("POST", f"/api/resumes/{rid_rel}/match", {}, token=tok_a)
check("J3a", "jd", "Missing jobDescription field -> 400", r.status == 400, r.short())
r = request("POST", f"/api/resumes/{rid_rel}/match", {"jobDescription": None}, token=tok_a)
check("J3b", "jd", "null jobDescription -> 400", r.status == 400, r.short())
r = request("POST", f"/api/resumes/{rid_rel}/match", {"jobDescription": 12345}, token=tok_a)
record("J3c", "jd", "Numeric jobDescription", "PASS" if r.status == 400 else "INFO", r.short())
filler = "We value ownership, curiosity and clear writing across the team. "
jd = BACKEND_JD + (filler * (5000 // len(filler) + 1))[: 5000 - len(BACKEND_JD)]
r = m(jd)
check("J4a", "jd", f"JD of exactly 5000 characters (the frontend's limit) processed",
      len(jd) == 5000 and r.status == 200 and r.json.get("matchScorePercentage") is not None, r.short()[:120])
# CONTRACT: JDs over 5000 characters used to be accepted by the API (only the
# frontend capped them); they are now rejected with a structured 400.
for jid, size in [("J4b", 100_000), ("J4c", 900_000)]:
    jd = BACKEND_JD + (filler * (size // len(filler) + 1))[: max(0, size - len(BACKEND_JD))]
    r = m(jd)
    check(jid, "jd", f"JD over the limit ({len(jd) // 1000} KB) -> 400 JSON",
          r.status == 400 and r.err() == "Job description must be at most 5000 characters", r.short())
jd = BACKEND_JD + filler * 40000
r = m(jd)
record("J4d", "jd", f"Very large JD ({len(jd) // 1_000_000} MB) -> clean JSON rejection",
       "PASS" if r.status in (400, 413) and r.err() else "FAIL", r.short())
special = "Rôle: Ingénieur logiciel 🚀 — 李明团队\n<script>alert('x')</script>\n'; DROP TABLE users; --\nRequirements:\nC++, C#, .NET, Node.js, SQL & GraphQL; \"quoted\" \\backslash\\ \u0000null\n" + filler * 2
r = m(special)
check("J5", "jd", "Special chars/emoji/HTML/SQL/NUL in JD handled; c++/c#/.net parsed",
      r.status == 200 and {"c++", "c#", ".net"} <= set(r.json.get("matchedSkills", []) + r.json.get("missingSkills", [])), r.short())
r = m(filler * 3)
check("J6", "jd", "JD with no recognizable skills -> 200 score 0, empty lists",
      r.status == 200 and r.json["matchScorePercentage"] == 0 and not r.json["matchedSkills"] and not r.json["missingSkills"], r.short())

# ---------------- 5. Matching ----------------
r = m(BACKEND_JD)
j = r.json
check("M1", "match", "Relevant resume: high score, required skills matched",
      j["matchScorePercentage"] >= 80 and {"java", "spring boot", "mysql", "docker"} <= set(j["matchedRequiredSkills"]), r.short())
evidenced_score = j["matchScorePercentage"]
# keyword-v2: skills only listed (not supported by the experience) still count
# as matched, but for less, and the breakdown says so. A separate user keeps
# the other suites' resume counts unchanged.
tok_listed = register(unique_email("listed-only"), "Synth-" + secrets.token_urlsafe(12)).json["token"]
listed = upload(tok_listed, "resume_listed_only.pdf").json or {}
r = request("POST", f"/api/resumes/{listed.get('id')}/match", {"jobDescription": BACKEND_JD}, token=tok_listed)
status_of = {q["skill"]: q["status"] for q in (r.json or {}).get("requirements", [])}
check("M1b", "match", "Listed-only skills: matched but credited less, marked LISTED_ONLY with evidence",
      r.status == 200 and status_of.get("java") == "LISTED_ONLY" and status_of.get("spring boot") == "EVIDENCED"
      and "java" in r.json["matchedRequiredSkills"] and r.json["matchScorePercentage"] < evidenced_score
      and all(q["evidence"] for q in r.json["requirements"] if q["status"] != "NOT_EVIDENCED"),
      f"score={(r.json or {}).get('matchScorePercentage')} vs evidenced {evidenced_score}; "
      f"java={status_of.get('java')} spring boot={status_of.get('spring boot')}")
r = m(BACKEND_JD, rid=ids["resume_unrelated.pdf"])
check("M2", "match", "Unrelated resume: score 0, all skills missing",
      r.json["matchScorePercentage"] == 0 and not r.json["matchedSkills"], r.short())
r = m(BACKEND_JD, rid=ids["resume_partial.docx"])
check("M3", "match", "Partial overlap: intermediate score, docker matched",
      0 < r.json["matchScorePercentage"] < 80 and "docker" in r.json["matchedSkills"], r.short())
check("M4", "match", "Missing keywords reported (terraform preferred, java required)",
      "terraform" in r.json["missingPreferredSkills"] and "java" in r.json["missingRequiredSkills"], r.short())
# keyword-v2 (docs/matching-benchmark.md): weight 2 required, 1 preferred;
# credit 1 evidenced, 0.25 listed only, 0 not evidenced.
reqs = r.json.get("requirements") or []
CREDIT = {"EVIDENCED": 1.0, "LISTED_ONLY": 0.25, "NOT_EVIDENCED": 0.0}
weight = lambda q: 2 if q["importance"] == "REQUIRED" else 1
expected = round(100 * sum(weight(q) * CREDIT[q["status"]] for q in reqs) / max(1, sum(weight(q) for q in reqs)))
consistent = (r.json.get("scoringVersion") == "keyword-v2"
              and {q["skill"] for q in reqs if q["importance"] == "REQUIRED"}
              == set(r.json["matchedRequiredSkills"]) | set(r.json["missingRequiredSkills"])
              and {q["skill"] for q in reqs if q["importance"] == "PREFERRED"}
              == set(r.json["matchedPreferredSkills"]) | set(r.json["missingPreferredSkills"]))
check("M5a", "match", "Score equals the documented v2 weighting, and the breakdown matches the skill lists",
      bool(reqs) and consistent and r.json["matchScorePercentage"] == expected,
      f"score={r.json['matchScorePercentage']} expected={expected}; requirements={len(reqs)} "
      f"statuses={sorted({q['status'] for q in reqs})}")
full = "Requirements:\nJava, Spring Boot, MySQL and Docker on Kubernetes with Git.\n" + filler * 2
r = m(full)
check("M5b", "match", "All JD skills present -> score 100", r.json["matchScorePercentage"] == 100, r.short())
outs = {json.dumps(m(BACKEND_JD).json, sort_keys=True) for _ in range(5)}
check("M6", "match", "Deterministic: 5 identical requests -> identical results", len(outs) == 1, f"distinct responses: {len(outs)}")
r = m(BACKEND_JD, rid=ids["truncated.pdf"])
check("M7", "match", "Match on FAILED resume -> 400 not ready", r.status == 400 and "processing" in (r.err() or ""), r.short())
r = m(BACKEND_JD, rid=str(uuid.uuid4()))
check("M8a", "match", "Unknown resume id -> 404 JSON", r.status == 404 and r.err() is not None, r.short())
r = m(BACKEND_JD, rid="not-a-uuid")
check("M8b", "match", "Malformed resume id -> 404 JSON", r.status == 404 and r.err() is not None, r.short())
fp = "Requirements:\nWe need people who can rest, express ideas, move swiftly, and run each node.\n" + filler * 2
r = m(fp, rid=ids["resume_unrelated.pdf"])
record("M9", "match", "Dictionary false positives on common English words (quality probe)",
       "INFO", f"skills detected in non-technical JD: {sorted(r.json.get('missingSkills', []))}")

# ---------------- 6. Data isolation ----------------
# CONTRACT: another user's resume used to be 403; it is now the same 404 as a
# resume that doesn't exist, so ids can't be probed for existence.
r = request("GET", f"/api/resumes/{rid_rel}/profile", token=tok_b)
check("I1", "isolation", "User B cannot read user A's profile -> 404 (as if missing)",
      r.status == 404 and r.err() == f"No resume profile found for resume id: {rid_rel}", r.short())
r = m(BACKEND_JD, tok=tok_b)
check("I2", "isolation", "User B cannot match against user A's resume -> 404 (as if missing)",
      r.status == 404 and r.err() == f"No resume found with id: {rid_rel}", r.short())
r = request("POST", f"/api/resumes/{rid_rel}/analysis", {"jobDescription": BACKEND_JD}, token=tok_b)
record("I3", "isolation", "User B analysis on A's resume (AI disabled)", "INFO", r.short())
rb = upload(tok_b, "resume_partial.docx")
rid_b = rb.json["id"]
r = request("GET", f"/api/resumes/{rid_b}/profile", token=tok_a)
check("I4", "isolation", "User A cannot read user B's profile -> 404 (as if missing)", r.status == 404, r.short())
r = request("GET", f"/api/resumes/{rid_b}/profile", token=tok_b)
check("I5", "isolation", "Owner B can read own profile", r.status == 200, r.short())
# One id per method: PUT and PATCH once shared "I6P", so the summary counted them as one.
for meth, rid in (("PUT", "I6PUT"), ("DELETE", "I6DELETE"), ("PATCH", "I6PATCH")):
    r = request(meth, f"/api/resumes/{rid_rel}/profile", token=tok_b)
    check(rid, "isolation", f"{meth} on another user's resume not possible (no write API)", r.status in (404, 405), r.short())
ra = request("GET", "/api/resumes", token=tok_a)
rb_list = request("GET", "/api/resumes", token=tok_b)
listed_a = {x["id"] for x in ra.json.get("resumes", [])} if ra.status == 200 else set()
listed_b = {x["id"] for x in rb_list.json.get("resumes", [])} if rb_list.status == 200 else set()
check("I7", "isolation", "Resume list shows only the caller's own resumes",
      ra.status == 200 and rb_list.status == 200 and rid_b not in listed_a and rid_b in listed_b
      and not (listed_a & listed_b) and set(ids.values()) <= listed_a,
      f"A lists {len(listed_a)} (B's resume included: {rid_b in listed_a}), B lists {len(listed_b)}, overlap {len(listed_a & listed_b)}")

state.update({"ids": ids, "rid_b": rid_b, "sub_a": sub_a})
save_state(state)
print("state saved (tokens not printed)")
