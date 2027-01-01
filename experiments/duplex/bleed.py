"""Paired, fixed-playout crosstalk measurements on synthetic voices only."""
import argparse
import json
from pathlib import Path

import numpy as np

from compare import load
from echo import EchoFilter
from probe import FRAME, MS, RATE, Silero


def path(track, seed, channel, drift):
    """Two independent linear reflections. Only earlier audio reaches the mic."""
    frames = np.arange(len(track))[:, None]
    samples = np.arange(track.size).reshape(track.shape)
    # Different transport delays, gain and polarity. The receiver knows none of them.
    delay = 470 + (83*seed + 197*channel) % 465
    reflection = 1070 + (37*seed + 223*channel) % 463
    gain = .35 - .06*channel
    if drift:
        # One sample per 640 ms (~98 ppm), opposite signs on the two clocks.
        offset = (1 - 2*channel)*(frames // 32)
        delay += offset
        reflection += offset
        gain *= 1 + .25*np.sin(frames*.11 + channel + seed)
    def delayed(n):
        at = samples - n
        return np.where(at >= 0, track.ravel()[at], 0)
    return gain*(delayed(delay) + (-1)**(seed+channel)*.31*delayed(reflection))


def scene(voices, seed, name):
    """Freeze both rendered signals even after a simulated hold, pairing all samples."""
    clean = voices[seed][0]
    onset = 60
    shape = (max(200, onset+len(clean)+12), FRAME)
    reply = np.resize(voices[(seed+1) % len(voices)][1], shape)*.65
    screen = np.resize(voices[(seed+2) % len(voices)][0], shape)*.35
    if name == "screen":
        reply.fill(0)
    if name == "isolated":
        screen.fill(0)
        reply.fill(0)
    drift = name in ("drift", "quiet")
    near = np.zeros(shape, np.float32)
    first = None
    if name in ("player", "quiet", "isolated"):
        near[onset:onset+len(clean)] = clean*(.55 if name == "player" else .14)
        first = (onset+int(np.flatnonzero(np.mean(clean**2, axis=1) > .0001)[0]))*MS
    echo = path(reply, seed, 0, drift) + path(screen, seed, int(name != "shared"), drift)
    noise = np.random.default_rng(seed).normal(0, .0007, shape)
    mic = np.clip(echo+noise+near, -1, 1).astype(np.float32)
    if name == "missing":
        screen.fill(0)
    return mic, reply, screen, near, first


def process(mic, reply, screen, method):
    if method == "split":
        filt = EchoFilter(channels=2)
        reference = np.stack((reply, screen), axis=1)
    else:
        filt = EchoFilter()
        reference = reply + screen
    return np.stack([filt.feed(x, y) for x, y in zip(mic, reference)])


def hold_at(session, frames):
    vad = Silero(session)
    voiced = False
    for index, frame in enumerate(frames):
        p = vad.feed(frame)
        if p is not None:
            if p >= .56 and voiced:
                return MS*(index+1)
            voiced = p >= .56
    return None


def measure(session, signals, method):
    mic, reply, screen, near, onset = signals
    out = process(mic, reply, screen, method)
    hold = hold_at(session, out)
    before = onset is not None and hold is not None and hold < onset
    lag = None if onset is None or hold is None or before else hold-onset
    # Compare to the known dry player. Counting a VAD hit alone can reward leakage.
    ratio = 10*np.log10((np.sum((mic-near)**2)+1e-12)/(np.sum((out-near)**2)+1e-12))
    return dict(hold=hold, early=before, lag=lag, reductionDb=round(float(ratio), 2),
                missed=onset is not None and hold is None)


def summary(rows):
    delays = [r["lag"] for r in rows if r["lag"] is not None]
    return dict(n=len(rows), holds=sum(r["hold"] is not None for r in rows),
                early=sum(r["early"] for r in rows), missed=sum(r["missed"] for r in rows),
                afterOnset=len(delays), late=sum(d > 960 for d in delays),
                medianMs=round(float(np.median(delays))) if delays else None,
                p95Ms=round(float(np.percentile(delays, 95))) if delays else None,
                reductionDb=round(float(np.median([r["reductionDb"] for r in rows])), 1))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("vad", type=Path)
    parser.add_argument("synth", type=Path)
    parser.add_argument("--baseline", action="store_true")
    args = parser.parse_args()
    session, voices = load(args.vad, args.synth)
    report = {}
    for name in ("screen", "shared", "mixed", "drift", "missing", "isolated", "player", "quiet"):
        rows = {"mix": []} if args.baseline else {"mix": [], "split": []}
        for i in range(len(voices)):
            signals = scene(voices, i, name)
            for method in rows:
                rows[method].append(measure(session, signals, method))
        report[name] = {method: summary(group) for method, group in rows.items()}
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
