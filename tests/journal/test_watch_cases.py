"""Synthetic Android records only. Run with python -B tests/journal/test_watch_cases.py."""
import hashlib
from io import BytesIO
import json
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest
from zipfile import ZipFile

scripts = Path(__file__).resolve().parents[2] / "scripts"
sys.path.insert(0, str(scripts))
from watch_cases import cases


def archive(path, *turns):
    # Deliberately archive in completion order, not start order.
    with ZipFile(path, "w") as outer:
        for i, options in reversed(list(enumerate(turns, 1))):
            local = options.get("read", False)
            pos = options.get("pos", i * 1000)
            msg = options.get("msg", '观众弹幕="PRIVATE一号"')
            game = options.get("clip", "BOUNDARYTEST")
            stage = options.get("stage", "已播完")
            sent = not local and not options.get("cancel")
            meta = dict(id=f"PRIVATE{i}", journey=options.get("run", "PRIVATE"),
                        sequence=options.get("seq", i), time=options.get("time", i*3000), rollingOrder=i, kind="提问",
                        route="视频", projection="原句直读" if local else "AIRI", stage=stage,
                        omitted="" if local else "video_frames", frames=0 if local else 1,
                        preview=True, full=not local, hasAnswer=sent, prepared=-1 if local else 1,
                        sent=2 if sent else -1, received=3 if sent else -1,
                        shown=4 if sent or local else -1, audio=5 if sent or local else -1)
            selection = dict(schema=1, positionMs=pos, intent="DISCUSSION" if local else "FOLLOW_UP",
                             trigger="text", bullet=[0,"PRIVATE一号"], neighbors=[[0,"PRIVATE二号"]])
            stamp = f"{game}·00:09.010 ·PRIVATE电影"
            turn = dict(question="PRIVATE问题", answer="「PRIVATE一号」" if local else "PRIVATE回答",
                        context=stamp, watch=selection)
            if local and options.get("forum"):
                meta["projection"] = "普通评论直读"
                turn["answer"] = "有条评论没标时间，「PRIVATE帖子」"
                selection.pop("bullet")
                selection.pop("neighbors")
            text = ('播放器位置 00:02，标题="PRIVATE电影"，播放中\n投稿标签（题材）=["PRIVATE标签"]\n'
                    + msg + '\n原句附近的弹幕（片内）=[[0,"PRIVATE一号"]]\n朋友现在说"PRIVATE问题"')
            packet = dict(messages=[dict(role="user", content='到点评论="PRIVATE历史"'),
                                    dict(role="user", content=[dict(type="text", text=text)])])
            child = BytesIO()
            with ZipFile(child, "w") as z:
                z.writestr("meta.json", json.dumps(meta))
                z.writestr("turn.json", json.dumps(turn))
                if not local:
                    z.writestr("request.json", json.dumps(packet))
                if sent:
                    z.writestr("answer.json", json.dumps(dict(content='{"line":"PRIVATE原回答"}')))
            outer.writestr(meta["id"]+".zip", child.getvalue())


