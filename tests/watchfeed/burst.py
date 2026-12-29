"""Offline danmaku benchmark. Set JSON_JAR and run python tests/watchfeed/burst.py.

All times are milliseconds. Fixed checks run at 1x. Continuous runs score each
positive once within a media-time window clipped by adjacent checks. Every
unmatched trigger counts as a false positive, even between checks. Quiet checks
show the first poll at or after the label. A trigger models an immediate delivery.

--delivery simulates timing only. No model, images or billing. Start each story
with empty counters and assume a novel frame when requested. Scans spend quota
and stay silent. Every fresh audience cue is a potential remark. A hit needs
both its original evidence and its arrival inside the same scoring window.
Late arrivals miss that window. Expired requests never reach the viewer.
Score local glances, outgoing audience requests and potential answers separately.
See README.md for the scoring rules and the independent stress fixtures.
"""
import argparse
from collections import Counter
from contextlib import nullcontext
import json
import math
import os
from pathlib import Path
from statistics import median
import subprocess
import sys
import tempfile

here = Path(__file__).resolve().parent
root = here.parents[1]


def simulate(args):
    jar = Path(os.environ["JSON_JAR"]).resolve(strict=True)
    jdk = Path(os.environ["JAVA_HOME"]) / "bin" if os.getenv("JAVA_HOME") else None

    def tool(name):
        return str(jdk / (name + (".exe" if os.name == "nt" else ""))) if jdk else name

    work = root / "build/checks"
    work.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=work, prefix="burst-") as out:
        flags = ["-Dfile.encoding=UTF-8", "-XX:-UsePerfData", f"-Djava.io.tmpdir={out}"]
        sources = [root / "android/src" / (s + ".java")
                   for s in ("TextPrivacy", "BiliFeed", "WatchPulse", "WatchClock", "ReplyTransport")]
        subprocess.run([tool("javac"), *["-J" + f for f in flags], "-encoding", "UTF-8",
                        "-cp", jar, "-d", out, *sources, here / "BurstReplay.java"], check=True)
        options = [str(args.latency_ms), str(not args.no_visual), str(args.adaptive)] if args.delivery else []
        result = subprocess.run([tool("java"), *flags, "-ea", "-cp", os.pathsep.join([out, str(jar)]),
                                 "cn.xiaojing.duo.BurstReplay", args.data, str(args.poll_ms),
                                 str(args.window_ms), *options], stdout=subprocess.PIPE, encoding="utf8", check=True)
    return [json.loads(line) for line in result.stdout.splitlines()]


def match(checks, fired, window, stage):
    """Associate actual events with labels. Key by the poll that originated each event."""
    events = {}
    eligible = {}

    def position(s):
        return s["resolvedPosition"] if stage == "answer" else s["position"]

    def record(sample, check, kind, duplicate=False):
        t = check["position"]
        events[sample["wall"]] = dict(kind=kind, target=t, delta=position(sample) - t,
                                      wall=sample[stage + "Wall"] if stage else sample["wall"],
                                      position=position(sample), duplicate=duplicate)

    for i, check in enumerate(checks):
        if not check["trigger"]:
            continue
        t = check["position"]
        lo, hi = t - window, t + window
        if i:
            lo = max(lo, checks[i - 1]["position"] + 1)
        if i + 1 < len(checks):
            hi = min(hi, checks[i + 1]["position"] - 1)
        # The original evidence must match too. A delayed reply to an unrelated
        # cue cannot land in the next scene and earn a hit.
        candidates = [s for s in fired if s["wall"] not in events and lo <= s["position"] <= hi]
        if candidates:
            eligible.update((s["wall"], check) for s in candidates)
            hit = min(candidates, key=lambda s: (position(s) > hi, abs(position(s) - t)))
            record(hit, check, "hit" if position(hit) <= hi else "late")
    for extra in fired:
        if extra["wall"] in events:
            continue
        repeated = eligible.get(extra["wall"])
        nearest = repeated or min(checks, key=lambda c: abs(c["position"] - extra["position"]))
        record(extra, nearest, "false_positive", repeated is not None)
    return events


