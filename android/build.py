"""Build an unsigned APK with Python, the Android SDK and a JDK."""
import argparse
import os
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import xml.etree.ElementTree as ET
import zipfile

sys.dont_write_bytecode = True
from assets import prepare_assets
from voice_assets import prepare_voice, VOICE_SOURCES

HERE = Path(__file__).resolve().parent
OUTPUT = HERE.parent / "build/android"
PACKAGE = "cn.xiaojing.open"
NS = "http://schemas.android.com/apk/res/android"
EXE = ".exe" if os.name == "nt" else ""


def manifest(path, voice):
    ET.register_namespace("android", NS)
    android = "{" + NS + "}"
    root = ET.parse(HERE / "AndroidManifest.xml").getroot()
    source = root.get("package")
    root.set("package", PACKAGE)
    app = root.find("application")
    app.set(android + "label", "JIngy 小鲸 · 社区版")
    # Keep the Java namespace when installing alongside a private build.
    for node in app:
        name = node.get(android + "name", "")
        if name.startswith("."):
            node.set(android + "name", source + name)
        if name == ".GameReader":
            node.set(android + "label", "JIngy 小鲸 · 社区版游戏伴读")
        if android + "taskAffinity" in node.attrib:
            node.set(android + "taskAffinity", PACKAGE + ".stage")
    if not voice:
        for node in list(root):
            if node.get(android + "name") in ("android.permission.RECORD_AUDIO", "android.hardware.microphone"):
                root.remove(node)
    ET.ElementTree(root).write(path, encoding="utf-8")


def build(pack):
    sdk = os.getenv("ANDROID_HOME") or os.getenv("ANDROID_SDK_ROOT")
    jdk = os.getenv("JAVA_HOME")
    if not sdk or not jdk:
        raise ValueError("Set ANDROID_HOME and JAVA_HOME. See docs/android.md.")
    tools = Path(sdk) / "build-tools" / os.getenv("ANDROID_BUILD_TOOLS", "35.0.0")
    android = Path(sdk) / "platforms/android-35/android.jar"
    aapt = tools / ("aapt2" + EXE)
    zipalign = tools / ("zipalign" + EXE)
    d8 = tools / "lib/d8.jar"
    java = Path(jdk) / "bin" / ("java" + EXE)
    javac = Path(jdk) / "bin" / ("javac" + EXE)
    for item in (android, aapt, zipalign, d8, java, javac):
        if not item.is_file() or not item.is_absolute():
            raise ValueError(f"Expected an absolute path to an installed tool: {item}")
    if OUTPUT.resolve() != OUTPUT:
        raise ValueError("Build output must stay in this checkout")
    OUTPUT.mkdir(parents=True, exist_ok=True)
    target = OUTPUT / ("JIngy-voice-unsigned.apk" if pack else "JIngy-text-unsigned.apk")
    with TemporaryDirectory(prefix="compile-", dir=OUTPUT) as tmp:
        work = Path(tmp)
        env = os.environ.copy()
        for k in ("TEMP","TMP","TMPDIR","HOME","USERPROFILE","ANDROID_USER_HOME","ANDROID_SDK_HOME","XDG_CACHE_HOME"):
            env[k] = tmp
        vm = [f"-Djava.io.tmpdir={tmp}", f"-Duser.home={tmp}", "-XX:-UsePerfData"]

        def run(*args):
            subprocess.run([str(a) for a in args], cwd=work, env=env, check=True)

        sources = sorted((HERE / "src").glob("*.java"))
        jars, entries = [], {}
        if pack:
            jars, entries = prepare_voice(pack.resolve(), work)
        else:
            sources = [s for s in sources if s.name not in VOICE_SOURCES]
            sources.append(HERE / "text/Speech.java")
        prepare_assets(work / "assets", bool(pack))
        manifest(work / "AndroidManifest.xml", bool(pack))
        run(aapt, "compile", "--dir", HERE / "res", "-o", "res.zip")
        run(aapt, "link", "-I", android, "--manifest", "AndroidManifest.xml", "-A", "assets",
            "-0", "webp", "-o", "resources.apk", "res.zip")
        classes = work / "classes"
        classes.mkdir()
        run(javac, *["-J"+v for v in vm], "-encoding", "UTF-8", "--release", "8", "-Xlint:-options",
            "-classpath", os.pathsep.join(map(str, [android, *jars])), "-d", classes, *sources)
        with zipfile.ZipFile(work / "classes.jar", "w") as z:
            for f in sorted(classes.rglob("*.class")):
                z.write(f, f.relative_to(classes))
        run(java, *vm, "-cp", d8, "com.android.tools.r8.D8", "--lib", android,
            "--min-api", "28", "--output", work, "classes.jar", *jars)
        # Write fresh ZIP headers before zipalign. Appending in place preserves
        # aapt2's per-entry padding but rewrites its matching directory entries.
        with zipfile.ZipFile(work / "resources.apk") as compiled, zipfile.ZipFile(work / "app.apk", "w") as z:
            for entry in compiled.infolist():
                z.writestr(entry.filename, compiled.read(entry), entry.compress_type)
            for dex in sorted(work.glob("classes*.dex")):
                z.write(dex, dex.name, zipfile.ZIP_DEFLATED)
            for name, path in entries.items():
                # Hojo maps the model files with AssetManager.openFd.
                z.write(path, name, zipfile.ZIP_DEFLATED if name.startswith("lib/") else zipfile.ZIP_STORED)
        run(zipalign, "4", "app.apk", "aligned.apk")
        run(zipalign, "-c", "4", "aligned.apk")
        with zipfile.ZipFile(work / "aligned.apk") as z:
            required = {"assets/index.html", "assets/pocket.html", "assets/persona.txt",
                        "assets/pinyin.js", "assets/airi.js", "assets/airi-notice.txt",
                        "classes.dex", "AndroidManifest.xml", *entries}
            missing = required.difference(z.namelist())
            if missing or z.testzip():
                raise ValueError(f"APK integrity check failed, missing {sorted(missing)}")
        (work / "aligned.apk").replace(target)
    print(f"{target} ({target.stat().st_size:,} bytes)")


if __name__ == "__main__":
    args = argparse.ArgumentParser(description=__doc__)
    args.add_argument("--voice-pack", type=Path, help="Local offline speech dependencies described in docs/android.md")
    try:
        build(args.parse_args().voice_pack)
    except (OSError, ValueError, zipfile.BadZipFile, subprocess.CalledProcessError) as exc:
        sys.exit(f"Build failed: {exc}")
