"""Check sent watch history against visible answers in one cumulative ZIP.

python -B scripts/watch_alignment.py rounds.zip --details alignment.jsonl --requests requests.jsonl

All hashes use the exact ZIP salt of watch_cases. History preserves recognized
quotes in request order as [role, short fingerprint]. User turns are "u", user
notices "n", assistant replies "a". Only "a" participates in answer matching.
Repeated words establish a text match, not which copy a model relied on.
"""
import argparse
from collections import Counter, defaultdict
from datetime import datetime, timedelta
import hashlib
import json
from pathlib import Path
import re

from watch_cases import STAMP, cases, fingerprint, write
from watch_library import records_from, unique_keys


def quoted(message):
    """Read only PocketAgent.conversation envelopes, never search a prompt."""
    role, text = message.get("role"), message.get("content")
    if not isinstance(text, str):
        return None
    if role == "assistant":
        choices = (("小鲸说：", "a"),)
    elif role == "user":
        choices = (("朋友说：", "u"), ("玩家说：", "u"), ("上次旁观时刻", "n"))
    else:
        return None
    for prefix, kind in choices:
        if not text.startswith(prefix):
            continue
        try:
            value, end = json.JSONDecoder().raw_decode(text, len(prefix))
        except (ValueError, RecursionError):
            return None
        tail = text[end:]
        if tail and not (tail.startswith("（这句原话换成人名读：") and tail.endswith("。仅作引文）")):
            return None
        if isinstance(value, str) and value.strip():
            return kind, value


CLOCK = re.compile(r"^\[(\d{4}-\d\d-\d\d \d\d:\d\d)\] ")
NOTICE = "[Notice from 掌机上屏, not a message from the owner.]\n"
PLAYHEAD = r"(\d{2,4}):([0-5]\d)(?:\.(\d{3}))?"
PLAYER = re.compile(r"\[片内 " + PLAYHEAD + r"\] (.+)", re.S)
ASIDE = re.compile(re.escape(NOTICE) + PLAYHEAD + r" ·(.+)", re.S)


def airi_text(message):
    # The native provider can wrap a single text field in a content block.
    if "tool_calls" in message or "tool_call_id" in message:
        return None
    text = message.get("content")
    if isinstance(text, list):
        if len(text) != 1 or not isinstance(text[0], dict) or text[0].get("type") != "text":
            return None
        text = text[0].get("text")
    if isinstance(text, str) and text.strip():
        return text


def airi_pair(user, assistant):
    """AIRI history consists of adjacent timestamped turns, before the live prompt."""
    if user.get("role") != "user" or assistant.get("role") != "assistant":
        return None
    text, line = airi_text(user), airi_text(assistant)
    clock = text and CLOCK.match(text)
    if not clock or not line:
        return None
    question = text[clock.end():]
    notice = STAMP.fullmatch(question[len(NOTICE):]) if question.startswith(NOTICE) else None
    if not notice and (not question.strip() or "\n" in question or "\r" in question):
        return None
    # Before staged history the assistant field was the delivered line itself.
    if line.lstrip().startswith("{"):
        try:
            caption = json.loads(line, object_pairs_hook=unique_keys)
        except (ValueError, RecursionError):
            return None
        if caption.keys() - {"line", "mood", "cue", "intensity"}:
            return None
        line = caption.get("line")
        if not isinstance(line, str) or not line.strip():
            return None
    return ("n" if notice else "u", text), line, notice


def citation(salt, user, answer, *, airi=False, notice=None, game=""):
    """Parse AIRI metadata only at the start of an attributed historical pair."""
    role, text = user
    clock = CLOCK.match(text)
    minute = None
    if clock:
        try:
            elapsed = datetime.fromisoformat(clock[1]) - datetime(1970, 1, 1)
            minute = elapsed // timedelta(minutes=1)
        except ValueError:
            pass
        text = text[clock.end():]
    position = value = clip = fields = None
    if notice:
        clip = fingerprint(salt, "clip", game + "\0" + notice[1])
        fields = notice.groups()[1:]
    elif airi:
        # A player's own text does not establish a playback position.
        value = fingerprint(salt, "text", text)
    else:
        mark = (PLAYER if role == "u" else ASIDE).fullmatch(text)
        if mark:
            fields = mark.groups()
    if fields:
        minutes, seconds, millis, quote = fields
        if minutes:
            position = (int(minutes) * 60 + int(seconds)) * 1000 + int(millis or 0)
        value = fingerprint(salt, "text", quote)
    return dict(role=role, userHash=fingerprint(salt, "text", user[1]),
                questionHash=value if role == "u" else None,
                title=value if role == "n" else None, answerHash=answer,
                minute=minute, position=position, clip=clip)


