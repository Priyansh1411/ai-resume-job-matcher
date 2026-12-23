"""Summarizes results.jsonl as a Markdown table by area (last result per id wins)."""
import json
import sys
from collections import OrderedDict

rows = OrderedDict()
for line in open(sys.argv[1]):
    r = json.loads(line)
    rows[r["id"]] = r
areas = OrderedDict()
for r in rows.values():
    a = areas.setdefault(r["area"], {"PASS": 0, "FAIL": 0, "BLOCKED": 0, "N/A": 0, "INFO": 0})
    a[r["status"]] = a.get(r["status"], 0) + 1
cols = ["PASS", "FAIL", "BLOCKED", "N/A", "INFO"]
print("| Area | " + " | ".join(cols) + " |")
print("|---|" + "---|" * len(cols))
tot = {c: 0 for c in cols}
for name, a in areas.items():
    print(f"| {name} | " + " | ".join(str(a[c]) for c in cols) + " |")
    for c in cols:
        tot[c] += a[c]
print("| **total** | " + " | ".join(f"**{tot[c]}**" for c in cols) + " |")
print(f"\n{len(rows)} scenarios")
fails = [r for r in rows.values() if r["status"] == "FAIL"]
for r in fails:
    print(f"- FAIL {r['id']}: {r['scenario']} - {r['evidence'][:200]}")
