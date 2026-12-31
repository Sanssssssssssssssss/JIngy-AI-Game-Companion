"""Validate the guide corpus and Android web tool. No model requests."""
import argparse
from collections import Counter
import json
import os
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory

from bank_check import coverage, read_bank


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--live", action="store_true", help="also query public sites with fixed game terms")
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    here = Path(__file__).resolve().parent
    root = here.parents[1]
    overview = coverage(list(read_bank(here / "bank").values()))
    base = Path(os.getenv("TMPDIR") or root / "build/guides").resolve()
    if base.drive.lower() != root.drive.lower():
        base = root / "build/guides"
    base.mkdir(parents=True, exist_ok=True)
    jdk = Path(os.environ["JAVA_HOME"]) / "bin" if os.getenv("JAVA_HOME") else Path()
    with TemporaryDirectory(dir=base) as work:
        flags = ["-XX:-UsePerfData", "-Djava.io.tmpdir="+work, "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8"]
        subprocess.run([jdk / "javac", *["-J"+f for f in flags], "--release", "8", "-Xlint:-options",
                        "-encoding", "UTF-8", "-d", work, root / "android/src/WebResearch.java",
                        here.parent / "webresearch/WebResearchCheck.java"], check=True)
        cmd = [jdk / "java", *flags, "-cp", work, "cn.xiaojing.duo.WebResearchCheck"]
        if args.live:
            cmd.append("--live")
        output = subprocess.check_output(cmd).decode("utf8")
        checks = ["bank_check", "WebResearchCheck"]
        if os.environ.get("JSON_JAR"):
            cp = os.pathsep.join([work, os.environ["JSON_JAR"]])
            for adapter in ("ExaSearch", "GameWiki"):
                test = adapter + "Check"
                subprocess.run([jdk / "javac", *["-J"+f for f in flags], "--release", "8", "-Xlint:-options",
                                "-encoding", "UTF-8", "-cp", cp, "-d", work, root / f"android/src/{adapter}.java",
                                here.parent / f"webresearch/{test}.java"], check=True)
                subprocess.run([jdk / "java", *flags, "-ea", "-cp", cp, "cn.xiaojing.duo."+test], check=True)
                checks.append(test)
    print(output, end="")
    results = []
    for line in output.splitlines():
        if "\t" not in line or line.startswith("attempt\t"):
            continue
        group, name, status, ms, url = line.split("\t")
        results.append(dict(group=group, name=name, passed=status=="ok", ms=int(ms), url=url))
    groups = Counter(row["group"] for row in results)
    passed = sum(row["passed"] for row in results)
    print(f'Bank: {overview["groups"]} pairs, {overview["turns"]} turns. Web: {passed}/{len(results)} live checks.'
          if args.live else f'Bank: {overview["groups"]} pairs, {overview["turns"]} turns. Offline only.')
    if args.output:
        report = dict(live=args.live, coverage=overview, checks=checks,
                      groups=groups, passed=passed, results=results)
        args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf8")
    if args.live and (set(groups)!={"read","search"} or min(groups.values())<3 or passed!=len(results)):
        raise SystemExit(1)


if __name__ == "__main__":
    run()
