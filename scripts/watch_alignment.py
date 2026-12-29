"""Check sent FOLLOW_UP history against visible answers in one cumulative ZIP.

python -B scripts/watch_alignment.py rounds.zip --details alignment.jsonl

All hashes use the exact ZIP salt of watch_cases. History preserves recognized
quotes in request order as [role, short fingerprint]. User turns are "u", user
notices "n", assistant replies "a". Only "a" participates in answer matching.
Repeated words establish a text match, not which copy a model relied on.
"""
import argparse
from collections import Counter, defaultdict
import hashlib
import json
from pathlib import Path

from watch_cases import cases, fingerprint, write
from watch_library import records_from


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


def history(packet, salt):
    messages = (packet or {}).get("messages")
    if not messages or messages[-1].get("role") != "user":
        return None
    trail = []
    for message in messages[:-1]:
        pair = quoted(message)
        if pair:
            role, value = pair
            trail.append((role, fingerprint(salt, "text", value)))
    return trail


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


def audit(source, expected=None):
    rows = cases(source, expected)
    if not rows:
        raise ValueError("no watch cases")
    salt = rows[0]["sourceSha256"]
    indexed = {r["case"]: r for r in rows}
    by_text = defaultdict(list)
    with source.open("rb") as file:
        # Bind both passes to the same ZIP even if a newer export replaced it.
        sha = hashlib.sha256()
        for chunk in iter(lambda: file.read(1024 * 1024), b""):
            sha.update(chunk)
        if sha.hexdigest() != salt:
            raise ValueError("changed archive")
        for meta, _, packet, _, _ in records_from(file):
            row = indexed.get(fingerprint(salt, "case", meta["id"]))
            if row is None:
                continue
            if delivered(row):
                d = row["delivery"]
                row["visibleAt"] = stamp(meta, "shown" if d["confirmed"] else "ended")
                row["textHash"] = (d["line"] or {}).get("hash")
                if row["textHash"]:
                    by_text[row["textHash"]].append(row)
            if row["intent"] == "FOLLOW_UP" and row["request"]["sent"]:
                row["trail"] = history(packet, salt)
                row["sentAt"] = stamp(meta, "sent")

    # Segment identity is supplied by watch_cases.connect, including gaps,
    # rewinds, source changes and recording boundaries.
    for row in rows:
        row["segment"] = row["case"] if row["boundary"] else indexed[row["previous"]]["segment"]
    details = []
    prior = []
    for row in rows:
        if row["boundary"]:
            prior.clear()
        if "trail" in row:
            previous = next((r for r in reversed(prior) if earlier(r, row)), None)
            details.append(compare(row, previous, by_text))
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


class Parser(argparse.ArgumentParser):
    def error(self, message):
        self.exit(2, "Check archive, optional digest and unused details filename.\n")


def main():
    parser = Parser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("archive", type=Path)
    parser.add_argument("--details", type=Path, required=True, help="new anonymous JSONL file")
    parser.add_argument("--sha256", help="require this exact archive digest")
    args = parser.parse_args()
    try:
        salt, details = audit(args.archive, args.sha256)
        write(args.details, details)
        print(json.dumps(summary(salt, details), sort_keys=True))
    except Exception:
        # ZIP errors, malformed packet data and filesystem exceptions can be private.
        parser.error("")


if __name__ == "__main__":
    main()
