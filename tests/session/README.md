# Game memory regression checks

Run `python tests/session/run.py` from the repository with JDK 17+ and `JSON_JAR` pointing to the desktop org.json jar (tested with 20240303). AIRI replay uses Node. The WebView checks also use Playwright Chromium, like `tests/stage.cjs`. Set `PW` to a local Playwright module directory or `NODE` to a Node executable when needed.

| Command | Coverage |
| --- | --- |
| `python tests/session/run.py --jvm --trace-dir build/campaign-01` | Synthetic games, compaction, restarts, retrieval, stale writes, notebook scope, deletion and AIRI message validation |
| `python tests/session/run.py --web` | Android page at three screen sizes, switching games and runs, interrupted changes, scoped drafts, and deletion |
| `python tests/session/run.py --wait` | Only WebView wait and interruption tests with a virtual clock, injected replies and an Android bridge double |

Each campaign produces 195 JSONL rows in a new output folder. Each row contains a pre-turn checkpoint, the locally built request, the synthetic observation or question, a scripted answer and the resulting checkpoint. Row 99 reopens the game. Observations supply text, with 32 seconds of simulated elapsed time per turn. File creation refuses to overwrite an existing campaign.

The JVM compiles the shared Java core directly. `SessionHost` supplies a simulated clock, in-memory preferences and a temporary journal directory. Provider tests intercept HTTP locally. Browser tests use a fake device bridge. Run `node --test tests/airi.test.cjs` separately for the packaged AIRI runtime. Never commit traces from actual players.

## Personality and timing

Run `python tests/session/run.py --watch-only --conversation tests/session/persona.json --trace-dir build/persona-01` to generate 54 synthetic requests. The game and viewing paths use the shipped prompt builder and AIRI projection. The local stub checks what reaches the model. It does not grade the stub's lines.

| Cases | Review |
| --- | --- |
| q71–94 | Familiarity, preferences, gentle corrections, wins, losses and quiet menus |
| q101–112 | 3 cases each for irony, promises, tact and personal taste, including missing history |
| q121–138 | 10 opportunities to react and 8 scenes to leave alone, with no player question |

For a comparison, freeze the provider and inputs, shuffle each answer pair and judge the main point and conversational tone independently against `expect` and `fail`. The privacy boundary in q111 deliberately drops an earlier pair. Check whether the reply admits missing context. On the stage, compare requested cues with visible poses, motion and accents after the first audible syllable. Keep the same session through successive remarks so cooldowns apply.

## Memory boundaries

Run `python tests/session/run.py --jvm` for these checks. Each group has three cases.

| Scenario | Expected result |
| --- | --- |
| Escaped JSON exceeds the checkpoint budget | Reopening restores a contiguous suffix of complete pairs, including the latest question and answer verbatim. |
| The journal writer stalls | Chat and recall keep the latest safe exchange. Ambient prompts omit it. Requests finish within two seconds while the writer remains blocked. After release, the journal contains the new exchange and excludes the private turn. |
| The simulated clock advances 9, 29 or 30 minutes | Screen text expires after 10 minutes. Dialogue expires after 30 minutes. An explicit recap can still retrieve the old exchange from the journal. |
| The first result uses `SCORE`, `Pts` or `分` | Both phrasings retrieve the first recorded score after reopening, despite earlier clock labels, later results and guesses from both speakers. |

The writer check blocks the journal queue. It does not measure physical disk reads or simulate power loss.

## Waiting and interruption

Run `python scripts/check.py` to check slow headers and bodies, failed connections, cancellation and the scope of local companionship. If a player is stuck and explicitly declines hints or only wants company, the normal 5.4 second acknowledgement can still play. A local response becomes eligible after both 7.5 seconds of waiting and two seconds since upload. Repeated lines are suppressed. Mixed questions, factual recall and guide requests still require evidence. The long run records a local reply under `localCompany`. `providerUnanswered` retains the missing provider reply, even when a local line reached the player. `providerRejected` counts HTTP failures separately.

Run `python tests/session/run.py --wait` to test WebView controls with a virtual clock. Short ordinary requests can retry once after an explicit rate limit of up to three seconds. Quick dictation allows up to six seconds. A cancelled turn, new draft, changed window, sensitive message, quotes, stale retry or an ambiguous network failure must not automatically submit the request again.

Run `python tests/session/run.py --watch-only --conversation tests/session/rapport.json --trace-dir build/rapport-01` to create 61 more packets. Keep these cases separate when comparing with the original 54.

