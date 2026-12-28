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
    parser.add_argument("--voice", type=Path, nargs=2, metavar=("LINES", "TURNS"))
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    cases = asides()
    if args.voice:
        cases.extend(measured(args.voice))
    args.output.write_text(json.dumps(cases, ensure_ascii=False), "utf8")
    print(len(cases), "silent cases")
