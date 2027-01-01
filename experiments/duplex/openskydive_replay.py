"""Run upstream OpenSkydive on existing JIngy synthetic recordings and ASR traces."""
import argparse
import csv
import json
import wave
from pathlib import Path

from openskydive_bridge import speech_detect as vad, voice_decide, voice_overlap

from commands import STOP, CONTINUE


def edges(folder, detector):
    result = []
    with wave.open(str(folder / "received.wav")) as audio, (folder / "frames.csv").open() as log:
        if audio.getparams()[:3] != (1, 2, vad.RATE):
            raise ValueError("Expected mono PCM16 at 16 kHz")
        stream = None
        for row in csv.DictReader(log):
            block = audio.readframes(vad.BLOCK_BYTES // 2)
            if len(block) != vad.BLOCK_BYTES:
                raise ValueError("Truncated playback")
            if row["mode"] != "trial":
                stream = None
                continue
            if stream != row["stream"]:
                stream = row["stream"]
                ear = detector()
            for edge in ear.feed(block):
                result.append([int(row["ms"]) + vad.BLOCK_MS, edge.kind])
    return result


def short_speech(rows, source):
    # Score a candidate acknowledgement only. No playback or delivery decision.
    counts = {}
    for group, words in (("stop", STOP), ("continue", CONTINUE)):
        subset = [row for row in rows if row["word"] in words]
        candidates = []
        for row in subset:
            text = row["word"] if source == "reference" else row["calls"][-1]["word"]
            duration = row["activeMs"] / 1000
            if voice_overlap.possible_ack(text, duration, final=True):
                candidates.append(row["case"])
        counts[group] = dict(total=len(subset), possibleAck=candidates)
    return counts


def compare_ack(rows):
    original = voice_overlap.ACK_UNDER_S
    scores = {}
    try:
        for limit in (original, 0.5, 0.4):
            voice_overlap.ACK_UNDER_S = limit
            scores[str(limit)] = {src: short_speech(rows, src) for src in ("reference", "recognized")}
    finally:
        voice_overlap.ACK_UNDER_S = original
    return scores


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("commands", type=Path)
    parser.add_argument("replay", type=Path)
    args = parser.parse_args()
    trials = json.loads(args.commands.read_text(encoding="utf-8"))["trials"]
    scores = {}
    for model in ("sense_1000", "stream_1000"):
        rows = [r for r in trials if r["model"] == model and r["calls"]]
        if not rows:
            raise ValueError("No recognized trials for " + model)
        scores[model] = {
            "ackUnderSeconds": compare_ack(rows),
            "shortTranscript": [r["case"] for r in rows if not voice_decide.accounts_for(
                r["calls"][-1]["word"], r["activeMs"] / 1000)],
        }
    detectors = (vad.FloorDetector, vad.SileroDetector, vad.ConfirmDetector)
    scores["edges"] = {folder.name: {d.__name__: edges(folder, d) for d in detectors}
                       for folder in sorted(args.replay.iterdir()) if (folder / 'frames.csv').is_file()}
    if not scores["edges"]:
        raise ValueError("No replay timelines")
    print(json.dumps(scores, indent=2))


if __name__ == "__main__":
    main()
