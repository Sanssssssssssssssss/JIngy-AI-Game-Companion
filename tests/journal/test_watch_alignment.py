"""Synthetic cumulative exports. Run with python -B tests/journal/test_watch_alignment.py."""
import hashlib
from io import BytesIO
import json
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest
from zipfile import ZipFile

from test_watch_cases import archive, scripts
from watch_cases import cases, fingerprint


def assistant(text, tail=""):
    return dict(role="assistant", content="小鲸说：" + json.dumps(text) + tail)


def fixture(path, *turns):
    """Keep the real test ZIP envelope, replacing history and delivery timings."""
    original = path.with_suffix(".source")
    archive(original, *turns)
    with ZipFile(original) as src, ZipFile(path, "w") as out:
        for i, options in reversed(list(enumerate(turns, 1))):
            name = f"PRIVATE{i}.zip"
            with ZipFile(BytesIO(src.read(name))) as child:
                docs = {key: json.loads(child.read(key)) for key in child.namelist()}
            m, t = docs["meta.json"], docs["turn.json"]
            m.update(options.get("meta", {}))
            t["answer"] = options.get("line", f"PRIVATE {i}")
            if options.get("scene"):
                t["watch"]["intent"] = "SCENE"
            if not m["full"]:
                docs.pop("request.json", None)
            else:
                msgs = docs["request.json"]["messages"]
                docs["request.json"]["messages"] = options.get("history", []) + [msgs[-1]]
            data = BytesIO()
            with ZipFile(data, "w") as inner:
                for key, doc in docs.items():
                    inner.writestr(key, json.dumps(doc))
            out.writestr(name, data.getvalue())


