"""Local file-only duplex replay. No microphone, sound output device or network."""
import argparse
from collections import deque
from contextlib import ExitStack
import csv
import json
from pathlib import Path
import time
import wave

import numpy as np
import onnxruntime as ort

from echo import EchoFilter
from probe import FRAME, Gate, MS, RATE, Speaker

ZERO = np.zeros(FRAME, np.float32)


class Track:
    """Read a single 20 ms block at an absolute position, including after a seek."""
    def __init__(self, stack, path):
        self.wav = stack.enter_context(wave.open(str(path), "rb"))
        if self.wav.getsampwidth() != 2 or self.wav.getnchannels() not in (1, 2):
            raise ValueError("Use mono or stereo PCM16 WAV files")
        self.rate = self.wav.getframerate()
        self.length = self.wav.getnframes()
        self.frames = (self.length * RATE + self.rate * FRAME - 1) // (self.rate * FRAME)

    def read(self, frame):
        if frame >= self.frames:
            return ZERO
        # Absolute fractional sample positions avoid drift across frame boundaries.
        positions = (frame * FRAME + np.arange(FRAME)) * self.rate / RATE
        start = int(positions[0])
        self.wav.setpos(start)
        raw = self.wav.readframes(int(positions[-1]) + 2 - start)
        x = np.frombuffer(raw, "<i2").reshape(-1, self.wav.getnchannels()).mean(axis=1)
        return (np.interp(positions - start, np.arange(len(x)), x, right=0) / 32768).astype(np.float32)


def packet(samples):
    return np.rint(np.clip(samples * 32768, -32768, 32767)).astype("<i2").tobytes()


class Player(Speaker):
    """A paused queue keeps its exact front frame. Cancellation also invalidates producers."""
    def __init__(self, track, emit):
        super().__init__()
        self.track, self.emit = track, emit
        self.cursor = None
        self.late = deque()
        self.now = 0

    def play(self, offset):
        if offset >= self.track.frames:
            raise ValueError("play offset exceeds reply WAV")
        self.cancel("replace")
        self.cursor = offset
        self.emit("play", reply=self.epoch, sourceMs=offset * MS)

    def cancel(self, reason="voice"):
        if self.cursor is not None:
            self.emit("cancel", reply=self.epoch, reason=reason, discarded=len(self.queue),
                      sourceMs=self.cursor * MS)
            if self.queue:
                # A decoder completes an old frame after cancellation.
                self.late.append((self.now + 60, self.epoch, self.queue[-1]))
        self.cursor = None
        super().cancel()

    def reject_late(self):
        while self.late and self.late[0][0] <= self.now:
            _, old, audio = self.late.popleft()
            if self.offer(old, audio):
                raise AssertionError("stale playback revived")
            self.emit("rejected", reply=old)

    def render(self):
        if self.cursor is None:
            return ZERO, None
        while len(self.queue) < 10:
            source = self.cursor + len(self.queue)
            if source >= self.track.frames:
                break
            if not self.offer(self.epoch, self.track.read(source)):
                raise AssertionError("producer exceeded queue capacity")
        source = None if self.held else self.cursor
        sound = self.read()
        if source is not None:
            self.cursor += 1
            if self.cursor == self.track.frames:
                self.emit("complete", at=self.now + MS, reply=self.epoch)
                self.cursor = None
        return sound, source


class Duplex:
    """The direct stream stays open during pauses. VAD only controls assistant playback."""
    def __init__(self, session, near, reply, screen, route, receive, classify=None):
        self.session, self.near, self.screen = session, near, screen
        self.route, self.receive, self.classify = route, receive, classify
        self.events = []
        self.speaker = Player(reply, self.emit)
        self.permitted = False
        self.mode, self.gate, self.echo = "daily", None, None
        self.room = deque([ZERO] * 5, maxlen=5)
        self.packets = self.stream = self.now = 0

    def emit(self, kind, at=None, **fields):
        self.events.append(dict(ms=self.now if at is None else at, event=kind, **fields))

    def switch(self, mode, reason):
        self.speaker.cancel(reason)
        self.gate = self.echo = None
        if self.mode != "daily":
            self.emit("end", stream=self.stream, reason=reason)
        self.mode = mode
        if mode != "daily":
            self.stream += 1
            self.echo = EchoFilter()
        self.emit("mode", mode=mode, stream=self.stream if self.echo else None, reason=reason)

    def control(self, event):
        action = event["action"]
        self.emit("input", action=action)
        if action == "grant":
            self.permitted = True
        elif action == "revoke":
            self.permitted = False
            self.switch("daily", action)
        elif action == "trial":
            if not self.permitted or event.get("consent") is not True:
                self.switch("daily", "permission")
            elif self.screen and self.route == "speaker":
                self.switch("daily", "no_screen_reference")
            else:
                self.switch("trial", action)
        elif action == "press":
            self.switch("manual" if self.permitted else "daily", action)
        elif action == "release":
            if self.mode == "manual":
                self.switch("daily", action)
        elif action == "daily":
            self.switch("daily", action)
        elif action == "cancel":
            self.speaker.cancel("button")
            self.gate = None
        elif action == "play":
            self.speaker.play(tick(event.get("offsetMs", 0)))
            self.gate = Gate(self.session, self.speaker, lambda *_: None, self.classify,
                             interrupt_ms=1000 if self.classify else 600) if self.mode == "trial" else None
        else:
            raise ValueError(f"Unknown action {action}")

    def frame(self, index, controls):
        self.now = self.speaker.now = index * MS
        for event in controls:
            self.control(event)
        self.speaker.reject_late()
        held = self.speaker.held
        reply = self.speaker.epoch
        sound, source = self.speaker.render()
        if self.speaker.cursor is None:
            self.gate = None
        screen = self.screen.read(index) if self.screen else ZERO
        # A physical room keeps ringing after a mode change. Only rendered
        # audio enters the reference, never audio waiting in the queue.
        mix = sound * .65 + screen * .35
        ambient = np.concatenate(self.room)
        self.room.append(mix)
        if self.mode == "daily":
            return sound, (self.now, self.mode, None, 0, reply, source, held, len(self.speaker.queue))
        near = self.near.read(index)
        if self.route != "headphones":
            mic = near + .32 * ambient[887:887+FRAME] + .11 * ambient[173:173+FRAME]
            reference = mix if self.route == "reference" else sound * .65
            near = self.echo.feed(mic, reference)
        pcm = packet(near)
        self.receive(self.stream, self.now, pcm)
        self.packets += 1
        row = (self.now, self.mode, self.stream, len(pcm), reply, source, held, len(self.speaker.queue))
        if self.gate and self.speaker.cursor is not None:
            self.now = self.speaker.now = (index + 1) * MS
            self.gate.feed(self.now, near)
            if self.speaker.cursor is None:
                self.gate = None
            elif held != self.speaker.held:
                self.emit("hold" if self.speaker.held else "resume", reply=reply,
                          sourceMs=self.speaker.cursor * MS, queued=len(self.speaker.queue))
        return sound, row


