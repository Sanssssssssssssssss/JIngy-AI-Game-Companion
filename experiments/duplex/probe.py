"""Offline barge-in probe. Accepts synthesized fixtures only. Emits measurements, never audio."""
import argparse
from collections import deque
import json
from pathlib import Path
import time
import wave

import numpy as np
import onnxruntime as ort

RATE, FRAME, MS = 16000, 320, 20
ROLL, END, INTERRUPT = 320, 500, 600  # ms


def clip(path):
    with wave.open(str(path), "rb") as src:
        if src.getnchannels() != 1 or src.getsampwidth() != 2:
            raise ValueError("Expected 16-bit mono PCM")
        x = np.frombuffer(src.readframes(src.getnframes()), "<i2") / 32768.0
        rate = src.getframerate()
    if rate != RATE:
        x = np.interp(np.arange(0, len(x), rate / RATE), np.arange(len(x)), x)
    return np.pad(x, (0, -len(x) % FRAME)).astype(np.float32).reshape(-1, FRAME)


class Silero:
    """The 16 kHz Silero ONNX interface uses 512 new samples and 64 of context."""
    def __init__(self, session):
        self.session = session
        self.pending = np.zeros(64, np.float32)
        self.state = np.zeros((2, 1, 128), np.float32)

    def feed(self, audio):
        self.pending = np.concatenate((self.pending, audio))
        if self.pending.size < 576:
            return None
        p, self.state = self.session.run(None, {
            "input": self.pending[None, :576], "state": self.state, "sr": np.array(RATE, np.int64)})
        self.pending = self.pending[512:]
        return float(p[0, 0])


class Speaker:
    """Bounded playback. Invalidating the generation also rejects late replies."""
    def __init__(self):
        self.epoch = 1
        self.queue = deque()
        self.held = False

    def offer(self, epoch, frame):
        if self.epoch != epoch or len(self.queue) >= 20:
            return False
        self.queue.append(frame)
        return True

    def read(self):
        if not self.held and self.queue:
            return self.queue.popleft()
        return np.zeros(FRAME, np.float32)

    def cancel(self):
        self.epoch += 1
        self.queue.clear()
        self.held = False