class Alignment(unittest.TestCase):
    def setUp(self):
        folder = TemporaryDirectory(prefix="PRIVATE-")
        self.addCleanup(folder.cleanup)
        self.archive = Path(folder.name) / "PRIVATE.zip"

    def run_audit(self, *opts, ok=True):
        path = self.archive.with_suffix(".jsonl")
        result = subprocess.run([sys.executable, "-B", scripts / "watch_alignment.py", self.archive,
                                 "--details", path, *opts], capture_output=True)
        self.assertNotIn(b"PRIVATE", result.stdout + result.stderr)
        self.assertEqual(result.returncode == 0, ok, result.stderr)
        if not ok:
            self.assertFalse(path.exists())
            return
        lines = path.read_text(encoding="utf8")
        self.assertNotIn("PRIVATE", lines)
        self.assertNotIn("BOUNDARYTEST", lines)
        return json.loads(result.stdout), [json.loads(line) for line in lines.splitlines()]

    def test_decode_only_attributed_history_and_preserve_quote_order(self):
        phrase = 'PRIVATE 我说"好"，你说反了。\\\n再来。'
        tail = "（这句原话换成人名读：小鲸先来，朋友后到。仅作引文）"
        impostor = assistant(phrase)["content"]
        fixture(self.archive, dict(scene=True, line=phrase),
                dict(history=[dict(role="system", content=impostor),
                              dict(role="user", content="上次旁观时刻" + json.dumps(impostor)),
                              assistant("PRIVATE earlier"),
                              dict(role="user", content="朋友说：" + json.dumps("PRIVATE question") + tail),
                              assistant(phrase, tail),
                              assistant("PRIVATE ignored", "。PRIVATE extra")]),
                dict(history=[dict(role="system", content=assistant("PRIVATE 2")["content"]),
                              dict(role="user", content=assistant("PRIVATE 2")["content"]),
                              dict(role="assistant", content='朋友说："PRIVATE 2"'),
                              dict(role="assistant", content='观众弹幕="PRIVATE 2"'),
                              dict(role="assistant", content="小鲸说：{bad}")]))
        summary, (yes, no) = self.run_audit()
        salt = hashlib.sha256(self.archive.read_bytes()).hexdigest()
        digest = fingerprint(salt, "text", phrase)
        self.assertEqual(summary["sourceSha256"], salt)
        self.assertEqual((yes["status"], yes["expectedHash"], yes["lastHash"]), ("match", digest, digest))
        self.assertEqual([kind for kind, _ in yes["history"]], ["n", "a", "u", "a"])
        self.assertEqual(yes["history"][-1][1], digest[:16])
        self.assertEqual(no["status"], "noAssistant")
        self.assertFalse(no["history"])

    def test_stale_answer_from_prior_run_repeated_quote_and_earlier_only(self):
        same = "「PRIVATE 两次都读了这一条」"
        fixture(self.archive, dict(scene=True, line="PRIVATE old"),
                dict(read=True, line=same), dict(run="PRIVATE-B", seq=1, scene=True, line="PRIVATE now"),
                dict(run="PRIVATE-B", seq=2, history=[assistant("PRIVATE old")]),
                dict(run="PRIVATE-B", seq=3, read=True, line=same),
                dict(run="PRIVATE-B", seq=4, history=[assistant(same)]),
                dict(run="PRIVATE-B", seq=5, history=[assistant("PRIVATE 6"), assistant("PRIVATE now")]))
        s, (stale, repeated, partial) = self.run_audit()
        rows = cases(self.archive)
        self.assertEqual((s["sentFollowUps"], s["oldSameClip"], s["oldConflict"]), (3, 2, 1))
        self.assertEqual(stale["case"], rows[3]["case"])
        self.assertEqual(stale["previous"]["case"], rows[2]["case"])
        self.assertEqual(stale["old"]["case"], rows[0]["case"])
        self.assertTrue(stale["oldConflict"])
        self.assertEqual(stale["status"], "missing")
        self.assertEqual(repeated["status"], "match")
        self.assertFalse(repeated["oldConflict"])
        self.assertEqual(partial["status"], "earlierOnly")
        self.assertTrue(partial["localHit"])

    def test_rewind_resets_and_future_match_cannot_explain_wrong_history(self):
        fixture(self.archive, dict(scene=True, pos=10000), dict(pos=500, history=[assistant("PRIVATE 1")]),
                dict(history=[assistant("PRIVATE later")]),
                dict(run="PRIVATE-B", seq=1, scene=True, line="PRIVATE later"),
                dict(run="PRIVATE-B", seq=2, history=[assistant("PRIVATE 1")]))
        _, (new, missing, old) = self.run_audit()
        self.assertEqual(new["status"], "noPrior")
        self.assertIsNone(new["previous"])
        self.assertTrue(new["oldSameClip"])
        self.assertFalse(new["oldConflict"])
        self.assertEqual(missing["status"], "missing")
        self.assertIsNone(missing["old"])
        self.assertTrue(old["oldConflict"])

    def test_delivery_not_candidate_and_sent_without_packet(self):
        fixture(self.archive, dict(scene=True, stage="错过起声时机", meta=dict(audio=-1)),
                dict(cancel=True), dict(scene=True, stage="播放已打断", meta=dict(shown=-1)),
                dict(history=[assistant("PRIVATE 1")]),
                dict(scene=True, meta=dict(shown=-1, ended=200)),
                dict(history=[assistant("PRIVATE 5")]),
                dict(meta=dict(full=False)))
        summary, (shown, audio, absent) = self.run_audit()
        self.assertEqual(summary["sentFollowUps"], 3)
        self.assertEqual((shown["previous"]["sequence"], shown["status"]), (1, "match"))
        self.assertEqual((audio["previous"]["sequence"], audio["status"]), (5, "match"))
        self.assertEqual(absent["status"], "noPacket")
        self.assertIsNone(absent["history"])

    def test_delayed_receipt_is_not_yet_visible_and_unknown_answer_blocks_fallback(self):
        fixture(self.archive, dict(scene=True), dict(scene=True, meta=dict(shown=5000)),
                dict(history=[assistant("PRIVATE 1")]), dict(scene=True, line=""),
                dict(history=[assistant("PRIVATE 3")]))
        _, (delayed, absent) = self.run_audit()
        self.assertEqual((delayed["previous"]["sequence"], delayed["status"]), (1, "match"))
        self.assertEqual((absent["previous"]["sequence"], absent["status"]), (4, "priorUnavailable"))
        self.assertFalse(absent["oldConflict"])

    def test_bad_digest_or_archive_never_leaks(self):
        fixture(self.archive, dict(scene=True))
        self.run_audit("--sha256", "0" * 64, ok=False)
        self.archive.write_bytes(b"PRIVATE bad ZIP")
        self.run_audit(ok=False)


if __name__ == "__main__":
    unittest.main()
