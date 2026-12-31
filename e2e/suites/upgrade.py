"""Upgrade from the previous release (E2E_BASELINE_REF) to this version on a
database that already holds data, through the real stack: every migration
applies, existing rows and sessions survive. When the baseline predates
durable revocation (V6), also the token transition: its tokens carry no
"iss" and its logouts were only in memory."""
import os
import subprocess
import sys
import time

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "lib"))
from harness import (BACKEND_JD, check, claims_of, compose, login, record, register, request,  # noqa: E402
                     unique_email, upload, wait_healthy, mysql)

AREA = "upgrade"
PW = "Synth-upgrade-Passw0rd"

# Fresh database (this isolated project's own volume), previous release's backend.
compose("stop", "backend")
compose("rm", "-sfv", "mysql")
subprocess.run(["docker", "volume", "rm", "rjm-e2e_mysql-data"], capture_output=True, check=False)
compose("up", "-d", "--no-deps", "--wait", "mysql")
os.environ["E2E_BACKEND_TAG"] = "main"
compose("up", "-d", "--no-deps", "--force-recreate", "backend")
check("UP1", AREA, "Previous release starts on a fresh database", wait_healthy(), "GET /api/health 200")
baseline_history = mysql("SELECT version, success FROM flyway_schema_history ORDER BY installed_rank")
# Before V6 the previous release kept logouts in memory and issued no "iss".
legacy = not mysql("SHOW TABLES LIKE 'revoked_tokens'")
check("UP2", AREA, "Previous release's migrations all applied", bool(baseline_history)
      and all(ok == "1" for _, ok in baseline_history),
      f"applied versions: {[v for v, _ in baseline_history]}; durable revocation: {not legacy}")

email_keep, email_out = unique_email("upgrade-keep"), unique_email("upgrade-out")
tok_keep = register(email_keep, PW).json["token"]
tok_out = register(email_out, PW).json["token"]
up = upload(tok_keep, "resume_relevant.pdf")
rid = up.json["id"]
before_profile = request("GET", f"/api/resumes/{rid}/profile", token=tok_keep).json
before_match = request("POST", f"/api/resumes/{rid}/match", {"jobDescription": BACKEND_JD}, token=tok_keep).json
logout_before = request("POST", "/api/auth/logout", token=tok_out)
if legacy:
    check("UP3", AREA, "Old tokens carry no issuer claim", "iss" not in claims_of(tok_keep),
          f"claims: {sorted(claims_of(tok_keep))}")
else:
    record("UP3", AREA, "Old tokens carry no issuer claim", "N/A",
           f"the baseline already issues iss: claims {sorted(claims_of(tok_keep))}")
counts_before = mysql("SELECT (SELECT COUNT(*) FROM users),(SELECT COUNT(*) FROM resumes),"
                      "(SELECT COUNT(*) FROM resume_profiles),(SELECT COUNT(*) FROM resume_skills)")[0]

# Upgrade: replace the backend with this version, same database.
os.environ["E2E_BACKEND_TAG"] = "new"
compose("up", "-d", "--no-deps", "--force-recreate", "backend")
check("UP4", AREA, "This version starts on the previous release's database", wait_healthy(), "GET /api/health 200")
history = mysql("SELECT version, success FROM flyway_schema_history ORDER BY installed_rank")
versions = [v for v, _ in history]
check("UP5", AREA, "Flyway applied every new migration successfully, earlier ones untouched",
      history[:len(baseline_history)] == baseline_history and all(ok == "1" for _, ok in history)
      and int(versions[-1]) >= 6, f"history: {history}")
cols = mysql("SELECT COLUMN_NAME FROM information_schema.KEY_COLUMN_USAGE WHERE TABLE_SCHEMA = DATABASE() "
             "AND TABLE_NAME = 'revoked_tokens' AND CONSTRAINT_NAME = 'PRIMARY' ORDER BY ORDINAL_POSITION")
check("UP6", AREA, "revoked_tokens created with (issuer, token_id) primary key",
      [c[0] for c in cols] == ["issuer", "token_id"], f"primary key: {cols}")
counts_after = mysql("SELECT (SELECT COUNT(*) FROM users),(SELECT COUNT(*) FROM resumes),"
                     "(SELECT COUNT(*) FROM resume_profiles),(SELECT COUNT(*) FROM resume_skills)")[0]
check("UP7", AREA, "Existing rows unchanged by the migration", counts_before == counts_after,
      f"users/resumes/profiles/skills before={counts_before} after={counts_after}")
fks = mysql("SELECT CONSTRAINT_NAME, DELETE_RULE FROM information_schema.REFERENTIAL_CONSTRAINTS "
            "WHERE CONSTRAINT_SCHEMA = DATABASE() AND TABLE_NAME = 'resumes' AND REFERENCED_TABLE_NAME = 'users'")
