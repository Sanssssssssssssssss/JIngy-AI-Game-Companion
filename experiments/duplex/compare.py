"""A/B test the causal echo filter using only synthesized fixtures."""
import argparse
import json
from pathlib import Path

import numpy as np
import onnxruntime as ort

from echo import EchoFilter
from probe import FRAME, clip, simulate, summarize


def load(vad, synth):
    opt = ort.SessionOptions()
    opt.intra_op_num_threads = opt.inter_op_num_threads = 1
    session = ort.InferenceSession(str(vad), opt, providers=["CPUExecutionProvider"])
    voices = [(clip(p), clip(p.with_name(p.name.replace("-104.wav", "-109.wav"))))
              for p in sorted(synth.glob("r*-104.wav"))]
    if len(voices) < 3:
        raise ValueError("Need at least three paired synthesized clips")
    return session, voices


def varied(history, i, seed):
    """Independent linear stress case. Vary delay, gain, polarity and noise."""
    past = np.concatenate(history)
    step = (i // 37) % 2
    a = 605 + (seed * 83 + 119 * step) % 670
    b = (seed * 107 + 37 * step) % 595
    gain = (.45 + .04 * (seed % 12)) if step else 1.
    reflection = (-1 if seed % 2 else 1) * (.18 + .037 * (seed % 11))
    x = gain * (past[a:a + FRAME] + reflection * past[b:b + FRAME])
    return x, .0005 + .0001 * (seed % 24)


def nonlinear(history, i, seed):
    x, noise = varied(history, i, seed)
    return np.tanh(x * 3) / 3, noise


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("vad", type=Path)
    parser.add_argument("synth", type=Path)
    parser.add_argument("--preroll", action="store_true", help="Compare 320 and 960 ms under moving echoes")
    args = parser.parse_args()
    session, voices = load(args.vad, args.synth)
    report = {"summary": {}, "trials": []}
    if args.preroll:
        for ms in (320, 960):
            rows = [simulate(session, user, voices[(i + 1) % len(voices)][1], "dual_quiet", i,
                             room=varied, echo_filter=EchoFilter(), roll_ms=ms)
                    for i, (user, _) in enumerate(voices)]
            report["summary"][ms] = summarize(rows)
            report["trials"].extend(dict(row, rollMs=ms) for row in rows)
        print(json.dumps(report, indent=2))
        return
    for name, room, scenario in (
        ("two", None, "dual_echo"), ("low", None, "dual_quiet"), ("overlap", None, "dual_overlap"),
        ("dialogue", None, "background"), ("matched_player", None, "quiet"),
        ("moving", varied, "dual_echo"), ("moving_low", varied, "dual_quiet"),
        ("nonlinear", nonlinear, "dual_echo"), ("nonlinear_low", nonlinear, "dual_quiet"),
    ):
        methods = ("previous", "joint", "joint_1000") if name == "low" else ("previous", "joint")
        for method in methods:
            key = method + "_" + name
            rows = []
            for i, (user, _) in enumerate(voices):
                playback = voices[(i + 1) % len(voices)][1]
                row = simulate(session, user, playback, scenario, i, room=room,
                               echo_filter=None if method == "previous" else EchoFilter(),
                               interrupt_ms=1000 if method == "joint_1000" else 600)
                row["condition"] = key
                rows.append(row)
            early = sum((r["holdLag"] or 0) < 0 for r in rows)
            valid = [r for r in rows if r["holdLag"] is None or r["holdLag"] >= 0]
            stats = summarize(rows)
            timely = summarize(valid)
            for field in ("holdMedian", "holdP95", "cancelMedian"):
                stats[field] = timely[field]
            stats["early"] = early
            stats["cancelAfterValidHold"] = sum(r["holdLag"] is not None and r["cancelMs"] is not None
                                                for r in valid)
            report["summary"][key] = stats
            report["trials"].extend(rows)
    # Same samples, opposite labels. Neither an energy gate nor a better echo
    # fit can infer who spoke when the playback reference omits that voice.
    def events(condition):
        return [(r["holdMs"], r["cancelMs"], r["packets"]) for r in report["trials"]
                if r["condition"] == condition]
    assert events("joint_dialogue") == events("joint_matched_player")
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
