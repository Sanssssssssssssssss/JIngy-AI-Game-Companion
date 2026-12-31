"""Trace evidence before the model answered. Read synthetic benchmark files locally only."""
import argparse
from collections import Counter
import json
from pathlib import Path
import re
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "guides"))
import bank_check


def scene_parts(text):
    """Separate fresh reactions, older evidence, game observations and the current screen."""
    for line in text.splitlines():
        start = line.find("{")
        if start < 0:
            continue
        try:
            scene = json.loads(line[start:])
        except ValueError:
            continue
        if not isinstance(scene, dict):
            continue
        video = scene.pop("一起看", {})
        if "当前" in scene:
            yield "observations", json.dumps(scene.pop("此前观察", []), ensure_ascii=False)
            yield "scene", json.dumps(scene, ensure_ascii=False)
            for name, value in video.items():
                yield name, json.dumps(value, ensure_ascii=False)
        elif "观众原文" in scene:
            yield "readback", json.dumps(scene, ensure_ascii=False)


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
                    # The player's instructions may follow the single JSON
                    # envelope. Never score those instructions as a source.
                    parsed, _ = json.JSONDecoder().raw_decode(payload)
                    pages = "\n".join(parsed["excerpts"] if isinstance(parsed, dict) else parsed)
                except (ValueError, KeyError, TypeError):
                    pages = ""
            parts.extend(list(scene_parts(scene)) or [("scene", scene)])
            parts.extend([("pages", pages), ("current", text)])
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
                    body = re.sub(r"(?m)^搜索(?: .*?|摘要) · [^\n]+$|https?://\S+", "", text)
                    if not bank_check.missed_groups(bank_check.normalized(body), [anchor]):
                        origins.append(k)
            else:
                choices = [anchor] if isinstance(anchor, str) else anchor
                origins = [k for k, text in parts if any(term in text for term in choices)]
            hits.append(sorted(set(origins)))
        for term in forbidden:
            if any(term in text for _, text in parts):
                leaks.append(term)
        frames.append(dict(images=images, hits=hits, leaks=leaks,
                           history_pairs=sum(k == "jingy" for k, _ in parts),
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


def history_gaps(parts, prior, position):
    """Match repeated prompts to the actual preceding exchanges, newest first."""
    def stored(text):
        # The native journal collapses whitespace in multi-line replies.
        return " ".join(text.split()) if text else ""

    history = Counter()
    pairs = Counter()
    for i, (kind, text) in enumerate(parts):
        if kind != "history":
            continue
        answer = parts[i + 1][1] if i + 1 < len(parts) and parts[i + 1][0] == "jingy" else ""
        try:
            stage = json.loads(answer)
            if isinstance(stage, dict):
                answer = stage.get("line", "")
        except ValueError:
            pass
        # AIRI attaches wall time. Watch sessions also prefix the media time.
        prompt = re.sub(r"^\[\d{4}-\d\d-\d\d \d\d:\d\d\] (?:【播放进度 \d{2,5}:[0-5]\d(?:\.\d{3})?】)?", "", text)
        history[stored(prompt)] += 1
        if isinstance(answer, str):
            pairs[stored(prompt), stored(answer)] += 1
    missing, mismatched, unmatched = [], [], []
    for key, prompt, reply, time in reversed(prior):
        if position is not None and time is not None and time > position:
            continue
        prompt, reply = stored(prompt), stored(reply)
        if pairs[prompt, reply]:
            pairs[prompt, reply] -= 1
            history[prompt] -= 1
        else:
            unmatched.append((key, prompt, reply))
    for key, prompt, reply in unmatched:
        if not history[prompt]:
            missing.append(key)
            continue
        if reply:
            mismatched.append(key)
        history[prompt] -= 1
    return dict(missing_prior=missing[::-1], missing_reply=mismatched[::-1])


def web_delivery(records, packets):
    """Compare the redacted native receipt to each upload bearing the same xsAI call ID."""
    deliveries = []
    for receipt in records:
        after = receipt["after_request"]
        raw = receipt["result"]
        sent = []
        for number, packet in enumerate(packets[after:], after + 1):
            for msg in packet["messages"]:
                if msg["role"] != "tool" or msg.get("tool_call_id") != receipt["id"]:
                    continue
                text = msg.get("content") or ""
                if text == raw:
                    state = "exact"
                elif "…中段已省略…" in text or "…旧摘录略…" in text:
                    state = "shortened"
                elif text == "内容与上次完全相同，可直接沿用上次结果。":
                    state = "duplicate_notice"
                else:
                    state = "changed"
                sent.append(dict(request=number, state=state, chars=len(text)))
        attempts = receipt["attempts"]
        deliveries.append(dict(id=receipt["id"], name=receipt["name"], after_request=after,
                               attempts=attempts, result_chars=len(raw),
                               status=attempts[-1]["status"] if attempts else "no_attempt",
                               next_request=after < len(packets), sent=sent))
    return deliveries


def guide_path(row, packets, question, web=None):
    """Record observable transitions only. A tool call does not prove a source was read."""
    calls = {}
    timeline = []
    timing = row.get("timing") or []
    usage = row.get("usage_by_call") or []
    for number, packet in enumerate(packets, 1):
        stamp = timing[number - 1] if number <= len(timing) else {}
        for message in packet["messages"]:
            for tool in message.get("tool_calls", []):
                calls[tool["id"]] = tool["function"]["name"]
        tools = [m for m in packet["messages"] if m.get("role") == "tool"
                 and calls.get(m.get("tool_call_id")) in ("search", "read")]
        parts, images = sources(packet, question)
        timeline.append(dict(
            request=number,
            budget=stamp.get("budget"),
            max_tokens=packet.get("max_tokens"),
            finish=stamp.get("finish"),
            usage=usage[number - 1] if number <= len(usage) else None,
            reused=any(k == "pages" and v for k, v in parts),
            web_results=len(tools),
            web_with_url=sum("https://" in str(m.get("content", "")) for m in tools),
            observations=any(k == "observations" and v != "[]" for k, v in parts),
            images=images,
        ))
    used = any(t in ("search", "read") for t in row.get("tools", []))
    waiting = [i + 1 for i, t in enumerate(timing) if "answered_ms" not in t]
    finish = timing[-1].get("finish") if timing else None
    if finish in {"length", "empty"}:
        stage = "incomplete_" + finish
    elif row["status"] == "ok" and row.get("answer"):
        stage = "delivered"
    elif row.get("http", 0) >= 400:
        stage = "http_" + str(row["http"])
    elif waiting:
        stage = "first_response_missing" if waiting[0] == 1 else "later_response_missing"
    elif not packets:
        stage = "no_upload"
    else:
        stage = "no_delivery"
    return dict(stage=stage, web_called=used, timeline=timeline, unanswered=waiting,
                deliveries=web_delivery(web, packets) if web is not None else None,
                progress_ms=[p["ms"] for p in row.get("progress", [])])


def audit(rows, trace_dir=None):
    bank = bank_check.read_bank(Path(bank_check.__file__).parent / "bank") if trace_dir else None
    delivered = {}
    for row in rows:
        scope, position = None, None
        if trace_dir:
            item = bank[row["id"]]
            turn = row["turn"]
            key = f"{row['id']}.{turn}"
            paths = [trace_dir / f"{key}.{n + 1}.json" for n in range(row["requests"])]
            packets = [json.loads(path.read_text("utf-8")) for path in paths]
            question = item["q" if turn == 1 else "follow"]
            result = inspect_turn(key, packets, question, item["must" if turn == 1 else "then"], guide=True)
            receipt = trace_dir / "web" / f"{key}.json"
            web = json.loads(receipt.read_text("utf-8")) if receipt.is_file() else None
            result["path"] = guide_path(row, packets, question, web)
            result["answer_match"] = bank_check.judge(item, turn, row)["hit"]
            scope = row.get("scene") or row["id"]
            reply = row.get("transcript") or row.get("answer")
            success = row["status"] == "ok" and reply
        else:
            oracle = row.get("oracle", {})
            packets = [c["request"] for c in row["calls"]]
            question = row["input"]["question"]
            result = inspect_turn(row["id"], packets, question,
                                  oracle.get("has", []), oracle.get("lacks", []))
            if row.get("group"):
                scope = (row["id"].rsplit("-", 1)[0], row["input"].get("key"))
                position = row["input"].get("position")
            success = row.get("outcome") == "spoken"
            delivered_turn = row.get("delivered") or {}
            reply = (delivered_turn.get("transcript") or delivered_turn.get("spoken", "")).split("|", 1)[-1]
        if scope and packets:
            # Check the original user messages only. The same words in a
            # summary, screenshot or quoted response do not prove continuity.
            parts, _ = sources(packets[0], question)
            prior = delivered.setdefault(scope, [])
            result.update(history_gaps(parts, prior, position))
            if success and question:
                prior.append((result["id"], question, reply, position))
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
