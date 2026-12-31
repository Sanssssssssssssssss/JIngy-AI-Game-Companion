"""Replay synthetic stories through the app's conversation fixture. No networking."""
import argparse
import json
from pathlib import Path
import random
import subprocess
import sys
import time

here = Path(__file__).resolve().parent
video = {'key', 'name', 'series'}
selected_reactions = {'bullet', 'comment', 'forum', 'support', 'pulse', 'chorus'}
inputs = video | selected_reactions | {'position', 'question', 'frame', 'advance', 'seek',
                                       'opening', 'previous', 'info', 'danmaku'}


def encode(item):
    return json.dumps(item, ensure_ascii=False, separators=(',', ':'))


def check_window(command, oracle, name, n):
    rows = command.get('danmaku')
    position = command.get('position')
    if (not video <= command.keys() or type(position) is not int
            or command.keys() & selected_reactions or not isinstance(rows, list) or len(rows) > 64
            or any(not isinstance(p, list) or len(p) != 2 or type(p[0]) is not int
                   or not isinstance(p[1], str) for p in rows)):
        raise ValueError((name, n, 'invalid raw player window'))
    # Keep future and invalid rows in the input so the app has to filter them.
    if 'quoteAt' in oracle:
        stamp = oracle['quoteAt']
        if len(oracle) != 1 or (stamp is not None and (
                type(stamp) is not int or not position - 27000 <= stamp <= position
                or not any(ms == stamp and line for ms, line in rows))):
            raise ValueError((name, n, 'invalid quote source'))


def turns(stories, only):
    selected = set(only.split(',')) if only else set()
    ids = [s['id'] for s in stories]
    if not ids or len(ids) != len(set(ids)) or selected.difference(ids):
        raise ValueError('Empty suite, duplicate story, or unknown selection')
    for story in stories:
        name = story['id']
        if selected and name not in selected:
            continue
        scene = {k: v for k, v in story.items() if k in video or k == 'game'}
        if 'archive' in story:
            if 'game' not in scene:
                raise ValueError('Archive fixtures require a game')
            scene['archive'] = story['archive']
        if not story['turns'] or (('game' in scene) == ('key' in scene)):
            raise ValueError(name)
        for n, item in enumerate(story['turns'], 1):
            goal = item['expect']
            oracle = item.get('oracle', {})
            question = item.get('question')
            if (not isinstance(question, str) or (not question and 'key' not in scene)
                    or not goal or item.keys() - inputs - {'expect', 'oracle'}
                    or oracle.keys() - {'local', 'image', 'imageCount', 'previous', 'has', 'lacks', 'quoteAt'}):
                raise ValueError((name, n))
            if item.keys() & video:
                if 'game' in scene:
                    raise ValueError((name, n, 'video switch during game'))
                scene.update({k: item[k] for k in item.keys() & video})
            command = {**scene, **{k: v for k, v in item.items() if k in inputs}}
            scene.pop('archive', None)
            if 'danmaku' in command or 'quoteAt' in oracle:
                check_window(command, oracle, name, n)
            yield name, n, command, goal, oracle


def image_count(request):
    return sum(part.get('type') == 'image_url' for m in request['messages']
               if isinstance(m['content'], list) for part in m['content'])


def has_image(request):
    return image_count(request) > 0


def message_text(content):
    if isinstance(content, str):
        return content
    return '\n'.join(part.get('text', '') for part in content)


def receipt(request, step):
    # The next request carries tool results. Never archive the provider's
    # private reasoning, even when the transport needs it for continuation.
    for message in request['messages']:
        message.pop('reasoning_content', None)
    record = {'request': request}
    if 'response' in step:
        response = step['response']
        message = response['choices'][0]['message']
        record['reply'] = message.get('content') or ''
        if message.get('tool_calls'):
            record['tool_calls'] = message['tool_calls']
        if response.get('usage'):
            record['tokens'] = response['usage'].get('total_tokens')
    else:
        record['reply'] = step['reply']
    return record


