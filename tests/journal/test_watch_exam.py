"""Synthetic watch-library exams. Run with python -B tests/journal/test_watch_exam.py."""
from copy import deepcopy
import hashlib
import json
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest

from test_watch_cases import archive, scripts
from watch_cases import annotate, scores, write
from watch_library import library


def records(path):
    return [json.loads(s) for s in path.read_text(encoding="utf8").splitlines()]


class Exam(unittest.TestCase):
    def setUp(self):
        folder = TemporaryDirectory(prefix="PRIVATE-")
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)

    def library(self, *turns):
        path = self.root / "PRIVATE.zip"
        archive(path, *turns)
        return library([path], "PRIVATE-salt", 5)[0]

    def cli(self, name, *args, ok=True):
        path = self.root / name
        result = subprocess.run([sys.executable, "-B", scripts / "watch_exam.py", *map(str, args), "--out", path],
                                capture_output=True)
        self.assertNotIn(b"PRIVATE", result.stdout + result.stderr)
        self.assertEqual(result.returncode == 0, ok, result.stderr)
        if not ok:
            self.assertFalse(path.exists())
            return
        return json.loads(result.stdout)

    def draw(self, name, rows, *args):
        path = self.root / name
        index = self.root / ("PRIVATE-" + name + ".jsonl")
        write(index, rows)
        report = self.cli(name, "draw", index, *args)
        self.assertEqual(report, json.loads((path / "summary.json").read_text()))
        for part in path.rglob("*"):
            if part.is_file():
                self.assertNotIn(b"PRIVATE", part.read_bytes())
        tasks, blank = [records(path / "review" / file) for file in ("cases.jsonl", "scores.jsonl")]
        self.assertEqual([dict(id=t["id"], content=None, natural=None) for t in tasks], blank)
        self.assertTrue(all(set(t) == {"id", "turns", "focus"} and 1 <= t["focus"] <= t["turns"]
                            for t in tasks))
        self.assertNotRegex(json.dumps([tasks, blank, report]), r"[0-9a-f]{64}")
        return report, json.loads((path / "private/key.json").read_text()), blank

    def test_cancelled_middle_turn_keeps_quote_but_not_unsent_evidence(self):
        rows = self.library(dict(read=True), dict(cancel=True), {}, {},
                            dict(pos=100000, read=True, stage="播放已打断"),
                            dict(pos=101000), dict(clip="OTHERSEGMENT"), dict(clip="bad"))
        report, keys, _ = self.draw("exam", rows)
        self.assertEqual((report["unassigned"], report["selected"]["n"]), (1, 7))
        lookup = {k["rating"]["case"]: k for k in keys}
        middle = lookup[rows[2]["case"]]
        self.assertEqual(middle["turns"], [r["case"] for r in rows[:4]])
        self.assertEqual((middle["focus"], middle["quoteLinks"]), (3, [[1, 2], [1, 3]]))
        self.assertEqual((middle["left"], middle["right"]), ("start", "jump"))
        self.assertEqual(lookup[rows[5]["case"]]["turns"], [r["case"] for r in rows[4:6]])
        self.assertEqual(lookup[rows[6]["case"]]["left"], "switch")
        strata = report["selected"]["strata"]
        self.assertEqual(strata["evidence"]["frames"], 4)
        self.assertEqual(strata["evidence"]["bullet"], 4)
        self.assertEqual(strata["evidence"]["quoteFinished"], 1)
        self.assertEqual(strata["evidence"]["quoteUnverified"], 1)
        self.assertEqual(strata["outcome"]["notSent"], 1)

    def test_order_independent_strata_and_whole_video_holdout(self):
        clips = ("BOUNDARYTEST", "OTHERSEGMENT", "ANOTHERCLIPX", "SECTIONFOURX")
        rows = self.library(*(dict(run=f"PRIVATE{i}", seq=1, clip=clips[i % 4]) for i in range(24)))
        for i, row in enumerate(rows):
            row.pop("follow")
            row["intent"] = "METADATA" if i == 1 else "SCENE"
            row["trigger"] = "voice" if i == 1 else "text"
            if i == 1:
                row["request"].update(sentNotesRedacted=1, sentFrames=0)
                row["request"]["sentFields"]["comment"] = [row["case"]]
                row["reply"]["received"] = 0
                row["delivery"].update(confirmed=0, audioStarted=0, audioFinished=False)
            row["extra"] = "PRIVATE hidden text"
        opts = ("--count", 8, "--seed", 271)
        report, keys, blank = self.draw("a", rows, *opts)
        self.assertEqual((report, keys, blank), self.draw("b", rows[::-1], *opts))
        self.assertNotEqual(blank, self.draw("c", rows, "--count", 8, "--seed", 272)[2])
        self.assertEqual(report["selected"]["video"], 4)
        strata = report["selected"]["strata"]
        self.assertEqual(strata["outcome"]["noReply"], 1)
        self.assertEqual(strata["trigger"]["voice"], 1)
        self.assertEqual(strata["intent"]["METADATA"], 1)
        self.assertEqual(strata["evidence"]["notesRedacted"], 1)
        self.assertEqual(strata["evidence"]["comment"], 1)
        fold = rows[0]["fold"]
        chosen, keys, _ = self.draw("fold", rows, "--fold", fold)
        expected = {r["case"] for r in rows if r["fold"] == fold}
        self.assertGreater(chosen["outside"], 0)
        self.assertEqual({case for k in keys for case in k["turns"]}, expected)

    def test_context_window_never_slices_a_neighboring_exchange(self):
        rows = self.library(*([dict(read=True), {}, {}] * 5))
        report, keys, _ = self.draw("context", rows)
        self.assertEqual(report["selected"]["chain"], 5)
        focus = next(k for k in keys if k["rating"]["case"] == rows[7]["case"])
        self.assertEqual(focus["turns"], [r["case"] for r in rows[3:12]])
        self.assertEqual(focus["quoteLinks"], [[1, 2], [4, 5], [7, 8]])
        self.assertEqual((focus["left"], focus["right"], focus["focus"]), ("crop", "crop", 5))
        small, _, _ = self.draw("representative", rows, "--count", 5)
        self.assertEqual(small["selected"]["chain"], 5)

    def test_existing_library_marks_and_blind_round_trip(self):
        rows = self.library(dict(read=True), {}, {})
        prior = self.root / "PRIVATE-prior"
        write(prior, [dict(scores(rows[0]), content=1, natural=2), dict(scores(rows[1]), content=0)])
        rows[0]["sourceSha256"] = sorted(rows[0]["sourceSha256"] + [hashlib.sha256(b"later").hexdigest()])
        report, keys, _ = self.draw("exclude", rows, "--ratings", prior)
        self.assertEqual((report["excluded"], len(keys)), (1, 2))
        self.assertTrue(all(k["turns"][0] == rows[0]["case"] for k in keys))
        report, keys, blank = self.draw("reuse", rows, "--ratings", prior, "--rated", "reuse")
        self.assertEqual((report["reused"], len(blank)), (1, 2))
        key = self.root / "reuse/private/key.json"
        grades = self.root / "PRIVATE-grades"
        ids = {k["rating"]["case"]: k["id"] for k in keys}
        write(grades, [dict(id=ids[rows[2]["case"]], content=2, natural=1),
                       dict(id=ids[rows[1]["case"]], content=None, natural=2)])
        self.assertEqual(self.cli("joined", "join", key, grades), {"cases": 3, "complete": 3})
        annotate(rows, self.root / "joined")
        self.assertEqual([r["rating"] for r in rows], [dict(content=1, natural=2),
                                                       dict(content=0, natural=2), dict(content=2, natural=1)])
        report, _, blank = self.draw("fresh", rows, "--rated", "include")
        self.assertEqual((report["reused"], len(blank)), (0, 3))

    def test_reject_foreign_links_marks_and_private_values(self):
        rows = self.library(dict(read=True), {}, dict(run="PRIVATE2", seq=1))
        for i, bad in enumerate([dict(trigger="PRIVATE"), dict(previous=None),
                                 dict(follow=dict(prior=rows[-1]["case"])), dict(fold=99)]):
            broken = deepcopy(rows)
            broken[1].update(bad)
            path = self.root / f"PRIVATE-invalid{i}"
            write(path, broken)
            self.cli("rejected", "draw", path, ok=False)
        _, _, blank = self.draw("good", rows)
        key = self.root / "good/private/key.json"
        for i, entries in enumerate([[dict(blank[0], content=True)], [blank[0], blank[0]],
                                     [dict(blank[0], id="PRIVATE")], [dict(blank[0], note="PRIVATE")]]):
            path = self.root / f"PRIVATE-grade{i}"
            write(path, entries)
            self.cli("rejected", "join", key, path, ok=False)
        path = self.root / "PRIVATE-archive-grade"
        write(path, [dict(scores(rows[0]), sourceSha256=rows[0]["sourceSha256"][0])])
        self.cli("rejected", "draw", self.root / "PRIVATE-good.jsonl", "--ratings", path, ok=False)


if __name__ == "__main__":
    unittest.main()
