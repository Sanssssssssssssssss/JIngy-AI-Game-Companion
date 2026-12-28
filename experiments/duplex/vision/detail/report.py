"""Summarize a permissionless benchmark run, scoring each unique fixture just once."""
import json
from pathlib import Path
import sys

data = json.loads(Path(sys.argv[1]).read_text(encoding="utf-8-sig"))
if data.get("status") != "done":
    raise SystemExit("Measurement unfinished")
rows = data["rows"]
methods = ("jpeg", "direct", "detail")
kinds = list(dict.fromkeys(row["kind"] for row in rows))
if (len(rows) != 81 or len(kinds) != 9 or
        len({(row["kind"], row["style"]) for row in rows}) != 81 or
        any(row[key] not in range(4) for key in methods for row in rows)):
    raise SystemExit("Unexpected fixture count or change mask")

print("mean CPU / p95 CPU / mean wall / p95 wall (microseconds per frame)")
for method in methods:
    t = data[method]
    print(method, *(round(t[k], 1) for k in ("cpuMeanUs", "cpuP95Us", "wallMeanUs", "wallP95Us")))
for held in (False, True):
    cases = [r for r in rows if r["holdout"] == held]
    print("\nholdout" if held else "\ndevelopment", len(cases), "triples")
    print("                      jpeg  direct  detail   (candidates / confirmed)")
    for kind in kinds:
        part = [r for r in cases if r["kind"] == kind]
        print(f"{kind:10} {'target' if part[0]['positive'] else 'ignore':6}", *(
            f"{sum(r[m] & 1 for r in part):5}/{sum(r[m] == 1 for r in part)}" for m in methods))
    for m in methods:
        for mask in ((1, 3), (1,)):
            positives = [r for r in cases if r["positive"]]
            tp = sum(r[m] in mask for r in positives)
            fp = sum(r[m] in mask for r in cases if not r["positive"])
            print(m, "initial" if len(mask) > 1 else "confirmed",
                  f"hits {tp}/{len(positives)}  missed {len(positives)-tp}  false {fp}/{len(cases)-len(positives)}")
