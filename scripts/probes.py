"""Measure pre-question text evidence in frozen JIngy requests. Never grade answers."""
import argparse
from contextlib import nullcontext
from io import BytesIO
import json
from pathlib import Path
import re
from zipfile import ZipFile

from journey import OLD_SCENE, RUNTIME_SCENE, airi_scene, analyze, desktop, message_text, mobile, packed, unstamp


# Read older line-oriented exports alongside AIRI's scene object.
# Neither free-form prompt instructions nor prior model replies are evidence.
SCENE = re.compile(r"^(?:玩家确定的称呼：|玩家更正的数量：|玩家早先提到的进度或打算，可能已有变化："
                   r"|此前游戏画面摘录，按时间排列，仅供回忆：|玩家在本局提过的打法，仅作回忆，较新的说法在后："
                   r"|朋友给你俩起的队名：|朋友定过的彩头，原话是)((?:「[^」]*」)+)(?:。|$)")
NOTE = re.compile(r"^(?:上一页读过的原文：|这款游戏以前一起记下的话（[^）]*）：)")
ID = re.compile(r"(?!(?:sk|rc|user|bearer)[_-])(?:[a-z][a-z0-9_]{0,20}-)?\d{1,9}"
                r"|[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}", re.I | re.ASCII)


def history(request):
    users = [m["content"] for m in request["messages"] if m.get("role") == "user"]
    if not users:
        raise ValueError("missing user turn")
    for content in users[:-1]:
        text = unstamp(message_text(content).partition(RUNTIME_SCENE)[0]).rstrip()
        if text.startswith(OLD_SCENE):
            text = text.partition("\n【朋友现在说】\n")[2]
        if text:
            yield text
    last = message_text(users[-1])
    scene = airi_scene(last)
    if scene is not None:
        observations = scene.get("此前观察")
        if isinstance(observations, list):
            yield from (item for item in observations if isinstance(item, str))
        for key in ("笔记", "前页"):
            if isinstance(scene.get(key), str):
                yield scene[key]
        return
    before, marker, _ = last.partition("朋友现在说：")
    if not marker:
        return
    for line in before.splitlines():
        if line.startswith(("上屏「", "朋友「")):
            row = line.partition(" 小鲸「")[0].rstrip()
            if row.endswith("」"):
                yield from row[3:-1].split("」 朋友「")
        elif match := SCENE.match(line):
            yield from match[1][1:-1].split("」「")
        elif match := NOTE.match(line):
            value, _ = json.JSONDecoder().raw_decode(line[match.end():])
            if isinstance(value, str):
                yield value


def evidence(source, archive, key):
    if archive is None:
        request = json.loads((source/"events"/key/"request.json").read_text("utf8"))
    else:
        with ZipFile(BytesIO(packed(archive, key+".zip", 8*1024*1024))) as turn:
            request = json.loads(packed(turn, "request.json", 6*1024*1024))
    return list(history(request))


def measure(source, rubric):
    android = source.is_file()
    rows = list(mobile(source) if android else desktop(source))
    analyze(rows)  # Also rejects duplicate IDs and gaps before joining the rubric.
    events = {r["id"]: r for r in rows}
    positions = {(r["run"], r["index"]): r for r in rows}
    probes = []
    if not rubric:
        raise ValueError("empty rubric")
    with ZipFile(source) if android else nullcontext() as archive:
        for key, spec in rubric.items():
            row = events.get(key, {})
            kind = spec["kind"]
            label = spec.get("label") or row.get("label") or "unlabelled"
            if not ID.fullmatch(key):
                raise ValueError("use an opaque numbered id or UUID")
            if kind not in ("story", "joke", "mixed") or not re.fullmatch("[A-Za-z][A-Za-z0-9]{0,23}", label):
                raise ValueError("invalid kind or label")
            if not isinstance(spec["anchors"], list) or not spec["anchors"]:
                raise ValueError("missing anchors")
            anchors = [re.compile(a) for a in spec["anchors"]]
            if any(a.search("") for a in anchors):
                raise ValueError("empty evidence")
            folds = row.get("folds", -1)
            if android and folds > 0 and row["delivered"]:
                # Android overwrites the counter on delivery. Do not credit a
                # compaction performed while committing the answer being tested.
                prev = positions.get((row["run"], row["index"]-1), {})
                folds = (prev["folds"] if row["game"] and prev.get("game") == row["game"]
                         and 0 <= prev["folds"] <= folds else -1)
            excluded = ("current" if spec.get("current") else "missing" if not row
                        else "noRequest" if not row["full"] else None)
            item = dict(id=key, kind=kind, label=label, delivered=row.get("delivered"),
                        folds=folds if folds >= 0 else None, anchors=len(anchors),
                        matched=None, hit=None, excluded=excluded)
            if not excluded:
                parts = evidence(source, archive, key)
                n = sum(any(a.search(p) for p in parts) for a in anchors)
                item.update(matched=n, hit=n == len(anchors))
            probes.append(item)
    valid = [r for r in probes if not r["excluded"]]

    def score(group):
        n, hit = len(group), sum(r["hit"] for r in group)
        return dict(n=n, hit=hit, rate=hit/n if n else None)

    def group(field, names=()):
        buckets = {k: [] for k in names}
        for r in valid:
            buckets.setdefault(field(r), []).append(r)
        return {key: score(group) for key, group in buckets.items()}

    return dict(total=score(valid), byKind=group(lambda r: r["kind"]), byLabel=group(lambda r: r["label"]),
                byFold=group(lambda r: "unknown" if r["folds"] is None else "after" if r["folds"] else "before",
                             ("before", "after", "unknown")),
                byDelivery=group(lambda r: "delivered" if r["delivered"] else "undelivered",
                                 ("delivered", "undelivered")),
                excluded={k: sum(r["excluded"] == k for r in probes) for k in ("current", "missing", "noRequest")},
                probes=probes)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("rubric", type=Path)
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    try:
        result = measure(args.source, json.loads(args.rubric.read_text("utf-8-sig")))
        report = json.dumps(result, indent=2)
        if args.output:
            with args.output.open("x", encoding="utf8") as out:
                print(report, file=out)
        else:
            print(report)
    except Exception as exc:
        # A validator's exception can quote private paths, text or expressions.
        raise SystemExit("Probe report failed (" + type(exc).__name__ + "). Check the trace, rubric and output path.")
