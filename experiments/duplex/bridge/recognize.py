"""Generate commands in RAM. The Java bridge calls back into local SenseVoice via pipes."""
import argparse
import json
import os
from pathlib import Path
import struct
import subprocess
import sys
from tempfile import TemporaryDirectory
from time import perf_counter

import numpy as np
import sherpa_onnx as so

here = Path(__file__).resolve().parent
sys.path.insert(0, str(here.parent))
from commands import STOP, CONTINUE

EXTRA = ("别暂停", "先别停", "不停", "继续", "我在听", "听听", "等等我")
SUSTAINED = ("不要停", "别暂停", "你继续说", "不用停下来", "嗯嗯我在听")
KEEP = SUSTAINED + ("别停啊", "接着讲吧")
TURNS = ("这边我该怎么走", "这个我见过", "等一等我想说两句", "我没听清你刚才讲的内容")
OTHER_KEEP = ("不要停", "不用暂停", "别停你继续说", "你说吧我在听", "我知道你继续")
OTHER_TURNS = ("我有个问题", "继续这个关卡要怎么做", "不是让你继续说")
FINAL_KEEP = ("嗯你接着讲", "行啊你继续", "你别停我在听", "说下去吧", "我还在听", "不要停")
FINAL_TURNS = ("我不是让你继续", "继续这个游戏怎么操作", "别再继续说了", "谁说我在听", "我有个问题")
POLICIES = ("ORIGINAL", "DELAYED", "REVIEW", "CONFIRM", "CONVERSE")


def cases(pack, args):
    base = pack / "suxin"
    model = so.OfflineTtsVitsModelConfig(
        model=str(base / "aishell3.onnx"), tokens=str(base / "tokens.txt"),
        lexicon=str(base / "lexicon.txt"), noise_scale=.18, noise_scale_w=.10)
    tts = so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(vits=model, num_threads=1)))
    ordinary = (
        ("base", (52, 98, 166), (.95, 1.1), STOP + CONTINUE),
        ("extra", (22, 71, 139), (1.,), STOP + EXTRA),
    )
    stress = (("sustained", (22, 71, 139), (.72, 1.), SUSTAINED),)
    paired = (("controls", (20, 66, 113, 152), (.8, 1.05), KEEP),
              ("turns", (20, 66, 113, 152), (.8, 1.05), TURNS))
    challenge = (("controls", (37, 94, 144), (.65, 1.), OTHER_KEEP),
                 ("turns", (37, 94, 144), (.65, 1.), OTHER_TURNS))
    holdout = (("controls", (36, 88), (.7, 1.05), FINAL_KEEP),
               ("turns", (36, 88), (.7, 1.05), FINAL_TURNS))
    if args.early or args.live:
        tests = tuple((kind, (14, 78, 135), (.8, 1.08), phrases) for kind, phrases in (
            ("ack", ("嗯", "嗯嗯", "好", "好的", "对呀", "行啊", "哦")),
            ("controls", ("不用停，我还在听呢", "别停", "我没说让你停", "你接着说吧")),
            ("turns", ("暂停", "别说了", "等一下", "你能不能慢点", "谁让你继续说的",
                       "不是叫你继续讲", "我想先问问前面那只戴帽子的猫，为什么突然又跑回来了"))))
    elif args.conversation:
        # A separate vocabulary. Keep the PCM and native recognition result paired.
        tests = tuple((kind, (14, 78, 135), (.8, 1.08), phrases) for kind, phrases in (
            ("controls", ("别停", "你说下去吧", "嗯我在听呢", "好的", "行啊", "不用停，我还在听呢",
                          "你接着说吧", "先不要停下来", "我没说让你停", "请继续讲")),
            ("turns", ("暂停", "别播了", "等一下", "先停一下", "等会儿", "慢一点", "我不想看了",
                       "是谁来着", "换一段吧", "这个地方我去过"))))
    elif args.holdout:
        tests = challenge + holdout
    elif args.challenge:
        tests = challenge
    else:
        tests = paired if args.compare else stress if args.sustained else ordinary
    for group, speakers, speeds, words in tests:
        for speaker in speakers:
            for speed in speeds:
                for word in words:
                    src = tts.generate(word, speaker, speed)
                    x = np.array(src.samples)
                    if not x.size:
                        raise RuntimeError("empty synthesis")
                    rate = src.sample_rate / 16000
                    y = np.interp(np.arange(0, len(x), rate), np.arange(len(x)), x)
                    pcm = np.rint(np.clip(np.pad(y, (0, -len(y) % 320)), -1, 1) * 32767).astype("<i2")
                    active = np.flatnonzero(np.mean((pcm.reshape(-1, 320)/32768.) ** 2, axis=1) > .0001)
                    yield group, speaker, speed, word, pcm, 1000 + int(active[0])*20 if len(active) else None


