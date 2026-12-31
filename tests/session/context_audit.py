"""Trace evidence before the model answered. Read synthetic benchmark files locally only."""
import argparse
from collections import Counter
import json
from pathlib import Path
import re
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "guides"))
import bank_check


def sources(request, question):
    """Inspect only the messages on the wire. Never count the rubric, output or a search query."""
    messages = request["messages"]
    latest = max(i for i, m in enumerate(messages) if m["role"] == "user")
    parts = []
    images = 0
    for i, message in enumerate(messages):
        role, value = message["role"], message.get("content")
        if role == "system" or message.get("tool_calls") or not value:
            continue
        if isinstance(value, list):
            images += sum(p.get("type") == "image_url" for p in value)
            value = "\n".join(p["text"] for p in value if p.get("type") == "text")
        if i == latest:
            # AIRI places the latest question next to the runtime context. Keep
            # the question separate even when an old quote repeats the same text.
            text, marker, tail = value.partition("[Context]")
            if marker and question and tail.rstrip().endswith(question):
                text, tail = question, tail.rstrip()[:-len(question)]
                tail = re.sub(r"\n\s*\[\d{4}-\d\d-\d\d \d\d:\d\d\]\s*$", "", tail)
            scene, _, pages = tail.partition("\n上次查的题和网页摘录")
            if not pages:
                scene, _, pages = scene.partition("\n上一问查到的网页摘录")
            if pages:
                # The new envelope includes the previous question. It cannot
                # establish an answer, even if an option contains the fact.
                payload = pages.partition("\n")[2].strip()
                try:
                    parsed = json.loads(payload)
                    pages = "\n".join(parsed["excerpts"] if isinstance(parsed, dict) else parsed)
                except (ValueError, KeyError, TypeError):
                    pages = ""
            parts.extend([("scene", scene), ("pages", pages), ("current", text)])
        elif role == "tool":
            parts.append(("tool", value))
        elif role == "assistant":
            parts.append(("jingy", value))
        elif role == "user":
            parts.append(("history", value))
    return parts, images


def inspect_turn(key, packets, question, required, forbidden=(), guide=False):
    frames = []
    for packet in packets:
        parts, images = sources(packet, question)
        hits, leaks = [], []
        for anchor in required:
            if guide:
                origins = []
                for k, text in parts:
                    if k not in ("tool", "pages"):
                        continue
                    body = re.sub(r"(?m)^搜索 .*? · [^\n]+$|https?://\S+", "", text)
                    if not bank_check.missed_groups(bank_check.normalized(body), [anchor]):
                        origins.append(k)
            else:
                origins = [k for k, text in parts if anchor in text]
            hits.append(sorted(set(origins)))
        for term in forbidden:
            if any(term in text for _, text in parts):
                leaks.append(term)
        frames.append(dict(images=images, hits=hits, leaks=leaks,
                           question_seen=any(k == "current" and question in v for k, v in parts)))
    complete = [i + 1 for i, frame in enumerate(frames) if all(frame["hits"])]
    if not frames:
        state = "no_packet"
    elif any(f["leaks"] for f in frames):
        state = "unexpected_text"
    elif not required:
        state = "unannotated"
    elif not complete:
        state = "no_exact_match"
    elif complete[-1] < len(frames):
        state = "dropped"
    elif complete[0] == 1:
        state = "initial"
    else:
        state = "later"
    return dict(id=key, state=state, anchors=required, calls=frames)


def audit(rows, trace_dir=None):
    bank = bank_check.read_bank(Path(bank_check.__file__).parent / "bank") if trace_dir else None
    for row in rows:
        if trace_dir:
            item = bank[row["id"]]
            turn = row["turn"]
            key = f"{row['id']}.{turn}"
            paths = [trace_dir / f"{key}.{n + 1}.json" for n in range(row["requests"])]
            packets = [json.loads(path.read_text("utf-8")) for path in paths]
            question = item["q" if turn == 1 else "follow"]
            result = inspect_turn(key, packets, question, item["must" if turn == 1 else "then"], guide=True)
            result["answer_match"] = bank_check.judge(item, turn, row)["hit"]
        else:
            oracle = row.get("oracle", {})
            packets = [c["request"] for c in row["calls"]]
            result = inspect_turn(row["id"], packets, row["input"]["question"],
                                  oracle.get("has", []), oracle.get("lacks", []))
        yield result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("results", type=Path)
    parser.add_argument("--guide-traces", type=Path)
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()
    rows = [json.loads(s) for s in args.results.read_text("utf-8").splitlines() if s.strip()]
    results = list(audit(rows, args.guide_traces))
    if not results or len(set(r["id"] for r in results)) != len(results):
        parser.error("expected nonempty trace with unique turns")
    with args.out.open("x", encoding="utf-8") as output:
        for row in results:
            print(json.dumps(row, ensure_ascii=False), file=output)
    print(json.dumps(Counter(row["state"] for row in results)))
    if any(row["state"] == "unexpected_text" for row in results):
        raise SystemExit(1)


if __name__ == "__main__":
    main()