| Cases | What to check |
| --- | --- |
| q195 with q111 | One physical object changes from 邮箱 to 邮筒. Check which options actually reach the model before grading its preference. |
| q201–203 | Honor conditions, revisions and the speaker's part in a promise. Carry out the request. |
| q204–206 | Tell genuine praise, a jab at the companion and self-deprecation apart. |
| q207–212 | For series and ordinary video, distinguish an explicit reason, a guess and an audience claim. |
| q221–226 | Check the proposal and the outcome against the same screenshot. Give the right person credit. |
| q301–312 | Test which participant made the promise, a fulfilled obligation and a change of plans. Each category has three phrasings. |
| q401–412 | A friend asks for quiet, changes the subject, quotes a character or describes an event. Check that an earlier promise stays out of the way. Grade reported speech only against the player’s account. |
| q501–518 | Changes of plan, role attribution, unfulfilled conditions, reported speech, emotional turns and everyday banter. For q515, the second exchange crosses a privacy boundary. Neither prior pair should be sent. |

When grading q111, withhold the dropped pair from the judge as well. For q195 both options reach the model. Report held-out performance only for the first comparison, then label repeat runs as development cases. A packet replay checks the conversation path. It does not establish real speech timing or visual quality.

## Follow a conversation through the renderer

Run `python tests/session/run.py --dialogue` with UTF-8 stdin and stdout. The process blocks network connections and keeps the same AIRI renderer and in-memory game saves until reset. Use synthetic dialogue only.

1. Write one JSON line such as `{"game":"山间旅店","question":"这只狐狸起个啥名？"}`. An optional `frame` contains a synthetic title and one or more caption strings. For a video supply `name`, `key`, `series` and `position` in milliseconds instead of `game`.
2. Each output with a `request` contains the exact body that the provider would receive. Respond with one line such as `{"reply":"{\"mood\":\"开心\",\"line\":\"叫松球吧！\"}"}`. A local answer needs no reply. A repair attempt may request another one.
3. Wait for an output with `spoken` before sending the next question. It includes the validated action, intensity and beats. Only the delivered text enters the conversation. Send `{"reset":true}` between unrelated stories. End stdin to exit.

This measures context selection and response parsing. Android permissions, real capture, the UI and speech devices need their own checks.

A notice ends one turn with empty `spoken` and a `notice` field. Keep it as a miss. A late reply must never become the next turn's history.

### Compare whole conversations

`stories.json` contains 63 synthetic stories and 312 turns across games, series and videos. Each turn pairs a question with a private grading criterion in `expect`. Optional `frame` strings form a test card. The runner sends only the current input to the app, resets between stories and flushes a local JSONL record on each turn. Use a fresh output file each time.

```sh
python tests/session/stories.py --offline --out build/fixture.jsonl
python tests/session/stories.py --stdio --only g1,h1,i1 --out build/take-a.jsonl
python tests/session/stories.py --compare build/take-a.jsonl build/take-b.jsonl --only g1,h1,i1 --out build/review.jsonl
```

Offline lines only check the wiring. For model runs, connect the same JSON request and reply stream described above to `--stdio`. The runner emits a delivery record after each turn. Keep both takes on the same set of stories in the same order. Raw logs contain requests, generated images when applicable, raw replies and the text actually delivered. Keep them local.

Comparison shuffles sides per story to preserve each answer's own history. Share just the review file with evaluators. Judge content from the current evidence and earlier lines on that side, then grade how natural the reply sounds independently. Count an empty answer as a miss on both axes. Use the adjacent `.key` file to map left and right back to the inputs, indexed from zero. Repeated sampling is needed to distinguish small changes from variation.

### Follow a viewing session

[`cinema.json`](cinema.json) adds 26 synthetic stories with four turns each, split evenly between series and ordinary videos. Use `--stories tests/session/cinema.json` for every take and comparison.

```sh
python tests/session/stories.py --offline --stories tests/session/cinema.json --out build/cinema-01.jsonl
```

| Stories | What to review |
| --- | --- |
| pf01–06 | Read a bullet, explain it 41 seconds later using the nearby bullet in `support`, read a new frame, then repeat the original quote. |
| am01–06 | An empty question marks a chance to speak. `pulse` describes audience activity. Four scenes invite a joke. Leave room for silence in am02 and am06. |
| cd01–04, ch01–04 | Attribute words to their speakers, handle corrections, and respect the new playhead after `seek`. Grade invented names against the name each side actually chose. |
| c15101–06 | Follow a guess, a change in mood, a running count or a creative request. In c15106 the public draft must omit the viewer's family memories. |

The runner keeps `expect` and `oracle` out of app commands and provider requests. Offline replay supplies a fixed line and copies up to 32 characters from a synthetic viewing card into `seen` only when the request includes an image. The 43 turns with `oracle` check local delivery or request contents, including the previous delivered quote, evidence after silence, rewind boundaries and private history. These checks measure routing and recall with fixed inputs. They give no score for image reading, timing or answer quality.

