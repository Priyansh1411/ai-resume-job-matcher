"""Summarizes results.jsonl as a Markdown table by area.

Every result row counts. When a suite is re-run against a running stack, its
rows are appended under a new run id (harness.RUN_ID) and replace that
scenario's rows from earlier runs. Within one run a scenario id must be
unique: a repeated id is reported as a harness FAIL, so two different checks
can never be merged into one result, and a failure can never be hidden behind
a later pass that happens to share its id. Rows written before run ids existed
count as one run ("legacy")."""
import json
import sys
from collections import OrderedDict

COLS = ["PASS", "FAIL", "BLOCKED", "N/A", "INFO"]


def summarize(lines):
    rows = [json.loads(line) for line in lines if line.strip()]
    latest_run = {}
    for r in rows:
        latest_run[r["id"]] = r.get("run", "legacy")
    counted = [r for r in rows if r.get("run", "legacy") == latest_run[r["id"]]]

    per_id = OrderedDict()
    for r in counted:
        per_id.setdefault(r["id"], []).append(r)
    duplicates = {rid: rs for rid, rs in per_id.items() if len(rs) > 1}

    areas = OrderedDict()
    for r in counted:
        a = areas.setdefault(r["area"], {c: 0 for c in COLS})
        a[r["status"]] = a.get(r["status"], 0) + 1
    if duplicates:
        a = areas.setdefault("harness", {c: 0 for c in COLS})
        a["FAIL"] += len(duplicates)

    out = ["| Area | " + " | ".join(COLS) + " |", "|---|" + "---|" * len(COLS)]
    tot = {c: 0 for c in COLS}
    for name, a in areas.items():
        out.append(f"| {name} | " + " | ".join(str(a[c]) for c in COLS) + " |")
        for c in COLS:
            tot[c] += a[c]
    out.append("| **total** | " + " | ".join(f"**{tot[c]}**" for c in COLS) + " |")
    out.append(f"\n{len(counted)} scenario results, {len(per_id)} unique scenario ids")
    for rid, rs in duplicates.items():
        statuses = ", ".join(r["status"] for r in rs)
        out.append(f"- FAIL harness: scenario id {rid} recorded {len(rs)} times in one run ({statuses})")
    for r in counted:
        if r["status"] == "FAIL":
            out.append(f"- FAIL {r['id']}: {r['scenario']} - {r['evidence'][:200]}")
    return "\n".join(out), tot["FAIL"]


if __name__ == "__main__":
    with open(sys.argv[1]) as f:
        text, _ = summarize(f)
    print(text)
