"""Read only the permissionless replay's synthetic metric file."""
import json
from pathlib import Path
import sys
import numpy as np

controls = {"ACK", "SHORT", "SLOW", "GO", "FOLLOW"}
short = {"ACK", "SHORT"}
commands = {"STOP", "PAUSE", "ASK", "NEGATE", "TURN", "LONG", "GAP"}
policies = ("CONVERSE", "EARLY_ACK")
busy_groups = {"STOP", "PAUSE", "ASK", "TURN", "GO", "GAP", "NEGATE"}

def timing(values):
    values = list(values)
    if not values:
        return {"n": 0}
    p50, p95 = np.percentile(values, (50, 95))
    return {"n": len(values), "median": round(float(p50), 1), "p95": round(float(p95), 1)}

def handoff(lines):
    rows = lines[2:-1]
    if (lines[0].get("cases") != "6" or lines[-1].get("done") != "6"
            or [r.get("case") for r in rows] != list("012345")):
        raise SystemExit("Incomplete handoff run. Expect cases 0 through 5 in order.")
    keys = ("host", "early_cut", "whole_pcm", "draft", "prefix", "suffix")
    for row in rows:
        if any(row.get(k) not in {"true", "false"} for k in (*keys, "ok")):
            raise SystemExit("Missing handoff verdict")
        if row["host"] == "true" and (row["calls"] != "1" or row["early_cut"] != "true"
                or row["draft"] != "true" or int(row["cut_to_submit_ms"]) <= 0):
            raise SystemExit("Inconsistent handoff counters")
        if (row["ok"] == "true") != all(row[k] == "true" for k in keys):
            raise SystemExit("Inconsistent handoff verdict")
    passed = sum(r["ok"] == "true" for r in rows)
    if passed != int(lines[-1]["passed"]):
        raise SystemExit("Summary disagreement")
    def delays(field):
        return timing(int(r[field]) for r in rows if int(r[field]) >= 0)
    return {"cases": len(rows), "passed": passed,
            "failedByCheck": {k: [int(r["case"]) for r in rows if r[k] == "false"] for k in keys},
            "cutToSubmitMs": delays("cut_to_submit_ms"), "submitToDraftMs": delays("submit_to_draft_ms"),
            "maxSlipMs": max(int(r["slip_ms"]) for r in rows), "bootMs": int(lines[1]["ready_ms"]),
            "elapsedMs": int(lines[-1]["elapsed_ms"])}

