"""Run the guide JSONL dialogue. --offline substitutes a local search fixture."""
import argparse
import os
from pathlib import Path
import subprocess
import tempfile


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--offline", action="store_true", help="use synthetic evidence, keep model requests on stdio")
    args = parser.parse_args()
    for key in ("JAVA_HOME", "JSON_JAR"):
        if not os.environ.get(key):
            parser.error(f"Set {key}")
    jdk = Path(os.environ["JAVA_HOME"]) / "bin"
    jar = Path(os.environ["JSON_JAR"]).resolve()
    if not jar.is_file():
        parser.error("JSON_JAR must point to an org.json jar")
    here = Path(__file__).resolve().parent
    root = here.parents[1]
    src = root / "android/src"
    classes = [src / (name + ".java") for name in ("GuideThread", "GuideSearch", "GuideAssistant", "ReplyTransport")]
    # Keep compiler files beside the workspace when the system temp is on C:.
    base = Path(os.environ.get("TMPDIR") or os.environ.get("TEMP") or root).resolve()
    if not base.is_dir() or base.drive.lower() != root.drive.lower():
        base = root
    with tempfile.TemporaryDirectory(prefix="guide-dialogue-", dir=base) as work:
        env = dict(os.environ, TMP=work, TEMP=work, TMPDIR=work)
        flags = ["-XX:-UsePerfData", "-Djava.io.tmpdir="+work, "-Dfile.encoding=UTF-8"]
        subprocess.run([jdk/"javac", *["-J"+f for f in flags], "-encoding", "UTF-8", "-cp", jar,
                        "-d", work, *classes, here/"GuideDialogue.java"], env=env, check=True)
        cmd = [jdk/"java", *flags, "-cp", work+os.pathsep+str(jar), "cn.xiaojing.duo.GuideDialogue"]
        if args.offline:
            cmd.append("--offline")
        return subprocess.call(cmd, env=env)


if __name__ == "__main__":
    raise SystemExit(main())
