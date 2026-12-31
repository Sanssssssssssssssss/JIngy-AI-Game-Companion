"""Summarize two watch_bench runs after independent, story-level blind review."""
import argparse
from collections import Counter
import csv
import json
from math import ceil
from pathlib import Path
from statistics import median

from context_audit import audit
from stories import load


def reviews(path, ids):
    with path.open(encoding='utf-8-sig', newline='') as file:
        result = {}
        for key, left, right, preference, reason in csv.reader(file, delimiter='\t'):
            if key in result or not reason.strip() or preference not in ('L', 'R', '='):
                raise ValueError(f'Check review of {key} in {path.name}')
            if left not in ('0', '1', '2') or right not in ('0', '1', '2'):
                raise ValueError(f'Invalid score for {key}')
            result[key] = (int(left), int(right), preference)
    if set(result) != set(ids):
        raise ValueError(f'Missing or extra reviews in {path.name}')
    return result


def measure(rows, marks):
    """Count only delivered lines as replies. Silence needs a separate judgement."""
    manual = [r for r in rows if r['input']['question']]
    spoken = [r for r in manual if r['outcome'] == 'spoken']
    calls = [c for r in rows for c in r['calls']]
    times = sorted(r['ms'] for r in spoken)
    decision = [r for r in rows if not r['input']['question']]
    traces = list(audit(rows))
    full = {r['id'] for r in rows if min(marks[r['id']]) == 2}
    grounded = [t['id'] for t in traces if t['anchors'] and t['calls']
                and all(t['calls'][0]['hits'])]
    return dict(
        asked=len(manual), delivered=len(spoken),
        delivered_full=sum(r['id'] in full for r in spoken),
        full_within_5s=sum(r['id'] in full and r['ms'] <= 5000 for r in spoken),
        model_ms_median=median(times) if times else None,
        model_ms_p95=times[ceil(.95 * len(times)) - 1] if times else None,
        calls=len(calls), tokens=sum(c['usage'].get('total_tokens', 0) for c in calls),
        missing_usage=sum('total_tokens' not in c['usage'] for c in calls),
        tools=Counter(t['function']['name'] for c in calls for t in c.get('tool_calls', [])),
        problems={r['id']: r['outcome'] for r in rows if r['outcome'] in ('empty', 'notice')},
        prompts_visible=sum(bool(t['calls'] and t['calls'][0]['question_seen'])
                            for r, t in zip(rows, traces) if r['input']['question']),
        annotated=sum(bool(t['anchors']) for t in traces), anchors_visible=len(grounded),
        visible_but_partial=[uid for uid in grounded if uid not in full],
        inspect_context={t['id']: t['calls'][0]['leaks'] for t in traces
                         if t['calls'] and t['calls'][0]['leaks']},
        missing_history={t['id']: t['missing_prior']+t['missing_reply'] for t in traces
                         if t.get('missing_prior') or t.get('missing_reply')},
        initiative={r['id']: [r['outcome'], marks[r['id']]] for r in decision},
        routines=Counter(d['name'] for r in rows if (d:=r['delivered'].get('routine')) and len(d['steps'])>1),
        single_gestures=Counter(d['name'] for r in rows if (d:=r['delivered'].get('routine')) and len(d['steps'])==1),
        gesture_only=sum(r['delivered'].get('spoken') == '安静' and bool(r['delivered'].get('routine'))
                         for r in rows),
        totals=[sum(col) for col in zip(*marks.values())], maximum=2 * len(rows))


def compare(paths, blind, judges):
    runs = [load(p) for p in paths]
    pairs = load(blind)
    if not pairs or any(list(r) != list(pairs) for r in runs):
        raise ValueError('Compare the same complete stories in order')
    order = json.loads(Path(str(blind)+'.key').read_text('utf8'))
    votes = [reviews(j, pairs) for j in judges]
    scores = [{}, {}]
    preference = Counter()
    focus = {}
    for uid, pair in pairs.items():
        permutation = order[uid.rsplit('-', 1)[0]]
        if sorted(permutation) != [0, 1]:
            raise ValueError('Invalid blind key for '+uid)
        for side, index in enumerate(permutation):
            row = runs[index][uid]
            heard = row['delivered'].get('transcript') or row['delivered']['spoken']
            if (row.get('offline') or row['input'] != pair['input'] or row['expect'] != pair['expect']
                    or heard != pair['LR'[side]]
                    or pair.get('LR'[side] + '_routine') != (row['delivered'].get('routine') or {}).get('name')):
                raise ValueError('Mismatched blind record for '+uid)
            scores[index][uid] = [j[uid][side] for j in votes]
        for j in votes:
            pick = j[uid][2]
            preference['=' if pick == '=' else 'AB'[permutation['LR'.index(pick)]]] += 1
        a, b = (s[uid] for s in scores)
        if min(a+b) < 2:
            focus[uid] = [a, b]
    return dict(A=measure(list(runs[0].values()), scores[0]),
                B=measure(list(runs[1].values()), scores[1]),
                preferred=dict(preference), review=focus)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('runs', nargs=2, type=Path)
    parser.add_argument('--blind', type=Path, required=True)
    parser.add_argument('--reviews', nargs='+', type=Path, required=True)
    args = parser.parse_args()
    print(json.dumps(compare(args.runs, args.blind, args.reviews), ensure_ascii=False, indent=2))
