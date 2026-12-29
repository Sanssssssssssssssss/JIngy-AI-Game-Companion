"""Build the desktop stage and open one private app window."""
import argparse
import getpass
import hashlib
import os
from pathlib import Path
import re
import runpy
import shutil
import subprocess
import sys
import tempfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
ANDROID = ROOT / "android"
CORE = """AgentHost AgentStore SceneMemory TextPrivacy PlaySessions AiriSession Backlog DialogueContext
Performance BiliFeed WatchPulse WatchMoment WatchMemory WatchNames WatchQuestion
PocketAgent WhaleBook Provider ReplyTransport ScreenSource""".split()
JSON_SHA256 = "3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed"
VOICE_FILES = {
    "onnxruntime-1.32.0.jar": "5f14563a52ac9dd5166c18b18ce837fd7589d4834e76e4e552c7b053d4b0538c",
    "models/voice.bin": "8d7e648719faba02c5f41686e4d98b3205def52873b2700d267ccb0caee6050a",
    "models/lm.onnx": "fab7c0acb6778368ddcb9108fb96a06a654bcc26751fd3b69f8065f07af4cd90",
    "models/fine.onnx": "6f348bb60ffa5a734d07ef940faefc16c1a9dc41560517ac342c997b42430500",
    "models/decoder.onnx": "3d4c418b1b0fe0d48e624803123f302ad133d5c17e945194f33accdaa8fa51f2",
    "models/vocab.txt": "4217e147d56142c7c6bbb99cea798417af23790227f76c5157b59e2dc3db451a",
}


def compile_voice(dest, directory):
    """Build only the shared file-backed synthesizer. Keep native code outside the server JVM."""
    if not directory:
        return []
    try:
        root = Path(directory).resolve(strict=True)
        java = root / "jre/bin" / ("java.exe" if os.name == "nt" else "java")
        if not java.is_file() or java.resolve() != java or any(os.pathsep in str(p) for p in (root, dest)):
            raise ValueError()
        for name, expected in VOICE_FILES.items():
            path = root / name
            if not path.is_file() or path.resolve() != path:
                raise ValueError()
            digest = hashlib.sha256()
            with path.open("rb") as file:
                for chunk in iter(lambda: file.read(1024 * 1024), b""):
                    digest.update(chunk)
            if digest.hexdigest() != expected:
                raise ValueError()
        voice = dest / "voice"
        voice.mkdir()
        # Drop just the AssetManager adapter from the temporary copy. This keeps
        # the Android SDK out of the desktop build and one implementation of Hojo.
        code = (ANDROID / "src/HojoVoice.java").read_text("utf-8")
        a = code.index("    public HojoVoice(AssetManager ")
        b = code.index("    public HojoVoice(Source ", a)
        code = re.sub(r"^import android\.content\.res\.\w+;\n", "", code[:a] + code[b:], flags=re.M)
        source = voice / "HojoVoice.java"
        source.write_text(code, encoding="utf-8")
        subprocess.run(["javac", "--release", "17", "-encoding", "UTF-8", "-proc:none",
                        "-cp", root / "onnxruntime-1.32.0.jar", "-d", voice, source,
                        ANDROID / "src/VoiceCurve.java", HERE / "src/VoiceWorker.java"],
                       check=True, stderr=subprocess.DEVNULL, timeout=60)
        return ["-Djingy.voice=" + str(root)]
    except (OSError, ValueError, subprocess.SubprocessError):
        print("本地语音未就绪，仍可使用文字对话。", file=sys.stderr)
        return []


def compile_app(dest, jar, tests=False, voice_dir=None):
    if not jar.is_file() or hashlib.sha256(jar.read_bytes()).hexdigest() != JSON_SHA256:
        raise SystemExit("请用 JSON_JAR 指向 org.json 20240303 的原版 jar。")
    classes = dest / "classes"
    classes.mkdir(parents=True)
    sources = [ANDROID / "src" / (name + ".java") for name in CORE]
    sources.extend(p for p in sorted((HERE / "src").glob("*.java")) if p.name != "VoiceWorker.java")
    subprocess.run(["javac", "--release", "17", "-encoding", "UTF-8", "-proc:none",
                    "-cp", jar, "-d", classes, *sources], check=True)
    if tests:
        subprocess.run(["javac", "--release", "21", "-encoding", "UTF-8", "-proc:none",
                        "-cp", os.pathsep.join(map(str, (classes, jar))), "-d", classes,
                        *sorted((HERE / "tests").glob("*.java"))], check=True)
    site = dest / "site"
    runpy.run_path(str(ANDROID / "assets.py"))["prepare_assets"](site)
    index = site / "index.html"
    stage = index.read_text("utf-8").partition("<!-- WEB PREVIEW -->")[0]
    stage = re.sub(r"<title>.*?(?=<link rel=\"stylesheet\")",
                   "<title>JIngy 小鲸</title>\n", stage, count=1, flags=re.S)
    (site / "desktop").mkdir()
    for name in ("api.js", "voice.js", "stage.js", "stage.css"):
        shutil.copyfile(HERE / "web" / name, site / "desktop" / name)
    body = (HERE / "web/stage.inc.html").read_text("utf-8")
    index.write_text(stage + body + "\n</html>", "utf-8")
    return ["java", *compile_voice(dest, voice_dir), "-Djava.awt.headless=true", "-Dfile.encoding=UTF-8",
            "-Djava.io.tmpdir=" + str(dest), "-cp", os.pathsep.join(map(str, (classes, jar)))]