def score(story, mode, samples, window, trace, delivery=False):
    checks = story["checks"]
    by_time = {check["position"]: check for check in checks}
    fired = [s for s in samples if s["slot"] and s.get("outcome", "opportunity") == "opportunity"]
    answers = match(checks, fired, window, "answer" if delivery else None)
    if delivery:
        stages = dict(glance=match(checks, [s for s in samples if "glanceWall" in s], window, "glance"),
                      request=match(checks, [s for s in samples if "requestWall" in s and s["source"] != "scan"],
                                    window, "request"),
                      answer=answers)
    rows = []

    def label(kind, sample, check, result=None):
        row = dict(id=story["id"], mode=mode, kind=kind, **sample,
                   target=check["position"], expected=check["trigger"],
                   delta=sample["position"] - check["position"], reason=check["reason"])
        if delivery and result:
            row["evidenceDelta"], row["delta"] = row["delta"], result["delta"]
        rows.append(row)

    matched = {e["target"] for e in answers.values() if e["kind"] != "false_positive"}
    for check in checks:
        if check["position"] in matched:
            continue
        at = next(s for s in samples if s["position"] >= check["position"])
        if check["trigger"]:
            label("miss", at, check)
        elif at["wall"] not in answers:
            label("quiet", at, check)
    shown = {r["wall"] for r in rows}
    for s in samples:
        wall = s["wall"]
        if wall in answers:
            result = answers[wall]
            label(result["kind"], s, by_time[result["target"]], result)
        elif wall not in shown and (trace or "outcome" in s):
            rows.append(dict(id=story["id"], mode=mode, kind=s.get("outcome", "poll"), **s))
    if delivery:
        # Several checks can share a poll. Attach its events only once.
        for row in rows:
            wall = row["wall"]
            timing = {k: v.pop(wall) for k, v in stages.items() if wall in v}
            if timing:
                row["timings"] = timing
        assert not any(stages.values()), "Lost an event while summarising polls"
    return sorted(rows, key=lambda r: r["wall"])


def stage_metrics(rows, stage, expected):
    events = [r["timings"][stage] for r in rows if stage in r.get("timings", {})]
    hits = [e["delta"] for e in events if e["kind"] == "hit"]
    return dict(events=len(events), hits=len(hits), misses=expected - len(hits),
                late=sum(e["kind"] == "late" for e in events),
                falsePositives=sum(e["kind"] == "false_positive" for e in events),
                duplicates=sum(e["duplicate"] for e in events),
                medianDeltaMs=median(hits) if hits else None, maxAbsErrorMs=max(map(abs, hits), default=None))


