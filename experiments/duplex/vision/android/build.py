"""Build a permissionless Android bitmap benchmark with JDK 17+ and SDK 35."""
import argparse
import os
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory
from zipfile import ZipFile, ZIP_DEFLATED

HERE = Path(__file__).resolve().parent
SRC = HERE.parents[3] / "android/src"


def method(name, declaration):
    # Only standalone pure methods. Do not package the host, secrets or network stack.
    text = (SRC / (name + ".java")).read_text(encoding="utf-8")
    start = text.index("    " + declaration + "{")
    return text[start:text.index("\n    }", start) + 6]


def build(out):
    out.mkdir(parents=True, exist_ok=True)
    apk = out / "VisionBench-unsigned.apk"
    if apk.exists():
        raise FileExistsError(apk)
    sdk = Path(os.environ.get("ANDROID_HOME") or os.environ["ANDROID_SDK_ROOT"]).resolve()
    tools = sdk / "build-tools" / os.environ.get("ANDROID_BUILD_TOOLS", "35.0.0")
    platform = sdk / "platforms/android-35/android.jar"
    ext = ".exe" if os.name == "nt" else ""
    jdk = Path(os.environ["JAVA_HOME"]).resolve() / "bin"
    aapt = tools / ("aapt2" + ext)
    align = tools / ("zipalign" + ext)
    with TemporaryDirectory(dir=out) as temp:
        work = Path(temp)
        env = os.environ.copy()
        for key in "TEMP TMP TMPDIR HOME USERPROFILE ANDROID_USER_HOME ANDROID_SDK_HOME XDG_CACHE_HOME".split():
            env[key] = temp
        vm = ["-XX:-UsePerfData", "-Djava.io.tmpdir=" + temp, "-Duser.home=" + temp]

        def run(*args, read=False):
            return subprocess.run(list(map(str, args)), cwd=work, env=env, check=True,
                                  stdout=subprocess.PIPE if read else None, encoding="utf-8").stdout

        original = method("Companion", "private static int[] signature(byte[] jpg)")
        usable = method("WatchFrames", "static boolean usable(int[] key)")
        (work / "Reference.java").write_text(
            "package cn.xiaojing.duo;\nimport android.graphics.*;\nfinal class Reference {\n"
            "    static int[] decode(byte[] jpeg){return signature(jpeg);}\n" + original +
            "\n}\nfinal class WatchFrames {\n" + usable + "\n}\n", encoding="utf-8")
        run(jdk / ("javac" + ext), *["-J" + flag for flag in vm], "--release", "8",
            "-encoding", "UTF-8", "-Xlint:-options", "-cp", platform, "-d", "classes",
            "Reference.java", SRC / "PageHistory.java", HERE.parent / "StillGate.java", HERE / "VisionBench.java")
        with ZipFile(work / "classes.jar", "w") as jar:
            for file in sorted((work / "classes").rglob("*.class")):
                jar.write(file, file.relative_to(work / "classes"))
        run(jdk / ("java" + ext), *vm, "-cp", tools / "lib/d8.jar", "com.android.tools.r8.D8",
            "--min-api", "28", "--lib", platform, "--output", work, "classes.jar")
        run(aapt, "link", "-I", platform, "--manifest", HERE / "AndroidManifest.xml", "-o", "base.apk")
        with ZipFile(work / "base.apk", "a") as z:
            z.write(work / "classes.dex", "classes.dex", ZIP_DEFLATED)
        run(align, "4", "base.apk", "verified.apk")
        run(align, "-c", "4", "verified.apk")
        xml = run(aapt, "dump", "xmltree", "--file", "AndroidManifest.xml", "verified.apk", read=True)
        badge = run(aapt, "dump", "badging", "verified.apk", read=True)
        (out / "manifest.txt").write_text(xml, encoding="utf-8")
        if ("package: name='cn.xiaojing.skydive.vision'" not in badge or
                "launchable-activity: name='cn.xiaojing.duo.VisionBench'" not in badge or
                xml.count("E: activity ") != 1 or any(x in xml for x in
                    ("uses-permission", "E: service", "E: provider", "E: receiver", "E: activity-alias"))):
            raise ValueError("Unexpected manifest")
        with ZipFile(work / "verified.apk") as z:
            if z.testzip() or set(z.namelist()) - {"AndroidManifest.xml", "classes.dex", "resources.arsc"}:
                raise ValueError("Unexpected APK payload")
            if b"Lcn/xiaojing/duo/VisionBench;" not in z.read("classes.dex"):
                raise ValueError("Missing benchmark")
        (work / "verified.apk").replace(apk)
    print(apk, apk.stat().st_size, "bytes, one activity, zero permissions, ZIP and alignment OK")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True)
    build(parser.parse_args().output.resolve())
