"""Offline audit, stratified prompt export and two-turn guide evaluation."""
import argparse
import csv
import json
import math
import random
import re
import unicodedata
from collections import Counter, defaultdict
from itertools import zip_longest
from pathlib import Path
from urllib.parse import urlsplit


DIMS = ("bank", "platform", "game", "topic", "difficulty", "style")
PROMPT = ("id", "q", "follow")
FACTS = ("must", "then")
TURNS = ("first", "follow", "pair")


def records(path):
    with path.open(encoding="utf-8-sig") as stream:
        for number, line in enumerate(stream, 1):
            try:
                row = json.loads(line)
                if not isinstance(row, dict):
                    raise ValueError("expected a JSON object")
            except ValueError as exc:
                raise ValueError(f"{path}:{number}: {exc}") from exc
            yield f"{path.name}:{number}", row


def nonempty(s):
    return isinstance(s, str) and bool(s.strip())


def normalized(s):
    return unicodedata.normalize("NFKC", s).casefold().strip()


def text_key(s):
    return re.sub(r"[^\w+-]", "", normalized(s))


def page(url):
    if not nonempty(url) or re.search(r"\s", url):
        raise ValueError("invalid URL")
    parts = urlsplit(url)
    if parts.scheme not in ("http", "https") or not parts.hostname or parts.username is not None:
        raise ValueError("expected an HTTP(S) URL without credentials")
    return parts.hostname, parts.port, parts.path.rstrip("/"), parts.query


def read_bank(folder):
    items, seen = {}, {}
    paths = [folder] if folder.is_file() else sorted(folder.glob("*.jsonl"))
    for path in paths:
        if not path.stat().st_size:
            raise ValueError(f"{path}: empty bank file")
        for where, row in records(path):
            for field in (*PROMPT, *DIMS[1:], "en", "search"):
                if not nonempty(row.get(field)):
                    raise ValueError(f"{where}: missing {field}")
            if row["difficulty"] not in ("easy", "hard") or row["style"] not in ("direct", "vague"):
                raise ValueError(f"{where}: invalid difficulty or style")
            if not re.fullmatch(r"[A-Za-z0-9_-]+", row["id"]):
                raise ValueError(f"{where}: invalid id")
            if not all(re.search("[a-zA-Z]", row[k]) for k in ("en", "search")):
                raise ValueError(f"{where}: no English text in en or search")
            for key in FACTS + ("sources",):
                values = row.get(key)
                if not isinstance(values, list) or not values or not all(map(nonempty, values)):
                    raise ValueError(f"{where}: invalid {key}")
                if key in FACTS:
                    groups = [frozenset(normalized(a) for a in g.split("|")) for g in values]
                    if any("" in group for group in groups) or len(set(groups)) != len(groups):
                        raise ValueError(f"{where}: empty alternative or duplicate {key} group")
                    question = row["q" if key == "must" else "follow"]
                    if not missed_groups(normalized(question), values):
                        raise ValueError(f"{where}: repeating the question satisfies {key}")
            try:
                for url in row["sources"]:
                    page(url)
            except ValueError as exc:
                raise ValueError(f"{where}: {exc}") from exc
            if len(set(row["sources"])) != len(row["sources"]):
                raise ValueError(f"{where}: repeated source")
            for field in PROMPT:
                key = ("id", row[field]) if field == "id" else ("question", text_key(row[field]))
                if key in seen:
                    raise ValueError(f"{where}: duplicate {field} with {seen[key]}")
                seen[key] = where
            items[row["id"]] = dict(row, bank=path.stem)
    if not items:
        raise ValueError("empty bank")
    return items


def coverage(rows):
    urls = {url for row in rows for url in row["sources"]}
    cells = Counter("/".join(row[d] for d in ("bank", "difficulty", "style")) for row in rows)
    return dict(groups=len(rows), turns=2*len(rows), cells=cells,
                by={dim: Counter(r[dim] for r in rows) for dim in DIMS},
                single_source=sum(len(r["sources"]) == 1 for r in rows),
                urls=len(urls), pages=len(set(map(page, urls))),
                domains=Counter(page(url)[0] for url in sorted(urls)))


def stratify(rows, dims, rng):
    """Randomize within leaves and interleave nonempty children at each level."""
    if not dims:
        rng.shuffle(rows)
        return rows
    buckets = defaultdict(list)
    for row in rows:
        buckets[row[dims[0]]].append(row)
    children = [stratify(bucket, dims[1:], rng) for bucket in buckets.values()]
    rng.shuffle(children)
    return [row for level in zip_longest(*children) for row in level if row]


def prompt(row):
    return {key: row[key] for key in PROMPT}


