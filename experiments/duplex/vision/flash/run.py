"""Replay synthetic captions locally, build the isolated Android benchmark, or score its JSON."""
import argparse
import json
import os
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory

HERE = Path(__file__).resolve().parent
sys.dont_write_bytecode = True
sys.path.insert(0, str(HERE.parent / "android"))
import build

METHODS = ("direct", "detail", "line", "pulse", "spaced")
LEGACY = ("flash", "ticker", "scroll", "menu", "intro", "cut")
NEW = ("brief", "dim", "driftText", "pan", "shimmer", "segmented", "toast", "jitter")
SOURCES = (HERE / "Scenes.java", HERE / "Flash.java")


def desktop(work, held):
    jdk = Path(os.environ["JAVA_HOME"]) / "bin"
    subprocess.run([jdk / "javac", "-encoding", "UTF-8", "-d", work, *build.SCENES, *SOURCES, HERE / "Desktop.java",
                    build.SRC / "PageHistory.java"], check=True)
    result = subprocess.check_output([jdk / "java", "-Djava.awt.headless=true", "-cp", work,
                                      "cn.xiaojing.duo.Desktop", *(["held"] if held else [])], text=True)
    rows = []
    for line in result.splitlines():
        kind, style, target, *scores = line.split()
        rows.append(dict(kind=kind, style=int(style), positive=target == "true",
                         **{m: int(value == "true") for m, value in zip(METHODS, scores)}))
    return rows


def score(rows, held):
    expected = {(k, s) for k in LEGACY + NEW for s in range((9 if k in LEGACY else 15) if held else 3)}
    if len(rows) != len(expected) or {(r["kind"], r["style"]) for r in rows} != expected:
        raise ValueError("Unexpected fixtures")
    if any(r[m] not in (0, 1) for r in rows for m in METHODS):
        raise ValueError("Unexpected score")
    for name, start, end in (("development",0,3), ("first",3,9), ("holdout",9,15)):
        subset = [r for r in rows if start <= r["style"] < end]
        if not subset:
            continue
        print(name, len(subset), *METHODS)
        for k in (NEW if start==9 else LEGACY + NEW) + (True, False):
            part = [r for r in subset if (r["kind"] if isinstance(k, str) else r["positive"]) == k]
            print(f"{str(k):12} /{len(part):2}", *(f"{sum(r[m] for r in part):6}" for m in METHODS))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--holdout", action="store_true")
    mode.add_argument("--apk", action="store_true")
    mode.add_argument("--report", type=Path)
    args = parser.parse_args()
    out = args.output.resolve()
    out.mkdir(parents=True, exist_ok=True)
    if args.report:
        data = json.loads(args.report.read_text(encoding="utf-8-sig"))
        if data["status"] != "done" or data.get("suite") != "flash":
            raise ValueError("Wrong or unfinished run")
        score(data["rows"], True)
        for method in METHODS:
            print(method, data[method])
    elif args.apk:
        build.build(out, HERE, (*build.TRIPLES, *SOURCES))
    else:
        with TemporaryDirectory(dir=out) as root:
            score(desktop(Path(root), args.holdout), args.holdout)
