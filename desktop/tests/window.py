"""Check the packaged local server in headless Chromium against a fresh, disposable profile."""
from pathlib import Path
import os
import subprocess
import sys
import tempfile

tests = Path(__file__).resolve().parent
sys.path.insert(0, str(tests.parent))
from launch import compile_app, launch


def check(key=""):
    with tempfile.TemporaryDirectory(prefix="desktop-test-") as folder:
        dest = Path(folder)
        command = compile_app(dest, Path(os.environ["JSON_JAR"]), tests=not key)
        if not key:
            for test in ("HostCheck", "DeskDialogCheck"):
                subprocess.run([*command, "cn.xiaojing.duo." + test], check=True, timeout=55)
        server, url = launch(command, dest, dest / "profile", key)
        try:
            subprocess.run([os.environ.get("NODE","node"), tests / "window.cjs", *(["--live"] if key else [])],
                           input=url, text=True, check=True, timeout=150)
            if server.wait(timeout=12):
                raise SystemExit("window shutdown failed")
        finally:
            if server.poll() is None:
                server.terminate()
            server.wait()


if __name__ == "__main__":
    check()
