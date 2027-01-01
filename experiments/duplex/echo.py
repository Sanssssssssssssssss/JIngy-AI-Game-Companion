"""Causal two-path echo estimator for synthetic 16 kHz mono streams."""
from collections import deque

import numpy as np

from probe import FRAME


class EchoFilter:
    """Estimate delayed copies of actual playback. One instance per audio route."""

    def __init__(self, channels=1):
        if channels not in (1, 2):
            raise ValueError("Expected one playback track or two independent tracks")
        self.channels = channels
        self.history = deque([np.zeros((channels, FRAME), np.float32)] * 5, maxlen=5)
        self.paths = ()
        self.noise = None

    def feed(self, mic, played):
        # Only earlier frames are eligible, so the smallest delay is 20 ms.
        past = np.concatenate(self.history, axis=1)
        self.history.append(played.copy().reshape(self.channels, FRAME))
        power = mic @ mic
        if self.noise is None or not past.any():
            floor = np.clip(power, FRAME * .0003**2, FRAME * .004**2)
            self.noise = floor if self.noise is None else min(self.noise, floor)
            return mic
        residual = mic.copy()
        for (ch, pos), gain in self.paths:
            residual -= gain * past[ch, pos:pos + FRAME]
        # Once we have locked onto the echo, do not refit background noise.
        error = residual @ residual
        if error < 2 * self.noise:
            return residual

        # Orthogonal matching pursuit. Each new delay requires a joint gain
        # fit because shifted vowels can correlate with one another.
        # Pre-emphasize for lag selection only to disambiguate periodic vowels.
        # Keep separately rendered sources separate. Their physical delays and
        # volume controls can differ even when both arrive at the same mic.
        refs = {}
        for ch, audio in enumerate(past):
            if not audio.any():
                continue
            ref = audio[1:] - .9 * audio[:-1]
            energy = np.concatenate(([0.], np.cumsum(ref * ref, dtype=np.float64)))
            norm = np.sqrt(energy[FRAME-1:] - energy[:1-FRAME] + 1e-8)
            refs[ch] = (ref, norm)
        positions = []
        candidate = mic
        for _ in range(2 * len(refs)):
            signal = candidate[1:] - .9 * candidate[:-1]
            best = None
            for ch, (ref, norm) in refs.items():
                if sum(c == ch for c, _ in positions) >= 2:
                    continue
                corr = np.abs(np.correlate(ref, signal, "valid")) / norm
                pos = int(np.argmax(corr))
                if best is None or corr[pos] > best[0]:
                    best = (corr[pos], ch, pos)
            score, ch, pos = best
            if score < .35 * np.linalg.norm(signal) or (ch, pos) in positions:
                break
            positions.append((ch, pos))
            matrix = np.column_stack([past[c, i:i + FRAME] for c, i in positions])
            gains = np.linalg.lstsq(matrix, mic, rcond=1e-4)[0].clip(-.8, .8)
            candidate = mic - matrix @ gains
            if candidate @ candidate < 2 * self.noise:
                break

        # Freeze adaptation in likely double talk. A louder speaker alone is
        # insufficient evidence of a change of route.
        if positions and candidate @ candidate < min(error, 4 * self.noise + .08 * power):
            self.paths = tuple(zip(positions, gains))
            return candidate
        return residual if error <= power else mic
