"""Build one private, deduplicated watch index from cumulative Android exports.

python -B scripts/watch_library.py first.zip later.zip --index library.jsonl

Reuse the same private salt file and fold count when rebuilding with more ZIPs.
Hold out a whole fold, excluding null folds on both sides.
"""
import argparse
from collections import Counter, defaultdict
import hashlib
from io import BytesIO
import json
import os
from pathlib import Path
from zipfile import ZipFile

from journey import packed
from watch_cases import STAMP, connect, fingerprint, freeze, write


class Conflict(ValueError):
    """Only constant, non-sensitive diagnostics may be printed."""


def unique_keys(pairs):
    obj = dict(pairs)
    if len(obj) != len(pairs):
        raise Conflict("conflict: repeated JSON key")
    return obj


def unpack(data):
    # Compare the full record, including fields omitted by the private index.
    # ZIP timestamps, compression and JSON object key order can vary on repack.
    with ZipFile(BytesIO(data)) as z:
        def read(name, limit):
            return json.loads(packed(z, name, limit), object_pairs_hook=unique_keys)

        meta = read("meta.json", 16384)
        parts = (("preview", "turn.json", 262144), ("full", "request.json", 6*1024*1024),
                 ("hasAnswer", "answer.json", 524288))
        if any(type(meta[flag]) is not bool for flag, _, _ in parts):
            raise ValueError("invalid flags")
        expected = ["meta.json"] + [name for flag, name, _ in parts if meta[flag]]
        if sorted(z.namelist()) != sorted(expected):
            raise Conflict("conflict: ambiguous or missing turn members")
        record = [meta] + [read(name, limit) if meta[flag] else None for flag, name, limit in parts]
        body = json.dumps(record, sort_keys=True, separators=(",", ":"), allow_nan=False)
        return record, hashlib.sha256(body.encode()).digest()


def records_from(file):
    with ZipFile(file) as outer:
        names = outer.namelist()
        if len(names) != len(set(names)):
            raise Conflict("conflict: duplicate turn in one archive")
        for name in names:
            (meta, turn, packet, answer), digest = unpack(packed(outer, name, 8*1024*1024))
            seq = meta["sequence"]
            if (type(seq) is not int or seq < 1 or not meta["id"] or not meta["journey"]
                    or name != meta["id"] + ".zip"):
                raise Conflict("conflict: invalid record identity")
            yield meta, turn or {}, packet, answer, digest


def library(paths, salt, folds):
    groups, starts, turns = defaultdict(dict), {}, {}
    archives = set()
    appearances = 0
    for path in paths:
        with path.open("rb") as file:
            h = hashlib.sha256()
            for chunk in iter(lambda: file.read(1024 * 1024), b""):
                h.update(chunk)
            source = h.hexdigest()
            if source in archives:
                continue
            archives.add(source)
            for meta, turn, packet, answer, digest in records_from(file):
                appearances += 1
                run = fingerprint(salt, "run", meta["journey"])
                seq = meta["sequence"]
                case = fingerprint(salt, "case", meta["id"])
                records = groups[run]
                if case in turns:
                    slot, prior, sources = turns[case]
                    if slot != (run, seq):
                        raise Conflict("conflict: turn belongs to different runs or sequences")
                    if prior != digest:
                        raise Conflict("conflict: different content for the same turn")
                    sources.add(source)
                    continue
                if seq in records:
                    raise Conflict("conflict: different turns share a run and sequence")
                turns[case] = ((run, seq), digest, {source})
                now, serial = meta.get("time"), meta.get("rollingOrder")
                if not records or seq < starts[run][0]:
                    starts[run] = (seq, now if type(now) is int else float("inf"),
                                   serial if type(serial) is int else float("inf"), run)
                row = freeze(salt, meta, turn, packet, answer)
                if row:
                    # Media identity is independent of recording and viewing mode.
                    stamp = STAMP.fullmatch(turn.get("seen", "")) or STAMP.fullmatch(turn.get("context", ""))
                    video = fingerprint(salt, "video", stamp[1]) if stamp else None
                    row.update(run=run, sourceSha256=None, video=video,
                               fold=int(video, 16) % folds if video else None)
                # Even non-watch records are needed to distinguish gaps and cuts.
                records[seq] = (now, meta["kind"] == "语音", row)

    rows = []
    for run in sorted(groups, key=lambda key: starts[key][1:]):
        rows.extend(connect(groups[run]))
    for row in rows:
        row["sourceSha256"] = sorted(turns[row["case"]][2])
    counts = Counter(row["fold"] for row in rows)
    stats = dict(archives=len(archives), appearances=appearances, turns=len(turns),
                 duplicates=appearances-len(turns), cases=len(rows), runs=len({r["run"] for r in rows}),
                 segments=sum(bool(r["boundary"]) for r in rows),
                 videos=len({r["video"] for r in rows if r["video"]}),
                 folds=[counts[i] for i in range(folds)], unassigned=counts[None])
    return rows, stats


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("archives", type=Path, nargs="+")
    parser.add_argument("--index", type=Path, required=True, help="new JSONL file")
    parser.add_argument("--salt-file", type=Path, help="default .watch-library.salt beside the index")
    parser.add_argument("--folds", type=int, default=5, help="number of video groups, default 5")
    args = parser.parse_args()
    if not 2 <= args.folds <= 100:
        parser.error("choose 2 to 100 folds")
    try:
        path = args.salt_file or args.index.with_name(".watch-library.salt")
        if args.index.exists() or args.index.resolve() == path.resolve():
            parser.error("provide a separate, unused index filename")
        new = not path.exists()
        if new:
            salt = os.urandom(32)
        else:
            with path.open("rb") as file:
                salt = file.read(33)
            if len(salt) != 32:
                parser.error("invalid private salt file")
        rows, stats = library(args.archives, salt.hex(), args.folds)
        if not rows:
            parser.error("no watch turns")
        if new:
            fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
            with os.fdopen(fd, "wb") as file:
                file.write(salt)
        write(args.index, rows)
    except Conflict as error:
        parser.error(str(error))
    except Exception:
        # Never expose filenames, JSON text or raw identifiers on an error path.
        parser.error("check archives, private salt and unused output path")
    print(json.dumps(stats))


if __name__ == "__main__":
    main()
