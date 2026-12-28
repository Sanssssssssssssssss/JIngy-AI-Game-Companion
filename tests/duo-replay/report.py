"""Score rendered WebView changes against the actual mouth-event timeline."""
import argparse
from collections import Counter
import json
from pathlib import Path


def inspect(row):
    errors = []
    if not row["closed"] or not row["frames"] or row["empty"]:
        errors.append("unfinished line or missing canvas")
    spans, start = [], None
    for ms, step in row["eyelids"]:
        if step > 0:
            if start is None:
                start, peak = ms, 0
            peak = max(peak, step)
        elif start is not None:
            speech = next((t for t, shape in row["mouth"] if shape != "0" and t > start), None)
            quiet = next((shape for t, shape in reversed(row["mouth"]) if t <= start), None) == "0"
            if not quiet or speech is None or speech <= ms:
                errors.append("outside a speech break")
            if peak != 4 or step != 0:
                errors.append("incomplete blink")
            if any(start <= t <= ms for t, _ in row["state"]):
                errors.append("pose collision")
            spans.append((start, ms, None if speech is None else speech-ms))
            start = None
    if start is not None:
        errors.append("unfinished blink")
    if row["group"] in {"short", "tail"} and spans:
        errors.append("false break")
    return spans, errors


def score(cases, result):
    rows = result["rows"]
    if result["status"] != "done" or not cases or result["expected"] != len(rows) or len(rows) != len(cases):
        raise ValueError("Missing or unfinished rows")
    hits, blinks, counts, failures, slack, poses = Counter(), Counter(), Counter(), [], [], Counter()
    for c, row in zip(cases, rows):
        if any(c[key] != row[key] for key in ("id", "group", "skin")):
            raise ValueError("Unexpected fixture order")
        spans, errors = inspect(row)
        key = row["group"]
        variants = {p for _, p in row["state"] if p.startswith("chat-")}
        if key == "aside" and c["intensity"] == 1 and variants:
            errors.append("overacted aside")
        if row["actual"] < c["duration"] or not row["mouth"]:
            errors.append("missing playback")
        poses.update(variants)
        if errors:
            failures.append(dict(id=row["id"], group=key, reasons=errors))
        counts[key] += 1
        hits[key] += bool(spans)
        blinks[key] += len(spans)
        slack.extend(ms for _, _, ms in spans if ms is not None)
    if counts["aside"] and not poses:
        failures.append(dict(group="aside", reasons=["no visible variants"]))
    if counts["natural"] and not blinks["natural"]:
        failures.append(dict(group="natural", reasons=["no visible blinks"]))
    return dict(viewport=[result["width"], result["height"]], cases=counts, withBlink=hits,
                blinks=blinks, minSlackMs=min(slack, default=None), poses=poses,
                frames=sum(r["frames"] for r in rows), worstFrameMs=max(r["drop"] for r in rows),
                worstMouthDelayMs=max(r["edgeLate"] for r in rows), failures=failures)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("cases", type=Path)
    parser.add_argument("report", type=Path)
    args = parser.parse_args()
    def load(file):
        data = file.read_bytes()
        return json.loads(data.decode("utf-16" if data[:2] in (b"\xff\xfe", b"\xfe\xff") else "utf-8-sig"))
    out = score(load(args.cases), load(args.report))
    print(json.dumps(out, ensure_ascii=False, indent=2))
    raise SystemExit(bool(out["failures"]))