def recognize(rec, samples):
    begin = perf_counter()
    # PocketVoice.forDecode preserves up to a second per quiet run on long inputs.
    if len(samples) >= 4 * 16000:
        quiet = np.abs(samples) < np.float32(.00005)
        edges = np.flatnonzero(np.diff(np.r_[False, quiet, False]))
        keep = np.ones(samples.size, dtype=bool)
        for start, end in edges.reshape(-1, 2):
            keep[start + 16000:end] = False
        samples = samples[keep]
    stream = rec.create_stream()
    stream.accept_waveform(16000, samples)
    rec.decode_stream(stream)
    result = stream.result
    if not hasattr(result, "event"):
        raise RuntimeError("Sherpa build lacks SenseVoice events")
    text = result.text.strip() if result.event not in ("<|BGM|>", "<|Applause|>", "<|Noise|>") else ""
    if not any(c.isalnum() for c in text):
        text = ""
    return text, (perf_counter() - begin)*1000


def replay(java, rec, sample, policy, cache):
    group, speaker, speed, word, pcm, onset = sample
    java.stdin.write(struct.pack(">iH", len(pcm), len(policy)) + policy.encode("ascii") + pcm.tobytes())
    java.stdin.flush()
    clips = []
    while True:
        n, = struct.unpack(">i", java.stdout.read(4))
        if n == 0:
            break
        if not 0 < n <= 16000*13:
            raise ValueError("invalid endpoint length")
        # Share the measured timing and transcript only for byte-identical endpoint PCM.
        audio = java.stdout.read(n*4)
        if audio not in cache:
            cache[audio] = recognize(rec, np.frombuffer(audio, dtype="<f4"))
        text, delay = cache[audio]
        encoded = text.encode()
        java.stdin.write(struct.pack(">ii", round(delay), len(encoded)) + encoded)
        java.stdin.flush()
        clips.append(dict(text=text, samples=n, ms=round(delay, 2)))
    hold, cut, resumes, resume, span = struct.unpack(">iiii?", java.stdout.read(17))
    gain = {}
    if policy == "LIVE":
        duck, ack, restored = struct.unpack(">iii", java.stdout.read(12))
        if duck >= 0 and cut < 0 and restored < 0:
            raise RuntimeError("Trial ended while ducking")
        gain = dict(duck=duck, ack=ack, restored=restored)
    if hold >= 0 and cut < 0 and resumes == 0:
        raise RuntimeError("Trial ended in an unresolved pause")
    return dict(group=group, policy=policy, speaker=speaker, speed=speed, word=word, command=word in STOP or group == "turns",
                onset=onset, hold=hold, cut=cut, resumed=resumes, resume=resume, spanCut=span, clips=clips, **gain)


