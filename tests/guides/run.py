"""Exercise the app's guide classes. Remote checks require an explicit --live flag."""
import argparse
import json
import os
from collections import Counter
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory

here = Path(__file__).resolve().parent
root = here.parents[1]
src = root/'android/src'
parser = argparse.ArgumentParser()
parser.add_argument('--live', action='store_true')
parser.add_argument('--output', type=Path)
args = parser.parse_args()
sdk = os.getenv('ANDROID_HOME') or os.getenv('ANDROID_SDK_ROOT')
if not sdk:
    parser.error('Set ANDROID_HOME to an Android SDK with platform 35')
android = Path(sdk)/'platforms/android-35/android.jar'
if not android.is_file():
    parser.error(f'Missing {android}')
out = root/'build/guides'
out.mkdir(parents=True, exist_ok=True)
jdk = Path(os.environ['JAVA_HOME'])/'bin' if os.getenv('JAVA_HOME') else Path()
with TemporaryDirectory(dir=out) as work:
    # Provide only the host activity signatures. No Android dialogs are instantiated.
    stub = Path(work)/'MainActivity.java'
    stub.write_text("""package cn.xiaojing.duo;
abstract class MainActivity extends android.app.Activity {
    abstract boolean active();
    static android.app.AlertDialog showTouchDialog(android.app.AlertDialog.Builder b){
        throw new AssertionError("unexpected dialog");
    }
}
""", 'utf8')
    flags = ['-XX:-UsePerfData', '-Djava.io.tmpdir='+work, '-Dfile.encoding=UTF-8', '-Dstdout.encoding=UTF-8']
    subprocess.run([jdk/'javac', *['-J'+s for s in flags], '-encoding', 'UTF-8', '-cp', android,
                    '-d', work, stub, src/'GuideSearch.java', src/'GuideLinks.java', here/'GuideBench.java'], check=True)
    data = subprocess.check_output([jdk/'java', *flags, '-cp', work+os.pathsep+str(android),
                                    'cn.xiaojing.duo.GuideBench', 'live' if args.live else 'offline'])
results = []
for row in data.decode('utf8').splitlines():
    group, name, status, ms, url = row.split('\t')
    results.append(dict(group=group, name=name, passed=status=='ok', ms=int(ms), url=url))
    if status!='ok' or args.live:
        print(row)
groups = Counter(r['group'] for r in results)
passed = sum(r['passed'] for r in results)
print(f'{passed}/{len(results)} passed', dict(groups))
if args.output:
    args.output.write_text(json.dumps(dict(live=args.live, groups=groups, passed=passed, results=results),
                                      ensure_ascii=False, indent=2), 'utf8')
if not groups or min(groups.values())<3 or passed!=len(results):
    raise SystemExit(1)