class WatchCases(unittest.TestCase):
    def setUp(self):
        folder = TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.src = Path(folder.name) / "PRIVATE.zip"

    def cli(self, *args, ok=True):
        cmd = [sys.executable, "-B", scripts/"watch_cases.py", self.src, *args]
        result = subprocess.run(cmd, capture_output=True)
        self.assertEqual(result.returncode == 0, ok)
        self.assertNotIn(b"PRIVATE", result.stdout + result.stderr)
        if ok:
            return json.loads(result.stdout)

    def test_untimed_readback_keeps_its_source_even_if_a_bullet_has_identical_words(self):
        for label, expected in (("投稿下有一条相关评论（无时间码）", True), ("观众弹幕", False)):
            msg = f'{label}="PRIVATE帖子"\n朋友在问我刚念的观众原话 "PRIVATE帖子"。'
            archive(self.src, dict(read=True, forum=True), dict(msg=msg))
            read, follow = cases(self.src)
            self.assertTrue(read["delivery"]["forumReadback"])
            self.assertTrue(read["delivery"]["readback"])
            self.assertFalse(read["request"]["sent"])
            self.assertTrue(follow["follow"]["sameTarget"])
            self.assertEqual(follow["follow"]["sameSpokenQuote"], expected)
            self.assertNotIn("PRIVATE", json.dumps([read, follow]))
        archive(self.src, dict(read=True), dict(msg='投稿下有一条相关评论（无时间码）="PRIVATE一号"'))
        self.assertFalse(cases(self.src)[1]["follow"]["sameSpokenQuote"])

    def test_target_comes_from_the_prompt_not_a_neighbor_or_the_question(self):
        for wording in ("在问", "追问"):
            msg = (f'观众弹幕="PRIVATE一号"\n朋友{wording}我刚念的观众原话 "PRIVATE一号"。其他发言只用来找它的前因。\n'
                   '朋友现在说\n朋友在问我刚念的观众原话 "PRIVATE二号"。')
            archive(self.src, dict(read=True), dict(msg=msg))
            _, follow = cases(self.src)
            self.assertTrue(follow["follow"]["sameTarget"])
            self.assertTrue(follow["follow"]["sameSpokenQuote"])

    def test_quote_link(self):
        for opts, expected in (({}, True), (dict(msg='观众弹幕="PRIVATE二号"'), False),
                               (dict(msg='观众弹幕="PRIVATE一号"\n朋友追问我刚念的观众原话 "PRIVATE二号"。'), False)):
            archive(self.src, dict(read=True), opts)
            first, follow = cases(self.src)
            self.assertEqual(first["next"], follow["case"])
            self.assertEqual(follow["follow"]["prior"], first["case"])
            self.assertIs(follow["follow"]["sameSpokenQuote"], expected)
            fields = follow["request"]["sentFields"]
            self.assertEqual(fields["comment"], [])
            self.assertEqual(fields["title"], [follow["title"]])
            self.assertEqual(len(fields["tags"]), 1)
            self.assertEqual(follow["request"]["sentFramesRedacted"], 1)
            self.assertFalse(follow["reply"]["matchesPreview"])

    def test_unknown_and_cut(self):
        archive(self.src, dict(read=True, stage="播放已打断"), {}, dict(cancel=True),
                dict(pos=2500), dict(pos=100000), dict(clip="OTHERSEGMENT"))
        read, follow, cancelled, rewind, jump, switch = cases(self.src)
        self.assertTrue(follow["follow"]["sameQuote"])
        self.assertIsNone(follow["follow"]["sameSpokenQuote"])
        self.assertIsNone(cancelled["request"]["sentFields"])
        self.assertEqual(cancelled["request"]["sentFrames"], 0)
        self.assertTrue(cancelled["request"]["unsentFields"]["tags"])
        self.assertEqual([r["boundary"] for r in (rewind, jump, switch)], ["rewind", "jump", "switch"])
        self.assertTrue(all(r["previous"] is None for r in (rewind, jump, switch)))

    def test_private_round_trip(self):
        archive(self.src, dict(read=True), {})
        digest = hashlib.sha256(self.src.read_bytes()).hexdigest()
        scores, index, rated = [self.src.with_suffix(s) for s in (".scores", ".index", ".rated")]
        self.cli(index, "--template", scores, "--sha256", digest)
        self.assertNotIn("PRIVATE", index.read_text() + scores.read_text())
        self.assertNotIn("BOUNDARYTEST", index.read_text())
        entry = json.loads(scores.read_text().splitlines()[1])
        entry.pop("run")  # A pre-multi-run score sheet remains usable for the same ZIP.
        entry.update(content=2, natural=1)
        scores.write_text(json.dumps(entry))
        self.cli(rated, "--ratings", scores, "--sha256", "0"*64, ok=False)
        self.cli(rated, "--ratings", scores, "--sha256", digest)
        self.assertEqual(json.loads(rated.read_text().splitlines()[1])["rating"], dict(content=2, natural=1))
        scores.write_text(json.dumps(dict(entry, notes="PRIVATE")))
        self.cli(self.src.with_suffix(".bad"), "--ratings", scores, ok=False)
        self.assertEqual(hashlib.sha256(self.src.read_bytes()).hexdigest(), digest)

    def test_separate_recordings(self):
        # Same clip, quote and continuous clock, but a fresh recording between the two.
        archive(self.src, dict(read=True), {}, dict(read=True),
                dict(run="PRIVATE2", seq=1), dict(run="PRIVATE2", seq=2))
        info = self.cli("--list-runs")
        self.assertEqual([(r["cases"], r["segments"]) for r in info["runs"]], [(3, 1), (2, 1)])
        first, second = [r["run"] for r in info["runs"]]
        self.assertNotEqual(first, second)
        self.assertRegex(second, r"^[a-f0-9]{64}$")
        rows = cases(self.src)
        self.assertEqual([r["sequence"] for r in rows], [1, 2, 3, 1, 2])
        self.assertEqual([r["run"] for r in rows], [first]*3 + [second]*2)
        self.assertTrue(rows[1]["follow"]["sameSpokenQuote"])
        self.assertIsNone(rows[2]["next"])
        self.assertIsNone(rows[3]["previous"])
        self.assertIsNone(rows[3]["follow"]["prior"])
        self.assertEqual(rows[3]["boundary"], "start")
        self.assertEqual(rows[3]["next"], rows[4]["case"])
        index, scores, rated = [self.src.with_suffix(s) for s in (".index", ".scores", ".rated")]
        self.cli(index, "--run", second, "--template", scores)
        self.assertEqual([json.loads(s) for s in index.read_text().splitlines()], rows[3:])
        entry = json.loads(scores.read_text().splitlines()[0])
        entry.update(content=1, natural=2)
        scores.write_text(json.dumps(entry))
        self.cli(rated, "--run", first, "--ratings", scores, ok=False)
        self.cli(rated, "--run", "0"*64, ok=False)
        scores.write_text(json.dumps(dict(entry, run=first)))
        self.cli(rated, "--ratings", scores, ok=False)
        scores.write_text(json.dumps(entry))
        self.cli(rated, "--ratings", scores)
        annotated = [json.loads(s) for s in rated.read_text().splitlines() if "rating" in s]
        self.assertEqual([r["case"] for r in annotated], [rows[3]["case"]])

    def test_duplicate_sequence_in_one_recording(self):
        archive(self.src, dict(seq=1), dict(seq=1))
        with self.assertRaises(ValueError):
            cases(self.src)
        self.cli("--list-runs", ok=False)


if __name__ == "__main__":
    unittest.main()
