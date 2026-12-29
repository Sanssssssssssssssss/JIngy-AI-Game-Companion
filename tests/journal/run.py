"""Run the Android recorder against synthetic events, using a desktop org.json jar."""
import argparse
import json
import os
from pathlib import Path
import subprocess
import tempfile

cli = argparse.ArgumentParser(description=__doc__)
cli.add_argument('jar', type=Path, help='org.json jar on the desktop JVM')
cli.add_argument('output', type=Path, help='parent directory for a fresh test run')
args = cli.parse_args()
jar = args.jar.resolve(strict=True)
args.output.mkdir(parents=True, exist_ok=True)
folder = Path(tempfile.mkdtemp(prefix='journal-', dir=args.output.resolve()))
root = Path(__file__).resolve().parents[2]
src = root/'android/src'
env = os.environ.copy()
env.update(TEMP=str(folder), TMP=str(folder), TMPDIR=str(folder))
tools = Path(os.environ['JAVA_HOME'])/'bin' if os.environ.get('JAVA_HOME') else Path()
flags = ['-XX:-UsePerfData', '-Dfile.encoding=UTF-8', '-Dstdout.encoding=UTF-8', f'-Djava.io.tmpdir={folder}']
print(folder, flush=True)
subprocess.run([str(tools/'javac'), *['-J'+flag for flag in flags], '-encoding', 'UTF-8',
                '-cp', jar, '-d', folder, src/'TurnLog.java', src/'ReplyTransport.java', src/'Performance.java',
                Path(__file__).with_name('JournalCheck.java')], check=True, env=env)
r = subprocess.run([str(tools/'java'), *flags, '-Xmx64m', '-ea', '-cp', os.pathsep.join([str(folder), str(jar)]),
                    'cn.xiaojing.duo.JournalCheck', folder], stdout=subprocess.PIPE,
                   stderr=subprocess.STDOUT, encoding='utf8', errors='replace', env=env)
(folder/'check.log').write_text(r.stdout, 'utf8')
print(r.stdout)
passed = [line[5:] for line in r.stdout.splitlines() if line.startswith('PASS ')]
failed = [line[5:] for line in r.stdout.splitlines() if line.startswith('FAIL ')]
stats = dict(passed=passed, failed=failed, simulated_turns=[96, 144, 192])
(folder/'results.json').write_text(json.dumps(stats, indent=2, ensure_ascii=False), 'utf8')
r.check_returncode()
if len(set(passed)) != 45:
    raise ValueError('Incomplete run')
