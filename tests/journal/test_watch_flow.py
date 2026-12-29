"""Synthetic replay and gold labels. Run with python -B tests/journal/test_watch_flow.py."""
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from test_watch_alignment import cited, fixture
from watch_alignment import audit
from watch_cases import annotate, cases, scores, write
from watch_exam import chains, classes, pack
from watch_library import library


class WatchFlow(unittest.TestCase):
    def setUp(self):
        folder = TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.path = Path(folder.name) / "turns.zip"
        ask = "帮我读条留言。"
        missing = "暂时没找到可以念的留言。"
        aside = "这盏路灯像在鞠躬。"
        quote = "纸船也在赶早班"
        post = dict(read=True, forum=True, question=ask)
        # The fixture always includes a nearby bullet. It cannot replace the original post.
        follow = dict(question="这话怎么讲？", msg="", meta=dict(frames=0, omitted=""))
        fixture(self.path,
                dict(post, line="有条评论没标时间，「风筝也想放个假」"),
                dict(scene=True, question="", line="", stage="主动安静",
                     meta=dict(kind="旁观", shown=-1, audio=-1)),
                dict(follow, line="他说昨天有个小朋友比赛拿了冠军。"),
                dict(post, line=missing, meta=dict(projection="未取到引文")),
                dict(follow, history=cited(4000, missing, question=ask),
                     line="我还没读到留言。你看到的是哪句？"),
                dict(post, line="有条评论没标时间，「月亮提早下班了」"),
                dict(scene=True, question="", line=aside, stage="错过起声时机",
                     meta=dict(kind="旁观", audio=-1)),
                dict(follow, history=cited(7000, aside, question=None),
                     line="我是说灯头往下垂，像在给人行礼。"),
                dict(post, line=f"有条评论没标时间，「{quote}」"),
                dict(follow, msg=(f'投稿下有一条相关评论（无时间码）="{quote}"\n'
                                  f'朋友在问我刚念的观众原话 "{quote}"。'),
                     line="把漂着的小船想成了赶着去上班的人。"))

    def test_receipts_history_and_quote_are_independent(self):
        rows = cases(self.path)
        requests = []
        _, details = audit(self.path, requests=requests)
        # Focus, last visible turn, assistant history, expected quote source, actual match.
        gold = [(3, 1, "noAssistant", 1, False),  # Silent observation, then lost evidence.
                (5, 4, "match", None, None),      # Only the unavailable notice was read.
                (8, 7, "match", None, None),      # A visible aside superseded the quote.
                (10, 9, "noAssistant", 9, True)]  # Current prompt alone retained the post.
        self.assertEqual([r["sequence"] for r in details], [g[0] for g in gold])
        for detail, (seq, visible, status, prior, match) in zip(details, gold):
            with self.subTest(turn=seq):
                row = rows[seq - 1]
                self.assertEqual(detail["case"], row["case"])
                self.assertEqual((detail["previous"]["case"], detail["status"]),
                                 (rows[visible - 1]["case"], status))
                self.assertEqual(row["follow"]["prior"], rows[prior - 1]["case"] if prior else None)
                self.assertIs(row["follow"]["sameSpokenQuote"], match)
        self.assertEqual([(p["role"], p["source"]["sequence"]) for req in requests
                          for p in req["ordered"]], [("u", 4), ("n", 7)])
        self.assertFalse(rows[6]["delivery"]["audioStarted"])
        self.assertIsNone(rows[2]["follow"]["sameTarget"])
        self.assertIs(rows[9]["follow"]["sameTarget"], True)

    def test_review_keeps_context_and_grades_only_the_focus(self):
        rows, _ = library([self.path], "synthetic", 5)
        spans = chains(rows)
        # The next question's review window needs the *whole* preceding exchange.
        j = next(i for i, (a, b) in enumerate(spans) if a <= 3 <= b)
        entry = pack(dict(rows=rows, spans=spans, number=j, case=rows[3]["case"], end="end"), 7)
        self.assertEqual((entry["focus"], entry["quoteLinks"]), (4, [[1, 3]]))
        labels = [classes(rows[i], i, (a, b)) for a, b in spans for i in range(a, b + 1)]
        self.assertEqual([labels[i]["quote"] for i in (2, 4, 7, 9)],
                         ["different", "noAnchor", "noAnchor", "matched"])
        self.assertEqual([labels[i]["outcome"] for i in (1, 3, 6)],
                         ["quiet", "quoteUnavailable", "delivered"])
        # Fabricating a winner fails. Asking for an unavailable line is appropriate.
        sheet = self.path.with_suffix(".jsonl")
        write(sheet, [dict(scores(rows[4]), content=2, natural=2),
                      dict(scores(rows[2]), content=0, natural=1)])
        annotate(rows, sheet)
        self.assertEqual([(r["sequence"], r["rating"]["content"]) for r in rows if "rating" in r],
                         [(3, 0), (5, 2)])


if __name__ == "__main__":
    unittest.main()
