"""Offline sessions check. Set JSON_JAR (org.json), ANDROID_HOME, and optionally PW."""
import argparse
import os
from pathlib import Path
from tempfile import TemporaryDirectory
import subprocess
import sys

here = Path(__file__).resolve().parent
root = here.parents[1]
src = root / 'android/src'
out = root / 'build/session'
out.mkdir(parents=True, exist_ok=True)
sys.path.insert(0, str(root / 'android'))
from build import COMMAND_MODELS, select_command_model


def agent(work, trace, watch_only=False, conversation=None, dialogue=False, command_model=None):
    # Stub only the Android process boundary. Test the same session and prompt code as on-device.
    files = {
        'SystemClock': '''package android.os;
public final class SystemClock {
    public static long now=1000000;
    public static long elapsedRealtime(){return now;}
}''',
        'Context': '''package android.content;
public abstract class Context {
    public static final int MODE_PRIVATE=0;
    public Context getApplicationContext(){return this;}
    public java.io.File getFilesDir(){return new java.io.File(".");}
    public abstract SharedPreferences getSharedPreferences(String name,int mode);
    public android.content.res.AssetManager getAssets(){return new android.content.res.AssetManager();}
}''',
        'AssetManager': '''package android.content.res;
public final class AssetManager {
    public java.io.InputStream open(String key) throws java.io.IOException {
        if(!"persona.txt".equals(key)&&!"pinyin.js".equals(key))throw new AssertionError(key);
        return new java.io.FileInputStream(key);
    }
}''',
        'Base64': '''package android.util;
public final class Base64 {
    public static final int NO_WRAP=2;
    public static String encodeToString(byte[] bytes,int flag){return java.util.Base64.getEncoder().encodeToString(bytes);}
}''',
        'Bindings': '''package cn.xiaojing.duo;
final class DeviceKey {
    static long version;
    static long revision(){return version;}
    static Provider provider(android.content.Context c) throws java.io.IOException {
        if(c instanceof ProviderCheck)return ((ProviderCheck)c).provider();
        if(c instanceof TurnOwnership)return Provider.command(((TurnOwnership)c).key());
        throw new AssertionError("offline");
    }
}
final class MainActivity {
    static android.app.AlertDialog showTouchDialog(android.app.AlertDialog.Builder b){throw new AssertionError("offline");}
}'''}
    for name, body in files.items():
        (work / (name+'.java')).write_text(body, 'utf8')
    (work / 'persona.txt').write_bytes((root / '大肥鱼.md').read_bytes())
    (work / 'pinyin.js').write_bytes((root / 'android/pinyin/pinyin.js').read_bytes())
    android = Path(os.environ['ANDROID_HOME']) / 'platforms/android-35/android.jar'
    cp = os.pathsep.join(map(str, (work, Path(os.environ['JSON_JAR']).resolve(), android.resolve())))
    names = 'SceneMemory PlaySessions AiriSession Backlog DialogueContext Performance BiliFeed WatchPulse WatchMoment WatchMemory WatchNames WatchQuestion PocketAgent WhaleBook Provider ReplyTransport ScreenSource'.split()
    sources = [src / (name+'.java') for name in names] + list(work.glob('*.java')) + [here/'SessionMemory.java',here/'Observations.java',
        here/'ArchiveCapacity.java',here/'ContextWindow.java',here/'TurnOwnership.java',here/'LateFrames.java',here/'ProviderCheck.java']
    select_command_model(sources, work, command_model or COMMAND_MODELS[0])
    if trace or dialogue:
        sources.extend([here/'Conversation.java',here/'WatchReplay.java',here/'WatchVision.java',here/'WatchRecall.java',src/'WatchFrames.java',src/'PageHistory.java'])
    flags = ['-XX:-UsePerfData', '-Dfile.encoding=UTF-8', '-Djava.io.tmpdir='+str(work)]
    subprocess.run(['javac', *['-J'+f for f in flags], '-encoding', 'UTF-8', '-cp', cp, '-d', work, *sources],
                   check=True, cwd=work)
    if dialogue:
        subprocess.run(['java', *flags, '-Djava.awt.headless=true', '-ea', '-cp', cp,
                        'cn.xiaojing.duo.Conversation', root, os.environ.get('NODE','node')], check=True, cwd=work)
        return
    if trace:
        trace = trace.resolve()
        trace.mkdir(parents=True, exist_ok=True)
        flags.extend(['-Djava.awt.headless=true','-Dsession.trace='+str(trace)])
        if conversation:
            flags.append('-Dsession.conversation='+str(conversation.resolve(strict=True)))
        subprocess.run(['java', *flags, '-ea', '-cp', cp, 'cn.xiaojing.duo.WatchReplay', root,
                        os.environ.get('NODE','node')], check=True, cwd=work, timeout=65)
    if watch_only:
        return
    for check in ('ProviderCheck','TurnOwnership','LateFrames','SessionMemory'):
        params = [command_model] if command_model and check == 'ProviderCheck' else []
        subprocess.run(['java', *flags, '-ea', '-cp', cp, 'cn.xiaojing.duo.'+check, *params], check=True, cwd=work)


def stage(work, waits_only):
    import runpy
    assets = work/'assets'
    runpy.run_path(str(root/'android/assets.py'))['prepare_assets'](assets, True)
    for name in (['wait.cjs'] if waits_only else ['segments.cjs','wait.cjs']):
        subprocess.run([os.environ.get('NODE','node'), here/name, assets], check=True, cwd=root)


if __name__ == '__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    mode=parser.add_mutually_exclusive_group()
    mode.add_argument('--web',action='store_true')
    mode.add_argument('--jvm',action='store_true')
    mode.add_argument('--wait',action='store_true',help='Only the WebView wait, interruption and stale reply checks')
    mode.add_argument('--dialogue',action='store_true',help='Offline JSONL conversation with replies supplied on stdin')
    mode.add_argument('--watch-only',action='store_true',help='Only build and replay viewing requests')
    parser.add_argument('--trace-dir',type=Path,help='New output folder for the three synthetic campaign traces')
    parser.add_argument('--command-model',choices=COMMAND_MODELS,help='Compile the same model selection as android/build.py')
    parser.add_argument('--conversation',type=Path,help='Replay an alternative synthetic viewing suite with --watch-only')
    args=parser.parse_args()
    if args.conversation and not args.watch_only:
        parser.error('--conversation requires --watch-only')
    with TemporaryDirectory(dir=out) as temp:
        if not args.web and not args.wait:
            agent(Path(temp),args.trace_dir or (Path(temp) if args.watch_only else None),args.watch_only,args.conversation,args.dialogue,args.command_model)
        if not args.jvm and not args.watch_only and not args.dialogue:
            stage(Path(temp),args.wait)