def tick(ms):
    if type(ms) is not int or ms < 0 or ms % MS:
        raise ValueError("Times must be non-negative integer multiples of 20 ms")
    return ms // MS


def replay(vad, near, reply, timeline, out, *, screen=None, route="speaker", render=False, classify=None):
    if route not in ("speaker", "headphones", "reference"):
        raise ValueError("Unknown route")
    count = tick(timeline["durationMs"])
    controls = {}
    for event in timeline["events"]:
        frame = tick(event["ms"])
        if frame >= count:
            raise ValueError("Event must occur before the end")
        controls.setdefault(frame, []).append(event)
    opt = ort.SessionOptions()
    opt.intra_op_num_threads = opt.inter_op_num_threads = 1
    session = ort.InferenceSession(str(vad), opt, providers=["CPUExecutionProvider"])
    out.mkdir(parents=True, exist_ok=False)
    with ExitStack() as stack:
        def writer(name):
            dest = stack.enter_context(wave.open(str(out / name), "wb"))
            dest.setparams((1, 2, RATE, 0, "NONE", ""))
            return dest

        def receive(stream, stamp, pcm):
            if len(pcm) != 640:
                raise AssertionError("invalid PCM block")
            if render:
                received.writeframesraw(pcm)

        duplex = Duplex(session, Track(stack, near), Track(stack, reply),
                        Track(stack, screen) if screen else None, route, receive, classify)
        if render:
            heard, received = writer("speaker.wav"), writer("received.wav")
        rows = csv.writer(stack.enter_context((out / "frames.csv").open("x", newline="", encoding="utf8")))
        rows.writerow(("ms", "mode", "stream", "bytes", "reply", "sourceFrame", "held", "queued"))
        start = time.perf_counter()
        for i in range(count):
            sound, row = duplex.frame(i, controls.get(i, ()))
            rows.writerow(row)
            if render:
                heard.writeframesraw(packet(sound))
                if row[3] == 0:
                    received.writeframesraw(bytes(640))  # Pad closed intervals for timeline comparison only.
        duplex.now = duplex.speaker.now = count * MS
        duplex.switch("daily", "eof")
        elapsed = (time.perf_counter() - start) * 1000
    report = dict(durationMs=count * MS, route=route, packets=duplex.packets, bytes=duplex.packets * 640,
                  computeMs=round(elapsed, 1), events=duplex.events)
    (out / "events.json").write_text(json.dumps(report, indent=2), encoding="utf8")
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("vad", "near", "reply", "timeline", "out"):
        parser.add_argument(name, type=Path)
    parser.add_argument("--screen", type=Path)
    parser.add_argument("--route", choices=("speaker", "headphones", "reference"), default="speaker",
                        help="reference supplies an exact digital copy of the simulated screen channel")
    parser.add_argument("--render", action="store_true", help="Save speaker and authorized receiver PCM as WAVs")
    parser.add_argument("--commands", type=Path, help="Optional local speech pack for short Zipformer commands")
    args = parser.parse_args()
    classify = None
    if args.commands:
        from commands import ShortCommand
        recognizer = ShortCommand(args.commands, "stream")

        def classify(pcm):
            try:
                return recognizer(pcm)
            finally:
                recognizer.calls.clear()  # The replay only needs a decision.
    report = replay(args.vad, args.near, args.reply, json.loads(args.timeline.read_text("utf-8-sig")), args.out,
                    screen=args.screen, route=args.route, render=args.render, classify=classify)
    print(json.dumps({k: v for k, v in report.items() if k != "events"}))


if __name__ == "__main__":
    main()
