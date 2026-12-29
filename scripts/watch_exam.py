"""Draw a reproducible, local blind review plan from a complete watch_library index.

python -B scripts/watch_exam.py draw library.jsonl --out exam --count 24 --fold 2 --seed 7
python -B scripts/watch_exam.py join exam/private/key.json grades.jsonl --out rated.jsonl

Only review/ is blind. Resolve its slots locally through private/key.json and
the same library. Show through the focus turn before marking, later turns only
afterwards. Never export text, images, archive names or earlier scores to review/.
Indices in focus and quoteLinks start at one. A link means the original source
row was located. Check its audioFinished flag before treating a line as heard.
Supply library ratings to draw with --ratings. Single-ZIP identifiers use another
salt and cannot be safely joined. Scores follow watch_cases (0..2 or null).
"""
import argparse
from collections import Counter, defaultdict
import hashlib
import json
from pathlib import Path
import re

from journey import WATCH_INTENTS, WATCH_TRIGGERS
from watch_cases import SCORES, scores, write
from watch_library import unique_keys


BOUNDARIES = {"start", "gap", "switch", "opening", "rewind", "jump", "clock", "other", "unknown"}
HASH = re.compile("[0-9a-f]{64}")
EVIDENCE = ("bullet", "comment", "support", "neighbors", "chorus", "forum",
            "leadIn", "target", "subtitle", "tags")


def check(ok):
    if not ok:
        raise ValueError("invalid watch record")


def lines(path):
    with path.open(encoding="utf-8-sig") as file:
        for line in file:
            yield json.loads(line, object_pairs_hook=unique_keys)


def identity(row):
    check(HASH.fullmatch(row["case"]) and HASH.fullmatch(row["run"]))
    sources = row["sourceSha256"]
    check(isinstance(sources, list) and sources and sources == sorted(set(sources))
          and all(HASH.fullmatch(h) for h in sources))


def segments(rows):
    """Rebuild only explicit, reciprocal links. Mic-only records may skip a sequence."""
    runs, videos = defaultdict(dict), {}
    for row in rows.values():
        identity(row)
        seq, run = row["sequence"], runs[row["run"]]
        check(type(seq) is int and seq > 0 and seq not in run)
        run[seq] = row
        check(row["intent"] in (*WATCH_INTENTS, "unknown") and
              row["trigger"] in (*WATCH_TRIGGERS, "unknown"))
        video, fold = row["video"], row["fold"]
        if video is None:
            check(fold is None)
        else:
            check(HASH.fullmatch(video) and HASH.fullmatch(row["clip"]) and
                  type(fold) is int and 0 <= fold < 100 and videos.setdefault(video, fold) == fold)
    for run in runs.values():
        segment = []
        for seq in sorted(run):
            row = run[seq]
            if row["boundary"] is not None:
                check(row["boundary"] in BOUNDARIES and row["previous"] is None)
                if segment:
                    check(segment[-1]["next"] is None)
                    yield segment, row["boundary"]
                segment = []
            else:
                check(segment and row["previous"] == segment[-1]["case"] and
                      segment[-1]["next"] == row["case"] and row["video"] and
                      row["video"] == segment[-1]["video"] and row["clip"] == segment[-1]["clip"])
            segment.append(row)
        check(segment[-1]["next"] is None)
        yield segment, "end"


def chains(segment):
    """A follow-up includes its predecessor and every turn back to the quoted line.
    Merge overlapping spans, including consecutive questions after an answer.
    """
    positions = {r["case"]: i for i, r in enumerate(segment)}
    spans = []
    for i, row in enumerate(segment):
        start = i
        if row["intent"] == "FOLLOW_UP":
            prior = row["follow"]["prior"]
            start = max(0, i - 1) if prior is None else positions[prior]
            if prior is not None:
                check(start < i and HASH.fullmatch(segment[start]["delivery"]["quote"]))
        while spans and spans[-1][1] >= start:
            start = min(start, spans.pop()[0])
        spans.append((start, i))
    return spans