def from_manifest(path, bank):
    selected = {}
    for where, row in records(path):
        ident = row.get("id")
        if not nonempty(ident) or ident not in bank or ident in selected or row != prompt(bank[ident]):
            raise ValueError(f"{where}: unknown, duplicate or changed prompt")
        selected[ident] = bank[ident]
    if not selected:
        raise ValueError("empty manifest")
    return list(selected.values())


def read_results(path, rows):
    allowed = {r["id"] for r in rows}
    results = {}
    for where, r in records(path):
        ident, turn, ms, urls = (r.get(k) for k in ("id", "turn", "ms", "urls"))
        if not nonempty(ident) or ident not in allowed or type(turn) is not int or turn not in (1, 2):
            raise ValueError(f"{where}: unknown id or invalid turn")
        if (ident, turn) in results:
            raise ValueError(f"{where}: duplicate result for {ident}, turn {turn}")
        if not nonempty(r.get("status")) or not isinstance(r.get("answer"), str):
            raise ValueError(f"{where}: invalid status or answer")
        if type(ms) not in (int, float) or not math.isfinite(ms) or ms < 0:
            raise ValueError(f"{where}: invalid ms")
        if not isinstance(urls, list) or not all(map(nonempty, urls)):
            raise ValueError(f"{where}: invalid urls")
        results[ident, turn] = r
    return results


NUMBER = r"[\d零〇一二两三四五六七八九十百千万]"
# A space may separate a number from a Chinese unit or prefix (5 处, 第 59).
# Preserve spaces between digits, signs, Latin words and punctuation.
TERM_BREAK = re.compile(rf"\s+|(?<={NUMBER})(?!{NUMBER})(?=[一-鿿])|(?<=[一-鿿])(?<!{NUMBER})(?={NUMBER})")


def contains(answer, alternative):
    # Reject 3米 inside 13米 or 1.3米, and 十 inside 十一 or 二十.
    term = normalized(alternative)
    pattern = r"\s*".join(map(re.escape, TERM_BREAK.split(term)))
    if re.match(NUMBER, term):
        pattern = rf"(?<!{NUMBER})(?<!{NUMBER}[.点])" + pattern
    elif term[0].isascii() and term[0].isalpha():
        pattern = r"(?<![a-z])" + pattern
    if re.match(NUMBER, term[-1]):
        # Price alternatives often use 两万五 or 三千五. Accept the complete
        # unit as well without matching longer amounts such as 两万五千三百.
        if re.fullmatch(rf"{NUMBER}+[万千][1-9一二两三四五六七八九]", term):
            pattern += "千?" if term[-2] == "万" else "百?"
        pattern += rf"(?!{NUMBER}|[.点]{NUMBER})"
    elif term[-1].isascii() and term[-1].isalpha():
        pattern += r"(?![a-z])"
    return bool(re.search(pattern, answer))


def missed_groups(answer, groups):
    return [i for i, group in enumerate(groups, 1)
            if not any(contains(answer, alt) for alt in group.split("|"))]


CAUTIONS = {
    "negation": r"不|没|无|别|并非|禁止|切勿|\b(no|not|never|cannot)\b",
    "conflict": r"相反|反过来|矛盾|更正|不对|而是|也可能|或者|也有说法|(?:但|不过).{0,10}(?:是|要|可以)|\bor\b",
    "stale": r"旧版|老版|过时|早期版本|以前|更新前|补丁前|原版|已改|已移除|outdated|legacy",
}


def judge(row, turn, result):
    groups = row[FACTS[turn-1]]
    out = dict(state="missing", hit=False, matched=0, required=len(groups), flags=[])
    if result is None:
        return out
    out.update(status=result["status"], ms=result["ms"], state="failed")
    answer = result["answer"].strip()
    if result["status"] != "ok" or not answer:
        return out
    # A matching slug in a reference URL is not an answer.
    answer = normalized(re.sub(r"(?i)https?://[^\s)）>\]，。！？、]+", " ", answer))
    missed = missed_groups(answer, groups)
    flags = [name for name, pattern in CAUTIONS.items() if re.search(pattern, answer)]
    if text_key(answer) and text_key(answer) in text_key(row[PROMPT[turn]]):
        flags.append("echo")
    if not result["urls"]:
        flags.append("no_source")
    else:
        try:
            if set(map(page, result["urls"])) - set(map(page, row["sources"])):
                flags.append("source_mismatch")
        except ValueError:
            flags.append("invalid_source")
    out.update(state="ok", hit=not missed, matched=len(groups)-len(missed), missed=missed, flags=flags)
    return out


