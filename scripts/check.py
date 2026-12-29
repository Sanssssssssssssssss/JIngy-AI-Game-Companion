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
files = [src / (name+'.java') for name in ['SceneMemory','PageHistory','PageCadence','ReplyTransport','VoicePause','VoiceCurve']]
classpath = str(out)
if os.environ.get('JSON_JAR'):
    classpath += os.pathsep + str(Path(os.environ['JSON_JAR']).resolve())
    files.append(src / 'Provider.java')
    tests.append(root / 'tests/providers/AgentProviderCheck.java')
else:
    print('SKIP agent provider protocol checks. Set JSON_JAR to an org.json jar to enable them.')
run(tool('javac'), *['-J'+s for s in flags], '-encoding', 'UTF-8', '-cp', classpath, '-d', out, *files, *tests)
for test in tests:
    run(tool('java'), *flags, '-ea', '-cp', classpath, 'cn.xiaojing.duo.' + test.stem)