def classes(row, index, span):
    req, reply, delivery = row["request"], row["reply"], row["delivery"]
    evidence = []
    # A prepared but cancelled prompt and a candidate are not sent evidence.
    if req["sent"]:
        fields = req["sentFields"]
        if fields is None:
            evidence.append("bodyUnavailable")
        else:
            evidence.extend(k for k in EVIDENCE if fields.get(k))
        if req["sentFrames"]:
            evidence.append("frames")
        if req["sentNotesRedacted"]:
            evidence.append("notesRedacted")
    if delivery["quote"]:
        evidence.append("quoteFinished" if delivery["audioFinished"] else "quoteUnverified")
    if row["candidates"].get("recalled"):
        evidence.append("recalledCandidate")

    if delivery["unavailable"]:
        outcome = "quoteUnavailable"
    elif delivery["quiet"] or delivery["expressionOnly"]:
        outcome = "quiet"
    elif delivery["audioStarted"] and not delivery["audioFinished"]:
        outcome = "audioIncomplete"
    elif delivery["readback"]:
        outcome = "readback"
    elif delivery["confirmed"] or delivery["audioStarted"]:
        outcome = "delivered"
    elif req["sent"] and not reply["received"]:
        outcome = "noReply"
    elif req["sent"]:
        outcome = "notShown"
    else:
        outcome = "notSent"
    # Observable recording problems only. Silence or no upload can be deliberate.
    failure = outcome in ("quoteUnavailable", "audioIncomplete", "noReply", "notShown")
    link = "none"
    if row["intent"] == "FOLLOW_UP":
        follow = row["follow"]
        link = ("noAnchor" if follow["prior"] is None else
                "matched" if follow["sameSpokenQuote"] is True else
                "different" if follow["sameSpokenQuote"] is False else "unverified")
    a, b = span
    role = "single" if a == b else "first" if index == a else "last" if index == b else "middle"
    if row["previous"]:
        context = "both" if row["next"] else "before"
    else:
        context = "after" if row["next"] else "isolated"
    return dict(fold=str(row["fold"]), intent=row["intent"], trigger=row["trigger"],
                evidence=evidence or ["none"], outcome=outcome, failure="yes" if failure else "no",
                quote=link, role=role, context=context, boundary=row["boundary"] or "inside")


def checked_marks(mark):
    check(set(mark) == set(SCORES))
    for score in mark.values():
        check(score is None or type(score) is int and 0 <= score <= 2)
    return mark


def ratings(rows, path):
    prior = {}
    for row in rows.values():
        if "rating" in row:
            prior[row["case"]] = checked_marks(row["rating"])
    if path:
        for entry in lines(path):
            identity(entry)
            case = entry["case"]
            row = rows[case]
            # A later cumulative export can add another source for the same turn.
            check(case not in prior and set(entry) == set(scores(row)) and entry["run"] == row["run"]
                  and set(entry["sourceSha256"]) <= set(row["sourceSha256"]))
            prior[case] = checked_marks({k: entry[k] for k in SCORES})
    return prior


def counts(pool):
    totals = defaultdict(Counter)
    for item in pool:
        for key, values in item["labels"].items():
            totals[key].update(values if isinstance(values, list) else [values])
    return dict(n=len(pool), **{k: len({item[k] for item in pool})
                                for k in ("video", "run", "segment", "chain")}, strata=dict(totals))


def rank(seed, value):
    return hashlib.sha256(f"{seed}/{value}".encode()).hexdigest()