def delivery_metrics(args, runs, mode, rows, expected):
    # Count original polls once, even if two labels use the same sample.
    candidates = [s for run in runs for s in run[mode] if s["slot"]]
    requests = [s for s in candidates if "requestWall" in s]
    sources = Counter(s["source"] for s in requests)
    outcomes = Counter(s["outcome"] for s in requests)
    blocks = Counter(s["blockedBy"] for s in candidates if s["outcome"] == "blocked")
    blocked_slots = sum(len({(s["source"], s["slot"]) for s in run[mode] if "blockedBy" in s})
                        for run in runs)
    stages = {k: stage_metrics(rows, k, expected) for k in ("glance", "request", "answer")}
    answer = stages["answer"]
    cost = sources["scan"] * args.scan_cost + (sources["cue"] + sources["peak"]) * args.cue_cost
    wall = sum(run[mode][-1]["wall"] for run in runs)
    return dict(simulation="timingOnly", latencyMs=args.latency_ms, visual=not args.no_visual,
                duePolls=len(candidates), blockedPolls=sum(blocks.values()), blockedBy=dict(blocks),
                blockedSlots=blocked_slots,
                requests=len(requests), scanRequests=sources["scan"], cueRequests=sources["cue"],
                peakRequests=sources["peak"], requestsPerMinute=round(60000 * len(requests) / wall, 3) if wall else None,
                scanCost=args.scan_cost, cueCost=args.cue_cost, costUnits=round(cost, 6),
                silent=outcomes["silent"], expired=outcomes["expired"], triggers=outcomes["opportunity"],
                evidenceHits=answer["hits"] + answer["late"], late=answer["late"],
                misses=answer["misses"], stages=stages)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--data", type=Path, default=here / "burst.json")
    parser.add_argument("--poll-ms", type=int, help="Override the playback clock with a fixed wall interval")
    parser.add_argument("--window-ms", type=int, default=2000, help="Match tolerance in media time")
    parser.add_argument("--all", action="store_true", help="Include unlabelled silent polls")
    parser.add_argument("--delivery", action="store_true", help="Simulate quota, scans and response timing at all three speeds")
    parser.add_argument("--latency-ms", type=int, default=2000, help="Simulated wall time to reply (default 2000)")
    parser.add_argument("--no-visual", action="store_true", help="Disable visual input and routine scans in --delivery")
    parser.add_argument("--scan-cost", type=float, default=1, help="Relative units per routine scan (default 1)")
    parser.add_argument("--cue-cost", type=float, default=1, help="Relative units per audience cue or peak (default 1)")
    parser.add_argument("--out", type=Path, help="Write a new JSONL log and print only summaries")
    args = parser.parse_args()
    args.adaptive = args.delivery and args.poll_ms is None
    if args.poll_ms is None:
        args.poll_ms = 850
    if not 0 <= args.latency_ms <= 2**31 - 1 or any(
            not math.isfinite(v) or v < 0 for v in (args.scan_cost, args.cue_cost)):
        parser.error("Expected a nonnegative latency in milliseconds and finite nonnegative costs")
    if not args.delivery and (args.no_visual or args.latency_ms != 2000 or args.scan_cost != 1 or args.cue_cost != 1):
        parser.error("Timing, visual and cost options require --delivery")
    stories = json.loads(args.data.read_text("utf8"))
    if not stories or len({s["id"] for s in stories}) != len(stories):
        parser.error("Expected distinct story IDs")
    runs = simulate(args)
    if [r["id"] for r in runs] != [s["id"] for s in stories]:
        raise RuntimeError("Incomplete replay")
    with args.out.open("x", encoding="utf8") if args.out else nullcontext(sys.stdout) as out:
        modes = ("0.5x", "1.0x", "2.0x")
        for mode in modes if args.delivery else ("checks", *modes):
            window = 0 if mode == "checks" else args.window_ms
            rows = [row for s, run in zip(stories, runs)
                    for row in score(s, mode, run[mode], window, args.all, args.delivery)]
            for row in rows:
                print(json.dumps(row, ensure_ascii=False), file=out)
            hits = [abs(r["delta"]) for r in rows if r["kind"] == "hit"]
            summary = dict(kind="summary", mode=mode, pollMs=None if mode == "checks" else args.poll_ms,
                           windowMs=window, samples=sum(len(r[mode]) for r in runs),
                           expected=sum(c["trigger"] for s in stories for c in s["checks"]),
                           triggers=sum(bool(x["slot"]) for r in runs for x in r[mode]),
                           hits=len(hits), misses=sum(r["kind"] == "miss" for r in rows),
                           falsePositives=sum(r["kind"] == "false_positive" for r in rows),
                           maxAbsErrorMs=max(hits, default=None))
            if args.delivery:
                summary["adaptivePoll"] = args.adaptive
                summary.update(delivery_metrics(args, runs, mode, rows, summary["expected"]))
            print(json.dumps(summary), file=out)
            if args.out:
                print(json.dumps(summary))


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf8")
    main()