if "7" in versions:
    check("UP7a", AREA, "V7: the one resumes -> users foreign key now cascades (was SET NULL)",
          fks == [["fk_resumes_owner_cascade", "CASCADE"]], f"foreign keys: {fks}")
else:
    record("UP7a", AREA, "V7: the one resumes -> users foreign key now cascades (was SET NULL)", "N/A",
           f"this version has no V7 (latest {versions[-1]}); foreign keys: {fks}")
if "8" in versions:
    expiring = mysql("SELECT COUNT(*) FROM users WHERE expires_at IS NOT NULL")[0][0]
    check("UP7b", AREA, "V8: no pre-upgrade account gets an expiry, so the demo cleanup can never delete one",
          expiring == "0", f"pre-upgrade accounts with an expiry: {expiring} of {counts_after[0]}")
else:
    record("UP7b", AREA, "V8: no pre-upgrade account gets an expiry, so the demo cleanup can never delete one",
           "N/A", f"this version has no V8 (latest {versions[-1]})")

r = request("GET", f"/api/resumes/{rid}/profile", token=tok_keep)
check("UP8", AREA, "Pre-upgrade token still accepted - no forced logout",
      r.status == 200 and r.json == before_profile, r.short())
r = request("POST", f"/api/resumes/{rid}/match", {"jobDescription": BACKEND_JD}, token=tok_keep)
# The default keyword rules changed in Batch 4 (keyword-v2). Against a baseline
# from before that, values may differ by design: every field the previous
# release returned must still be there with the same JSON type, and new fields
# are additive. Against a baseline that already uses keyword-v2, the result
# must be identical.
baseline_rules = "v2" if before_match.get("scoringVersion") == "keyword-v2" else "v1"
same_shape = r.status == 200 and isinstance(r.json, dict) and all(
    k in r.json and type(r.json[k]) is type(v) for k, v in before_match.items() if v is not None)
identical = r.status == 200 and isinstance(r.json, dict) and all(
    r.json.get(k, object()) == v for k, v in before_match.items())
added = sorted(set(r.json or {}) - set(before_match)) if isinstance(r.json, dict) else []
check("UP9a", AREA, "Match response after the upgrade keeps every previous field and type (default keyword-v2; "
      "identical if the previous release already used it)",
      same_shape and (r.json or {}).get("scoringVersion") == "keyword-v2" and (baseline_rules == "v1" or identical),
      f"{r.status}; previous rules={baseline_rules}; fields added by this version: {added}; "
      f"scoringVersion={(r.json or {}).get('scoringVersion')}")
# The previous release's rules stay selectable: with them the result is exactly the previous release's.
os.environ["MATCHING_KEYWORD_VERSION"] = baseline_rules
compose("up", "-d", "--no-deps", "--force-recreate", "backend")
wait_healthy()
r = request("POST", f"/api/resumes/{rid}/match", {"jobDescription": BACKEND_JD}, token=tok_keep)
unchanged = r.status == 200 and isinstance(r.json, dict) and all(r.json.get(k, object()) == v for k, v in before_match.items())
check("UP9", AREA, f"With the previous release's rules (MATCHING_KEYWORD_VERSION={baseline_rules}) the match result "
      "is unchanged (every previous field identical)",
      unchanged and r.json.get("scoringVersion") == "keyword-" + baseline_rules,
      f"{r.status}; scoringVersion={(r.json or {}).get('scoringVersion')}")
os.environ["MATCHING_KEYWORD_VERSION"] = "v2"
compose("up", "-d", "--no-deps", "--force-recreate", "backend")
wait_healthy()
r = login(email_keep, PW)
check("UP10", AREA, "Login after upgrade issues a token with the issuer claim",
      r.status == 200 and claims_of(r.json["token"]).get("iss") == "resume-matcher-backend",
      f"{r.status} iss={claims_of(r.json['token']).get('iss') if r.status == 200 else None}")
r = request("GET", f"/api/resumes/{rid}/profile", token=tok_out)
if legacy:
    record("UP11", AREA, "Token logged out BEFORE the upgrade (in-memory revocation, documented transition)",
           "INFO", f"logout before upgrade={logout_before.status}; after upgrade the token gets {r.status} "
                   f"({'accepted again until it expires, as after any restart of the old version' if r.status == 404 else 'rejected'})")
else:
    check("UP11", AREA, "Token logged out before the upgrade stays rejected after it",
          logout_before.status == 204 and r.status == 401, f"logout before={logout_before.status}, after upgrade={r.status}")
r1 = request("POST", "/api/auth/logout", token=tok_keep)
time.sleep(0.2)
r2 = request("GET", f"/api/resumes/{rid}/profile", token=tok_keep)
check("UP12", AREA, "A pre-upgrade token can be logged out durably", r1.status == 204 and r2.status == 401,
      f"logout={r1.status}, then profile={r2.status}")
