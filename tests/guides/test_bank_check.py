"""Offline regressions for numeric matches and localized guide answers."""
import csv
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

import bank_check as bank


class GuideScoring(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.questions = bank.read_bank(Path(__file__).with_name("bank"))

    def hit(self, ident, turn, answer):
        row = dict(status="ok", ms=1, answer=answer, urls=[])
        return bank.judge(self.questions[ident], turn, row)["hit"]

    def test_blind_review_exposes_contradicted_progress_and_missing_final(self):
        row = dict(id="bridge", q="过哪座桥？", follow="要钥匙吗？")
        results = {("bridge", 1): dict(answer="其实是南桥。", progress=[{"line": "去北桥。"}]),
                   ("bridge", 2): dict(answer="", progress=[{"line": "还在看。"}])}
        with TemporaryDirectory() as folder:
            path = Path(folder) / "blind.csv"
            bank.blind_csv(path, [row], results, [{}], 1)
            with path.open(encoding="utf-8-sig", newline="") as f:
                _, record = list(csv.reader(f))
            self.assertEqual(record[2], "中途 · 去北桥。\n最终 · 其实是南桥。")
            self.assertEqual(record[4], "中途 · 还在看。\n最终 · 未交付")

    def test_level_is_a_whole_number(self):
        for answer in ("总等级十级", "角色等级 １０ 级"):
            self.assertTrue(self.hit("bg3-185", 2, answer), answer)
        for answer in ("十一级", "二十级", "一百零十级", "110级", "10.5级", "十点五级"):
            self.assertFalse(self.hit("bg3-185", 2, answer), answer)

    def test_units_and_dice(self):
        for answer in ("共有 5 处", "五　处"):
            self.assertTrue(self.hit("gba-124", 1, answer), answer)
        for answer in ("15 处", "十五处", "1.5 处"):
            self.assertFalse(self.hit("gba-124", 1, answer), answer)
        self.assertTrue(self.hit("bg3-250", 1, "掷1D4。"))
        self.assertFalse(self.hit("bg3-250", 1, "d20、d40、标记abcd4"))
        self.assertFalse(bank.contains("1 0级", "10级"))
        self.assertFalse(bank.contains("+5", "-5"))

    def test_price_abbreviations(self):
        for answer in ("两万五魂", "两万五千魂", "2万5千魂", "25,000魂"):
            self.assertTrue(self.hit("souls-190", 2, answer), answer)
        for answer in ("两万五百魂", "两万五千三百魂", "十二万五千魂"):
            self.assertFalse(self.hit("souls-190", 2, answer), answer)

    def test_local_names_still_require_every_fact(self):
        self.assertTrue(self.hit("gba-117", 1, "入口小洞里的森林皮可丽。"))
        self.assertFalse(self.hit("gba-117", 1, "找村里的皮可丽。"))
        self.assertFalse(self.hit("gba-117", 1, "入口附近的小洞。"))
        self.assertTrue(self.hit("psp-066", 2, "人工港湾岛站，喂 4 天。"))
        self.assertFalse(self.hit("psp-066", 2, "人工港湾岛站，喂三天。"))
        self.assertTrue(self.hit("psp-078", 1, "港湾岛站厕所。"))
        self.assertFalse(self.hit("psp-078", 1, "某个港湾边的车站。"))
        self.assertTrue(self.hit("psp-078", 2, "由佳里的女仆装。"))


if __name__ == "__main__":
    unittest.main()