class Gate:
    def __init__(self, session, speaker, sink, short_command=None, interrupt_ms=INTERRUPT, roll_ms=ROLL):
        self.vad, self.speaker, self.sink = Silero(session), speaker, sink
        self.short_command = short_command
        self.interrupt_ms = interrupt_ms
        self.short_audio = []
        self.ring = deque(maxlen=roll_ms // MS)
        self.first_hold = self.tail = self.cut = self.release = None
        self.positive = 0
        self.active = False
        self.last = self.start = 0

    def forward(self, end, frame):
        self.sink(end, frame)
        if self.short_command is not None and self.cut is None:
            self.short_audio.append(frame)

    def feed(self, end, frame):
        p = self.vad.feed(frame)
        if p is not None:
            self.positive = self.positive + 32 if p >= .55 else 0
            if p >= .55:
                self.last = end
        if not self.active and self.positive >= 64:
            self.active = True
            self.start = end
            if self.first_hold is None:
                self.first_hold = end
            if self.cut is None:
                self.speaker.held = True
            for stamp, pcm in self.ring:
                self.forward(stamp, pcm)
            self.ring.clear()
        if not self.active:
            self.ring.append((end, frame))
            return
        self.forward(end, frame)
        if self.cut is None and self.last - self.start >= self.interrupt_ms:
            self.cut = end
            self.speaker.cancel()
            self.short_audio.clear()
        if end - self.last >= END or end - self.start >= 12000:
            self.active = False
            self.positive = 0
            self.tail = end
            if self.speaker.held:
                if self.short_command is not None and self.short_command(np.concatenate(self.short_audio)):
                    self.cut = end
                    self.speaker.cancel()
                else:
                    self.release = end
                    self.speaker.held = False
            self.short_audio.clear()


def align(history, mic):
    """Causal delay search over already played audio, for one stable echo path."""
    past = np.concatenate(history)
    # Evaluate a complete frame at each possible delay from 20 to 100 ms.
    dot = np.correlate(past, mic, "valid")
    energy = np.concatenate(([0], np.cumsum(past * past, dtype=np.float64)))
    norm = np.sqrt((energy[FRAME:]-energy[:-FRAME]) * (mic @ mic) + 1e-12)
    best = np.argmax(dot / norm)
    return past[best:best+FRAME] if dot[best] > .45 * norm[best] else np.zeros_like(mic)


def simulate(session, voice, playback, scenario, index, *, echo_filter=None, short_command=None, room=None,
             interrupt_ms=INTERRUPT, roll_ms=ROLL):
    speaker = Speaker()
    stamps = []

    def consume(end, frame):
        # Local binary stream receiver. Text recognition isn't in the interrupt path.
        packet = (np.clip(frame, -1, 1) * 32767).astype("<i2").tobytes()
        assert len(packet) == 640 and (not stamps or stamps[-1] < end)
        stamps.append(end)

    gate = Gate(session, speaker, consume, short_command, interrupt_ms, roll_ms)
    rng = np.random.default_rng(index)
    active = np.flatnonzero(np.mean(voice ** 2, axis=1) > .0001)
    onset = (40 + int(active[0])) * MS
    if scenario == "brief":
        voice = voice[:int(active[0])+14]
    silent = scenario in ("echo", "no_reference", "wrong_delay", "silence", "align_echo", "two_paths",
                          "dual_echo", "background")
    n = 40 + len(voice) + 60
    history = deque([np.zeros(FRAME, np.float32)] * 5, maxlen=5)
    sent = late = 0
    start = time.perf_counter_ns()
    for i in range(n):
        # Ten frames of queued playback, with backpressure while voice is held.
        while len(speaker.queue) < 10:
            audio = playback[sent % len(playback)]
            if not speaker.offer(1, audio):
                late += 1
                break
            sent += 1
        # Echo injection is separate from the causal estimate below. The
        # estimated scenarios use a different sub-frame delay in every trial.
        dual = scenario.startswith("dual_")
        adaptive = scenario.startswith("align_") or scenario == "two_paths" or dual
        noise = .0008
        if room is not None:
            echo, noise = room(history, i, index)
        elif adaptive:
            offset = 160 + ((index*37+5) % 900)
            echo = np.concatenate(history)[offset:offset+FRAME]
            if scenario == "two_paths" or dual:
                echo = echo + .38 * history[-5]
        else:
            echo = history[-3]  # 60 ms
        reference = history[-4] if scenario == "wrong_delay" else echo
        sound = speaker.read()
        if gate.cut is not None or speaker.held:
            assert not sound.any()
        mic = rng.normal(0, noise, FRAME).astype(np.float32)
        if scenario not in ("headphones", "silence"):
            mic += .32 * echo
        if (not silent or scenario == "background") and 0 <= i - 40 < len(voice):
            # Background speech is deliberately absent from the playback reference.
            mic += voice[i-40] * (.14 if scenario.endswith("quiet") or scenario == "background" else .65)
        if echo_filter is not None:
            mic = echo_filter.feed(mic, sound)
        elif scenario not in ("no_reference", "headphones", "silence"):
            # Subtract the strongest aligned path first, then estimate a second
            # reflection from the residual. This is not a substitute for device AEC.
            for _ in range(2 if dual else 1):
                if adaptive:
                    reference = align(history, mic)
                gain = np.clip(mic @ reference / (reference @ reference + 1e-6), 0, .7)
                mic -= gain * reference
        history.append(sound)
        gate.feed((i+1)*MS, mic)
    elapsed = (time.perf_counter_ns()-start)/1e6
    hold = gate.first_hold
    if gate.cut is not None:
        assert late and not speaker.queue
    return dict(case=index, scenario=scenario, sourceMs=n*MS, computeMs=round(elapsed, 2),
                holdMs=hold, cancelMs=gate.cut, resumedMs=gate.release, endMs=gate.tail,
                holdLag=None if silent or hold is None else hold-onset,
                cancelLag=None if silent or gate.cut is None else gate.cut-onset,
                lostOnset=None if silent or not stamps else max(0, stamps[0]-MS-onset),
                packets=len(stamps), rejectedLate=late)


def summarize(rows):
    def values(key):
        return [r[key] for r in rows if r[key] is not None]
    def pct(key, q):
        a = values(key)
        return round(float(np.percentile(a, q))) if a else None
    return dict(n=len(rows), holds=len(values("holdMs")), cancels=len(values("cancelMs")),
                resumed=len(values("resumedMs")), completed=len(values("endMs")),
                holdMedian=pct("holdLag", 50), holdP95=pct("holdLag", 95),
                cancelMedian=pct("cancelLag", 50), lostOnsetMax=pct("lostOnset", 100),
                pcmKiB=round(sum(values("packets"))*640/1024, 1),
                realtimeRatio=round(sum(values("computeMs"))/sum(values("sourceMs")), 4),
                rejectedLate=sum(values("rejectedLate")))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("vad", type=Path)
    parser.add_argument("synth", type=Path, help="Paired rN-104.wav and rN-109.wav test voices")
    args = parser.parse_args()
    opt = ort.SessionOptions()
    opt.intra_op_num_threads = opt.inter_op_num_threads = 1
    session = ort.InferenceSession(str(args.vad), opt, providers=["CPUExecutionProvider"])
    voices = [(clip(p), clip(p.with_name(p.name.replace("-104.wav", "-109.wav"))))
              for p in sorted(args.synth.glob("r*-104.wav"))]
    if len(voices) < 3:
        parser.error("Need at least three paired synthesized clips")
    report = {"summary": {}, "trials": []}
    for scenario in ("silence", "echo", "headphones", "overlap", "quiet", "brief",
                     "no_reference", "wrong_delay", "align_echo", "align_overlap",
                     "align_quiet", "two_paths", "dual_echo", "dual_overlap", "dual_quiet", "background"):
        batch = [simulate(session, user, voices[(i+1) % len(voices)][1], scenario, i)
                 for i, (user, _) in enumerate(voices)]
        report["summary"][scenario] = summarize(batch)
        report["trials"].extend(batch)
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
