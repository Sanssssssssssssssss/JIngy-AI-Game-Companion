"""Build the app's JVM fixture and replay sequential viewing conversations."""
import argparse
import json
import os
from pathlib import Path
import runpy
import subprocess
import sys
from tempfile import TemporaryDirectory

here = Path(__file__).resolve().parent
root = here.parents[1]
session = root / 'tests/session'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument('--offline', action='store_true', help='Use scripted fixture lines. No model evaluation.')
    mode.add_argument('--stdio', action='store_true', help='Write a JSON request and read a JSON response per line.')
    mode.add_argument('--recheck', type=Path, help='Re-evaluate an existing JSONL transcript. No model requests.')
    parser.add_argument('--out', required=True, type=Path, help='UTF-8 JSONL transcript')
    parser.add_argument('--scenes', type=Path, default=here / 'scenes.json', help='Viewing scenes JSON file')
    parser.add_argument('--only', help='Comma-separated subset of case IDs')
    args = parser.parse_args()
    scenes = json.loads(args.scenes.read_text('utf8'))
    keys = [s['case'] for s in scenes]
    if not keys or len(set(keys)) != len(keys) or any(not s['turns'] for s in scenes):
        parser.error('each scene needs a distinct case ID and one or more turns')
    if args.only is None:
        args.only = ','.join(keys)
    elif args.recheck:
        parser.error('--recheck uses all turns present in the existing transcript')
    selected = args.only.split(',')
    if not set(selected) <= set(keys) or len(set(selected)) != len(selected):
        parser.error('--only must contain distinct known cases')
    out = args.out.resolve()
    if out.exists() and out.samefile(args.scenes):
        parser.error('choose an output separate from the input scenes')
    out.parent.mkdir(parents=True, exist_ok=True)
    # Use the same Context, private preferences and model stub as the rest of
    # tests/session. Its watch_only mode skips the unrelated test executables.
    with TemporaryDirectory(prefix='campaign-', dir=out.parent) as folder:
        work = Path(folder)
        jars = [work, Path(os.environ['JSON_JAR']).resolve()]
        sources = [here / 'CampaignSignals.java', here / 'SignalsCheck.java']
        if not args.recheck:
            build = runpy.run_path(str(session / 'run.py'))['agent']
            build(work, trace=None, watch_only=True)
            jars.append((Path(os.environ['ANDROID_HOME']) / 'platforms/android-35/android.jar').resolve())
            sources.extend([root / 'android/src/BiliFeed.java', root / 'android/src/WatchPulse.java', here / 'WatchCampaign.java'])
        cp = os.pathsep.join(map(str, jars))
        flags = ['-XX:-UsePerfData', '-Dfile.encoding=UTF-8', f'-Djava.io.tmpdir={work}', '-cp', cp]
        subprocess.run(['javac', '-encoding', 'UTF-8', '-cp', cp, '-d', work,
                        *sources], cwd=work, check=True)
        if not args.stdio:
            subprocess.run(['java', *flags, '-ea', 'cn.xiaojing.duo.SignalsCheck'], cwd=work, check=True)
        if args.recheck:
            return subprocess.run(['java', *flags, 'cn.xiaojing.duo.CampaignSignals',
                                   args.scenes.resolve(), args.recheck.resolve(), out], cwd=work).returncode
        mode = 'scripted' if args.offline else 'stdin'
        status = subprocess.run(['java', *flags, '-ea', 'cn.xiaojing.duo.WatchCampaign',
                                 os.environ.get('NODE', 'node'), session / 'airi-stdio.cjs',
                                 args.scenes.resolve(), args.only, mode, out], cwd=work)
        return status.returncode


if __name__ == '__main__':
    sys.exit(main())
