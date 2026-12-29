"""Run offline public-feed fixtures. Set JSON_JAR to the project's org.json jar."""
from pathlib import Path
import argparse
import os
import subprocess
import tempfile

root = Path(__file__).resolve().parents[2]
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--questions",type=Path,help="Write synthetic question and evidence pairs to a new JSONL file")
output = parser.parse_args().questions
if output:
    output.parent.mkdir(parents=True,exist_ok=True)
jar = Path(os.environ["JSON_JAR"]).resolve(strict=True)
jdk = Path(os.environ["JAVA_HOME"]) / "bin" if os.getenv("JAVA_HOME") else None

def tool(name):
    return str(jdk / (name + (".exe" if os.name == "nt" else ""))) if jdk else name

tmp = root / "build" / "checks"
tmp.mkdir(parents=True, exist_ok=True)
with tempfile.TemporaryDirectory(dir=tmp, prefix="feed-") as out:
    flags = ["-Dfile.encoding=UTF-8", "-XX:-UsePerfData", f"-Djava.io.tmpdir={out}"]
    subprocess.run([tool("javac"), *["-J" + flag for flag in flags], "-encoding", "UTF-8",
                    "-cp", jar, "-d", out, root / "android/src/TextPrivacy.java", root / "android/src/BiliFeed.java", root / "android/src/WatchPulse.java", root / "android/src/WatchClock.java",
                    Path(__file__).with_name("FeedCheck.java")], check=True)
    subprocess.run([tool("java"), *flags, "-ea", "-cp", os.pathsep.join([out, str(jar)]),
                    "cn.xiaojing.duo.FeedCheck", *([output.resolve()] if output else [])], check=True)
