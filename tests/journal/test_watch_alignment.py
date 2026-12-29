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


def cited(ms, line, minute=0, question="PRIVATE问题"):
    at = f"00:{ms // 1000:02}.{ms % 1000:03}"
    clock = f"[1970-01-01 03:{minute:02}] "
    if question is None:
        notice = "[Notice from 掌机上屏, not a message from the owner.]\n"
        value = "上次旁观时刻" + json.dumps(clock + notice + at + " ·PRIVATE电影")
    else:
        value = "朋友说：" + json.dumps(clock + f"[片内 {at}] " + question)
    return [dict(role="user", content=value), assistant(line)]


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
            t["question"] = options.get("question", t["question"])
            t["answer"] = options.get("line", f"PRIVATE {i}")
            if options.get("scene"):
                t["watch"]["intent"] = "SCENE"
            if options.get("untyped"):
                t["watch"].pop("intent")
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
        requests = self.archive.with_suffix(".requests")
        result = subprocess.run([sys.executable, "-B", scripts / "watch_alignment.py", self.archive,
                                 "--details", path, "--requests", requests, *opts], capture_output=True)
        self.assertNotIn(b"PRIVATE", result.stdout + result.stderr)
        self.assertEqual(result.returncode == 0, ok, result.stderr)
        if not ok:
            self.assertFalse(path.exists())
            self.assertFalse(requests.exists())
            return
        lines = path.read_text(encoding="utf8")
        evidence = requests.read_text(encoding="utf8")
        for marker in ("PRIVATE", "BOUNDARYTEST", "1970-01-01"):
            self.assertNotIn(marker, lines + evidence)
        self.requests = [json.loads(line) for line in evidence.splitlines()]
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

    def test_airi_plain_and_staged_history_only_hashes_delivered_lines(self):
        clock = "[1970-01-01 03:00] "
        question = "[片内 00:01] PRIVATE问题"
        plain = "PRIVATE旧字幕"
        line = 'PRIVATE她写的是 "等我"。还有个 {"cue":4}。'
        staged = json.dumps(dict(line=line, mood="惊讶", cue=7, intensity=2))
        user = dict(role="user", content=clock + question)
        reply = dict(role="assistant", content=staged)
        fixture(self.archive, dict(scene=True, question=question, line=plain),
                dict(question=question, line=line, history=[user, dict(role="assistant", content=plain)]),
                dict(meta=dict(history=1), history=[dict(role="system", content=staged), user, reply]),
                dict(history=[reply, user, dict(reply, tool_calls=[]), user,
                              dict(reply, content=[None]), user,
                              dict(reply, content='{"line":"PRIVATE","line":"PRIVATE"}'), user,
                              dict(reply, content='{"line":"PRIVATE","seen":"PRIVATE"}'),
                              dict(user, content=clock + "PRIVATE\n[Context]\nPRIVATE"), reply]))
        _, (old, new, invalid) = self.run_audit()
        self.assertEqual([old["status"], new["status"], invalid["status"]], ["match", "match", "noAssistant"])
        self.assertFalse(self.requests[-1]["complete"])
        self.assertFalse(invalid["history"])
        for request in self.requests[1:3]:
            self.assertTrue(request["complete"])
            pair, = request["ordered"]
            self.assertEqual(pair["questionHash"], request["prior"]["questionHash"])
            self.assertIsNone(pair["source"])  # A typed timecode is not a player clock.

    def test_airi_notices_require_the_recorded_clip_to_attribute_a_reply(self):
        def notice(key, at, line):
            text = ("[1970-01-01 03:00] [Notice from 掌机上屏, not a message from the owner.]\n"
                    + key + "·" + at + " ·PRIVATE电影")
            return [dict(role="user", content=[dict(type="text", text=text)]),
                    dict(role="assistant", content=[dict(type="text", text=json.dumps(dict(line=line)))])]

        first = notice("BOUNDARYTEST", "00:01.001", "PRIVATE 1")
        second = notice("BOUNDARYTEST", "00:02", "PRIVATE 2")
        other = notice("OTHERCLIPKEY", "00:02", "PRIVATE 2")
        fixture(self.archive, dict(scene=True, question="", meta=dict(kind="旁观"), pos=1001),
                dict(scene=True, question="", meta=dict(kind="旁观"), history=first),
                dict(history=first + second + other, meta=dict(history=3)))
        self.run_audit()
        row = self.requests[-1]
        self.assertTrue(row["complete"])
        self.assertEqual([(p["role"], p["origin"]) for p in row["ordered"]],
                         [("n", "same"), ("n", "same"), ("n", "unknown")])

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
        self.assertEqual(len(self.requests), 6)  # no prepared-only cancellation
        self.assertIsNone(self.requests[-1]["ordered"])
        self.assertIsNone(self.requests[-1]["current"]["includedDifferent"])

    def test_older_variants_in_export_and_in_sent_pairs_are_distinct(self):
        old, now, notice = "PRIVATE旧", "PRIVATE新", "PRIVATE插话"
        earlier = cited(1001, old)
        current = cited(2001, now, 2)
        fixture(self.archive, dict(scene=True, pos=1001, line=old),
                dict(run="PRIVATE-B", seq=1, scene=True, time=121000, pos=2001, line=now),
                dict(run="PRIVATE-B", seq=2, time=122000, question="PRIVATE追问", history=earlier + current),
                dict(run="PRIVATE-B", seq=3, time=123000, meta=dict(kind="旁观"), scene=True,
                     question="", pos=4001, line=notice, history=earlier),
                dict(run="PRIVATE-B", seq=4, time=124000, history=cited(4001, notice, 2, None)))
        report, (follow, _) = self.run_audit()
        source, first, mixed, proactive, last = self.requests
        self.assertTrue(first["current"]["olderDifferent"])
        self.assertFalse(first["current"]["includedDifferent"])
        prior = mixed["prior"]
        self.assertEqual((prior["occurrences"], prior["answers"]), (2, 2))
        self.assertTrue(prior["includedDifferent"])
        self.assertFalse(mixed["current"]["olderDifferent"])
        self.assertEqual([p["source"]["case"] for p in mixed["ordered"]], [source["case"], first["case"]])
        self.assertEqual([p["origin"] for p in mixed["ordered"]], ["older", "same"])
        self.assertEqual(mixed["ordered"][0]["userHash"][:16], follow["history"][0][1])
        self.assertEqual(mixed["ordered"][1]["questionHash"], first["current"]["questionHash"])
        self.assertIsNone(proactive["current"])
        self.assertIsNone(last["prior"])
        self.assertEqual(last["ordered"][0]["source"]["case"], proactive["case"])
        stats = report["requests"]["runs"][-1]
        self.assertEqual(stats["auto"]["olderRequests"], 1)
        self.assertEqual(stats["followUp"]["previousLast"], 2)
        self.assertEqual(stats["followUp"]["prior"]["includedDifferent"], 1)
        self.assertEqual(stats["followUp"]["prior"]["multipleAnswers"], 1)
        self.assertEqual(stats["first"]["current"]["includedDifferent"], 0)

    def test_identical_replies_need_clip_role_clock_and_unique_receipt(self):
        line = "PRIVATE共用"
        history = (cited(1001, line) + cited(1002, line) + cited(1003, line)
                   + cited(1004, line) + cited(1001, line, 3) + cited(1001, line, question=None)
                   + cited(1001, line, question="PRIVATE别的问题"))
        fixture(self.archive, dict(scene=True, pos=1001, line=line),
                dict(scene=True, pos=1003, line=line),
                dict(scene=True, pos=1004, line=line, clip="OTHERCLIPKEY"),
                dict(run="PRIVATE-B", seq=1, scene=True, pos=1002, line=line),
                dict(run="PRIVATE-B", seq=2, scene=True, pos=1003, line=line),
                dict(run="PRIVATE-B", seq=3, scene=True, pos=1005, line=line),
                dict(run="PRIVATE-B", seq=4, history=history + cited(1005, line)))
        self.run_audit()
        pairs = self.requests[-1]["ordered"]
        self.assertEqual([p["origin"] for p in pairs], ["older", "same"] + ["unknown"] * 5 + ["same"])
        self.assertIsNone(pairs[2]["source"])
        self.assertFalse(pairs[0]["sameSegment"])
        self.assertTrue(pairs[1]["sameSegment"])
        self.assertIs(self.requests[-1]["prior"]["includedDifferent"], False)
        self.assertIs(self.requests[-1]["current"]["includedDifferent"], True)

    def test_incomplete_or_unverifiable_history_stays_unknown(self):
        old = "PRIVATE旧"
        pair = cited(1001, old)
        fixture(self.archive, dict(untyped=True, pos=1001, line=old),
                dict(run="PRIVATE-B", seq=1, scene=True, time=121000, history=pair),
                dict(run="PRIVATE-B", seq=2, time=122000, history=[
                    pair[0], dict(role="system", content="PRIVATE"), pair[1]]),
                dict(run="PRIVATE-B", seq=3, time=123000, meta=dict(history=2)))
        report, _ = self.run_audit()
        _, first, broken, missing = self.requests
        self.assertEqual(first["ordered"][0]["origin"], "unknown")  # No clock calibration.
        self.assertTrue(first["current"]["olderDifferent"])
        self.assertIsNone(first["current"]["includedDifferent"])
        self.assertFalse(broken["ordered"])
        self.assertFalse(missing["complete"])
        self.assertEqual(report["requests"]["unknown"]["sent"], 1)
        self.assertEqual(report["requests"]["first"]["sent"], 1)
        self.assertEqual(report["requests"]["followUp"]["current"]["includedDifferentUnknown"], 2)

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
