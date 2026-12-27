# Game memory regression checks

Run `python tests/session/run.py` from the repository with JDK 17+, Android SDK 35 (`ANDROID_HOME`), and `JSON_JAR` pointing to the desktop org.json jar (tested with 20240303). The WebView checks use Node and Playwright Chromium, like `tests/stage.cjs`. Set `PW` to a local Playwright module directory or `NODE` to a Node executable when needed.

| Command | Coverage |
| --- | --- |
| `python tests/session/run.py --jvm --trace-dir build/campaign-01` | Synthetic games, compaction, restarts, retrieval, stale writes, notebook scope, deletion and AIRI message validation |
| `python tests/session/run.py --web` | Android page at three screen sizes, switching games and runs, interrupted changes, scoped drafts, and deletion |
| `python tests/session/run.py --wait` | Only WebView wait and interruption tests with a virtual clock, injected replies and an Android bridge double |

Each campaign produces 195 JSONL rows in a new output folder. Each row contains a pre-turn checkpoint, the locally built request, the synthetic observation or question, a scripted answer and the resulting checkpoint. Row 99 reopens the game. Observations supply text, with 32 seconds of simulated elapsed time per turn. File creation refuses to overwrite an existing campaign.

The JVM uses Android stubs for preferences, time, and the app process. These tests exercise native prompt construction without a provider. Browser tests use a fake device bridge. Run `node --test tests/airi.test.cjs` separately for the packaged AIRI runtime. Never commit traces from actual players.
