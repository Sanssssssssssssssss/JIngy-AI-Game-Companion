"""Local spoken fixtures → Silero events and paired SenseVoice prefix/endpoint decisions.
No microphone, network, model download, raw PCM files or persistent transcripts.
"""
import argparse
import json
from pathlib import Path
import struct
import subprocess
import sys
from tempfile import TemporaryDirectory
from time import perf_counter

import numpy as np
import onnxruntime as ort
import sherpa_onnx as sherpa

HERE = Path(__file__).resolve().parent
sys.path[:0] = [str(HERE.parent / "bridge"), str(HERE.parent)]
from probe import RATE, FRAME, Silero, clip
from recognize import recognize
from commands import STOP

WINDOW = 512
# All waits are measured in 32 ms windows. The player polls every 20 ms.
EARLY, LATE, END = 7, 15, 22


def active(x):
    energy = np.mean(x.reshape(-1, FRAME)**2, axis=1)
    at = np.flatnonzero(energy > max(.000001, energy.max() / 1000))
    return (int(at[0])*FRAME, int(at[-1]+1)*FRAME) if len(at) else None


def normalize(raw, level):
    x = np.pad(raw, (0, -raw.size % FRAME)).astype(np.float32)
    span = active(x)
    if not span:
        raise ValueError("Near-silent fixture, replace the synthesis before evaluation")
    x = x[span[0]:span[1]]
    return x * (level / np.sqrt(np.mean(x*x)))


def ambient(size, rng):
    t = np.arange(size)/RATE
    # A low fan tone, band-limited rumble and broadband room noise.
    rumble = np.convolve(rng.normal(size=size), np.ones(29)/np.sqrt(29), mode="same")
    return (.6*rumble + .5*np.sin(2*np.pi*118*t) + .7*rng.normal(size=size)).astype(np.float32)


def fixtures(pack, root, test, retries, short=False):
    suxin = pack / "suxin"
    config = sherpa.OfflineTtsVitsModelConfig(model=str(suxin / "aishell3.onnx"),
        tokens=str(suxin / "tokens.txt"), lexicon=str(suxin / "lexicon.txt"),
        noise_scale=.18, noise_scale_w=.1)
    engine = sherpa.OfflineTts(sherpa.OfflineTtsConfig(
        model=sherpa.OfflineTtsModelConfig(vits=config, num_threads=1)))
    speakers = (40, 87, 147) if test else (13, 64, 130)
    speeds = (.82, 1.01, 1.15) if test else (.9, 1., 1.1)
    fillers = (("可以", "哦好", "我还在听", "不要停", "接着讲", "你继续说") if test else
               ("好的", "没事", "我在听", "别停", "继续", "你接着说"))
    # '停' and the other canonical commands must be evaluated in both splits.
    # Join a short response to a subsequent request without a new playback turn.
    second = "刚刚那一段我没有听明白" if test else "这条路我应该怎么走"
    if short:
        speakers = (15, 25, 39, 59, 74, 86, 95, 110, 124, 156)
        speeds = (.88, .95, 1., 1.05, 1.12)*2
        fillers = ("听", "别停")
    commands = ("停", "暂停") if short else STOP
    for speaker, speed in zip(speakers, speeds):
        def spoken(word):
            # One retry of the identical synthetic phrase. Never amplify silence.
            for attempt in range(2):
                generated = engine.generate(word, speaker, speed)
                x = np.asarray(generated.samples)
                try:
                    return normalize(np.interp(np.arange(0, x.size, generated.sample_rate/RATE),
                                               np.arange(x.size), x), .055)
                except ValueError:
                    retries.append({"speaker": speaker, "word": word, "attempt": attempt+1})
            return None
        words = (*fillers, *commands) if short else (*fillers, *commands, second)
        speech = {word: spoken(word) for word in words}
        for kind, words in (("filler", fillers), ("command", commands)):
            for index, word in enumerate(words):
                if speech[word] is None:
                    continue
                label = "single" if word == "停" else kind
                uid = f"{speaker}.{kind}.{index}"
                yield uid, label, "normal", speech[word]
                yield uid + ".soft", label, "soft", speech[word]*.08
        if short:
            continue
        gaps = (220, 340, 460, 580, 660) if test else (180, 300, 420, 540, 620)
        for index, ms in enumerate(gaps):
            lead = speech[fillers[index % 2]]
            if lead is None or speech[second] is None:
                continue
            tail = speech[second] * (.12 if index % 2 else 1.)
            yield f"{speaker}.gap.{ms}", "joined", "normal", np.r_[lead, np.zeros(ms*16, np.float32), tail]
    if short:
        return
    # Existing synthetic replies used by the duplex JVM experiment. Split by
    # sentence. The 104 and 109 voices do not cross the sentence boundary.
    for i in range(13 if test else 1, 25 if test else 13):
        sentence = normalize(clip(root / f"r{i}-104.wav").ravel(), .049)
        yield f"r{i}", "speech", "normal", sentence
        echo = normalize(clip(root / f"r{i}-109.wav").ravel(), .016)
        yield f"echo{i}", "leak", "normal", echo[:FRAME*(6+3*(i % 6))]
        # No human voice. One impact in stationary or uneven room noise.
        yield f"room{i}", "noise", "normal", np.zeros(80*FRAME, np.float32)


def mix(x, rng, kind, volume):
    margin = RATE + FRAME*int(rng.integers(0, 5))
    padded = np.pad(x, (margin, 2*RATE))
    level = .0011 if volume == "soft" else .00045
    if kind == "noise":
        level = float(rng.uniform(.001, .005))
        count = int(rng.integers(180, 4200))
        padded[margin:margin+count] += rng.normal(0, .08, count)*np.exp(-4*np.arange(count)/count)
    noisy = padded + ambient(len(padded), rng)*level
    pcm = np.rint(np.clip(noisy, -.999, .999)*32767).astype(np.int16)
    return pcm.astype(np.float32)/32768, margin//16, (margin+len(x))//16


