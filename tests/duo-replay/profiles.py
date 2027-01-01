"""Make a silent WebView test from the repository's two synthetic VoicePairs runs."""
from array import array
import argparse
import json
import math
from pathlib import Path
import re
import sys
import wave

VOICE = Path(__file__).resolve().parents[1] / "voice"


def profile(path, mood, line):
    with wave.open(str(path), "rb") as source:
        if source.getnchannels() != 1 or source.getsampwidth() != 2:
            raise ValueError("Expected mono signed 16 bit WAV from VoicePairs")
        rate = source.getframerate()
        pcm = array("h", source.readframes(source.getnframes()))
    if sys.byteorder != "little":
        pcm.byteswap()
    duration = round(len(pcm)*1000/rate)

    # Mirror VoiceCurve.cadence and Speech's steady playback mouth callback.
    def energy(start, end):
        samples = pcm[start:end]
        return math.sqrt(sum(x*x for x in samples)/max(1, len(samples)))/32767

    track = "".join("1" if energy(t*rate//1000, (t+80)*rate//1000) >= .007 else "0"
                    for t in range(0, math.ceil(len(pcm)*1000/rate), 80))
    edges = []
    for t in range(0, duration, 42):
        pos = t*rate//1000
        rms = energy(pos, pos+rate//18)
        shape = str(sum(rms >= v for v in (.007, .045, .11)))
        if not edges or shape != edges[-1][1]:
            edges.append([t, shape])
    return dict(id=path.stem, group="natural", skin="fox", mood=mood, line=line, track=track,
                edges=edges, duration=duration, delay=810 if duration >= 3000 else 0)


def asides():
    result = []
    track = "1111111111110000000111111111111000"
    for i, skin in enumerate(("fox", "echo", "sakura", "base")):
        for j, item in enumerate((("讲解", "屋顶画的是海，地板画的是云。"),
                                  ("吐槽", "进门要排队，出门还得取号。"))):
            mood, line = item
            shapes = "1212121212120000000121212121212000"
            edges = [[k*80, s] for k, s in enumerate(shapes) if not k or shapes[k-1] != s]
            result.append(dict(id=f"aside-{skin}-{j}", group="aside", skin=skin, mood=mood,
                               line=line, track=track, duration=len(track)*80, edges=edges,
                               auto=True, delay=810 if i % 2 else 0, intensity=1 if j and i % 2 else 2))
    return result


def routines():
    # The same ordinary wire messages as the first two scenes in ?acts=1.
    shapes = "12121212121212121212121200"
    line = dict(skin="base", line="……你刚才是不是故意的？", mood="吐槽",
                routine=dict(name="被我逮到", steps=[9, 7, 12, 8]),
                track=shapes.replace("2", "1"), duration=80*len(shapes),
                edges=[[80*i, shape] for i, shape in enumerate(shapes)])
    return [
        dict(line, id="caught", group="routine", observe=2450),
        dict(line, id="caught-cut", group="cut", cut=620, observe=2450),
        dict(id="facepalm", group="silent", skin="base", auto=True, line="",
             routine=dict(name="默默扶额", steps=[11, 16]), duration=0, observe=2550),
    ]


def repeat_line():
    first = dict(routines()[0], group="repeat")
    return [first, dict(first, id="listen-again", replay=True),
            dict(first, id="stop-replay", replay=True, cut=620, observe=250),
            dict(first, id="after-stop", replay=True)]


def duplex():
    # An absent question means the previous interruption owns this reply.
    scene = dict(name="被我逮到", steps=[9, 7, 12, 8])
    ask = "风往哪边吹？"
    review = "那是灯塔还是船？"
    return [dict(group="duplex", **row) for row in [
        dict(id="resume-cut", ask="这里能坐吗？", line="海风真凉快，我们在岸边歇一会儿吧。",
             text="你刚才说哪边？", heard=1600, resume=True, send=True),
        dict(id="chain", line="……你刚才是不是故意的？", routine=scene,
             text=ask, heard=800, send=True),
        dict(id="revoke", line="风从灯塔那边吹过来。", text=review, heard=880, send=True, draft=review),
        dict(id="review", ask=review, line="灯光照在那条白船上。", text="岸边有纸床", heard=850,
             draft="岸边有纸床"),
        dict(id="missed", replay=True, line="灯光照在那条白船上。", heard=800, draft="岸边有纸床"),
        dict(id="to-video", ask="岸边有纸船吗？", line="有一只，快漂到桥下了。",
             text="桥下面还有什么？", heard=900),
        dict(id="video", ask="谁在折纸船？", line="坐在台阶上的那个小孩。", generation=3,
             text="他递给谁了？", heard=1000, send=True),
        dict(id="seek", line="雨衣口袋里还露着一角。", generation=3, text="那是封信吗？", heard=830),
        dict(id="after-seek", ask="刚才是谁接过去的？", line="是个拿着黄伞的人。", generation=4,
             text="伞上画了什么？", heard=1100, send=True),
        dict(id="to-game", line="有一圈小小的蓝色星星。", generation=4, text="哪一颗最亮？", heard=800),
        dict(id="withdraw", ask="再往前走一点？", line="我们已经走到木桥边了。", text="别发这句话",
             heard=960, draft="别发这句话"),
        dict(id="finish", ask="只听一会儿海风吧。", line="好，陪你坐会儿。", resume=True),
    ]]


def measured(folders):
    rows = []
    for name, folder in zip(("lines", "turns"), folders):
        for row in (VOICE / (name + ".tsv")).read_text("utf8").splitlines():
            key, mood, line = row.split("\t")
            for tone in (104, 109):
                rows.append(profile(folder / "audio" / f"{key}-{tone}.wav", mood, line))
    for sample in sorted(rows, key=lambda c: -c["duration"]):
        key = sample["id"].split("-")[0]
        if any(m.start(1)*80 >= 350 for m in re.finditer("1(0{5,})(?=1)", sample["track"])):
            yield sample
        cut = {"care1": 6, "care3": 4, "think4": 4}.get(key)
        if cut:
            yield dict(sample, group="turn", skin="base", delay=265, mood="倾听",
                       beats=[dict(at=cut, mood="思考" if key=="think4" else "关心")])
        if key == "care1":
            yield dict(sample, group="late", delay=1810)
            yield dict(sample, group="tail", delay=0, track=sample["track"][:14]+"0"*13,
                       edges=[[0, "2"], [1120, "0"]])
            yield dict(sample, group="before", delay=780)
        if key == "think4":
            yield dict(sample, group="short", delay=0, track="1111111000011111111100", duration=1760,
                       edges=[[0, "2"], [560, "0"], [880, "2"], [1600, "0"]])


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--voice", type=Path, nargs=2, metavar=("LINES", "TURNS"))
    mode.add_argument("--duplex", action="store_true", help="Only the continuous headset conversation")
    mode.add_argument("--repeat-line", action="store_true", help="Replay one delivered line from its button")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    cases = []
    if args.repeat_line:
        cases = repeat_line()
    elif not args.duplex:
        cases = asides()
        cases.insert(0, dict(cases[-2], id="first-question", group="cold", auto=False, delay=0))
        if args.voice:
            cases.extend(measured(args.voice))
        cases.extend(routines())
    if not args.repeat_line:
        cases.extend(duplex())
    args.output.write_text(json.dumps(cases, ensure_ascii=False), "utf8")
    print(len(cases), "silent cases")
