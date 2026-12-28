"""Local-only JVM tests, optional Android compile and synthetic desktop Silero pass."""
import argparse
import os
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory
import zipfile

here = Path(__file__).resolve().parent
android = here.parents[2] / "android"
guard = here.parent / "DuplexGuard.java"
bridge = here / "PcmBridge.java"
lab = here.parent / "android-lab"
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--voice-pack", type=Path, help="Local Android voice pack with both AARs")
parser.add_argument("--synth", type=Path, help="Directory with synthesized r*-104.wav fixtures")
args = parser.parse_args()

def run(*command):
    subprocess.run([str(x) for x in command], cwd=out, check=True)

with TemporaryDirectory(prefix="bridge-") as tmp:
    out = Path(tmp)
    flags = ["-Dfile.encoding=UTF-8", "-XX:-UsePerfData", "-Djava.io.tmpdir=" + tmp]
    javac = ["javac", *["-J" + f for f in flags], "-encoding", "UTF-8", "--release", "8", "-Xlint:-options"]
    run(*javac, "-d", out, guard, bridge, here / "BridgeCheck.java",
        lab / "TrialPermit.java", lab / "HandoffReplay.java", lab / "DisconnectCheck.java")
    run("java", *flags, "-ea", "-cp", out, "cn.xiaojing.duo.BridgeCheck")
    run("java", *flags, "-ea", "-cp", out, "cn.xiaojing.duo.DisconnectCheck")
    if args.voice_pack:
        sdk = Path(os.environ["ANDROID_HOME"]).resolve()
        platform = sdk / "platforms/android-35/android.jar"
        d8 = sdk / "build-tools" / os.getenv("ANDROID_BUILD_TOOLS", "35.0.0") / "lib/d8.jar"
        pack = args.voice_pack.resolve()
        jars = [pack / "kotlin-stdlib.jar"]
        for name in ["sherpa-onnx", "onnxruntime-android"]:
            with zipfile.ZipFile(pack / (name + ".aar")) as aar:
                jar = out / (name + ".jar")
                jar.write_bytes(aar.read("classes.jar"))
                jars.append(jar)
        sources = sorted((android / "src").glob("*.java"))
        classes = out / "android"
        run(*javac, "-classpath", os.pathsep.join(map(str, [platform, *jars])), "-d", classes,
            *sources, guard, bridge, here / "AndroidTrial.java")
        with zipfile.ZipFile(out / "bridge.jar", "w") as archive:
            for f in classes.rglob("*.class"):
                archive.write(f, f.relative_to(classes))
        cp = [part for jar in jars for part in ("--classpath", jar)]
        run("java", *flags, "-cp", d8, "com.android.tools.r8.D8", "--lib", platform,
            *cp, "--min-api", "28", "--output", out, "bridge.jar")
        if not (out / "classes.dex").is_file():
            raise AssertionError("D8 output missing")
        print("PASS Android 35 compilation and D8 min API 28", flush=True)
    if args.synth:
        cp = os.pathsep.join([tmp, str(Path(os.environ["ORT_JAR"]).resolve(strict=True))])
        model = Path(os.environ["SPEECH"]).resolve() / "sense/silero_vad_16k_op15.onnx"
        run(*javac, "-classpath", cp, "-d", out, here / "SileroReplay.java")
        run(os.environ.get("ORT_JAVA", "java"), *flags, "-ea", "-cp", cp,
            "cn.xiaojing.duo.SileroReplay", model, args.synth.resolve())
