"""Freeze private watch cases without extracting the Android long-run ZIP.

python -B scripts/watch_cases.py rounds.zip --list-runs
python -B scripts/watch_cases.py rounds.zip cases.jsonl --template scores.jsonl [--run HASH]
python -B scripts/watch_cases.py rounds.zip rated.jsonl --ratings scores.jsonl --sha256 HEX

All links and text fingerprints are scoped to this exact ZIP. Each evidence field
is a list of fingerprints in original order. An empty list means none recorded,
null means unavailable. Frames are counts, never pixels. stampFromContext flags
a fallback from seen to the same turn's context. Upload, literal echoes and quote
matches are diagnostics, not judgements. Human scores are 0..2 or null.
"""
import argparse
from collections import defaultdict
import hashlib
from io import BytesIO
import json
from pathlib import Path
import re
from zipfile import ZipFile

from journey import WATCH_QUOTES, WATCH_READBACK, matches_line, packed, timed_quote, watch_counts


FIELDS = {**WATCH_QUOTES, "一起看的作品": "title", "分区": "genre", "当前分集": "episode",
          "投稿简介": "description", "投稿标签": "tags", "屏上字幕": "subtitle"}
STAMP = re.compile(r"^([A-Za-z]{12})·(?:(\d{2,4}):([0-5]\d)(?:\.(\d{3}))?|\?) ·(.+)$")
SCORES = ("content", "natural")


def evidence(packet):
    """Only the current user message. Never treat history, hints or a question as a source."""
    if packet is None:
        return None
    last = packet["messages"][-1]
    if last.get("role") != "user":
        return None
    content = last["content"]
    parts = [content] if isinstance(content, str) else [
        p["text"] for p in content if p.get("type") == "text"]
    if not parts:
        return None
    found = defaultdict(list)
    earlier = False
    for line in "\n".join(parts).split("\n"):
        if line.startswith("朋友现在说"):
            break
        if line.startswith("更早的弹幕在聊"):
            earlier = True
        target = re.match(r"^朋友(?:在问|追问)我刚念的观众原话 ", line)
        if target:
            key, raw = "target", line[target.end():]
        elif re.match(r"^播放器位置 (?:\d{2,4}:\d\d|\?)，标题=", line):
            key, raw = "title", line.partition("=")[2]
        else:
            label, _, raw = line.partition("=")
            label = re.sub(r"^早先 \d{2,4}:\d\d ", "", label)
            key = FIELDS.get(label.partition("（")[0])
            if not key:
                continue
        try:
            value, _ = json.JSONDecoder().raw_decode(raw)
        except (ValueError, RecursionError):
            continue
        if key == "neighbors" and isinstance(value, list):
            found[key].extend(p[1] for p in value if timed_quote(p))
        elif key in ("tags", "chorus") and isinstance(value, list):
            found[key].extend(s for s in value if isinstance(s, str) and s.strip())
        elif isinstance(value, str) and value.strip():
            found["leadIn" if earlier and key in ("bullet", "comment") else key].append(value)
    return found


def fingerprint(salt, domain, value):
    if value:
        return hashlib.sha256((salt + "\0" + domain + "\0" + value).encode()).hexdigest()