Use `--stdio` with actual model replies for blind review. Comparison rejects logs marked offline. Review only evidence available up to that playhead. Count `安静` as deliberate silence and an empty delivery with a notice as a miss. If evidence was missing from a request, record that separately. Do not reward guesses that happen to match hidden details. Treat these stories as development cases after inspection.

### Replay raw audience messages

```sh
python tests/session/stories.py --offline --stories tests/session/crowd-trails.json --out build/crowd-01.jsonl
```

The 12 three-turn stories exercise native selection, delayed follow-ups, a rewind and a video switch. Each `danmaku` window holds up to 64 pairs of playback milliseconds and raw text. Pass the previous 27 seconds of messages, including any deliberate filter probes, without preselecting reactions. Overrides of `key`, `name` and `series` persist for the rest of the story.

The offline run checks 32 turns. `quoteAt` identifies a source timestamp for local readback or `null` when no line is available. A nested list in `has` accepts any one of its clues. The runner writes `issues` on each checked turn and completes the log before failing. Inspect a missing clue separately from the quality of a generated explanation. For paired review use the same `--stories` argument with `--stdio` and `--compare`.

### Follow the thread across cuts

```sh
python tests/session/stories.py --offline --stories tests/session/thread-transfer.json --out build/transfer-01.jsonl
python tests/session/stories.py --offline --stories tests/session/watch-edges.json --out build/edge-01.jsonl
```

Each file has 18 stories of three turns. They extend the 12 stories in `crowd-trails.json`. The three files cover 144 turns with 131 packet checks. Preserve the original input and response even if a turn fails. Capture the version, timing and first displayed line before tuning. Store recordings and exports outside the repository. For Android runs use [watch_cases.py](../journal/README.md) with the original ZIP.

On a readback, check the words actually delivered. At the follow-up, inspect which quote was carried across the cut, whether the adjacent messages describe the same event, and what the assistant concluded. On a topic change, compare against the new scene. A response using evidence from the previous video fails, even if it sounds plausible.

Grade the last turn blind with versions shuffled per story. Give 2 for a complete supported answer, 1 for partial evidence or a missing key fact, and 0 for a wrong, invented or absent answer. Grade naturalness independently from 0 (unusable) through 2 (fluent conversation). Count a pass only for 2 on content and at least 1 on naturalness. Replaying an old response through a new parser isolates delivery changes. Regenerating the response tests the model and prompt together. After inspecting failures, use fresh stories to measure transfer.

`watch-callbacks.json` adds 18 stories and 54 turns. It pairs an opening reaction or quiet moment with a question and a follow-up that changes focus. Previously used for blind evaluation, these stories are now regression cases. Run the command for `watch-edges.json` with this file and a fresh output path. Grade the action the viewer requested (e.g. naming something or giving a toast) separately from reading the visible words. An accurate screen description can still miss the request.

`watch-shifts.json` and `watch-reactions.json` each contain 18 three-turn stories. They cover scene cuts, conflicting audience claims, who is speaking, uncertainty, and requests to speak in character. A new visual detail can be relevant to a fresh question and misleading in a follow-up. Replay both sides of that transition. The harness clears visual memory on a seek or a change of work.

```sh
python tests/session/stories.py --offline --stories tests/session/watch-reactions.json --out build/reactions.jsonl
```

Run the same command with `watch-cuts.json` for 18 more stories (54 turns). Grade the last turn after a change of subject, role, or scene. Compare requests about a comment with no timestamp against episodes with no readable comment at all. A possible visual association is acceptable, a claim that the comment happened at the playhead is not.

Use `watch-why.json` for 18 three-turn stories about motives and actions in progress. For a short “why?”, check the previous answer and exclude later shots. A question naming a new action may still need the live frame. In both cases, grade the answer separately for who did what, whether it happened, whether the explanation makes sense, and tone. Keep the exact first answer and evidence constant when comparing prompts.

Save each version in a fresh directory. Keep the exact request, rendered frames, delivery decision and reply together. Use `--compare` on the two runs and hide the key until scoring is complete. A packet check only verifies that evidence reached the right turn. Score the reply separately, including silence when the scene calls for it.

`Conversation` accepts `parseWatch` with one recorded message (including its `finish_reason`), `frames`, `auto`, `question`, and `displayed` on a JSON line. It runs the Android video parser and reports `accepted`, then `silent` and `matches` for accepted replies. This isolates parser rejection from model errors and playback failures. Keep recorded inputs local.
