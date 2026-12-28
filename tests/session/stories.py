"""Replay synthetic stories through the app's conversation fixture. No networking."""
import argparse
import json
from pathlib import Path
import random
import subprocess
import sys

here = Path(__file__).resolve().parent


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
            command = dict(item)
            goal = command.pop('expect')
            if not command.get('question') or not goal or command.keys() - {
                    'position', 'question', 'bullet', 'comment', 'frame', 'advance', 'seek', 'opening'}:
                raise ValueError((name, n))
            yield name, n, {**scene, **command}, goal


def play(steps, output, stdio):
    # The JVM fixture already handles the clock, resets, repairs and commit after delivery.
    child = subprocess.Popen([sys.executable, '-B', str(here / 'run.py'), '--dialogue'],
                             stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True, encoding='utf8')

    def ask(item):
        child.stdin.write(encode(item) + '\n')
        child.stdin.flush()
        return json.loads(child.stdout.readline())

    try:
        for story, n, command, goal in steps:
            if n == 1 and ask({'reset': True}) != {'reset': True}:
                raise RuntimeError('Could not isolate story ' + story)
            key = f'{story}-{n}'
            row = ask(command)
            calls = []
            while 'request' in row:
                # Send only the prompt. The rubric and subsequent turns stay out of the request.
                if stdio:
                    print(encode(row), flush=True)
                    text = json.loads(input())['reply']
                else:
                    text = encode({'mood': '倾听', 'line': '我在听呢。'})
                calls.append({'request': row['request'], 'reply': text})
                row = ask({'reply': text})
            if row['requests'] != len(calls):
                raise RuntimeError('Request count mismatch at ' + key)
            output.write(encode(dict(id=key, input=command, expect=goal, calls=calls, delivered=row)) + '\n')
            output.flush()
            if stdio:
                print(encode({'id': key, **row}), flush=True)
    finally:
        child.stdin.close()
        if child.wait():
            raise RuntimeError('Conversation fixture failed')


def load(path):
    with path.open(encoding='utf8') as file:
        rows = [json.loads(line) for line in file]
    by_id = {r['id']: r for r in rows}
    if len(rows) != len(by_id):
        raise ValueError('Duplicate turn in ' + str(path))
    return by_id


def compare(paths, steps, output):
    a, b = map(load, paths)
    expected = [f'{name}-{n}' for name, n, _, _ in steps]
    if list(a) != expected or list(b) != expected:
        raise ValueError('Both logs must contain the complete selection in order')
    key = {}
    rng = random.SystemRandom()
    for story, n, command, goal in steps:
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
    print(f'{len(steps)} turns', file=sys.stderr)


if __name__ == '__main__':
    sys.stdin.reconfigure(encoding='utf8')
    sys.stdout.reconfigure(encoding='utf8')
    main()
