"""Compare local recognition of short synthetic commands with resuming on every pause."""
import argparse
import json
from pathlib import Path
import time

import numpy as np
import sherpa_onnx as so

from compare import load
from echo import EchoFilter
from probe import FRAME, MS, RATE, simulate


STOP = ("停", "暂停", "等等", "等一下", "别说了")
CONTINUE = ("嗯", "嗯嗯", "好", "好的", "哦", "听", "别停", "不要停")


class ShortCommand:
    """Run a local recognizer only once the gated short turn has ended."""
    def __init__(self, pack, model):
        self.model = model
        self.calls = []
        root = pack / model
        files = dict(tokens=str(root / "tokens.txt"), model=str(root / "model.int8.onnx"),
                     num_threads=1, provider="cpu")
        if model == "stream":
            self.rec = so.OnlineRecognizer.from_zipformer2_ctc(**files)
        else:
            self.rec = so.OfflineRecognizer.from_sense_voice(**files, language="zh", use_itn=True)

    def __call__(self, pcm):
        start = time.perf_counter_ns()
        stream = self.rec.create_stream()
        stream.accept_waveform(RATE, pcm)
        if self.model == "stream":
            # Match LiveDraft's 600 ms of flush padding. The zeros are not
            # recorded or played, and add no wait to the virtual clock.
            stream.accept_waveform(RATE, np.zeros(9600, np.float32))
            stream.input_finished()
            while self.rec.is_ready(stream):
                self.rec.decode_stream(stream)
            text = self.rec.get_result(stream)
        else:
            self.rec.decode_stream(stream)
            text = stream.result.text
        word = "".join(c for c in text if c.isalnum())
        elapsed = (time.perf_counter_ns() - start) / 1e6
        self.calls.append(dict(decodeMs=round(elapsed, 2), word=word))
        return word in STOP


def fixtures(pack):
    root = pack / "suxin"
    config = so.OfflineTtsVitsModelConfig(
        model=str(root / "aishell3.onnx"), tokens=str(root / "tokens.txt"),
        lexicon=str(root / "lexicon.txt"), noise_scale=.18, noise_scale_w=.10)
    tts = so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(vits=config, num_threads=1)))
    for speaker in (52, 98, 166):
        for speed in (.95, 1.1):
            for word in STOP + CONTINUE:
                audio = tts.generate(word, speaker, speed)
                x = np.array(audio.samples)
                y = np.interp(np.arange(0, len(x), audio.sample_rate / RATE), np.arange(len(x)), x)
                voice = np.pad(y, (0, -len(y) % FRAME)).astype(np.float32).reshape(-1, FRAME)
                yield speaker, speed, word, voice


def summarize(rows):
    def percentile(values, q):
        return round(float(np.percentile(values, q)), 1) if values else None
    positives = [r for r in rows if r["word"] in STOP]
    negatives = [r for r in rows if r["word"] in CONTINUE]
    calls = [c["decodeMs"] for r in rows for c in r["calls"]]
    true_lags = [r["cancelLag"] for r in positives if r["cancelLag"] is not None]
    costs = [r["cancelLag"] + sum(c["decodeMs"] for c in r["calls"])
             for r in positives if r["cancelLag"] is not None]
    return dict(n=len(rows), commands=len(positives), misses=len(positives)-len(true_lags),
                negatives=len(negatives), falseCancels=sum(r["cancelMs"] is not None for r in negatives),
                noHold=sum(r["holdMs"] is None for r in rows),
                longCancels=sum(r["automatic"] for r in rows),
                cancelMedian=percentile(true_lags, 50), cancelP95=percentile(true_lags, 95),
                estimatedMedian=percentile(costs, 50), estimatedP95=percentile(costs, 95),
                calls=len(calls), decodeMedian=percentile(calls, 50), decodeP95=percentile(calls, 95),
                realtimeRatio=round(sum(r["computeMs"] for r in rows)/sum(r["sourceMs"] for r in rows), 4))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("pack", type=Path, help="Local speech pack with sense, stream and suxin")
    parser.add_argument("synth", type=Path, help="Existing paired synthetic playback clips")
    args = parser.parse_args()
    session, voices = load(args.pack / "sense/silero_vad_16k_op15.onnx", args.synth)
    models = {"resume": None}
    report = {"loadMs": {}, "summary": {}, "words": {}, "trials": [], "silentFixtures": []}
    for model in ("stream", "sense"):
        start = time.perf_counter_ns()
        models[model] = ShortCommand(args.pack, model)
        report["loadMs"][model] = round((time.perf_counter_ns() - start) / 1e6, 2)
    for i, (speaker, speed, word, voice) in enumerate(fixtures(args.pack)):
        playback = voices[i % len(voices)][1]
        active = np.flatnonzero(np.mean(voice ** 2, axis=1) > .0001)
        if not len(active):
            report["silentFixtures"].append(dict(speaker=speaker, speed=speed, word=word))
            continue
        for name, threshold in (("resume", 600), ("stream", 600), ("stream", 1000), ("sense", 1000)):
            classify = models[name]
            if classify is not None:
                classify.calls = []
            row = simulate(session, voice, playback, "dual_overlap", i,
                           echo_filter=EchoFilter(), short_command=classify, interrupt_ms=threshold)
            calls = classify.calls if classify is not None else []
            row.update(model=f"{name}_{threshold}", speaker=speaker, speed=speed, word=word, calls=calls,
                       activeMs=int(active[-1] - active[0] + 1) * MS,
                       automatic=row["cancelMs"] is not None and not any(c["word"] in STOP for c in calls))
            report["trials"].append(row)
    for model in sorted({r["model"] for r in report["trials"]}):
        rows = [r for r in report["trials"] if r["model"] == model]
        report["summary"][model] = summarize(rows)
        report["words"][model] = {w: summarize([r for r in rows if r["word"] == w])
                                  for w in STOP + CONTINUE}
    print(json.dumps(report, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