def windows(model, x):
    vad = Silero(model)
    scores, levels = [], []
    for frame in x.reshape(-1, FRAME):
        p = vad.feed(frame)
        if p is None:
            continue
        scores.append(p)
        idx = len(scores)*WINDOW
        levels.append(float(np.sqrt(np.mean(x[idx-WINDOW:idx]**2))))
    return np.array(scores), np.array(levels)


def decide(java, span, words):
    text = words.encode()
    java.stdin.write(struct.pack(">iH", span+1, len(text)) + text)
    java.stdin.flush()
    answer = java.stdout.read(1)
    if answer not in (b"\x00", b"\x01"):
        raise RuntimeError("Missing JVM verdict")
    return answer == b"\x01"


def clock(i):
    return ((i+1)*32+19)//20*20


def trace(model, recognizer, java, case, rng):
    uid, kind, volume, clean = case
    x, start, end = mix(clean, rng, kind, volume)
    row = dict(uid=uid, kind=kind, volume=volume, start=start, end=end)
    t = perf_counter()
    p, rms = windows(model, x)
    row.update(vadMs=round((perf_counter()-t)*1000, 2), audioMs=len(x)//16)
    voiced = np.flatnonzero((p >= .56) & np.r_[False, p[:-1] >= .56]).tolist()
    if not voiced:
        return row
    first = last = voiced[0]
    row.update(hold=clock(first))
    floor = np.median(rms[max(0, first-28):max(1, first-6)])
    begin = max(0, (first+1)*WINDOW-15360)
    # Measure visible PCM at the first candidate and the unchanged 704 ms
    # endpoint. Only the evaluation pass sees both outcomes or the clean labels.
    def snapshot(quiet, early):
        pos = (last+quiet+1)*WINDOW
        audio = x[begin:pos]
        if early:
            audio = np.pad(audio, (0, (END-quiet)*WINDOW))
        words, cost = recognize(recognizer, audio)
        return dict(at=clock(last+quiet), last=clock(last), ms=round(cost, 2),
                    rawCut=decide(java, last-first, words), empty=not words,
                    chars=sum(c.isalnum() for c in words), samples=pos-begin)

    for i in range(first+1, len(p)):
        if p[i] >= .56 and p[i-1] >= .56:
            last = i
            if (last-first)*32 >= 3000:
                row["auto"] = clock(i)
                break
        for name, window in (("early", EARLY), ("late", LATE)):
            if i-last != window or name in row:
                continue
            row[name] = snapshot(window, True)
            threshold = max(.00055, 2.35*floor, .085*rms[first:last+1].max())
            # Each tick becomes visible only after its 512 samples arrive.
            # Include at least two seconds for scoring later continuations.
            row[name]["ticks"] = [[clock(j), round(float(p[j]), 4), round(float(rms[j]/threshold), 3)]
                                   for j in range(last+1, min(last+40, len(p)))]
        if i-last == END:
            row["base"] = snapshot(END, False)
            row["nextVoice"] = next((clock(j) for j in voiced if j > i), None)
            break
    if "base" not in row and "auto" not in row:
        raise RuntimeError("Insufficient endpoint margin")
    return row


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("pack", type=Path, help="Local pack/speech directory")
    parser.add_argument("synth", type=Path, help="Existing duplex synthetic r1…24 paired directory")
    parser.add_argument("split", choices=("dev", "held", "short"))
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    if args.output.exists():
        parser.error("Provide a fresh output file")
    sense = args.pack / "sense"
    opt = ort.SessionOptions()
    opt.intra_op_num_threads = opt.inter_op_num_threads = 1
    model = ort.InferenceSession(str(sense / "silero_vad_16k_op15.onnx"), opt, providers=["CPUExecutionProvider"])
    rec = sherpa.OfflineRecognizer.from_sense_voice(model=str(sense / "model.int8.onnx"),
        tokens=str(sense / "tokens.txt"), language="zh", use_itn=True, num_threads=3, provider="cpu")
    test = args.split == "held"
    short = args.split == "short"
    rng = np.random.default_rng(20207 if short else 8271 if test else 723)
    with TemporaryDirectory(prefix="verdict-") as work:
        subprocess.run(["javac", "-encoding", "UTF-8", "--release", "8", "-Xlint:-options", "-d", work,
                        HERE / "Decision.java", HERE.parents[2] / "android/src/DuplexGuard.java",
                        HERE.parents[2] / "android/src/PcmBridge.java"], check=True, cwd=work)
        with subprocess.Popen(["java", "-cp", work, "cn.xiaojing.duo.Decision"], cwd=work,
                              stdin=subprocess.PIPE, stdout=subprocess.PIPE) as judge:
            retries = []
            try:
                rows = [trace(model, rec, judge, case, rng)
                        for case in fixtures(args.pack, args.synth, test, retries, short)]
            finally:
                judge.stdin.write(b"\0\0\0\0")
                judge.stdin.flush()
            if judge.wait(timeout=10):
                raise RuntimeError("JVM decision failed")
    report = dict(split=args.split, sherpa=sherpa.__version__, ort=ort.__version__, retries=retries, rows=rows)
    with args.output.open("x", encoding="utf-8") as file:
        json.dump(report, file, ensure_ascii=False)
    print(args.split, len(rows), "rows,", sum("hold" in r for r in rows), "temporary holds")


if __name__ == "__main__":
    main()
