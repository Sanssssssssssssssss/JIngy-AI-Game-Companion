"""Replay synthetic stories through the app's conversation fixture. No networking."""
import argparse
import json
from pathlib import Path
import random
import subprocess
import sys

here = Path(__file__).resolve().parent
inputs = {'position', 'question', 'bullet', 'comment', 'support', 'pulse', 'frame', 'advance', 'seek', 'opening', 'previous', 'info', 'chorus'}


def encode(item):
    return json.dumps(item, ensure_ascii=False, separators=(',', ':'))


def turns(stories, only):
    selected = set(only.split(',')) if only else set()
    ids = [s['id'] for s in stories]
    if not ids or len(ids) != len(set(ids)) or selected.difference(ids):
        raise ValueError('Empty suite, duplicate story, or unknown selection')
    for story in stories:
        name = story['id']
        if selected and name not in selected:
            continue
        scene = {k: v for k, v in story.items() if k in ('game', 'name', 'key', 'series')}
        if not story['turns'] or (('game' in scene) == ('key' in scene)):
            raise ValueError(name)
        for n, item in enumerate(story['turns'], 1):
            goal = item['expect']
            oracle = item.get('oracle', {})
            question = item.get('question')
            if (not isinstance(question, str) or (not question and 'key' not in scene)
                    or not goal or item.keys() - inputs - {'expect', 'oracle'}
                    or oracle.keys() - {'local', 'image', 'previous', 'has', 'lacks'}):
                raise ValueError((name, n))
            command = {k: v for k, v in item.items() if k in inputs}
            yield name, n, {**scene, **command}, goal, oracle


def has_image(request):
    return any(part.get('type') == 'image_url' for m in request['messages']
               if isinstance(m['content'], list) for part in m['content'])


def check_packet(oracle, calls, delivered, previous):
    if 'local' in oracle:
        return not calls and delivered['spoken'] == oracle['local']
    if len(calls) != 1 or not delivered['spoken']:
        return False
    request = calls[0]['request']
    body = encode(request)
    if oracle.get('previous'):
        history = [m['content'] for m in request['messages'] if m['role'] == 'assistant']
        if not previous or not history or previous not in history[-1]:
            return False
    return (('image' not in oracle or has_image(request) == oracle['image'])
            and all(s in body for s in oracle.get('has', []))
            and not any(s in body for s in oracle.get('lacks', [])))


def play(steps, output, stdio):
    # The JVM fixture already handles the clock, resets, repairs and commit after delivery.
    child = subprocess.Popen([sys.executable, '-B', str(here / 'run.py'), '--dialogue'],
                             stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True, encoding='utf8')

    def ask(item):
        child.stdin.write(encode(item) + '\n')
        child.stdin.flush()
        return json.loads(child.stdout.readline())

    failures = []
    try:
        for story, n, command, goal, oracle in steps:
            if n == 1:
                previous = ''
                if ask({'reset': True}) != {'reset': True}:
                    raise RuntimeError('Could not isolate story ' + story)
            key = f'{story}-{n}'
            row = ask(command)
            calls = []
            while 'request' in row:
                # Send only the prompt. The rubric and subsequent turns stay out of the request.
                if stdio:
                    print(encode({'request': row['request']}), flush=True)
                    text = json.loads(input())['reply']
                else:
                    stub = {'mood': '倾听', 'line': '我在听呢。'}
                    if 'frame' in command and 'series' in command and has_image(row['request']):
                        # Simulate a card transcription only if this request actually received it.
                        stub['seen'] = ' '.join(command['frame'])[:32]
                    text = encode(stub)
                calls.append({'request': row['request'], 'reply': text})
                row = ask({'reply': text})
            if row['requests'] != len(calls):
                raise RuntimeError('Request count mismatch at ' + key)
            if not stdio and oracle and not check_packet(oracle, calls, row, previous):
                failures.append(key)
            previous = row['spoken'].partition('|')[2]
            output.write(encode(dict(id=key, input=command, expect=goal, calls=calls, delivered=row,
                                     offline=not stdio)) + '\n')
            output.flush()
            if stdio:
                print(encode({'id': key, **row}), flush=True)
    finally:
        child.stdin.close()
        if child.wait():
            raise RuntimeError('Conversation fixture failed')
    if failures:
        raise ValueError('Offline packet checks failed at ' + ', '.join(failures))


def load(path):
    with path.open(encoding='utf8') as file:
        rows = [json.loads(line) for line in file]
    by_id = {r['id']: r for r in rows}
    if len(rows) != len(by_id):
        raise ValueError('Duplicate turn in ' + str(path))
    return by_id


def compare(paths, steps, output):
    a, b = map(load, paths)
    expected = [f'{name}-{n}' for name, n, *_ in steps]
    if list(a) != expected or list(b) != expected:
        raise ValueError('Both logs must contain the complete selection in order')
    if any(r.get('offline') for take in (a, b) for r in take.values()):
        raise ValueError('Offline stubs cannot be used in a blind review')
    key = {}
    rng = random.SystemRandom()
    for story, n, command, goal, _ in steps:
        k = f'{story}-{n}'
        if n == 1:
            key[story] = rng.sample([0, 1], 2)
        rows = a[k], b[k]
        if any(r['input'] != command or r['expect'] != goal for r in rows):
            raise ValueError('Different source material at ' + k)
        left, right = [rows[index]['delivered']['spoken'] for index in key[story]]
        output.write(encode(dict(id=k, input=command, expect=goal, L=left, R=right)) + '\n')
    with Path(output.name + '.key').open('x', encoding='utf8') as answer:
        answer.write(encode(key) + '\n')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument('--offline', action='store_true', help='Stub lines for plumbing checks only')
    mode.add_argument('--stdio', action='store_true', help='Read one JSON reply for each request')
    mode.add_argument('--compare', type=Path, nargs=2, metavar=('A', 'B'))
    parser.add_argument('--stories', type=Path, default=here / 'stories.json')
    parser.add_argument('--only', help='Comma-separated story IDs')
    parser.add_argument('--out', type=Path, required=True)
    args = parser.parse_args()
    steps = list(turns(json.loads(args.stories.read_text('utf8')), args.only))
    args.out.parent.mkdir(parents=True, exist_ok=True)
    with args.out.open('x', encoding='utf8', newline='\n') as output:
        if args.compare:
            compare(args.compare, steps, output)
        else:
            play(steps, output, args.stdio)
    checks = sum(bool(oracle) for *_, oracle in steps) if args.offline else 0
    print(f'{len(steps)} turns' + (f', {checks} offline packet checks' if checks else ''), file=sys.stderr)


if __name__ == '__main__':
    sys.stdin.reconfigure(encoding='utf8')
    sys.stdout.reconfigure(encoding='utf8')
    main()