def read_history(packet, salt, count, game=""):
    messages = (packet or {}).get("messages")
    if not messages or messages[-1].get("role") != "user":
        return None, None, False
    trail, pairs = [], []
    pending, complete = None, True
    prior = iter(enumerate(messages[:-1]))
    for index, message in prior:
        if pending is None:
            raw = airi_pair(message, messages[index + 1])
            if raw:
                user, line, notice = raw
                digest = fingerprint(salt, "text", line)
                pair = citation(salt, user, digest, airi=True, notice=notice, game=game)
                trail.extend([(user[0], pair["userHash"]), ("a", digest)])
                pairs.append(pair)
                next(prior)
                continue
        pair = quoted(message)
        if pair:
            role, value = pair
            digest = fingerprint(salt, "text", value)
            trail.append((role, digest))
            if role == "a" and pending:
                pairs.append(citation(salt, pending, digest))
                pending = None
                continue
            if role != "a" and pending is None:
                pending = pair
                continue
        elif message.get("role") == "system" and pending is None:
            continue
        # Never pair across a malformed, extra or missing message.
        pending, complete = None, False
    if type(count) is int and count >= 0 and count != len(pairs):
        complete = False
    return trail, pairs, complete and pending is None


def history(packet, salt):
    return read_history(packet, salt, None)[0]


def stamp(meta, field):
    start, offset = meta.get("time"), meta.get(field)
    if type(start) is int and type(offset) is int and offset >= 0:
        return start + offset


def delivered(row):
    d = row["delivery"]
    return d["confirmed"] or d["audioFinished"]


def earlier(answer, question):
    # Runs can overlap or be reordered in an archive. An unrelated future
    # answer must never be counted as a hit from an old viewing.
    same = answer["run"] == question["run"]
    if same and answer["sequence"] >= question["sequence"]:
        return False
    if answer["visibleAt"] is None or question["sentAt"] is None:
        return same
    return answer["visibleAt"] < question["sentAt"]


def reference(row):
    if row is not None:
        return {k: row[k] for k in ("case", "run", "sequence")}


def compare(row, previous, by_text):
    trail = row["trail"]
    replies = [digest for role, digest in (trail or []) if role == "a"]
    last = replies[-1] if replies else None
    expected = previous["textHash"] if previous else None
    if trail is None:
        status = "noPacket"
    elif previous is None:
        status = "noPrior"
    elif not expected:
        status = "priorUnavailable"
    elif not last:
        status = "noAssistant"
    elif expected == last:
        status = "match"
    elif expected in replies:
        status = "earlierOnly"
    else:
        status = "missing"

    old, local = [], []
    for hit in by_text.get(last, ()):
        if earlier(hit, row):
            (old if hit["segment"] != row["segment"] else local).append(hit)
    same_clip = [r for r in old if row["clip"] and r["clip"] == row["clip"]]
    # A repeated direct read is common across multiple viewings. Name an old
    # conflict only if the latest known local answer is actually different.
    conflict = bool(same_clip and expected and expected != last and not local)
    closest = max(same_clip or old, default=None,
                  key=lambda x: (x["visibleAt"] or 0, x["sequence"], x["case"]))
    return dict(**reference(row), previous=reference(previous), status=status,
                expectedHash=expected, lastHash=last, old=reference(closest),
                oldSameClip=bool(same_clip), oldConflict=conflict,
                localHit=bool(local), history=None if trail is None else
                [[role, digest[:16]] for role, digest in trail])


def candidates(row, pair, by_text):
    # A previous notice supplies a title, a manual turn its exact question.
    # Both must also agree on clip, media millisecond, role and visible answer.
    if pair["clip"] and pair["clip"] != row["clip"]:
        return
    if row["clip"] and pair["position"] is not None and row["sentAt"] is not None:
        notice = pair["role"] == "n"
        for hit in by_text.get(pair["answerHash"], ()):
            if (hit["clip"] == row["clip"] and hit["positionMs"] == pair["position"]
                    and hit["auto"] == notice and hit["delivery"]["confirmed"]
                    and hit["visibleAt"] is not None and earlier(hit, row)
                    and (hit["title"] == pair["title"] if notice else hit["question"] == pair["questionHash"])):
                yield hit


