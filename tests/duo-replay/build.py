"""Build an unsigned, permissionless WebView stage replay from synthetic JSON cases."""
import argparse
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
from tempfile import TemporaryDirectory
from zipfile import ZIP_DEFLATED, ZipFile

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parents[1] / "android"))
sys.dont_write_bytecode = True
from assets import prepare_assets


def stage(dest, cases):
    prepare_assets(dest, voice=True)
    # Only the Android stage. Keep its third-party notices alongside the code.
    for unused in ("persona.txt", "index.html", "preview.js", "preview.css"):
        (dest / unused).unlink()
    for name in ("init.js", "duplex.js", "replay.js"):
        shutil.copyfile(HERE / name, dest / name)
    # An external script avoids interpreting fixture text as HTML or object literals.
    data = json.dumps(json.loads(cases.read_text("utf-8-sig")), ensure_ascii=False,
                      allow_nan=False, separators=(",", ":"))
    (dest / "cases.js").write_text("window.stageCases=JSON.parse(" + json.dumps(data) + ");", "utf-8")
    page = dest / "pocket.html"
    html = page.read_text("utf-8")
    head = '<meta charset="utf-8">'
    if html.count(head) != 1 or html.count("</html>") != 1:
        raise ValueError("Unrecognized stage page")
    html = html.replace(head, head + '<script src="init.js"></script>')
    page.write_text(html.replace("</html>", '<script src="cases.js"></script><script src="duplex.js"></script>'
                                '<script src="replay.js"></script></html>'), "utf-8")


def build(cases, out):
    out.mkdir(parents=True, exist_ok=True)
    target = out / "StageReplay-unsigned.apk"
    if target.exists():
        raise FileExistsError(target)
    sdk = Path(os.environ.get("ANDROID_HOME") or os.environ["ANDROID_SDK_ROOT"]).resolve()
    platform = sdk / "platforms/android-35/android.jar"
    tools = sdk / "build-tools" / os.environ.get("ANDROID_BUILD_TOOLS", "35.0.0")
    jdk = Path(os.environ["JAVA_HOME"]).resolve() / "bin"
    ext = ".exe" if os.name == "nt" else ""
    aapt, align = (tools / (name + ext) for name in ("aapt2", "zipalign"))
    with TemporaryDirectory(dir=out) as temp:
        work = Path(temp)
        env = os.environ.copy()
        for key in "TEMP TMP TMPDIR HOME USERPROFILE ANDROID_USER_HOME ANDROID_SDK_HOME XDG_CACHE_HOME".split():
            env[key] = temp
        vm = ["-XX:-UsePerfData", "-Djava.io.tmpdir=" + temp, "-Duser.home=" + temp]

        def run(*cmd):
            return subprocess.run(list(map(str, cmd)), check=True, cwd=work, env=env,
                                  stdout=subprocess.PIPE, encoding="utf-8").stdout

        stage(work / "assets", cases)
        run(aapt, "link", "-I", platform, "--manifest", HERE / "AndroidManifest.xml",
            "-A", "assets", "-0", "webp", "-o", "resources.apk")
        run(jdk / ("javac" + ext), *["-J" + v for v in vm], "--release", "8", "-encoding", "UTF-8",
            "-Xlint:-options", "-cp", platform, "-d", "classes", HERE / "StageReplay.java")
        run(jdk / ("java" + ext), *vm, "-cp", tools / "lib/d8.jar", "com.android.tools.r8.D8",
            "--lib", platform, "--min-api", "28", "--output", work, *sorted((work / "classes").rglob("*.class")))
        with ZipFile(work / "resources.apk") as src, ZipFile(work / "app.apk", "w") as apk:
            for item in src.infolist():
                apk.writestr(item.filename, src.read(item), item.compress_type)
            apk.write(work / "classes.dex", "classes.dex", ZIP_DEFLATED)
        run(align, "4", "app.apk", "aligned.apk")
        run(align, "-c", "4", "aligned.apk")
        xml = run(aapt, "dump", "xmltree", "--file", "AndroidManifest.xml", "aligned.apk")
        (out / "manifest.txt").write_text(xml, "utf-8")
        if ('package="cn.xiaojing.skydive.stage"' not in xml or '="cn.xiaojing.duo.StageReplay"' not in xml
                or xml.count("E: activity ") != 1 or "debuggable(0x0101000f)=true" not in xml or
                any(x in xml for x in ("uses-permission", "E: activity-alias", "E: provider", "E: service", "E: receiver"))):
            raise ValueError("Unexpected test manifest")
        with ZipFile(work / "aligned.apk") as apk:
            expected = {p.relative_to(work).as_posix() for p in (work / "assets").rglob("*") if p.is_file()}
            expected.update(("AndroidManifest.xml", "classes.dex"))
            if apk.testzip() or set(apk.namelist()) - {"resources.arsc"} != expected:
                raise ValueError("Unexpected replay payload")
        (work / "aligned.apk").replace(target)
    print(target, target.stat().st_size, "bytes, one activity, zero permissions, ZIP and alignment OK")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cases", type=Path, required=True, help="Synthetic cases to bundle locally")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    build(args.cases.resolve(), args.output.resolve())
