"""Score rendered WebView changes against the actual mouth-event timeline."""
import argparse
from collections import Counter
import json
from pathlib import Path


def inspect(row):
    errors = []
    if not row["closed"]:
        errors.append("unfinished line")
    if not row["frames"]:
        errors.append("no animation frames")
    if row["empty"]:
        errors.append(f'frames without canvas: {row["empty"]}')
    if row.get("pending"):
        errors.append(f'frames awaiting a new drawing: {row["pending"]}')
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


def conversation(c, row):
    errors = list(row["errors"])
    changes_source = c["id"] in {"to-video", "to-game", "seek"}
    expected = dict(manual=int("ask" in c), sent=int(bool(c.get("send"))),
                    draft=bool(c.get("draft")), waiting=bool(c.get("send") and not c.get("draft")),
                    advanced=int(bool(c.get("send"))) + int(changes_source or c["id"] == "revoke"),
                    voiced=True, heldMs=c.get("heard", 320))
    if c.get("resume"):
        expected["resumed"] = True
    if c.get("routine"):
        expected["started"] = True
    errors.extend(k for k, v in expected.items() if row.get(k) != v)
    if not row["frames"]:
        errors.append("missing frames")
    if c.get("send"):
        if row.get("length") != len(c["line"]) or not 0 < row.get("offset", -1) < len(c["line"]):
            errors.append("invalid cut position")
        if c["id"] == "resume-cut" and not 3 <= row.get("offset", -1) <= 5:
            errors.append("delayed cut moved")
    return errors


def compare_repeat(first, row, errors):
    if row["asks"] != 1 or row["receipts"] != 1 or not row["sameCaption"]:
        errors.append("replay changed the dialogue")
    # Compare rendered transitions, independent of natural blinks. Allow
    # two 80 ms speech ticks of scheduling variation on the device.
    drift = []
    if "cancelled" not in row:
        for field in ("state", "cues", "hands", "props"):
            before, after = first[field], row[field]
            if [v for _, v in before] != [v for _, v in after]:
                errors.append(f"changed {field} sequence")
            else:
                drift.extend(abs(a-b) for (a, _), (b, _) in zip(before, after))
        if max(drift, default=0) > 160:
            errors.append("late or early replay motion")
    return dict(asks=row["asks"], receipts=row["receipts"], faces=row["state"],
                motions=row["cues"], props=row["props"], maxDriftMs=max(drift, default=None))


def score(cases, result):
    rows = result["rows"]
    if result["status"] != "done" or not cases or result["expected"] != len(rows) or len(rows) != len(cases):
        raise ValueError("Missing or unfinished rows")
    hits, blinks, counts, failures, slack, poses = Counter(), Counter(), Counter(), [], [], Counter()
    routines = {}
    repeats = {}
    dialogue = []
    for c, row in zip(cases, rows):
        if c["group"] == "duplex":
            if (row["group"], row["id"]) != ("duplex", c["id"]):
                raise ValueError("Unexpected dialogue order")
            counts["duplex"] += 1
            dialogue.append(row)
            errors = conversation(c, row)
            if errors:
                failures.append(dict(id=row["id"], group="duplex", reasons=errors))
            continue
        if any(c[key] != row[key] for key in ("id", "group", "skin")):
            raise ValueError("Unexpected fixture order")
        spans, errors = inspect(row)
        key = row["group"]
        if key == "cold":
            start = result.get("startup", {})
            if "activityMs" not in start or "askMs" not in start or row["auto"]:
                errors.append("missing startup drawing or question")
        variants = {p for _, p in row["state"] if p.startswith("chat-")}
        if key == "aside" and c["intensity"] == 1 and variants:
            errors.append("overacted aside")
        if c["line"] and (row["actual"] < c.get("cut", c["duration"]) or not row["mouth"]):
            errors.append("missing playback")
        if "routine" in c:
            steps = c["routine"]["steps"]
            visible = [cue for _, cue in row["cues"]]
            hands = [(t, pose) for t, pose in row["state"] if pose.startswith("comic-")]
            routines[row["id"]] = dict(steps=visible, hands=hands, endMs=row["actual"],
                                       rested=row["rested"], speechRequests=row["requests"])
            if row["requests"] != int(bool(c["line"])) or row["resumed"] or not row["rested"]:
                errors.append("unexpected speech or unfinished routine")
            if c.get("cut"):
                if not row["cancelled"] or hands:
                    errors.append("manual interruption failed")
                if visible != steps[:1]:
                    errors.append("unexpected motion before interruption")
            else:
                if visible != steps:
                    errors.append("missing or reordered motion")
                if ([pose for _, pose in hands] != [f"comic-{s-12}" for s in steps if s >= 12]
                        or [sheet for _, sheet in row["hands"]] != ["comic.webp"]):
                    errors.append("missing or incorrect hand drawing")
                if key == "silent":
                    if row["mouth"] or not row["keptCaption"]:
                        errors.append("silent reaction changed dialogue")
                elif ([cue for t, cue in row["cues"] if t < row["actual"]] != steps[:2]
                      or any(t < row["actual"] for t, _ in hands)):
                    errors.append("incorrect handoff after speech")
        if key == "repeat":
            repeats[row["id"]] = compare_repeat(rows[0], row, errors)
        if key == "aside":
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
    probe = result.get("overlap", {})
    if counts["cold"] and not dialogue:
        expected = dict(sent=1, fromSameTurn=True, nextTurn=True, sameText=True, later=False,
                        armed=True, resumed=True, noTail=True, heldMs=1600, length=17)
        errors = [k for k, v in expected.items() if probe.get(k) != v]
        if not 3 <= probe.get("offset", -1) <= 5:
            errors.append("offset")
        if errors:
            failures.append(dict(group="overlap", reasons=errors))
    duplex = dict(ms=sum(r["elapsed"] for r in dialogue), sent=sum(r["sent"] for r in dialogue),
                  resumed=sum(bool(r.get("resumed")) for r in dialogue),
                  drafts=sum(r["draft"] for r in dialogue),
                  cuts={r["id"]: [r.get("offset"), r.get("length")] for r in dialogue if r["sent"]})
    summary = dict(viewport=[result["width"], result["height"]], cases=counts,
                   frames=sum(r["frames"] for r in rows), worstFrameMs=max(r["drop"] for r in rows))
    if dialogue:
        summary["duplex"] = duplex
    if repeats:
        summary["repeat"] = repeats
    if len(dialogue) + len(repeats) < len(rows):
        summary.update(startup=result.get("startup"), withBlink=hits, blinks=blinks,
                       minSlackMs=min(slack, default=None), poses=poses, routines=routines,
                       worstMouthDelayMs=max(r["edgeLate"] for r in rows if "edgeLate" in r))
    if probe:
        summary["overlap"] = probe
    return dict(summary, failures=failures)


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
