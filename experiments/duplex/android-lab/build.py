"""Build and inspect an unsigned offline ARM64 lab APK from a local JIngy voice pack."""
import argparse
import os
from pathlib import Path
import shutil
import struct
import subprocess
import sys
from tempfile import TemporaryDirectory
import zipfile

HERE = Path(__file__).resolve().parent
BRIDGE = HERE.parent / "bridge"
ANDROID = HERE.parents[2] / "android"
PACKAGE = "cn.xiaojing.skydive.lab"
ACTIVITY = "cn.xiaojing.duo.SkyDiveLab"
sys.dont_write_bytecode = True
sys.path.insert(0, str(ANDROID))
from voice_assets import AARS


def assets(pack, work):
    # Reuse the mobile runtime, but include only the models PocketVoice and Listen open here.
    names = ("sense/model.int8.onnx", "sense/tokens.txt", "sense/silero_vad_16k_op15.onnx",
             "suxin/suxin.onnx", "suxin/tokens.txt", "suxin/lexicon.txt",
             "suxin/phone.fst", "suxin/number.fst", "suxin/date.fst")
    files = {"assets/speech/" + name: pack / "speech" / name for name in names}
    for name in ("NOTICE.txt", "suxin/LICENSE"):
        path = pack / "speech" / name
        if path.is_file():
            files["assets/speech/" + name] = path
    jars = [pack / "kotlin-stdlib.jar"]
    for name, libraries in AARS.items():
        with zipfile.ZipFile(pack / name) as aar:
            if name == "sherpa-onnx.aar":
                jar = work / "sherpa.jar"
                jar.write_bytes(aar.read("classes.jar"))
                jars.append(jar)
            for lib in libraries:
                if lib == "libonnxruntime4j_jni.so":
                    continue
                dest = work / lib
                with aar.open("jni/arm64-v8a/" + lib) as source, dest.open("wb") as target:
                    shutil.copyfileobj(source, target)
                files["lib/arm64-v8a/" + lib] = dest
    if not all(f.is_file() and f.stat().st_size for f in [*files.values(), *jars]):
        raise ValueError("Incomplete local pack")
    return jars, files


def definitions(dex):
    """Resolve class definitions from the DEX tables, ignoring unused string references."""
    if not dex.startswith(b"dex\n"):
        raise ValueError("Missing DEX header")
    def number(offset):
        return struct.unpack_from("<I", dex, offset)[0]
    strings, types, count, defs = (number(k) for k in (60, 68, 96, 100))
    for i in range(count):
        idx = number(defs + 32*i)
        descriptor = number(types + 4*idx)
        off = number(strings + 4*descriptor)
        while dex[off] & 128:
            off += 1
        yield dex[off + 1:dex.index(0, off + 1)].decode("ascii", "replace")