def select(pool, count, seed):
    # Diminishing returns favor new strata. Prefer intact independent chains
    # before picking another focus from a chain that is already represented.
    weights = dict(video=8, run=2, segment=2, fold=6, intent=7, trigger=5, outcome=5,
                   failure=4, evidence=3, quote=5, role=3, context=3, boundary=2)
    seen, chosen, used = Counter(), [], set()
    features = {}
    for case, item in pool.items():
        features[case] = [(key, label) for key, value in item["labels"].items()
                          for label in (value if isinstance(value, list) else [value])]
        features[case].extend((k, item[k]) for k in ("video", "run", "segment"))
    tie = {c: rank(seed, c) for c in pool}

    def priority(case):
        item = pool[case]
        value = sum(100 * weights[k] // (seen[k, v] + 1) for k, v in features[case])
        labels = item["labels"]
        if labels["failure"] == "yes" and not seen["failure", "yes"]:
            value += 500
        if labels["quote"] in ("matched", "different", "unverified") and not seen["quote", labels["quote"]]:
            value += 500
        return item["chain"] not in used, value, tie[case]

    for _ in range(min(count, len(pool))):
        case = max(features, key=priority)
        chosen.append(pool[case])
        used.add(pool[case]["chain"])
        seen.update(features.pop(case))
    return sorted(chosen, key=lambda item: rank(seed, "order/" + item["case"]))


def pack(item, seed):
    segment = item["rows"]
    # Include the neighboring exchange on each side without slicing its quote.
    spans, j = item["spans"], item["number"]
    start, stop = spans[max(0, j - 1)][0], spans[min(len(spans) - 1, j + 1)][1] + 1
    window = segment[start:stop]
    turns = [r["case"] for r in window]
    positions = {case: i for i, case in enumerate(turns, 1)}
    links = []
    for i, row in enumerate(window, 1):
        follow = row.get("follow")
        if follow and follow["prior"]:
            links.append([positions[follow["prior"]], i])
    focus = positions[item["case"]]
    entry = dict(turns=turns, focus=focus, quoteLinks=links,
                 left="crop" if start else segment[0]["boundary"],
                 right="crop" if stop < len(segment) else item["end"])
    code = rank(seed, json.dumps(entry, sort_keys=True))[:24]
    entry.update(id=code, rating=scores(window[focus - 1]))
    return entry


def draw(args):
    check(args.count > 0 and all(0 <= f < 100 for f in args.fold))
    rows = {}
    for row in lines(args.index):
        check(row["case"] not in rows)
        rows[row["case"]] = row
    prior = ratings(rows, args.ratings)
    pool, unassigned, outside, excluded = {}, 0, 0, 0
    for segment, end in segments(rows):
        spans = chains(segment)
        for j, (a, b) in enumerate(spans):
            for i in range(a, b + 1):
                row = segment[i]
                case, fold = row["case"], row["fold"]
                if fold is None:
                    unassigned += 1
                elif args.fold and fold not in args.fold:
                    outside += 1
                elif args.rated == "exclude" and case in prior and None not in prior[case].values():
                    excluded += 1
                else:
                    pool[case] = dict(case=case, video=row["video"], run=row["run"], rows=segment,
                                      end=end, spans=spans, number=j, segment=segment[0]["case"],
                                      chain=segment[a]["case"], labels=classes(row, i, (a, b)))
    check(pool or excluded)
    chosen = select(pool, args.count, args.seed)
    keys, tasks, blank = [], [], []
    for item in chosen:
        entry = pack(item, args.seed)
        keys.append(entry)
        if args.rated == "reuse" and item["case"] in prior:
            entry["rating"].update(prior[item["case"]])
            if None not in entry["rating"].values():
                continue
        tasks.append(dict(id=entry["id"], turns=len(entry["turns"]), focus=entry["focus"]))
        blank.append(dict(id=entry["id"], content=None, natural=None))
    check(len({k["id"] for k in keys}) == len(keys))
    report = dict(seed=args.seed, folds=sorted(set(args.fold)), requested=args.count, rated=args.rated,
                  index=len(rows), unassigned=unassigned, outside=outside, excluded=excluded,
                  eligible=counts(list(pool.values())), selected=counts(chosen),
                  toReview=len(tasks), reused=len(chosen)-len(tasks))
    args.out.mkdir(mode=0o700)
    private, review = args.out / "private", args.out / "review"
    private.mkdir(mode=0o700)
    review.mkdir(mode=0o700)
    (private / "key.json").write_text(json.dumps(keys, sort_keys=True), encoding="utf8")
    write(review / "cases.jsonl", tasks)
    write(review / "scores.jsonl", blank)
    (args.out / "summary.json").write_text(json.dumps(report, sort_keys=True, indent=2), encoding="utf8")
    return report


def join(args):
    keys = json.loads(args.key.read_text(encoding="utf-8-sig"), object_pairs_hook=unique_keys)
    turns, marks = set(), {}
    for entry in keys:
        mark, code = entry["rating"], entry["id"]
        identity(mark)
        check(set(mark) == set(scores(mark)) and mark["case"] not in turns)
        check(mark["case"] == entry["turns"][entry["focus"] - 1])
        checked_marks({k: mark[k] for k in SCORES})
        check(re.fullmatch("[0-9a-f]{24}", code) and code not in marks)
        turns.add(mark["case"])
        marks[code] = mark
    seen = set()
    for row in lines(args.grades):
        code = row.pop("id")
        mark = marks[code]
        check(code not in seen and any(mark[k] is None for k in SCORES))
        seen.add(code)
        for key, value in checked_marks(row).items():
            if value is not None:
                mark[key] = value
    check(keys)
    write(args.out, marks.values())
    return dict(cases=len(keys), complete=sum(all(m[k] is not None for k in SCORES) for m in marks.values()))


class Parser(argparse.ArgumentParser):
    def error(self, message):
        self.exit(2, "Check command, complete library, ratings and unused output location.\n")


def main():
    parser = Parser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(required=True)
    sample = sub.add_parser("draw", help="select targets and write a new local review directory")
    sample.add_argument("index", type=Path)
    sample.add_argument("--count", type=int, default=24)
    sample.add_argument("--seed", type=int, default=0)
    sample.add_argument("--fold", type=int, action="append", default=[], help="repeat to allow multiple folds")
    sample.add_argument("--ratings", type=Path)
    sample.add_argument("--rated", choices=("exclude", "reuse", "include"), default="exclude",
                        help="exclude scored targets, reuse old marks or ask for fresh blind scores")
    sample.set_defaults(action=draw)
    merge = sub.add_parser("join", help="join blind marks back to library score records")
    merge.add_argument("key", type=Path)
    merge.add_argument("grades", type=Path)
    merge.set_defaults(action=join)
    for command in (sample, merge):
        command.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()
    try:
        print(json.dumps(args.action(args), sort_keys=True))
    except Exception:
        parser.error("")


if __name__ == "__main__":
    main()