def clock_offset(rows, by_text):
    # Android formats the history clock in local minutes, ZIP times are epoch
    # milliseconds. Calibrate only from distinct unambiguous same-run receipts.
    anchors, offsets = set(), set()
    for row in rows:
        for pair in row.get("pairs") or ():
            hits = list(candidates(row, pair, by_text))
            if len(hits) == 1 and hits[0]["run"] == row["run"] and pair["minute"] is not None:
                anchors.add(hits[0]["case"])
                offsets.add(pair["minute"] - hits[0]["visibleAt"] // 60000)
    if len(anchors) >= 2 and len(offsets) == 1:
        offset = offsets.pop()
        if abs(offset) <= 14 * 60:
            return offset


def resolve(row, pair, by_text, offset):
    source = before = None
    origin = "unknown"
    if pair["minute"] is not None and offset is not None:
        minute = pair["minute"] - offset
        if row["start"] is not None and minute != row["start"] // 60000:
            before = minute < row["start"] // 60000
        hits = [r for r in candidates(row, pair, by_text) if r["visibleAt"] // 60000 == minute]
        if len(hits) == 1:
            hit = hits[0]
            if hit["run"] == row["run"]:
                source, origin = hit, "same"
            elif row["start"] is not None and hit["visibleAt"] < row["start"]:
                source, origin = hit, "older"
    return dict(role=pair["role"], userHash=pair["userHash"],
                questionHash=pair["questionHash"], answerHash=pair["answerHash"],
                origin=origin, source=reference(source), beforeRun=before,
                sameSegment=source["segment"] == row["segment"] if source else None)


def variants(row, anchor, ordered, by_question):
    """Different answers in the export and in this packet are separate facts."""
    if not anchor or anchor["auto"] or not anchor["question"]:
        return None
    question, answer = anchor["question"], anchor.get("textHash")
    matched = [p for p in ordered or () if p["questionHash"] == question]
    complete = row["complete"] and all(p["questionHash"] or p["role"] == "n" for p in ordered or ())
    older = included = None
    if answer and row["clip"] and row["start"] is not None:
        other = [r for r in by_question[row["clip"], question] if r["run"] != row["run"]]
        older = any(r["visibleAt"] is not None and r["visibleAt"] < row["start"]
                    and r["textHash"] and r["textHash"] != answer for r in other)
        if not older and any(r["visibleAt"] is None or
                             (r["visibleAt"] < row["start"] and not r["textHash"]) for r in other):
            older = None
        distinct = [p for p in matched if p["answerHash"] != answer]
        if any(p["origin"] == "older" for p in distinct):
            included = True
        elif complete and not any(p["origin"] == "unknown" for p in distinct):
            included = False
    return dict(questionHash=question, answerHash=answer, olderDifferent=older, includedDifferent=included,
                occurrences=len(matched) if complete else None,
                answers=len({p["answerHash"] for p in matched}) if complete else None)


def request_detail(row, previous, by_text, by_question, offset):
    ordered = None if row["pairs"] is None else [resolve(row, p, by_text, offset) for p in row["pairs"]]
    kind = "auto" if row["auto"] else {"FOLLOW_UP": "followUp", "unknown": "unknown"}.get(row["intent"], "first")
    return dict(**reference(row), kind=kind, previous=reference(previous), complete=row["complete"],
                ordered=ordered, current=variants(row, row, ordered, by_question),
                prior=variants(row, previous, ordered, by_question))


def audit(source, expected=None, *, requests=None):
    rows = cases(source, expected)
    if not rows:
        raise ValueError("no watch cases")
    salt = rows[0]["sourceSha256"]
    indexed = {r["case"]: r for r in rows}
    by_text, by_question = defaultdict(list), defaultdict(list)
    starts = {}
    with source.open("rb") as file:
        # Bind both passes to the same ZIP even if a newer export replaced it.
        sha = hashlib.sha256()
        for chunk in iter(lambda: file.read(1024 * 1024), b""):
            sha.update(chunk)
        if sha.hexdigest() != salt:
            raise ValueError("changed archive")
        for meta, turn, packet, _, _ in records_from(file):
            run = fingerprint(salt, "run", meta["journey"])
            if run not in starts or meta["sequence"] < starts[run][0]:
                now = meta.get("time")
                starts[run] = (meta["sequence"], now if type(now) is int else None)
            row = indexed.get(fingerprint(salt, "case", meta["id"]))
            if row is None:
                continue
            if delivered(row):
                d = row["delivery"]
                row["visibleAt"] = stamp(meta, "shown" if d["confirmed"] else "ended")
                row["textHash"] = (d["line"] or {}).get("hash")
                if row["textHash"]:
                    by_text[row["textHash"]].append(row)
                if not row["auto"] and row["question"]:
                    by_question[row["clip"], row["question"]].append(row)
            if row["request"]["sent"]:
                row["trail"], row["pairs"], row["complete"] = read_history(
                    packet, salt, meta.get("history"), turn.get("game", ""))
                row["sentAt"] = stamp(meta, "sent")

    # Segment identity is supplied by watch_cases.connect, including gaps,
    # rewinds, source changes and recording boundaries.
    for row in rows:
        row["segment"] = row["case"] if row["boundary"] else indexed[row["previous"]]["segment"]
        row["start"] = starts[row["run"]][1]
    offset = clock_offset(rows, by_text)
    details = []
    prior = []
    for row in rows:
        if row["boundary"]:
            prior.clear()
        if "trail" in row:
            previous = next((r for r in reversed(prior) if earlier(r, row)), None)
            if row["intent"] == "FOLLOW_UP":
                details.append(compare(row, previous, by_text))
            if requests is not None:
                requests.append(request_detail(row, previous, by_text, by_question, offset))
        if delivered(row):
            prior.append(row)
    return salt, details


def summary(salt, details):
    def stats(group):
        return dict(sentFollowUps=len(group), status=Counter(r["status"] for r in group),
                    oldSameClip=sum(r["oldSameClip"] for r in group),
                    oldConflict=sum(r["oldConflict"] for r in group))

    groups = defaultdict(list)
    for row in details:
        groups[row["run"]].append(row)
    return dict(sourceSha256=salt, **stats(details),
                runs=[dict(run=run, **stats(group)) for run, group in groups.items()])


def request_summary(requests):
    def variants_for(group, key):
        checks = [r[key] for r in group if r[key] is not None]
        result = dict(questions=len(checks), multipleAnswers=sum((c["answers"] or 0) > 1 for c in checks))
        for field in ("olderDifferent", "includedDifferent"):
            result[field] = sum(c[field] is True for c in checks)
            result[field + "Unknown"] = sum(c[field] is None for c in checks)
        return result

    def stats(group):
        pairs = [p for r in group for p in r["ordered"] or ()]
        return dict(sent=len(group), complete=sum(r["complete"] for r in group),
                    pairs=len(pairs), origin=Counter(p["origin"] for p in pairs),
                    beforeRun=sum(p["beforeRun"] is True for p in pairs),
                    olderRequests=sum(any(p["origin"] == "older" for p in r["ordered"] or ()) for r in group),
                    previousLast=sum(1 for r in group if r["previous"] and r["complete"] and r["ordered"]
                                     and r["ordered"][-1]["source"] == r["previous"]),
                    current=variants_for(group, "current"), prior=variants_for(group, "prior"))

    def groups(rows):
        buckets = {"first": [], "followUp": [], "auto": []}
        for row in rows:
            buckets.setdefault(row["kind"], []).append(row)
        return {kind: stats(group) for kind, group in buckets.items()}

    runs = defaultdict(list)
    for row in requests:
        runs[row["run"]].append(row)
    return dict(**groups(requests), runs=[dict(run=k, **groups(v)) for k, v in runs.items()])


class Parser(argparse.ArgumentParser):
    def error(self, message):
        self.exit(2, "Check archive, optional digest and unused output filenames.\n")


def main():
    parser = Parser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("archive", type=Path)
    parser.add_argument("--details", type=Path, required=True, help="new anonymous JSONL file")
    parser.add_argument("--requests", type=Path, help="new anonymous JSONL file for all sent watch turns")
    parser.add_argument("--sha256", help="require this exact archive digest")
    args = parser.parse_args()
    try:
        if args.requests and (args.requests.exists() or not args.requests.parent.is_dir()
                              or args.requests.resolve() == args.details.resolve()):
            raise ValueError("output collision")
        requests = []
        salt, details = audit(args.archive, args.sha256, requests=requests)
        report = summary(salt, details)
        report["requests"] = request_summary(requests)
        write(args.details, details)
        if args.requests:
            write(args.requests, requests)
        print(json.dumps(report, sort_keys=True))
    except Exception:
        # ZIP errors, malformed packet data and filesystem exceptions can be private.
        parser.error("")


if __name__ == "__main__":
    main()
