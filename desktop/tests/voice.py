"""Exercise the one-shot voice endpoint on loopback. No browser or audio devices."""
from argparse import ArgumentParser
import os
from pathlib import Path
import subprocess
import sys
import tempfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from launch import compile_app, compile_voice


def main():
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("--voice-dir", type=Path)
    args = parser.parse_args()
    with tempfile.TemporaryDirectory(prefix="desk-voice-", ignore_cleanup_errors=True) as tmp:
        root = Path(tmp)
        jar = Path(os.environ["JSON_JAR"])
        base = compile_app(root, jar, tests=True)
        test = ["cn.xiaojing.duo.DeskVoiceCheck", root / "site"]
        if compile_voice(root, root / "absent"):
            raise AssertionError("Missing assets enabled voice")
        subprocess.run([*base, *test, "silent"], timeout=45, check=True)
        # Simulate an installation disappearing after its initial asset check.
        subprocess.run([base[0], "-Djingy.voice=" + str(root / "absent"), *base[1:], *test, "broken"],
                       timeout=45, check=True)
        if args.voice_dir:
            voice = compile_voice(root, args.voice_dir)
            if not voice:
                raise AssertionError("Voice package check failed")
            subprocess.run([base[0], *voice, *base[1:], *test, "voice"], timeout=90, check=True)


if __name__ == "__main__":
    main()