def packet_issues(oracle, command, calls, delivered, previous):
    if 'quoteAt' in oracle:
        # Match an actual row of the player's stream, independent of mood and quote punctuation.
        stamp = oracle['quoteAt']
        heard = delivered['spoken'].partition('|')[2].strip('「」“”" ')
        rows = command['danmaku']
        if calls:
            return ['readback requested a model']
        if stamp is None:
            if (not any(word in heard for word in ('没', '无', '空', '不到', '不见'))
                    or any(line and line in heard for _, line in rows)):
                return ['expected an unavailable reaction']
        elif not any(ms == stamp and heard == line for ms, line in rows):
            return [f'wrong reaction, expected source at {stamp} ms']
        return []
    if 'local' in oracle:
        return [] if not calls and delivered['spoken'] == oracle['local'] else ['wrong local delivery']
    if len(calls) != 1 or not delivered['spoken']:
        return ['expected one request and a delivery']
    request = calls[0]['request']
    # Evidence may come from a prior exchange, but generic system instructions
    # and the bytes of a test image do not count as crowd context.
    if 'danmaku' in command:
        body = '\n'.join(message_text(m['content']) for m in request['messages'] if m['role'] != 'system')
    else:
        body = encode(request)
    issues = []
    if oracle.get('previous'):
        history = [m['content'] for m in request['messages'] if m['role'] == 'assistant']
        last = json.loads(history[-1]).get('line') if history else None
        if not previous or last != previous:
            issues.append('previous delivery missing')
    if 'image' in oracle and has_image(request) != oracle['image']:
        issues.append('wrong image selection')
    if 'imageCount' in oracle and image_count(request) != oracle['imageCount']:
        issues.append('wrong number of frames')
    for clue in oracle.get('has', []):
        choices = [clue] if isinstance(clue, str) else clue
        if not any(s in body for s in choices):
            issues.append('missing ' + ' or '.join(choices))
    issues.extend('unexpected ' + s for s in oracle.get('lacks', []) if s in body)
    return issues


def play(steps, output, stdio, pace=0):
    # The JVM fixture already handles the clock, resets, repairs and commit after delivery.
    child = subprocess.Popen([sys.executable, '-B', str(here / 'run.py'), '--dialogue'],
                             stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True, encoding='utf8')

    def ask(item):
        child.stdin.write(encode(item) + '\n')
        child.stdin.flush()
        return json.loads(child.stdout.readline())

    failures = []
    previous_calls = False
    try:
        for story, n, command, goal, oracle in steps:
            if n == 1:
                previous = ''
                if ask({'reset': True}) != {'reset': True}:
                    raise RuntimeError('Could not isolate story ' + story)
            key = f'{story}-{n}'
            # Start the app's turn deadline after the benchmark's rate limit pause.
            if previous_calls and pace:
                time.sleep(pace)
            row = ask(command)
            calls = []
            while 'request' in row:
                # Send only the prompt. The rubric and subsequent turns stay out of the request.
                if stdio:
                    print(encode({'request': row['request']}), flush=True)
                    step = json.loads(input())
                else:
                    stub = {'mood': '倾听', 'line': '我在听呢。'}
                    if 'frame' in command and 'series' in command and has_image(row['request']):
                        # Simulate a card transcription only if this request actually received it.
                        stub['seen'] = ' '.join(command['frame'])[:32]
                    step = {'reply': encode(stub)}
                calls.append(receipt(row['request'], step))
                row = ask(step)
            if row['requests'] != len(calls):
                raise RuntimeError('Request count mismatch at ' + key)
            previous_calls = bool(calls)
            result = dict(id=key, input=command, expect=goal, calls=calls, delivered=row, offline=not stdio)
            if not stdio and oracle:
                result['issues'] = packet_issues(oracle, command, calls, row, previous)
            if result.get('issues'):
                failures.append(key)
            previous = row['spoken'].partition('|')[2]
            output.write(encode(result) + '\n')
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
        pair = {'id': k, 'input': command, 'expect': goal}
        for side, index in zip('LR', key[story], strict=True):
            delivery = rows[index]['delivered']
            pair[side] = delivery.get('transcript') or delivery['spoken']
            if delivery.get('routine'):
                pair[side + '_routine'] = delivery['routine']['name']
        output.write(encode(pair) + '\n')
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
    parser.add_argument('--pace', type=float, default=0, help='Seconds to pause after a turn with requests')
    parser.add_argument('--out', type=Path, required=True)
    args = parser.parse_args()
    steps = list(turns(json.loads(args.stories.read_text('utf8')), args.only))
    args.out.parent.mkdir(parents=True, exist_ok=True)
    with args.out.open('x', encoding='utf8', newline='\n') as output:
        if args.compare:
            compare(args.compare, steps, output)
        else:
            play(steps, output, args.stdio, args.pace)
    checks = sum(bool(oracle) for *_, oracle in steps) if args.offline else 0
    print(f'{len(steps)} turns' + (f', {checks} offline packet checks' if checks else ''), file=sys.stderr)


if __name__ == '__main__':
    sys.stdin.reconfigure(encoding='utf8')
    sys.stdout.reconfigure(encoding='utf8')
    main()