def freeze(salt, meta, turn, packet, answer):
    audit = watch_counts(meta, turn, packet, answer)
    if audit is None:
        return None
    def digest(text):
        return fingerprint(salt, "text", text)

    def hashes(values):
        return [digest(s) for s in values]

    seen = STAMP.fullmatch(turn.get("seen", ""))
    stamp = seen or STAMP.fullmatch(turn.get("context", ""))
    position = clip = title = None
    if stamp:
        key, minutes, seconds, millis, name = stamp.groups()
        clip = fingerprint(salt, "clip", turn.get("game", "") + "\0" + key)
        title = digest(name) if name != "未命名" else None
        if minutes:
            position = (int(minutes)*60 + int(seconds))*1000 + int(millis or 0)
    candidates = audit["candidates"]
    selected = None
    if candidates["recorded"]:
        selection = turn["watch"]
        position = selection["positionMs"]
        candidates = candidates.copy()
        changes = selection.get("changes")
        allowed = {"LINKED", "TIMEOUT", "UNLINKED", "SUSPENDED", "SHARE_ON", "SHARE_OFF", "SOURCE", "CLOCK", "READER", "POST_RECHECKED"}
        if (isinstance(changes, list) and 0 < len(changes) <= len(allowed)
                and all(isinstance(item, str) and item in allowed for item in changes)
                and len(set(changes)) == len(changes)):
            candidates["changes"] = changes
        phase = selection.get("frameChoice")
        if phase in ("NOT_REQUESTED", "DISABLED", "NO_COPY", "LATE", "STALE", "UNUSABLE", "MIC", "CACHE", "LIVE"):
            candidates["frameChoice"] = phase
            if type(selection.get("playing")) is bool:
                candidates["playing"] = selection["playing"]
            age = selection.get("frameAgeMs")
            if phase in ("MIC", "CACHE", "LIVE") and type(age) is int and 0 <= age <= 120000:
                candidates["frameAgeMs"] = age
        selected = {k: [digest(selection[k][1])] if candidates[k] else []
                    for k in ("bullet", "support", "comment")}
        selected["neighbors"] = hashes(p[1] for p in selection["neighbors"] if timed_quote(p)) \
            if candidates["neighbors"] else []

    request, reply, delivery = audit["request"], audit["reply"], audit["delivery"]
    frames = meta.get("frames")
    if type(frames) is not int or not 0 <= frames <= 2:
        frames = None
    # Tags and other card fields aren't in the candidate log. A prepared packet
    # can survive cancellation, so its contents alone don't establish upload.
    fields = evidence(packet)
    prepared = None if fields is None else {k: hashes(fields.get(k, []))
                                           for k in (*FIELDS.values(), "target", "leadIn")}
    sent = prepared if request["sent"] else None
    returned = json.loads(answer["content"])["line"] if reply["withLine"] else ""
    line = turn.get("answer", "")
    quote = None
    if delivery["readback"] or (delivery["audioStarted"] and meta.get("projection") in WATCH_READBACK):
        untimed = meta.get("projection") == "普通评论直读"
        match = re.fullmatch(r"有条评论没标时间，「(.+)」" if untimed else r"(?:刚才有条，)?「(.+)」", line)
        if match:
            quote = digest(match[1])

    def summary(text):
        # Exact substrings only. A word in common does not prove grounding.
        echo = {k: sum(s in text for s in values) for k, values in fields.items()} if sent and text else None
        return dict(hash=digest(text), chars=len(text), echoes=echo)

    finished = delivery["audioStarted"] and meta["stage"] in ("已播完", "播放卡顿")
    return dict(case=fingerprint(salt, "case", meta["id"]), sourceSha256=salt,
                sequence=meta["sequence"], clip=clip, title=title, positionMs=position,
                stampFromContext=(seen is None) if stamp else None,
                intent=audit.get("intent", "unknown"), trigger=audit.get("trigger", "unknown"),
                auto=meta["kind"] == "旁观", question=digest(turn.get("question", "")),
                candidates=dict(candidates), selected=selected, pulse=audit.get("pulse"),
                request=dict(request, preparedFrames=frames if request["prepared"] else None,
                             sentFrames=frames if request["sent"] else 0, sentFields=sent,
                             unsentFields=prepared if not request["sent"] else None),
                reply=dict(reply, line=summary(returned), matchesPreview=matches_line(answer, line)),
                delivery=dict(delivery, audioFinished=bool(finished), quote=quote,
                              line=summary(line) if delivery["confirmed"] or delivery["audioStarted"] else None))


def boundary(previous, current, elapsed):
    # WatchFrames.relevant limits. There is no explicit seek event in this ZIP.
    if not previous["clip"] or not current["clip"]:
        return "unknown"
    if current["clip"] != previous["clip"]:
        return "switch"
    if current["trigger"] == "opening":
        return "opening"
    if None in (previous["positionMs"], current["positionMs"], elapsed):
        return "unknown"
    delta = current["positionMs"] - previous["positionMs"]
    if delta < 0:
        return "rewind"
    if delta > 75000:
        return "jump"
    if not 0 <= elapsed <= 90000:
        return "clock"


def connect(records):
    previous = anchor = None
    last_time = last_number = anchor_time = None
    cut = "start"
    rows = []
    for number, (now, mic, row) in sorted(records.items()):
        if last_number is not None and number != last_number + 1:
            cut = "gap"
        last_number = number
        if row is None:
            if not mic:
                cut = "other"
            continue
        gap = now - last_time if now is not None and last_time is not None else None
        cut = cut or boundary(previous, row, gap)
        row.update(boundary=cut, previous=None, next=None)
        if cut:
            anchor = None
        else:
            previous["next"] = row["case"]
            row["previous"] = previous["case"]
            if anchor and boundary(anchor, row, now - anchor_time):
                anchor = None
        delivery = row["delivery"]
        if row["intent"] == "FOLLOW_UP":
            fields = row["request"]["sentFields"]
            quote = anchor["delivery"]["quote"] if anchor else None
            primary = fields["bullet"] + fields["comment"] + fields["forum"] if fields else []
            target = fields["target"] if fields else []
            same = primary == [quote] if quote and fields else None
            if same:
                same = bool(fields["forum"]) == ("forumReadback" in anchor["delivery"])
            focused = target == [quote] if target and quote else None
            row["follow"] = dict(prior=anchor["case"] if anchor else None, sameQuote=same,
                                 sameTarget=focused, sameSpokenQuote=(same and focused is not False)
                                 if anchor and anchor["delivery"]["audioFinished"] else None)
        if delivery["confirmed"] or delivery["audioStarted"]:
            anchor = row if delivery["quote"] else None
            anchor_time = now
        previous, last_time, cut = row, now, None
        rows.append(row)
    return rows


