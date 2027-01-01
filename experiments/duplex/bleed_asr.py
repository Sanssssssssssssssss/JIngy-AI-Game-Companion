"""Replay the same synthetic mixtures through Java EARLY_ACK and local SenseVoice."""
import argparse
import json
import os
from pathlib import Path
import struct
import subprocess
from tempfile import TemporaryDirectory

import numpy as np
import sherpa_onnx as so

from bleed import load, process, scene
from bridge.recognize import replay


def clean(text):
    return "".join(c for c in text if c.isalnum())


def measure(java, rec, signals, method, expected, cache):
    mic, reply, screen, _, first = signals
    audio = process(mic, reply, screen, method).ravel()
    pcm = np.rint(np.clip(audio, -1, 1)*32767).astype("<i2")
    if len(pcm) > 8*16000:
        raise ValueError("Choose shorter synthetic clips for CommandReplay (8 s total)")
    trial = replay(java, rec, ("bleed", 0, 0, "", pcm, first), "EARLY_ACK", cache)
    text = clean(trial["clips"][-1]["text"]) if trial["clips"] else ""
    # CommandReplay primes the detector with one second of silence.
    held = trial["hold"] >= 0
    result = dict(held=held, cut=trial["cut"] >= 0, recognized=bool(text))
    if first is not None:
        result.update(early=held and trial["hold"] < 1000+first, missed=not held,
                      prefix=text.startswith(expected[:2]), exact=text == expected)
    return result


def run(speech, synth, labels):
    base = speech / "sense"
    _, voices = load(base/"silero_vad_16k_op15.onnx", synth)
    texts = {}
    for line in labels.read_text("utf-8-sig").splitlines():
        key, _, text, *_ = line.split("\t")
        texts[key] = clean(text)
    expected = [texts[f.name[:-len("-104.wav")]] for f in sorted(synth.glob("r*-104.wav"))]
    if any(len(text) < 2 for text in expected):
        raise ValueError("Expected at least two letters or digits per player sentence")
    rec = so.OfflineRecognizer.from_sense_voice(model=str(base/"model.int8.onnx"),
        tokens=str(base/"tokens.txt"), language="zh", use_itn=True, num_threads=3, provider="cpu")
    here = Path(__file__).resolve().parent
    src = here.parents[1]/"android/src"
    files = [here/"bridge"/(name+".java") for name in ("BridgeCheck", "CommandReplay", "SileroReplay")]
    report = {}
    with TemporaryDirectory(prefix="bleed-") as temp:
        cp = os.pathsep.join([temp, str(Path(os.environ["ORT_JAR"]).resolve(strict=True))])
        subprocess.run(["javac", "--release", "8", "-Xlint:-options", "-encoding", "UTF-8", "-cp", cp,
                        "-d", temp, *files, src/"DuplexGuard.java", src/"PcmBridge.java"], cwd=temp, check=True)
        command = [os.environ.get("ORT_JAVA", "java"), "-ea", "-XX:-UsePerfData", "-Djava.io.tmpdir="+temp,
                   "-cp", cp, "cn.xiaojing.duo.CommandReplay", str(base/"silero_vad_16k_op15.onnx")]
        with subprocess.Popen(command, stdin=subprocess.PIPE, stdout=subprocess.PIPE, cwd=temp) as java:
            for name in ("isolated", "player", "quiet", "screen", "shared", "mixed", "drift", "missing"):
                rows = {"mix": [], "split": []}
                for i, text in enumerate(expected):
                    signals = scene(voices, i, name)
                    cache = {}  # Byte-identical endpoints share the measured decode time.
                    for method in (("mix", "split") if i % 2 == 0 else ("split", "mix")):
                        rows[method].append(measure(java, rec, signals, method, text, cache))
                report[name] = {m: dict(n=len(group), **{k: sum(r[k] for r in group) for k in group[0]})
                                for m, group in rows.items()}
            java.stdin.write(struct.pack(">i", 0))
            java.stdin.flush()
            if java.wait(timeout=15):
                raise RuntimeError("CommandReplay failed")
    return report


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("speech", type=Path)
    parser.add_argument("synth", type=Path)
    parser.add_argument("labels", type=Path, help="Synthetic TSV: name, mood, expected sentence")
    args = parser.parse_args()
    print(json.dumps(run(args.speech.resolve(), args.synth, args.labels), indent=2))
