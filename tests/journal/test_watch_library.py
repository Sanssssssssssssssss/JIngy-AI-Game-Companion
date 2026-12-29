"""Offline, synthetic cumulative exports. Run with python -B tests/journal/test_watch_library.py."""
import hashlib
from io import BytesIO
import json
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest
from zipfile import ZIP_DEFLATED, ZipFile

from test_watch_cases import archive, scripts


def export(source, target, *numbers, **updates):
    # Repack with different compression, file order and JSON formatting.
    with ZipFile(source) as src, ZipFile(target, "w") as dst:
        for n in numbers:
            with ZipFile(BytesIO(src.read(f"PRIVATE{n}.zip"))) as inner:
                docs = {key: json.loads(inner.read(key)) for key in inner.namelist()}
            meta = docs["meta.json"]
            meta.update(updates)
            if not meta["preview"]:
                del docs["turn.json"]
            data = BytesIO()
            with ZipFile(data, "w", ZIP_DEFLATED) as child:
                for name, obj in reversed(list(docs.items())):
                    child.writestr(name, json.dumps(obj, sort_keys=True, indent=1))
            dst.writestr(meta["id"] + ".zip", data.getvalue())


class Library(unittest.TestCase):
    def setUp(self):
        folder = TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)
        self.source = self.folder / "PRIVATE.zip"
        self.early = self.folder / "PRIVATE-early.zip"
        self.late = self.folder / "PRIVATE-late.zip"

    def cli(self, name, *args, error=None):
        path = self.folder / name
        cmd = [sys.executable, "-B", scripts/"watch_library.py", *args, "--index", path]
        result = subprocess.run(cmd, capture_output=True)
        self.assertNotIn(b"PRIVATE", result.stdout + result.stderr)
        if error:
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(error, result.stderr)
            self.assertFalse(path.exists())
            return
        self.assertEqual(result.returncode, 0, result.stderr)
        text = path.read_text(encoding="utf8")
        for secret in ("PRIVATE", "BOUNDARYTEST", (self.folder/".watch-library.salt").read_bytes().hex()):
            self.assertNotIn(secret, text)
        return json.loads(result.stdout), [json.loads(line) for line in text.splitlines()]

    def test_overlap_and_stable_video_holdout(self):
        archive(self.source, dict(read=True), {}, dict(run="PRIVATE2", seq=1), dict(run="PRIVATE2", seq=2))
        export(self.source, self.early, 1, 2)
        _, before = self.cli("before", self.early)
        stats, rows = self.cli("merged", self.early, self.source, self.early)
        self.assertEqual((stats["archives"], stats["duplicates"], stats["cases"]), (2, 2, 4))
        self.assertEqual((stats["runs"], stats["segments"], stats["videos"]), (2, 2, 1))
        self.assertEqual((stats, rows), self.cli("reversed", self.source, self.early))
        self.assertEqual([r["case"] for r in before], [r["case"] for r in rows[:2]])
        self.assertEqual(len({r["case"] for r in rows}), 4)
        self.assertEqual(len({r["fold"] for r in rows + before}), 1)
        self.assertIsNotNone(rows[0]["fold"])
        a, b = [hashlib.sha256(p.read_bytes()).hexdigest() for p in (self.source, self.early)]
        self.assertEqual([r["sourceSha256"] for r in rows], [sorted([a,b])]*2 + [[a]]*2)
        self.assertNotEqual(rows[0]["run"], rows[2]["run"])
        self.assertIsNone(rows[1]["next"])
        self.assertIsNone(rows[2]["previous"])
        self.assertIsNone(rows[2]["follow"]["prior"])

    def test_relink_only_after_union(self):
        archive(self.source, dict(read=True), {}, {})
        export(self.source, self.early, 1, 3)
        export(self.source, self.late, 2)
        _, gap = self.cli("gap", self.early)
        self.assertEqual(gap[1]["boundary"], "gap")
        _, (one, two, three) = self.cli("whole", self.early, self.late)
        self.assertEqual(one["next"], two["case"])
        self.assertEqual(three["previous"], two["case"])
        self.assertEqual(two["follow"]["prior"], one["case"])
        self.assertTrue(two["follow"]["sameSpokenQuote"])
        export(self.source, self.late, 2, preview=False)
        stats, rows = self.cli("unstamped", self.early, self.late)
        self.assertEqual(stats["unassigned"], 1)
        self.assertIsNone(rows[1]["fold"])
        self.assertIsNone(rows[2]["previous"])
        export(self.source, self.late, 2, preview=False, route="PRIVATE", omitted="")
        _, rows = self.cli("other", self.early, self.late)
        self.assertEqual([r["boundary"] for r in rows], ["start", "other"])
        self.assertIsNone(rows[1]["follow"]["prior"])

    def test_conflicts_do_not_write_partial_output(self):
        archive(self.source, {}, {})
        for updates, error in ((dict(label="PRIVATE"), b"different content"),
                               (dict(sequence=3), b"different runs or sequences"),
                               (dict(journey="PRIVATE2"), b"different runs or sequences"),
                               (dict(id="PRIVATE3"), b"share a run and sequence")):
            with self.subTest(error=error):
                export(self.source, self.late, 2, **updates)
                self.cli("invalid", self.source, self.late, error=error)
        self.assertFalse((self.folder/".watch-library.salt").exists())


if __name__ == "__main__":
    unittest.main()
