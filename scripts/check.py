"""Run the platform-independent Android checks with a JDK. No device or API key."""
from pathlib import Path
import os
import subprocess

root = Path(__file__).resolve().parents[1]
src = root / 'android' / 'src'
tests = sorted((root/'tests').glob('*Check.java'))
out = root / 'build' / 'checks'
out.mkdir(parents=True, exist_ok=True)
jdk = Path(os.environ['JAVA_HOME']) / 'bin' if os.environ.get('JAVA_HOME') else None
def tool(name):
    return str(jdk / (name + ('.exe' if os.name == 'nt' else ''))) if jdk else name
def run(*args):
    subprocess.run(args, cwd=root, check=True)
flags = ['-Dfile.encoding=UTF-8', '-XX:-UsePerfData', f'-Djava.io.tmpdir={out}']
files = [src / (name+'.java') for name in ['SceneMemory','PageHistory','PageCadence','ReplyTransport','CompanyReply','VoicePause','VoiceCurve']]
run(tool('javac'), *['-J'+s for s in flags], '-encoding', 'UTF-8', '-d', out, *files, *tests)
for test in tests:
    run(tool('java'), *flags, '-ea', '-cp', out, 'cn.xiaojing.duo.' + test.stem)
