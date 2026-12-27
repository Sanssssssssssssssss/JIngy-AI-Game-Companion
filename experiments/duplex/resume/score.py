"""Select a causal release rule on dev only. A held replay must use a saved rule."""
import argparse
import json
import math
from pathlib import Path

import numpy as np


def time_ms(cost):
    return 20*math.ceil(min(round(cost), 400)/20)


def original(r, speculative=None):
    spent = speculative["ms"] if speculative else 0
    extra = int(speculative is not None)
    if "hold" not in r:
        return None, False, 0, 0.
    if "auto" in r:
        return r["auto"], True, extra, spent
    result = r["base"]
    # The Android decoder is single flight and rejects overlapping submissions.
    if spent and speculative["at"] + round(spent) > result["at"]:
        return result["at"], False, 1, spent
    arrival = result["at"] + time_ms(result["ms"])
    # A new positive VAD verdict supersedes a pending response. Score only
    # the first decision; continuing capture is neither resumption nor cut.
    if r.get("nextVoice") and r["nextVoice"] <= arrival:
        return -1, False, extra + 1, spent + result["ms"]
    return (arrival, result["rawCut"] and round(result["ms"]) < 400,
            extra + 1, spent + result["ms"])


def run(row, rule):
    if not rule or "early" not in row:
        return original(row)
    probe, window, min_chars = rule
    guard = probe != "naive"
    if probe == "late" and "late" not in row:
        return original(row)
    early = row["late" if probe == "late" else "early"]
    first = 15 if probe == "late" else 7
    # The last three VAD windows must already be quiet at the probe time.
    # Do not inspect a later frame before scheduling the first decode.
    def active(tick):
        return tick[1] >= .24 or tick[2] > 1.
    ticks = early["ticks"]
    if guard and any(active(t) for t in ticks[first-3:first]):
        return original(row)
    cost = early["ms"]
    if guard and (round(cost) >= 400 or early["chars"] < min_chars):
        return original(row, early)
    ready = early["at"] + time_ms(cost)
    # No frame past 'ready' contributes to an early release. A changed voice
    # invalidates the provisional result and preserves the original pre-roll.
    # A cancellation always retains the full silence threshold. A confirmed
    # stop can reuse the prefix only if the remaining 704 ms stayed quiet.
    guard_at = ticks[(22 if guard and early["rawCut"] else window)-1][0]
    deadline = max(ready, guard_at)
    previous = ticks[first-1]
    for tick in ticks[first:]:
        if tick[0] > deadline:
            break
        if (guard and active(tick)) or (min(tick[1], previous[1]) >= .56):
            return original(row, early)
        previous = tick
    return deadline, early["rawCut"] and round(cost) < 400, 1, cost


def quantile(x):
    return np.round(np.percentile(x, [50, 95]), 1).tolist() if x else []


def evaluate(rows, rule):
    outcomes = []
    for r in rows:
        t, cut, calls, cost = run(r, rule)
        b, original_cut, _, _ = original(r)
        kind = r["kind"]
        keep = kind in ("filler", "leak", "noise")
        released = t is not None and t >= 0 and not cut
        ref = b is not None and b >= 0 and not original_cut
        outcomes.append(dict(uid=r["uid"], kind=kind, volume=r["volume"], held=t is not None,
            cut=cut, released=released, carry=t == -1, calls=calls, cost=cost,
            wait=t-r["hold"] if released else None, after=t-r["end"] if released else None,
            premature=released and kind != "noise" and t+60 < r["end"],
            unsafe=(released and original_cut and not keep) or (cut and keep and not original_cut)
                or (released and kind != "noise" and t+60 < r["end"] and not (ref and b+60 < r["end"])),
            saved=b-t if keep and ref and released else 0))
    def group(label):
        select = {"all": lambda x: True, "soft": lambda x: x["volume"] == "soft",
                  "commands": lambda x: x["kind"] in ("command", "single"),
                  "softCommands": lambda x: x["kind"] in ("command", "single") and x["volume"] == "soft",
                  "softFiller": lambda x: x["kind"] == "filler" and x["volume"] == "soft",
                  "holds": lambda x: x["kind"] in ("filler", "leak", "noise")}
        matched = [o for o in outcomes if select.get(label, lambda x: x["kind"] == label)(o)]
        resumed = [o for o in matched if o["released"]]
        return dict(n=len(matched), held=sum(o["held"] for o in matched), cuts=sum(o["cut"] for o in matched),
                    resume=len(resumed), carry=sum(o["carry"] for o in matched),
                    premature=sum(o["premature"] for o in matched),
                    waitMs=quantile([o["wait"] for o in resumed]), tailMs=quantile([o["after"] for o in resumed]),
                    saved=sum(o["saved"] for o in matched), faster=sum(o["saved"]>0 for o in matched))
    return dict(rule=rule, calls=sum(o["calls"] for o in outcomes), cost=round(sum(o["cost"] for o in outcomes)),
        unsafe=[o["uid"] for o in outcomes if o["unsafe"]],
        groups={label: group(label) for label in ("all", "holds", "filler", "softFiller", "leak", "noise",
                "commands", "softCommands", "single", "joined", "speech")})


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("trace", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--dev", type=Path, help="Previously selected development report")
    args = parser.parse_args()
    data = json.loads(args.trace.read_text("utf-8"))
    rows = data["rows"]
    base = evaluate(rows, None)
    naive = evaluate(rows, ("naive", 7, 0))
    result = dict(split=data["split"], base=base, naive=naive,
        vadRatio=round(sum(r["vadMs"] for r in rows)/sum(r["audioMs"] for r in rows), 5))
    if data["split"] == "dev":
        grid = [evaluate(rows, (probe, n, chars)) for probe in ("early","late")
                for n in (16,18,20,21,22) for chars in (0,2)]
        # Reject new mistakes on any development episode, then impose a decoder budget.
        eligible = [r for r in grid if not r["unsafe"] and r["calls"] <= base["calls"]*1.33]
        chosen = max([base] + eligible, key=lambda r: (r["groups"]["holds"]["saved"], -r["cost"]))
        result.update(chosen=chosen, grid=grid)
    else:
        if not args.dev:
            parser.error("Held evaluation requires a saved dev rule")
        dev = json.loads(args.dev.read_text("utf-8"))
        if dev["split"] != "dev":
            raise ValueError("Require development split")
        result.update(chosen=evaluate(rows, dev["chosen"]["rule"]))
    with args.output.open("x", encoding="utf-8") as f:
        json.dump(result, f, indent=2)
    for trial in [base, naive] + result.get("grid", []) + [result["chosen"]]:
        g = trial["groups"]
        print("rule=%s calls=%s cost=%s newErrors=%s saved=%s filler=%s tail=%s joinedEarly=%s cmds=%s" %
              (trial["rule"], trial["calls"], trial["cost"], len(trial["unsafe"]),
               g["holds"]["saved"], g["filler"]["waitMs"], g["filler"]["tailMs"],
               g["joined"]["premature"], g["commands"]["cuts"]))


if __name__ == "__main__":
    main()