def build(pack, out, replay=False):
    package = "cn.xiaojing.skydive.replay" if replay else PACKAGE
    activity = "cn.xiaojing.duo.SilentReplay" if replay else ACTIVITY
    out.mkdir(exist_ok=True, parents=True)
    target = out / ("SilentReplay-arm64-unsigned.apk" if replay else "SkyDiveLab-arm64-unsigned.apk")
    if target.exists():
        raise ValueError("Choose a new output directory")
    sdk = Path(os.environ.get("ANDROID_HOME") or os.environ["ANDROID_SDK_ROOT"]).resolve()
    tools = sdk / "build-tools" / os.environ.get("ANDROID_BUILD_TOOLS", "35.0.0")
    platform = sdk / "platforms/android-35/android.jar"
    binary = ".exe" if os.name == "nt" else ""
    jdk = Path(os.environ["JAVA_HOME"]).resolve() / "bin"
    java, javac = [jdk / (k + binary) for k in ("java", "javac")]
    aapt, align = [tools / (k + binary) for k in ("aapt2", "zipalign")]
    with TemporaryDirectory(dir=out, prefix="lab-") as scratch:
        work = Path(scratch)
        env = os.environ.copy()
        for key in ("TEMP", "TMP", "TMPDIR", "HOME", "USERPROFILE", "ANDROID_USER_HOME",
                    "ANDROID_SDK_HOME", "XDG_CACHE_HOME"):
            env[key] = scratch
        vm = ["-XX:-UsePerfData", "-Djava.io.tmpdir=" + scratch, "-Duser.home=" + scratch]
        def run(*command, capture=False):
            return subprocess.run(list(map(str, command)), cwd=work, env=env, check=True,
                                  stdout=subprocess.PIPE if capture else None, encoding="utf-8").stdout
        flags = ["-J"+s for s in vm] + ["--release", "8", "-encoding", "UTF-8", "-Xlint:-options"]
        shared = [HERE.parent / "DuplexGuard.java", BRIDGE / "PcmBridge.java", HERE / "TrialPermit.java"]
        run(javac, *flags, "-d", "tests", *shared, HERE / "HandoffReplay.java", HERE / "DisconnectCheck.java")
        run(java, *vm, "-ea", "-cp", "tests", "cn.xiaojing.duo.DisconnectCheck")
        jars, files = assets(pack, work)
        entry = ["SilentReplay.java", "HandoffReplay.java"] if replay else ["SkyDiveLab.java", "LabSession.java"]
        sources = [*shared, BRIDGE / "AndroidTrial.java", HERE / "Recorder.java", *[HERE / n for n in entry],
                   *[ANDROID / "src" / (k + ".java") for k in ("Listen", "VoicePause", "PocketVoice")]]
        run(javac, *flags, "-classpath", os.pathsep.join(map(str, [platform, *jars])), "-d", "classes", *sources)
        with zipfile.ZipFile(work / "lab.jar", "w") as z:
            for f in sorted((work / "classes").rglob("*.class")):
                z.write(f, f.relative_to(work / "classes"))
        run(java, *vm, "-cp", tools / "lib/d8.jar", "com.android.tools.r8.D8", "--min-api", "28",
            "--lib", platform, "--output", work, "lab.jar", *jars)
        run(aapt, "compile", "--dir", HERE / "res", "-o", "res.zip")
        run(aapt, "link", "-I", platform, "--manifest", HERE / ("ReplayManifest.xml" if replay else "AndroidManifest.xml"),
            "-o", "base.apk", "res.zip")
        with zipfile.ZipFile(work / "base.apk") as base, zipfile.ZipFile(work / "raw.apk", "w") as result:
            for item in base.infolist():
                result.writestr(item.filename, base.read(item), item.compress_type)
            for f in sorted(work.glob("classes*.dex")):
                result.write(f, f.name, zipfile.ZIP_DEFLATED)
            for name, path in files.items():
                result.write(path, name, zipfile.ZIP_DEFLATED if name.startswith("lib/") else zipfile.ZIP_STORED)
        run(align, "4", "raw.apk", "verified.apk")
        run(align, "-c", "4", "verified.apk")
        details = run(aapt, "dump", "badging", "verified.apk", capture=True)
        permissions = run(aapt, "dump", "permissions", "verified.apk", capture=True)
        manifest = run(aapt, "dump", "xmltree", "--file", "AndroidManifest.xml", "verified.apk", capture=True)
        (out / "manifest.txt").write_text(manifest, encoding="utf-8")
        (out / "badging.txt").write_text(details, encoding="utf-8")
        if (f"package: name='{package}'" not in details or f"launchable-activity: name='{activity}'" not in details or
            manifest.count("E: uses-permission") != int(not replay) or
            ("android.permission.RECORD_AUDIO" in permissions) != (not replay) or
            manifest.count("E: activity ") != 1 or any(s in manifest for s in
            ("INTERNET", "E: service", "E: provider", "E: receiver", "E: activity-alias"))):
            raise ValueError("Unexpected manifest, inspect manifest.txt and badging.txt")
        with zipfile.ZipFile(work / "verified.apk") as apk:
            expected = {"AndroidManifest.xml", "resources.arsc", "classes.dex", *files}
            if expected.difference(apk.namelist()) or apk.testzip():
                raise ValueError("APK missing runtime components or ZIP check failed")
            if any(name.startswith("META-INF/") for name in apk.namelist()):
                raise ValueError("Unexpected metadata")
            classes = {c for name in apk.namelist() if name.endswith(".dex") for c in definitions(apk.read(name))}
        namespace = "Lcn/xiaojing/duo/"
        app = {c[len(namespace):-1].split("$")[0] for c in classes if c.startswith(namespace)}
        allowed = {path.stem for path in sources}
        required = {"Lcom/k2fsa/sherpa/onnx/"+k+";" for k in ("OfflineRecognizer", "Vad", "OfflineTts")}
        if app != allowed or not required <= classes:
            raise ValueError(f"Unexpected DEX classes {app ^ allowed}, missing {required - classes}")
        (out / "dex.txt").write_text("\n".join(sorted(classes)), encoding="utf-8")
        print("PASS Android 35, min API 28, one activity, ZIP integrity and alignment",
              "no permissions" if replay else "RECORD_AUDIO only")
        print("PASS DEX", len(classes), "classes. Application sources", sorted(app))
        (work / "verified.apk").replace(target)
    print(target, target.stat().st_size, "bytes")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--voice-pack", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--replay", action="store_true", help="Build the silent, permissionless synthetic benchmark")
    args = parser.parse_args()
    build(args.voice_pack.resolve(), args.output.resolve(), args.replay)