def launch(command, dest, data, key):
    if key and not re.fullmatch(r"[A-Za-z0-9._~-]{12,256}", key):
        raise SystemExit("请检查密钥格式。")
    proc = subprocess.Popen([*command, "cn.xiaojing.duo.DesktopServer", dest / "site", data],
                            stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True, encoding="utf-8")
    try:
        proc.stdin.write(key + "\n")
        proc.stdin.close()
        url = proc.stdout.readline().strip()
        if not re.fullmatch(r"http://127\.0\.0\.1:[0-9]+/#[A-Za-z0-9_-]{32}", url):
            raise SystemExit("本地窗口未能启动。")
        return proc, url
    except BaseException:
        if proc.poll() is None:
            proc.terminate()
        proc.wait()
        raise


def browser_path():
    for name in ("msedge", "google-chrome", "chromium", "chrome"):
        if found := shutil.which(name):
            return Path(found)
    for folder in ("ProgramFiles(x86)", "ProgramFiles"):
        if folder in os.environ:
            for path in ("Microsoft/Edge/Application/msedge.exe", "Google/Chrome/Application/chrome.exe"):
                exe = Path(os.environ[folder]) / path
                if exe.is_file():
                    return exe
    raise SystemExit("请用 --browser 指定 Edge、Chrome 或 Chromium。")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--data", type=Path, required=True, help="会话资料目录，请选自己的本地私有目录")
    parser.add_argument("--browser", type=Path)
    parser.add_argument("--voice-dir", type=Path, help="可选，本机可信的 Hojo 104 语音目录（含专用 JRE）")
    conn = parser.add_mutually_exclusive_group()
    conn.add_argument("--preview", action="store_true")
    conn.add_argument("--key-stdin", action="store_true", help="从凭据管理程序的管道读取一行")
    args = parser.parse_args()
    data = args.data.absolute()
    if data.resolve().is_relative_to(ROOT):
        raise SystemExit("请把会话资料放在仓库外。")
    browser = args.browser or browser_path()
    if not browser.is_file():
        raise SystemExit("找不到浏览器。")
    data.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="stage-", dir=data, ignore_cleanup_errors=True) as folder:
        dest = Path(folder)
        for var in ("TEMP", "TMP", "TMPDIR"):
            os.environ[var] = str(dest)
        command = compile_app(dest, Path(os.environ.get("JSON_JAR", "")), voice_dir=args.voice_dir)
        key = ""
        if not args.preview:
            if args.key_stdin:
                if sys.stdin.isatty():
                    raise SystemExit("请用凭据管理程序的管道传入密钥。")
                key = sys.stdin.readline().strip()
            else:
                if not sys.stdin.isatty():
                    raise SystemExit("请使用交互终端输入密钥。")
                key = getpass.getpass("Command Code API key: ").strip()
            if not key:
                raise SystemExit("未收到密钥。试穿装扮可以用 --preview。")
        server, url = launch(command, dest, data, key)
        del key
        try:
            app = subprocess.Popen([browser, "--app=" + url, "--user-data-dir=" + str(dest / "browser"),
                                    "--no-first-run", "--disable-sync", "--disable-background-networking"],
                                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            del url
            try:
                while app.poll() is None and server.poll() is None:
                    try:
                        server.wait(timeout=1)
                    except subprocess.TimeoutExpired:
                        pass
                if server.poll() is None:
                    # The window's pagehide posts close. A crashed browser cannot.
                    try:
                        server.wait(timeout=5)
                    except subprocess.TimeoutExpired:
                        server.terminate()
                elif app.poll() is None:
                    try:
                        app.wait(timeout=4)
                    except subprocess.TimeoutExpired:
                        # This process owns only the disposable app profile.
                        app.terminate()
                raise SystemExit(server.wait())
            finally:
                if app.poll() is None:
                    app.terminate()
                app.wait()
        finally:
            if server.poll() is None:
                server.terminate()
            server.wait()


if __name__ == "__main__":
    main()