def summary(rows):
    positive = [r for r in rows if r["command"]]
    negative = [r for r in rows if not r["command"]]
    calls = [c["ms"] for r in rows for c in r["clips"]]
    lags = [r["cut"] - r["onset"] for r in positive if r["cut"] >= 0 and r["onset"] is not None]
    holds = [r["resume"] - r["hold"] for r in negative if r["resume"] >= 0]
    starts = [r["hold"] - r["onset"] for r in rows if r["hold"] >= 0 and r["onset"] is not None]
    def stats(a):
        return np.round(np.percentile(a, [50, 95]), 1).tolist() if a else []
    duck = {}
    if rows and "duck" in rows[0]:
        audible = [r for r in rows if r["onset"] is not None and r["duck"] >= 0]
        duck = dict(ducked=len(audible), duckLagMs=stats([r["duck"]-r["onset"] for r in audible]),
                    restoreMs=stats([r["restored"]-r["duck"] for r in audible if r["restored"] >= 0]))
    return dict(n=len(rows), commands=len(positive), cuts=sum(r["cut"] >= 0 for r in positive),
                controls=len(negative), falseCuts=sum(r["cut"] >= 0 for r in negative),
                spanCuts=sum(r["spanCut"] for r in rows), controlPauseMs=stats(holds),
                controlHolds=sum(r["hold"] >= 0 for r in negative), controlResumes=len(holds),
                silent=sum(r["onset"] is None for r in rows), noHold=sum(r["hold"] < 0 for r in rows),
                clips=len(calls), slow=sum(round(ms) >= 400 for ms in calls),
                decodeMs=stats(calls), holdLagMs=stats(starts), cutLagMs=stats(lags), **duck)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("speech", type=Path, help="Local Android speech directory with suxin and sense")
    parser.add_argument("report", type=Path, help="New JSON file with synthetic results")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--sustained", action="store_true", help="Probe longer requests for continuing playback separately")
    mode.add_argument("--compare", action="store_true", help="Paired thresholds on longer controls and new utterances")
    mode.add_argument("--challenge", action="store_true", help="Unseen wording, speakers and slower speech")
    mode.add_argument("--holdout", action="store_true", help="Challenge plus fresh forms and negated requests")
    mode.add_argument("--conversation", action="store_true", help="Compare short interjections, requests and negative controls")
    mode.add_argument("--early", action="store_true", help="Pair early acknowledgements with CONVERSE on synthetic input")
    mode.add_argument("--live", action="store_true", help="Pair wired overlap and EARLY_ACK on identical PCM")
    args = parser.parse_args()
    if args.report.exists():
        parser.error("Choose a fresh report path")
    pack = args.speech.resolve()
    sense = pack / "sense"
    before = perf_counter()
    rec = so.OfflineRecognizer.from_sense_voice(
        model=str(sense / "model.int8.onnx"), tokens=str(sense / "tokens.txt"),
        language="zh", use_itn=True, num_threads=3, provider="cpu")
    load_ms = round((perf_counter() - before)*1000)
    with TemporaryDirectory(prefix="commands-") as scratch:
        cp = os.pathsep.join([scratch, str(Path(os.environ["ORT_JAR"]).resolve(strict=True))])
        sources = [here / (name + ".java") for name in ("BridgeCheck", "SileroReplay", "CommandReplay")]
        subprocess.run(["javac", "--release", "8", "-Xlint:-options", "-encoding", "UTF-8", "-cp", cp,
                        "-d", scratch, here.parents[2] / "android/src/DuplexGuard.java", here.parents[2] / "android/src/PcmBridge.java", *sources], cwd=scratch, check=True)
        command = [os.environ.get("ORT_JAVA", "java"), "-ea", "-XX:-UsePerfData",
                   "-Djava.io.tmpdir=" + scratch, "-cp", cp, "cn.xiaojing.duo.CommandReplay",
                   str(sense / "silero_vad_16k_op15.onnx")]
        with subprocess.Popen(command, stdin=subprocess.PIPE, stdout=subprocess.PIPE, cwd=scratch) as java:
            rows = []
            policies = POLICIES if args.holdout else POLICIES[:3] if args.compare or args.challenge else POLICIES[:1]
            if args.conversation:
                policies = ("CONFIRM", "CONVERSE")
            if args.early:
                policies = ("CONVERSE", "EARLY_ACK")
            if args.live:
                policies = ("EARLY_ACK", "LIVE")
            for sample in cases(pack, args):
                cache = {}
                batch = [replay(java, rec, sample, policy, cache) for policy in policies]
                starts = [r.get("duck", r["hold"]) for r in batch]
                if len(set(starts)) != 1 or (not (args.early or args.live) and any(r["clips"] != batch[0]["clips"] for r in batch)):
                    raise AssertionError("Paired inputs diverged")
                if args.live:
                    before, after = batch
                    # Endpoints can now move. Reject any lost command, new false cut or slower cut
                    # on a shared decode, and retain both sets of clips for review.
                    if (before["cut"] >= 0) == before["command"] and (after["cut"] >= 0) != after["command"]:
                        raise AssertionError(f"Regressed live verdict for {before['word']}")
                    if before["command"] and before["cut"] >= 0 and before["clips"] == after["clips"] and after["cut"] > before["cut"]:
                        raise AssertionError(f"Slower paired cut for {before['word']}")
                rows.extend(batch)
            java.stdin.write(struct.pack(">i", 0))
            java.stdin.flush()
            if java.wait(timeout=10):
                raise RuntimeError("bridge failed")
    result = dict(version=so.__version__, loadMs=load_ms)
    if len(policies) > 1:
        result["policies"] = {p: summary([r for r in rows if r["policy"] == p]) for p in policies}
        if args.early or args.live:
            result["ack"] = {p: summary([r for r in rows if r["policy"] == p and r["group"] == "ack"])
                             for p in policies}
        if args.holdout:
            result["holdout"] = {p: summary([r for r in rows if r["policy"] == p and r["speaker"] in (36, 88)])
                                 for p in policies}
    else:
        result.update(total=summary(rows),
                      groups={g: summary([r for r in rows if r["group"] == g])
                              for g in dict.fromkeys(r["group"] for r in rows)},
                      words={w: summary([r for r in rows if r["word"] == w])
                             for w in dict.fromkeys(r["word"] for r in rows)})
    with args.report.open("x", encoding="utf8") as out:
        json.dump(dict(**result, trials=rows), out, ensure_ascii=False, indent=2)
    print(json.dumps({k: v for k, v in result.items() if k != "words"}, ensure_ascii=False))


if __name__ == "__main__":
    main()