def evaluate(row, results):
    ident = row["id"]
    first, follow = (judge(row, t, results.get((ident, t))) for t in (1, 2))
    if follow["state"] == "ok" and first["state"] != "ok":
        follow["flags"].append("missing_context")
    states = (first["state"], follow["state"])
    state = "missing" if "missing" in states else "failed" if "failed" in states else "ok"
    pair = dict(state=state, hit=first["hit"] and follow["hit"],
                flags=sorted(set(first["flags"] + follow["flags"])))
    if state == "ok":
        pair["ms"] = first["ms"] + follow["ms"]
    return dict(id=ident, first=first, follow=follow, pair=pair)


def metrics(entries):
    times = sorted(e["ms"] for e in entries if e["state"] == "ok")
    hits = sum(e["hit"] for e in entries)
    n = len(entries)
    return dict(planned=n, ok=len(times), failed=sum(e["state"] == "failed" for e in entries),
                missing=sum(e["state"] == "missing" for e in entries),
                hits=hits, proxy=round(hits/n, 5),
                p50_ms=times[math.ceil(len(times)*.50)-1] if times else None,
                p95_ms=times[math.ceil(len(times)*.95)-1] if times else None,
                within_10s=sum(t <= 10000 for t in times), within_20s=sum(t <= 20000 for t in times),
                flags=Counter(f for e in entries for f in e["flags"]))


def summaries(details):
    return {key: metrics([r[key] for r in details]) for key in TURNS}


def blind_csv(path, rows, results, details, seed):
    def delivered(result):
        answer = result.get("answer", "")
        progress = [p["line"] for p in result.get("progress", []) if p.get("line")]
        if not progress:
            return answer
        return "\n".join(["中途 · " + line for line in progress] + ["最终 · " + (answer or "未交付")])

    order = list(range(len(rows)))
    random.Random(seed).shuffle(order)
    with path.open("w", encoding="utf-8-sig", newline="") as stream:
        writer = csv.writer(stream)
        writer.writerow(["盲号", "首问", "回答", "追问", "续答", "首问事实", "追问事实", "承接", "理由与核查链接"])
        for number, index in enumerate(order, 1):
            row = rows[index]
            details[index]["blind"] = number
            a, b = (delivered(results.get((row["id"], t), {})) for t in (1, 2))
            cells = [row["q"], a, row["follow"], b]
            safe = ["'" + s if s.lstrip().startswith(("=", "+", "-", "@")) else s for s in cells]
            writer.writerow([number, *safe, "", "", "", ""])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bank", type=Path, default=Path(__file__).with_name("bank"))
    selection = parser.add_mutually_exclusive_group()
    selection.add_argument("--sample", type=int)
    selection.add_argument("--manifest", type=Path)
    parser.add_argument("--seed", type=int, default=20261229)
    parser.add_argument("--strata", nargs="+", choices=DIMS, default=["bank", "difficulty", "style", "game", "topic"])
    for name in ("questions", "results", "report", "blind"):
        parser.add_argument("--" + name, type=Path)
    args = parser.parse_args()
    if args.blind and not (args.results and args.report):
        parser.error("--blind needs --results and --report")
    outputs = [path.resolve() for path in (args.questions, args.report, args.blind) if path]
    inputs = {path.resolve() for path in (args.bank, args.manifest, args.results) if path}
    inputs.update(path.resolve() for path in args.bank.glob("*.jsonl"))
    if len(set(outputs)) != len(outputs) or inputs.intersection(outputs):
        parser.error("use separate paths for all outputs and inputs")
    bank = read_bank(args.bank)
    rows = list(bank.values())
    report = dict(coverage=coverage(rows), seed=args.seed)
    if args.manifest:
        rows = from_manifest(args.manifest, bank)
        report.update(selected=coverage(rows))
    elif args.sample is not None:
        if not 1 <= args.sample <= len(rows):
            parser.error(f"--sample must be 1..{len(rows)}")
        rows = stratify(rows, args.strata, random.Random(args.seed))[:args.sample]
        report.update(strata=args.strata, selected=coverage(rows))
    if args.results:
        results = read_results(args.results, rows)
        details = [evaluate(row, results) for row in rows]
        report.update(score=summaries(details), by={}, details=details)
        for dim in DIMS:
            grouped = defaultdict(list)
            for row, detail in zip(rows, details):
                grouped[row[dim]].append(detail)
            report["by"][dim] = {key: summaries(group) for key, group in grouped.items()}
        if args.blind:
            blind_csv(args.blind, rows, results, details, args.seed)
    if args.questions:
        with args.questions.open("w", encoding="utf-8") as stream:
            for row in rows:
                print(json.dumps(prompt(row), ensure_ascii=False), file=stream)
    if args.report:
        args.report.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps(report.get("score") or report.get("selected") or report["coverage"], ensure_ascii=False, indent=2))


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError) as exc:
        raise SystemExit(str(exc))
