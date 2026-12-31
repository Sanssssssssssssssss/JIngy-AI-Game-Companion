"""Replay named synthetic videos through stories.py. Live requests require --live."""
import argparse
from collections import Counter
from contextlib import ExitStack
from http.client import HTTPSConnection
import json
import os
from pathlib import Path
import re
import subprocess
import sys
from tempfile import TemporaryDirectory
import time
import uuid

from stories import compare, encode, has_image, here, turns


MODEL = 'deepseek/deepseek-v4.1-flash'
SMOKE = 'pf01,x19813,w18001,w18002,v25802'
# Replay whole conversations. Only the first turn of each reaction pair
# tests initiative. The follow-ups are scored as player questions.
MIX = ['life1', 's2', 'n22801', 'w18002', 'we05', 'x19813', 'v25802']
BANTER = ['tow', 'bell', 'stamp', 'life2', 'w18006', 'n22802']
# First observations only. The expected reaction stays in the private rubric.
MOMENTS = 'w18001 n22802 n22803 n22804 n22807 w18005 w18006 w18007 hb03 w18010'.split()
LONG_RUNS = {
    'marathon': ('watch_bench_marathon.json', ['anime20', 'craft20']),
    'play': ('play_bench_marathon.json', ['game20', 'chat20']),
}
# Select complete stories. Only the opening turn of the two matched groups is a control.
GROUPS = [
    ('cinema', 'recall', 'pf01 pf05 cd02'),
    ('cinema', 'timeline', 'ch01'),
    ('thread-transfer', 'attribution', 'x19802 x19806 x19811 x19818'),
    ('thread-transfer', 'timeline', 'x19813 x19814'),
    ('watch-edges', 'timeline', 'we01 we08 we10 we18'),
    ('watch-edges', 'attribution', 'we05 we07 we12 we13'),
    ('firstwatch', 'punchline', 'w18001 w18006 w18011'),
    ('firstwatch', 'quiet', 'w18002 w18005 w18016'),
    ('watch-shifts', 'punchline', 'n22801 n22805'),
    ('watch-shifts', 'quiet', 'n22802 n22808'),
    ('watch-reactions', 'motive', 'v25802 v25809 v25813 v25817'),
    ('watch-why', 'motive', 'why01 why05 why13 why14'),
]


def selection(only, suite):
    if not only and suite == 'moments':
        pool = {}
        for source in ('firstwatch', 'watch-shifts', 'earshot'):
            for story in json.loads((here / (source + '.json')).read_text('utf8')):
                if story['id'] in MOMENTS:
                    if story['turns'][0]['question'] or story['id'] in pool:
                        raise ValueError('Expected a unique opening observation in ' + story['id'])
                    pool[story['id']] = dict(story, turns=story['turns'][:1])
        return dict.fromkeys(MOMENTS, suite), [pool[k] for k in MOMENTS]
    catalog = {}
    for source, group, ids in GROUPS:
        data = json.loads((here / (source + '.json')).read_text('utf8'))
        for story in data:
            key = story['id']
            if key in ids.split():
                catalog[key] = (group, story)
    if len(catalog) != sum(len(ids.split()) for _, _, ids in GROUPS):
        raise ValueError('Missing or duplicate benchmark story')
    suites = {'full': list(catalog), 'smoke': SMOKE.split(','), 'mix': MIX, 'banter': BANTER}
    for name in ('banter', 'handoff', 'earshot'):
        if only or suite == name:
            entries = json.loads((here / (name + '.json')).read_text('utf8'))
            suites.setdefault(name, [story['id'] for story in entries])
            for story in entries:
                catalog[story['id']] = (name, story)
    if only or suite in ('mix', 'banter'):
        for story in json.loads((here / 'stories.json').read_text('utf8')):
            if story['id'] == 's2':
                catalog['s2'] = ('roleplay', story)
        # side-by-side's previous rows are for isolated prompts. Use the
        # companion's own replies here so each side lives with its choices.
        dialogue = json.loads((here / 'side-by-side.json').read_text('utf8'))
        for name in ('life0', 'life1', 'life2'):
            chain = [row for row in dialogue if row.get('chain') == name]
            catalog[name] = ('rapport', dict(id=name, game=chain[0]['game'], turns=[
                dict(question=row['question'], expect=row['expect']) for row in chain]))
    for group, (path, names) in LONG_RUNS.items():
        if only is None and suite != group:
            continue
        suites[group] = names
        for story in json.loads((here / path).read_text('utf8')):
            if len(story['turns']) != 20 or not all(t['question'].strip() for t in story['turns']):
                raise ValueError('Expected 20 player questions in ' + story['id'])
            catalog[story['id']] = (group, story)
    ids = only.split(',') if only is not None else suites[suite]
    if len(ids) != len(set(ids)) or set(ids) - catalog.keys():
        raise ValueError('Select distinct complete stories from --list')
    return {key: catalog[key][0] for key in ids}, [catalog[key][1] for key in ids]


