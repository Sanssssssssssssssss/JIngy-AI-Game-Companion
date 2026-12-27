"""Compare matched speech samples with a local SenseVoice model."""
import argparse
import json
import math
import re
import statistics
import wave
from collections import Counter
from pathlib import Path

import numpy as np
import sherpa_onnx


def clean(s):
    return ''.join(c for c in s if c.isalnum()).lower()


def distance(a, b):
    prev = list(range(len(b) + 1))
    for i, x in enumerate(a):
        row = [i + 1]
        for j, y in enumerate(b):
            row.append(min(row[-1] + 1, prev[j + 1] + 1, prev[j] + (x != y)))
        prev = row
    return prev[-1]


def read(file, recognizer, text):
    with wave.open(str(file), 'rb') as f:
        assert f.getsampwidth() == 2 and f.getnchannels() == 1
        rate = f.getframerate()
        pcm = np.frombuffer(f.readframes(f.getnframes()), '<i2').astype(np.float32) / 32768
    peak = float(np.max(np.abs(pcm)))
    rms = float(np.mean(pcm ** 2)) ** .5
    if not (0.002 < rms <= peak < .98 and peak > .012):
        raise ValueError(f'Silent or clipped signal in {file.name}')
    s = recognizer.create_stream()
    s.accept_waveform(rate, pcm)
    recognizer.decode_stream(s)
    heard = s.result.text
    # Speech trims leading/trailing room tone. Measure the spoken interval
    # separately so weak noise at the cutoff does not look like a speedup.
    voiced = np.flatnonzero(np.abs(pcm) > .012)
    return dict(asr=heard, errors=distance(clean(text), clean(heard)),
                active_ms=round((int(voiced[-1]) - int(voiced[0]) + 1) * 1000 / rate),
                ms=round(1000 * len(pcm) / rate), dbfs=round(20 * math.log10(rms), 2),
                peak=round(peak, 4))


def summary(rows):
    chars = sum(len(clean(x['text'])) for x in rows)
    return dict(n=len(rows), chars=chars,
                changed=sum(clean(x['old']['asr']) != clean(x['new']['asr']) for x in rows),
                errors={v: sum(x[v]['errors'] for x in rows) for v in ('old', 'new')},
                median_first_block_ms=statistics.median(x['first_ms'] for x in rows),
                median_curve_us={v: statistics.median(x[v + '_us'] for x in rows) for v in ('old', 'new')},
                median_db_change=round(statistics.median(x['new']['dbfs'] - x['old']['dbfs'] for x in rows), 2),
                max_active_change_ms=max(abs(x['new']['active_ms'] - x['old']['active_ms']) for x in rows),
                max_change_ms=max(abs(x['new']['ms'] - x['old']['ms']) for x in rows))


def main(root, model, turns=False):
    rec = sherpa_onnx.OfflineRecognizer.from_sense_voice(
        model=str(model/'model.int8.onnx'), tokens=str(model/'tokens.txt'),
        num_threads=3, use_itn=True, language='zh')
    rows = []
    counts = Counter()
    for line in (root/'bench.tsv').read_text('utf8').splitlines():
        key, mood, text, ms, old_us, new_us = line.split('\t')
        if not re.fullmatch('[a-z]+[0-9]+', key):
            raise ValueError('Invalid sample name')
        group = key.rstrip('0123456789')
        split = 'first' if int(key[len(group):]) <= 3 else 'second'
        counts[group, split] += 1
        f, g = [root/'audio'/f'{key}-{v}.wav' for v in (104, 109)]
        old = read(f, rec, text)
        new = read(g, rec, text)
        same = f.read_bytes() == g.read_bytes()
        if (group in ('short', 'guide', 'nod')) != same:
            raise ValueError('Unexpected identity or changed reference in ' + key)
        if clean(text) == '嗯嗯' and any(v['errors'] for v in (old, new)):
            raise ValueError('Incorrect acknowledgement in ' + key)
        if not .95 <= new['active_ms'] / old['active_ms'] <= 1.05:
            raise ValueError('Spoken interval deviation >5% in ' + key)
        rows.append(dict(key=key, mood=mood, text=text, group=group, split=split,
                         first_ms=int(ms), old_us=int(old_us), new_us=int(new_us),
                         old=old, new=new, identical=same))
    groups = 'nod retort story recall' if turns else 'care listen think tease joy shock guide short'
    for group in groups.split():
        for split in ('first', 'second'):
            if counts[group, split] < 3:
                raise ValueError(f'Insufficient examples for {group} {split}')
    stats = {'all': summary(rows)}
    for split in ('first', 'second'):
        stats[split] = summary([x for x in rows if x['split'] == split])
    data = dict(stats=stats, items=rows)
    (root/'results.json').write_text(json.dumps(data, ensure_ascii=False, indent=2), 'utf8')
    print(json.dumps(stats, ensure_ascii=False, indent=2))


if __name__ == '__main__':
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('samples', type=Path)
    cli.add_argument('sense', type=Path)
    cli.add_argument('--turns', action='store_true', help='Check the follow-up and recap set')
    args = cli.parse_args()
    main(args.samples, args.sense, args.turns)