def media(lines):
    noise = ("STOP", "LONG", "ASK")
    groups = (*noise, "PAUSE", "ACK", "TURN")
    cases = [f"{g}-{i}" for i in range(3) for g in groups]
    if (len(lines) != 2*len(cases)+3 or lines[0].get("pairs") != str(len(cases))
            or lines[-1].get("done") != str(len(cases))):
        raise SystemExit("Incomplete media run. Expect 18 pairs.")
    sides = {"baseline": [], "guarded": []}
    for n, row in enumerate(lines[2:-1]):
        # Both sides use EARLY_ACK. Only the guarded side sees the media flag.
        guarded = (n//2 + n%2) % 2 == 0
        case = cases[n//2]
        if (row.get("case") != case or row.get("policy") != "EARLY_ACK"
                or row.get("guarded") != str(guarded).lower()):
            raise SystemExit(f"Out-of-order media pair at {case}")
        if any(row.get(k) not in {"true", "false"} for k in ("ok", "draft", "manual")):
            raise SystemExit(f"Missing media verdict at {case}")
        try:
            for k in ("hold_ms", "cut_ms", "resume_ms", "calls", "slip_ms"):
                row[k] = int(row[k])
        except (KeyError, ValueError):
            raise SystemExit(f"Invalid media counters at {case}") from None
        group = case.split("-")[0]
        manual, draft = row["manual"] == "true", row["draft"] == "true"
        cut = row["cut_ms"] != -1
        continued = not cut and (row["hold_ms"] == -1 or row["resume_ms"] >= 0)
        if group in noise:
            ok = continued and not draft
        elif group == "TURN":
            ok = cut and draft
        elif group == "PAUSE":
            ok = cut and not draft and not manual
        else:
            ok = continued and not manual
        if (manual and not guarded) or ok != (row["ok"] == "true"):
            raise SystemExit(f"Inconsistent media verdict at {case}")
        sides["guarded" if guarded else "baseline"].append(
            dict(row, group=group, cut=cut, draft=draft, manual=manual, ok=ok))
    results = {"pairs": len(cases), "bootMs": int(lines[1]["ready_ms"]),
               "elapsedMs": int(lines[-1]["elapsed_ms"])}
    for side, rows in sides.items():
        ok = sum(r["ok"] for r in rows)
        if str(ok) != lines[-1].get("passed" if side == "guarded" else "baseline"):
            raise SystemExit("Media summary disagreement")
        external = [r for r in rows if r["group"] in noise]
        results[side] = dict(ok=ok, failed=[r["case"] for r in rows if not r["ok"]],
            mediaFalseCuts=[r["case"] for r in external if r["cut"]],
            mediaFalseDrafts=[r["case"] for r in external if r["draft"]],
            missedTurns=[r["case"] for r in rows if r["group"] == "TURN" and not r["ok"]],
            missedPauses=[r["case"] for r in rows if r["group"] == "PAUSE" and not r["cut"]],
            pauseDrafts=[r["case"] for r in rows if r["group"] == "PAUSE" and r["draft"]],
            falseManual=[r["case"] for r in rows if r["group"] in {"ACK", "PAUSE"} and r["manual"]],
            manual=sum(r["manual"] for r in rows), calls=sum(r["calls"] for r in rows),
            mediaResumeMs=timing(r["resume_ms"] for r in external if r["resume_ms"] >= 0),
            maxSlipMs=max(r["slip_ms"] for r in rows))
    return results

def summarize(path):
    raw = path.read_bytes()
    text = raw.decode("utf-16" if raw[:2] in (b"\xff\xfe", b"\xfe\xff") else "utf-8-sig")
    lines = [dict(t.split("=", 1) for t in line.split()) for line in text.splitlines() if line.strip()]
    suite = lines[0].get("suite") if lines else None
    if suite == "handoff":
        return handoff(lines)
    if suite == "media":
        return media(lines)
    busy = suite == "busy"
    groups = busy_groups if busy else controls | commands | {"QUIET"}
    cases = {f"{g}-{i}" for g in groups for i in range(2 if busy else 3)}
    if (suite not in ("early_ack", "busy") or lines[0].get("pairs") != str(len(cases))
            or lines[-1].get("done") != str(len(cases)) or len(lines) != 2*len(cases)+3):
        raise SystemExit("Incomplete run. Expect early_ack with 39 pairs or busy with 14 pairs.")
    block = lines[2:-1]
    lookup = {p:{} for p in policies}
    for n, row in enumerate(block):
        order = n % 2 + 1
        if int(row["order"]) != order or row["policy"] != policies[(n//2 + order) % 2]:
            raise SystemExit("Out-of-order pair")
        if n % 2 and row["case"] != block[n-1]["case"]:
            raise SystemExit("Mismatched pair")
        row["group"] = row["case"].split("-")[0]
        lookup[row["policy"]][row["case"]] = row
    results = {"bootMs": int(lines[1]["ready_ms"]), "elapsedMs": int(lines[-1]["elapsed_ms"])}
    for p, count in zip(policies, ("baseline", "passed")):
        if set(lookup[p]) != cases:
            raise SystemExit("Missing or duplicated case")
        rows = list(lookup[p].values())
        def group(groups):
            return [r for r in rows if r["group"] in groups]
        def lat(key, groups):
            return timing(int(r[key]) for r in group(groups) if int(r[key]) >= 0)
        ok = sum(r["ok"] == "true" for r in rows)
        if ok != int(lines[-1][count]):
            raise SystemExit("Summary disagreement")
        results[p] = dict(ok=ok, failed=[r["case"] for r in rows if r["ok"] != "true"],
            falseCuts=[r["case"] for r in group(controls) if int(r["cut_ms"]) != -1],
            noHold=[r["case"] for r in group(controls) if int(r["holds"]) == 0],
            earlyResumes=[r["case"] for r in group(commands) if int(r["resumes"]) > 0],
            quietHolds=sum(int(r["holds"]) for r in group({"QUIET"})),
            calls=sum(int(r["calls"]) for r in rows), completed=sum(int(r["completed"]) for r in rows),
            busy=sum(int(r["busy"]) for r in rows), totalDecodeMs=sum(int(r["decode_total_ms"]) for r in rows),
            holdMs=lat("hold_ms", controls | commands), resumeMs=lat("resume_ms", controls),
            shortResumeMs=lat("resume_ms", short), slowResumeMs=lat("resume_ms", {"SLOW"}),
            cutMs=lat("cut_ms", commands), maxSlipMs=max(int(r["slip_ms"]) for r in rows))
        if busy:
            for i, name in enumerate(("slowProbe", "rejectEndpoint")):
                phase = [r for r in rows if r["case"].endswith(f"-{i}")]
                for r in phase:
                    if not (0 <= int(r["injected"]) <= min(2*i, int(r["busy"]))
                            and 0 <= int(r["final_done"]) <= int(r["completed"]) <= int(r["calls"])):
                        raise SystemExit("Invalid busy counters")
                results[p][name] = dict(
                    ok=sum(r["ok"] == "true" for r in phase),
                    delayed=sum(int(r["added_delay_ms"]) > 0 for r in phase),
                    injected=sum(int(r["injected"]) for r in phase),
                    decoderBusy=sum(int(r["busy"])-int(r["injected"]) for r in phase),
                    finalDecoded=sum(int(r["final_done"]) > 0 for r in phase),
                    drafts=sum(r["draft"] == "true" for r in phase),
                    restarted=[r["case"] for r in phase if int(r["restarts"]) > 0],
                    retryWaitMs=timing(int(r["retry_wait_ms"]) for r in phase if int(r["retry_wait_ms"]) >= 0))
    if busy:
        return results
    for name, groups in [("short",short),("controls",controls)]:
        d = {}
        for case, row in lookup["CONVERSE"].items():
            other = lookup["EARLY_ACK"][case]
            a, b = int(row["resume_ms"]), int(other["resume_ms"])
            if row["group"] in groups and a >= 0 and b >= 0 and row["ok"] == other["ok"] == "true":
                d[case] = a-b
        results[name+"SavingsMs"] = dict(byCase=d, **timing(d.values()))
    return results

if __name__ == "__main__":
    path = Path(sys.argv[1]) if len(sys.argv)>1 else Path(__file__).with_name("device.log")
    print(json.dumps(summarize(path), ensure_ascii=False, indent=2))