class StorySession:
    """Keep one connection for a story while the server allows it. Never replay a POST."""
    def __init__(self, session_id=None):
        self.id = session_id or str(uuid.uuid4())
        self.conn = HTTPSConnection('api.commandcode.ai', timeout=40)
        self.timing = {}


def complete(request, key, session, meter):
    # Single-packet experiments pass a plain session ID and own no connection.
    shared = isinstance(session, StorySession)
    if not shared:
        session = StorySession(session)
    conn = session.conn
    keep = False
    # Cumulative elapsed times. Upload includes connecting and TLS on cold requests.
    start = time.monotonic()
    timing = session.timing = {'reused': conn.sock is not None}
    try:
        meter['attempts'] += 1
        conn.request('POST', '/provider/v1/chat/completions', encode(request).encode('utf8'), {
            'Authorization': 'Bearer ' + key, 'Content-Type': 'application/json',
            'CommandCode-Session-Id': session.id, 'x-cmd-zdr': '1',
        })
        timing['upload_ms'] = round((time.monotonic() - start) * 1000)
        with conn.getresponse() as result:
            timing['headers_ms'] = round((time.monotonic() - start) * 1000)
            if result.status != 200:
                meter['status'] = f'HTTP {result.status}'
                meter['retry_after'] = result.getheader('Retry-After', '')[:80]
                raise SystemExit('Stopped on ' + meter['status'] + ', no retries')
            answer = json.load(result)
            timing['complete_ms'] = round((time.monotonic() - start) * 1000)
            keep = shared and not result.will_close
    finally:
        if not keep:
            conn.close()
    usage = answer.get('usage') or {}
    counts = {k: usage[k] for k in ('prompt_tokens', 'completion_tokens', 'total_tokens')
              if isinstance(usage.get(k), int)}
    for group, name in [('prompt_tokens_details', 'cached_tokens'),
                        ('completion_tokens_details', 'reasoning_tokens')]:
        details = usage.get(group)
        if isinstance(details, dict) and type(details.get(name)) is int:
            counts[name] = details[name]
    meter['usage'].update(counts)
    if 'total_tokens' not in counts:
        meter['unmetered'] += 1
    return {'response': answer}, counts


def outcome(delivery):
    if 'notice' in delivery:
        return 'notice'
    if delivery.get('quiet'):
        return 'paused'
    if not delivery['spoken']:
        return 'empty'
    if delivery['spoken'] == '安静':
        return 'gesture' if delivery.get('routine') else 'silent'
    return 'spoken'


def packet_issue(request, scene, step):
    # Only a category may outlive a rejected packet, never the matching text.
    if request.get('model') != MODEL:
        return 'model mismatch'
    if step > 8:
        return 'step limit'
    body = encode(request)
    if re.search('BENCH_RUBRIC_WITHHELD', body, re.I):
        return 'rubric in request'
    if re.search(r'(?i)https?://|[ce]:[/\\]|(?:sk-|rc-|user_)\w{16,}', body):
        return 'private or external reference'
    if any(line and ms > scene['position'] and line in body for ms, line in scene.get('danmaku', [])):
        return 'future reaction'
    return None


