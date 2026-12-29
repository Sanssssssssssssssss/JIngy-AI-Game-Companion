# Offline viewing replay

From the repository root use Python 3, JDK 17+ and `JSON_JAR` pointing to the desktop org.json jar. Choose a fresh output filename for each run. The command prints summaries and saves individual events as JSONL.

```sh
python tests/watchfeed/run.py --questions build/checks/feed-questions.jsonl
python tests/watchfeed/burst.py --out build/checks/instant.jsonl
python tests/watchfeed/burst.py --delivery --out build/checks/burst.jsonl
python tests/watchfeed/burst.py --delivery --data tests/watchfeed/stress.json --out build/checks/stress.jsonl
```

The first command runs the feed checks and freezes 50 synthetic questions with their playback evidence. It writes a new file. Give the model only `question` and `evidence`, reserving `review` for the evaluator. The same snapshot serves every question at a given instant. A passing feed test establishes that the sources are available. Model quality needs separate evaluation.

Live cues keep their own timestamps. For follow-ups, the feed separately retains selected elapsed messages from the last 45 seconds, subject to the player's shorter buffer. Entries include a millisecond position and a source prefix. Up to three untimed comments may accompany a standalone video. They have no playback timestamp and never trigger a cue.

The default run checks the exact labels at 1× and treats each continuous trigger as an immediate reply. With `--delivery`, the JVM drives the shipped `BiliFeed`, `WatchPulse` and `WatchClock` with synthetic input at 0.5×, 1× and 2×. Each story starts with a fresh clock. Delivery uses the app's 850 ms poll interval with short 280 ms checks following a fresh audience line. An explicit `--poll-ms` fixes the interval for comparisons. Summaries mark the default delivery mode with `adaptivePoll`. The assumed response time is 2,000 ms of wall time. At 2× this moves the playhead by four seconds.

AIRI delivery blocks an offer while a previous turn is busy or required evidence is missing. Older runs also simulated a rolling upload limit and a reserved slot. Keep those results separate when comparing speed or request counts.

| Summary field | Event scored |
| --- | --- |
| `stages.glance` | The local clock approves a silent glance. Frame selection can still block the request. |
| `stages.request` | An audience cue or peak triggers an upload, even if it later expires. Routine scans count separately in `scanRequests`. |
| `stages.answer` | A simulated audience reply arrives while the clock still accepts it. Top level hits, misses and false positives use this stage. |

Each stage scores a positive label once within ±2,000 ms of **media time**, excluding adjacent labels and everything beyond them. A reply must also originate in that window. A valid request followed by a late reply counts as a missed answer. Expired requests produce no answer event. Extra events anywhere in the story count as false positives. `duplicates` is the subset with evidence in an already matched window. This counts repeated timing events without judging whether two lines express the same idea.

Read `timings` on each originating poll for event wall time, media position, target and signed media delta in milliseconds. Negative deltas mean early. The median and maximum absolute error use hits only. At 2×, any response taking more than 2,000 ms advances beyond the full default scoring window, so even a well-timed request cannot earn an answer hit. `--all` includes silent polls. `--no-visual` disables frame scans. Use `--latency-ms 0` and `--latency-ms 5201` with `--delivery` to compare immediate and expired responses.

## Fixtures and limits

`burst.json` contains six stories and seven positive labels. `stress.json` keeps three previously exercised synthetic sets separate from the original six. It preserves the stories and labels from `holdburst` (8), `novelburst` (10) and `cinema151` (12), with 29 positives and 182 quiet labels in total. Report these as regression results.

The replay assumes a fresh image when requested, immediate upload, silent scans and a possible reply for every fresh audience request. It simulates the Android scheduling and watchdog. It uses no device, images, model or network. Timing measures decisions and possible delivery. It cannot establish whether a glance was rendered, an answer was appropriate or speech began in time.
