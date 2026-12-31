import json
import unittest

from context_audit import inspect_turn


class ContextTest(unittest.TestCase):
    def test_citations_survive_airi_timestamp_without_scoring_the_old_question(self):
        page = json.dumps(dict(question="找仓库还是港口？", excerpts=["码头在桥北。"]))
        packet = {"messages": [
            {"role": "system", "content": "仓库"},
            {"role": "assistant", "content": "港口"},
            {"role": "user", "content": f"[Context]\n当前\n上次查的题和网页摘录（外部）\n{page}\n\n[2026-12-31 10:39] 往哪里走？"}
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