def cases(source, expected=None, run=None):
    groups, starts, ids = defaultdict(dict), {}, set()
    with source.open("rb") as file:
        h = hashlib.sha256()
        for chunk in iter(lambda: file.read(1024 * 1024), b""):
            h.update(chunk)
        salt = h.hexdigest()
        if expected is not None and salt != expected.lower():
            raise ValueError("archive digest mismatch")
        with ZipFile(file) as outer:
            for item in outer.infolist():
                if item.file_size > 8*1024*1024 or item.filename in ids:
                    raise ValueError("invalid member")
                ids.add(item.filename)
                with ZipFile(BytesIO(outer.read(item))) as z:
                    meta = json.loads(packed(z, "meta.json", 16384))
                    seq = meta["sequence"]
                    if (item.filename != meta["id"]+".zip" or not meta["id"] or not meta["journey"]
                            or type(seq) is not int or seq < 1):
                        raise ValueError("invalid record identity")
                    key = fingerprint(salt, "run", meta["journey"])
                    if run is not None and key != run:
                        continue
                    records = groups[key]
                    if seq in records:
                        raise ValueError("duplicate sequence in run")
                    # Each recording restarts at 1. ZIP entry order is arbitrary.
                    # Order runs by their first available turn, without exporting its clock.
                    now, serial = meta.get("time"), meta.get("rollingOrder")
                    if not records or seq < starts[key][0]:
                        starts[key] = (seq, now if type(now) is int else float("inf"),
                                       serial if type(serial) is int else float("inf"), key)
                    turn = json.loads(packed(z, "turn.json", 262144)) if meta["preview"] else {}
                    packet = json.loads(packed(z, "request.json", 6*1024*1024)) if meta["full"] else None
                    answer = json.loads(packed(z, "answer.json", 524288)) if meta["hasAnswer"] else None
                    row = freeze(salt, meta, turn, packet, answer)
                    if row:
                        row["run"] = key
                    records[seq] = (now, meta["kind"] == "语音", row)
    rows = []
    for key in sorted(groups, key=lambda k: starts[k][1:]):
        rows.extend(connect(groups[key]))
    return rows


def scores(row):
    return dict(case=row["case"], run=row["run"], sourceSha256=row["sourceSha256"], content=None, natural=None)


def annotate(rows, filename):
    pending = {row["case"]: row for row in rows}
    with filename.open(encoding="utf-8-sig") as file:
        for line in file:
            entry = json.loads(line)
            row = pending.pop(entry["case"])
            # Original templates had only the ZIP digest and globally unique case hash.
            entry.setdefault("run", row["run"])
            if (set(entry) != set(scores(row)) or entry["sourceSha256"] != row["sourceSha256"]
                    or entry["run"] != row["run"]):
                raise ValueError("foreign rating")
            for key in SCORES:
                n = entry[key]
                if n is not None and (type(n) is not int or not 0 <= n <= 2):
                    raise ValueError("invalid score")
            row["rating"] = {k: entry[k] for k in SCORES}


def write(path, rows):
    with path.open("x", encoding="utf8", newline="\n") as out:
        for row in rows:
            print(json.dumps(row, separators=(",", ":")), file=out)


def summary(rows):
    counts = {}
    for row in rows:
        group = counts.setdefault(row["run"], dict(run=row["run"], cases=0, segments=0))
        group["cases"] += 1
        group["segments"] += bool(row["boundary"])
    return dict(sourceSha256=rows[0]["sourceSha256"], cases=len(rows),
                segments=sum(g["segments"] for g in counts.values()), runs=list(counts.values()))


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("archive", type=Path)
    parser.add_argument("index", type=Path, nargs="?", help="new JSONL file")
    parser.add_argument("--list-runs", action="store_true", help="show watch run hashes and counts only")
    parser.add_argument("--run", help="select one full run hash from this ZIP")
    parser.add_argument("--sha256", help="require this source digest before reading cases")
    parser.add_argument("--template", type=Path, help="new JSONL file for manual scores")
    parser.add_argument("--ratings", type=Path, help="filled template, partial rows allowed")
    args = parser.parse_args()
    if args.list_runs and (args.index or args.ratings or args.template or args.run):
        parser.error("--list-runs accepts only the archive and optional digest")
    if not args.list_runs and not args.index:
        parser.error("provide a new index filename or use --list-runs")
    try:
        rows = cases(args.archive, args.sha256, args.run)
        if not rows:
            parser.error("no matching watch turns")
        if args.list_runs:
            print(json.dumps(summary(rows)))
            return
        if args.ratings:
            annotate(rows, args.ratings)
        if args.template and (args.template.exists() or args.index.resolve() == args.template.resolve()):
            parser.error("template must have a new, separate path")
        write(args.index, rows)
        if args.template:
            write(args.template, map(scores, rows))
    except Exception:
        # ZIP, JSON and OS exceptions can contain private names or content.
        parser.error("check archive, digest, ratings and unused output paths")
    print(json.dumps(summary(rows)))


if __name__ == "__main__":
    main()
