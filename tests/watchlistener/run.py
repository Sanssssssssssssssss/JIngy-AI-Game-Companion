"""Offline watch checks. Use the same ANDROID_HOME and JSON_JAR as tests/session."""
from pathlib import Path
from tempfile import TemporaryDirectory
import os
import subprocess
import argparse
import zipfile
import lease

cli = argparse.ArgumentParser(description=__doc__)
cli.add_argument("--depth", action="store_true", help="also exercise a 12,299-entry viewing archive")
cli.add_argument("--names-dex", type=Path, help="also export a standalone offline name check for Android ART")
args = cli.parse_args()

here = Path(__file__).resolve().parent
root = here.parents[1]
src = root / "android/src"
android = Path(os.environ["ANDROID_HOME"]) / "platforms/android-35/android.jar"
jar = Path(os.environ["JSON_JAR"]).resolve(strict=True)
work = root / "build/checks"
work.mkdir(parents=True, exist_ok=True)
jdk = Path(os.environ["JAVA_HOME"]) / "bin" if os.getenv("JAVA_HOME") else None

def tool(name):
    return str(jdk / (name + (".exe" if os.name == "nt" else ""))) if jdk else name

with TemporaryDirectory(prefix="watch-", dir=work) as temp:
    path = Path(temp)
    flags = ["-Dfile.encoding=UTF-8", "-XX:-UsePerfData", f"-Djava.io.tmpdir={temp}"]
    compile_java = [tool("javac"), *["-J"+flag for flag in flags], "-encoding", "UTF-8",
                    "--release", "8", "-Xlint:-options"]
    # Check the real system listener against the device API before substituting events.
    subprocess.run([*compile_java, "-cp", android.resolve(strict=True), "-d", path / "device",
                    src / "WatchSnapshot.java", src / "WatchListener.java"], check=True, cwd=temp)
    lease.run(src, path, android, compile_java, [tool("java"), *flags])
    (path / "SystemClock.java").write_text("""package android.os;
public final class SystemClock {
    public static long now=1000000;
    public static long elapsedRealtime(){return now;}
}""", encoding="utf8")
    (path / "Bindings.java").write_text("""package cn.xiaojing.duo;
final class MainActivity {
    int updates;
    void js(String call){updates++;}
}
final class WatchListener {
    static int reads;
    static WatchSnapshot media=WatchSnapshot.empty(false,false);
    static WatchSnapshot read(MainActivity host){reads++;return media.at(android.os.SystemClock.now);}
    static void stop(){}
}""", encoding="utf8")
    cp = os.pathsep.join([temp, str(jar), str(android.resolve())])
    names = "WatchSnapshot WatchClock PageHistory WatchFrames SpeechScene WatchMoment WatchMemory WatchNames WatchQuestion WatchParty AgentStore TextPrivacy PlaySessions SceneMemory DialogueContext Backlog BiliFeed WatchPulse"
    sources = [src / (k + ".java") for k in names.split()]
    subprocess.run([*compile_java, "-cp", cp, "-d", path, *sources, *path.glob("*.java"),
                    *here.glob("*Check.java")], check=True, cwd=temp)
    for test in ("WatchSnapshotCheck", "WatchPartyCheck", "WatchPulseCheck", "WatchFramesCheck", "WatchPartsCheck", "WatchLinkCheck", "WatchNamesCheck"):
        subprocess.run([tool("java"), *flags, "-ea", "-cp", cp, "cn.xiaojing.duo." + test,
                        root / "android/pinyin/pinyin.js"],
                       check=True, cwd=temp)
    if args.names_dex:
        # Desktop Java and Android ICU accept different regex syntax. Package the same
        # assertions and dictionary so the device check needs no other app or data.
        d8 = Path(os.environ["ANDROID_HOME"]) / "build-tools/35.0.0/lib/d8.jar"
        folder = path / "cn/xiaojing/duo"
        classes = [*folder.glob("WatchNames*.class"), folder/"DialogueContext$Round.class"]
        subprocess.run([tool("java"), *flags, "-cp", d8, "com.android.tools.r8.D8",
                        "--min-api", "28", "--force-enable-assertions", "--lib", android,
                        "--output", path, *classes], check=True, cwd=temp)
        with zipfile.ZipFile(args.names_dex, "w", zipfile.ZIP_DEFLATED) as out:
            out.write(path/"classes.dex","classes.dex")
            out.write(root/"android/pinyin/pinyin.js","pinyin.js")
    if args.depth:
        subprocess.run([tool("javac"), "-encoding", "UTF-8", "-cp", cp, "-d", path,
                        root / "experiments/watch/Depth.java"], check=True, cwd=temp)
        subprocess.run([tool("java"), *flags, "-ea", "-cp", cp, "cn.xiaojing.duo.Depth"],
                       check=True, cwd=temp)
