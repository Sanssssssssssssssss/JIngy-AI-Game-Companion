"""Inspect release timing and decoder sensitivity without choosing any further parameters."""
import argparse
from copy import deepcopy
import json
from pathlib import Path

from score import evaluate, run


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("trace", type=Path)
    parser.add_argument("report", type=Path)
    args = parser.parse_args()
    data = json.loads(args.trace.read_text("utf-8"))
    report = json.loads(args.report.read_text("utf-8"))
    if data["split"] != report["split"]:
        raise ValueError("Use matching reports")
    rows = data["rows"]
    rule = report["chosen"]["rule"]
    if not rule:
        print("Original policy selected")
        return
    probe = rule[0]
    untouched = vetoed = 0
    for row in rows:
        if probe not in row:
            continue
        before = run(row, rule)
        when, cut, _, _ = before
        if cut or when is None or when < 0 or before[0] >= run(row, None)[0]:
            continue
        # Replace every observation past a claimed early-release point with
        # loud speech. The same release decision must already have happened.
        modified = deepcopy(row)
        modified.pop("base", None)
        modified.pop("auto", None)
        modified.pop("nextVoice", None)
        modified.pop("end")
        modified.pop("kind")
        for tick in modified[probe]["ticks"]:
            if tick[0] > when:
                tick[1:] = [1., 20.]
        if before != run(modified, rule):
            raise AssertionError("look-ahead")
        untouched += 1
        # A returning speech burst before release must instead discard the
        # speculative result. Retain the same original endpoint for this check.
        interrupted = deepcopy(row)
        for tick in reversed(interrupted[probe]["ticks"]):
            if row[probe]["at"] < tick[0] <= when:
                tick[1:] = [1., 20.]
                if run(interrupted, rule)[0] == when:
                    raise AssertionError("late speech failed to veto")
                vetoed += 1
                break
    slower = deepcopy(rows)
    for row in slower:
        for key in ("early", "late", "base"):
            if key in row:
                row[key]["ms"] *= 2
    print("Past-only release checks", untouched, "fresh speech vetoes", vetoed)
    for name, policy in (("base",None),("selected",rule)):
        result = evaluate(slower, policy)
        groups = result["groups"]
        print("2x measured decode times", name, "command cuts", groups["commands"]["cuts"],
              "filler median/P95", groups["filler"]["waitMs"], "additional errors", result["unsafe"])


if __name__ == "__main__":
    main()