def replay(args, key, groups, stories, steps, output, meter, work):
    # Keep the rubric in the parent. The child never needs old packet or routing assertions.
    for story in stories:
        for item in story['turns']:
            item.pop('oracle', None)
            item['expect'] = 'BENCH_RUBRIC_WITHHELD'
    suite, trace = work / 'clips.json', work / 'trace.jsonl'
    suite.write_text(encode(stories), encoding='utf8')
    command = [sys.executable, '-B', str(here / 'stories.py'), '--stdio',
               '--stories', str(suite), '--out', str(trace)]
    if args.live:
        command.extend(['--pace', str(args.pace)])
    env = os.environ.copy()
    env.pop('JINGY_BENCH_STILLS', None)
    if args.stories:
        env['JINGY_BENCH_STILLS'] = str(args.stories.resolve().parent)
    with ExitStack() as stack:
        errors = stack.enter_context((work / 'errors.log').open('w+', encoding='utf8', errors='replace'))
        child = stack.enter_context(subprocess.Popen(command, env=env, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                                     stderr=errors, text=True, encoding='utf8'))
        connections = stack.enter_context(ExitStack())
        for story, n, scene, goal, oracle in steps:
            if n == 1 and args.live:
                connections.close()
                session = StorySession()
                connections.callback(session.conn.close)
            turn_id = f'{story}-{n}'
            meter['pending'] = turn_id
            receipts = []
            while True:
                line = child.stdout.readline()
                if not line:
                    errors.seek(0)
                    raise RuntimeError('Conversation fixture stopped at ' + turn_id + '\n' + errors.read())
                packet = json.loads(line)
                if 'request' not in packet:
                    break
                request = packet['request']
                issue = packet_issue(request, scene, len(receipts) + 1)
                if issue:
                    meter.update(status='blocked', issue=issue, step=len(receipts) + 1)
                    raise SystemExit(f'Blocked request at {turn_id}: {issue}')
                if args.live:
                    if meter['attempts'] >= args.max_calls:
                        meter['status'] = 'call limit'
                        raise SystemExit('Call limit reached before ' + turn_id)
                    # stories.py handles pauses between turns before the JVM sees the next question.
                    before = time.monotonic()
                    if receipts and args.pace:
                        time.sleep(args.pace)
                    start = time.monotonic()
                    session.timing = {}
                    step, usage = complete(request, key, session, meter)
                    session.timing['pace_ms'] = round((start - before) * 1000)
                    receipts.append(dict(ms=round((time.monotonic() - start) * 1000), usage=usage,
                                         timing=session.timing))
                else:
                    stub = {'mood': '倾听', 'line': '我在听呢。'}
                    if 'frame' in scene and has_image(request):
                        stub['seen'] = ' '.join(scene['frame'])[:32]
                    step = {'reply': encode(stub)}
                    receipts.append(dict(ms=0, usage={}))
                child.stdin.write(encode(step) + '\n')
                child.stdin.flush()

            # stories.py flushes a sanitized record before announcing each delivery.
            if not meter['completed']:
                records = stack.enter_context(trace.open(encoding='utf8'))
            row = json.loads(records.readline())
            if packet['id'] != turn_id or row['id'] != turn_id or row['input'] != scene:
                raise RuntimeError('Fixture trace out of order at ' + turn_id)
            for call, timing in zip(row['calls'], receipts, strict=True):
                call.update(timing)
            state = outcome(row['delivered'])
            row.update(group=groups[story], expect=goal, offline=not args.live, outcome=state,
                       ms=sum(r['ms'] for r in receipts))
            if oracle:
                row['oracle'] = oracle
            output.write(encode(row) + '\n')
            output.flush()
            meter['completed'] += 1
            meter['outcomes'][state] += 1
            print(turn_id, state, row['delivered']['spoken'], flush=True)
        if child.wait():
            raise RuntimeError('Conversation fixture failed')
        meter.update(status='complete', pending=None)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument('--list', action='store_true')
    mode.add_argument('--offline', action='store_true')
    mode.add_argument('--live', action='store_true')
    mode.add_argument('--compare', nargs=2, type=Path, metavar=('A', 'B'))
    parser.add_argument('--suite', choices=['smoke', 'mix', 'banter', 'handoff', 'earshot', 'moments', 'full', *LONG_RUNS])
    parser.add_argument('--stories', type=Path, help='Local synthetic stories and adjacent JPEG stills')
    parser.add_argument('--only', help='Comma-separated IDs in playback order, overrides --suite')
    parser.add_argument('--out', type=Path)
    parser.add_argument('--max-calls', type=int, help='Default is twice the selected turn count')
    parser.add_argument('--pace', type=float, default=0.5, help='Seconds between live requests')
    args = parser.parse_args()
    key = os.environ.pop('COMMAND_CODE_API_KEY', '').strip()
    if args.live and not key:
        parser.error('--live requires COMMAND_CODE_API_KEY')
    if args.stories:
        if args.suite or args.only:
            parser.error('Use --stories on its own for a local selection')
        stories = json.loads(args.stories.read_text(encoding='utf-8-sig'))
        groups = {story['id']: 'custom' for story in stories}
    else:
        groups, stories = selection(args.only, args.suite or ('full' if args.list else 'smoke'))
    steps = list(turns(stories, None))
    if args.list:
        for story in stories:
            print(story['id'], groups[story['id']], len(story['turns']), story.get('name') or story['game'])
        print(len(stories), 'stories,', len(steps), 'turns')
        return
    if args.max_calls is None:
        args.max_calls = 2 * len(steps)
    if not args.out or args.max_calls < 1 or not args.pace >= 0:
        parser.error('Supply --out, a positive call limit and a nonnegative pace')
    args.out.parent.mkdir(parents=True, exist_ok=True)
    with args.out.open('x', encoding='utf8', newline='\n') as output:
        if args.compare:
            compare(args.compare, steps, output)
            return
        meter = dict(model=MODEL, offline=not args.live, ids=list(groups), planned=len(steps),
                     completed=0, attempts=0, unmetered=0, usage=Counter(), outcomes=Counter(), status='stopped')
        with args.out.with_suffix('.meter.json').open('x', encoding='utf8') as log:
            try:
                with TemporaryDirectory(dir=args.out.parent) as folder:
                    replay(args, key, groups, stories, steps, output, meter, Path(folder))
            finally:
                print(encode(meter), file=log)
                print(encode(meter), file=sys.stderr)


if __name__ == '__main__':
    sys.stdout.reconfigure(encoding='utf8')
    main()
