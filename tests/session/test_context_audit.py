import json
import unittest

from context_audit import audit, guide_path, history_gaps, inspect_turn


class ContextTest(unittest.TestCase):
    def test_native_return_upload_and_following_compression_are_separate(self):
        row = {"status": "ok", "answer": "桥北", "tools": ["read", "search", "read"],
               "timing": [{"written_ms": i, "answered_ms": i + 1} for i in range(3)]}
        row["timing"][-1]["finish"] = "length"
        user = {"role": "user", "content": "哪边？"}
        def reply(tag, text):
            return {"role": "tool", "tool_call_id": tag, "content": text}
        packets = [{"messages": [user]}, {"messages": [user, reply("b", "空页"), reply("a", "桥北")]},
                   {"messages": [user, reply("a", "桥…中段已省略…"), reply("b", "空页")]}]
        web = [{"id": tag, "name": name, "result": value, "after_request": number,
                "attempts": [{"status": status}]} for tag, name, value, number, status in [
                    ("b", "search", "空页", 1, "no_cards"), ("a", "read", "桥北", 1, "ok"),
                    ("c", "read", "另一页", 3, "ok")]]
        path = guide_path(row, packets, "哪边？", web)
        self.assertEqual(path["stage"], "incomplete_length")
        failed, page, last = path["deliveries"]
        self.assertEqual(failed["status"], "no_cards")
        self.assertEqual([s["state"] for s in page["sent"]], ["exact", "shortened"])
        self.assertFalse(last["next_request"])
        self.assertEqual(last["sent"], [])
        self.assertIsNone(guide_path(row, packets, "哪边？")["deliveries"])

    def test_failure_before_first_result_is_distinct_from_a_failed_tool_continuation(self):
        first = [{"role": "user", "content": "哪边？"}]
        row = {"status": "timeout", "timing": [{"written_ms": 6}], "tools": []}
        path = guide_path(row, [{"messages": first}], "哪边？")
        self.assertEqual(path["stage"], "first_response_missing")
        history = first + [
            {"role": "assistant", "tool_calls": [{"id": "a", "function": {"name": "search"}},
                                                   {"id": "b", "function": {"name": "progress"}}]},
            {"role": "tool", "tool_call_id": "b", "content": "https://example.org"},
            {"role": "tool", "tool_call_id": "a", "content": "暂时打不开。"},
        ]
        row["timing"].insert(0, {"written_ms": 1, "answered_ms": 5})
        row["tools"] = ["search", "progress"]
        path = guide_path(row, [{"messages": first}, {"messages": history}], "哪边？")
        self.assertEqual(path["stage"], "later_response_missing")
        self.assertEqual(path["unanswered"], [2])
        denied = guide_path(dict(row, http=429), [{"messages": first}, {"messages": history}], "哪边？")
        self.assertEqual(denied["stage"], "http_429")
        self.assertEqual(path["timeline"][-1]["web_results"], 1)
        self.assertEqual(path["timeline"][-1]["web_with_url"], 0)

    def test_clock_labels_do_not_hide_a_wrong_video_reply(self):
        prior = [('a', '他回头了吗？', '还没。', 12345)]
        row = ('history', '[2026-12-31 23:59] 【播放进度 00:12.345】他回头了吗？')
        parts = [row, ('jingy', '{"line":"还没。","routine":"等你揭晓"}')]
        self.assertEqual(history_gaps(parts, prior, 12500), dict(missing_prior=[], missing_reply=[]))
        self.assertEqual(history_gaps([row, ('jingy', '嗯。')], prior, 12500)['missing_reply'], ['a'])

    def test_multiline_transcript_retains_progress_after_journal_folding(self):
        prior = [("a", "去哪里？", "先拿钥匙。\n\n然后从西边走。", 1)]
        parts = [("history", "去哪里？"), ("jingy", '{"line":"先拿钥匙。 然后从西边走。"}')]
        self.assertEqual(history_gaps(parts, prior, None)["missing_reply"], [])
        parts[-1] = ("jingy", '{"line":"然后从西边走。"}')
        self.assertEqual(history_gaps(parts, prior, None)["missing_reply"], ["a"])

    def test_repeated_question_needs_distinct_replies_in_the_right_roles(self):
        parts = [("history", "[2026-12-31 12:04] 还有呢？"), ("jingy", '{"line":"旧钥匙"}'),
                 ("history", "下一个？"), ("jingy", "红砖"), ("scene", "柜子")]
        prior = [("a", "还有呢？", "地图", 1), ("b", "还有呢？", "旧钥匙", 2),
                 ("c", "下一个？", "柜子", 3), ("d", "呢？", "别的", 5)]
        self.assertEqual(history_gaps(parts, prior, 4), {"missing_prior": ["a"], "missing_reply": ["c"]})
        self.assertEqual(history_gaps(parts, prior[:2][::-1], 4)["missing_prior"], ["a"])

    def test_rewind_excludes_later_turns_and_a_summary_cannot_stand_in_for_a_message(self):
        def sample(n, pos, prompt):
            packet = {"messages": [{"role": "user", "content": prompt + "\n[Context]\n桥边"}]}
            return {"id": f"t-{n}", "group": "marathon", "input": {"question": prompt, "position": pos},
                    "calls": [{"request": packet}], "outcome": "spoken"}
        result = list(audit([sample(1, 5, "桥边"), sample(2, 15, "商店"), sample(3, 8, "往回走")]))
        self.assertEqual(result[2]["missing_prior"], ["t-1"])

    def test_current_distractor_and_observed_quote_remain_distinguishable(self):
        scene = {"当前": "看视频", "一起看": {"此刻弹幕": "新车", "近期观众": "纸船"}}
        packet = {"messages": [
            {"role": "assistant", "content": "纸船"},
            {"role": "user", "content": [{"type": "image_url"}, {"type": "text",
             "text": "[Context]\n- system:airi-runtime-prompt: " + json.dumps(scene) + "\n刚才说啥？"}]}
        ]}
        row = inspect_turn("quote", [packet], "刚才说啥？", [["折纸", "纸船"], "新车"], ["散场"])
        self.assertEqual(row["calls"][0]["hits"], [["jingy", "近期观众"], ["此刻弹幕"]])
        self.assertEqual(row["calls"][0]["images"], 1)
        self.assertEqual(row["state"], "initial")

    def test_citations_survive_airi_timestamp_without_scoring_the_old_question(self):
        page = json.dumps(dict(question="找仓库还是港口？", excerpts=["码头在桥北。"]))
        packet = {"messages": [
            {"role": "system", "content": "仓库"},
            {"role": "assistant", "content": "港口"},
            {"role": "user", "content": f"[Context]\n当前\n上次查的题和网页摘录（外部）\n{page}\n注意港口。\n\n[2026-12-31 10:39] 往哪里走？"}
        ]}
        row = inspect_turn("follow", [packet], "往哪里走？", ["桥北", "仓库", "港口"], guide=True)
        self.assertEqual(row["calls"][0]["hits"], [["pages"], [], []])
        self.assertTrue(row["calls"][0]["question_seen"])

    def test_query_is_not_evidence_and_losing_a_tool_result_is_visible(self):
        messages = [{"role": "user", "content": "桥南吗？"},
                    {"role": "assistant", "content": "桥北", "tool_calls": [{}]}]
        def packet(body):
            return {"messages": messages + [{"role": "tool", "content": body}]}
        row = inspect_turn("find", [packet("搜索 桥北 · 网页\nhttps://a.example/桥北"),
                                     packet("过桥，桥北。"), packet("已省略")],
                           "桥南吗？", ["桥北"], guide=True)
        self.assertEqual([r["hits"][0] for r in row["calls"]], [[], ["tool"], []])
        self.assertEqual(row["state"], "dropped")


if __name__ == "__main__":
    unittest.main()
