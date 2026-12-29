# Working with JIngy

Open [the stage](duo/index.html) locally or run `python scripts/preview.py --port 0`. The browser runs scripted Chinese scenes on the real portrait director. The Android app owns live capture, audio, game sessions, model calls and optional search.

| Task | Entry point | Check |
|---|---|---|
| Chibi moods and timing | `duo/perform.js`, `duo/perform.css`, `duo/preview.js` | Follow [the scene skill](.agents/skills/game-companion-scene/SKILL.md) at 480×360 and 640×480 |
| Change character voice or initiative | `大肥鱼.md`, `android/src/PocketAgent.java`, `Companion.java` | Compare a win, a loss, an idle menu and an interrupted answer |
| Eyelids and mouth | `duo/actor.js`, `duo/stage.css` | Open [blink.html](duo/blink.html), scrub the side glance and wink, then interrupt a spoken line mid vowel |
| Memory and capture | `PocketAgent.java`, `WatchMemory.java`, `PlaySessions.java`, `GameReader.java` under `android/src` | Run `python tests/session/run.py --jvm` with JDK 17+, Node and JSON_JAR |
| Conversation and interruptions | [AIRI session](android/airi/README.md), `AiriSession.java`, `Companion.java` | Run `node --test tests/airi.test.cjs` and `python scripts/check.py` |
| Packaging | [Android build](docs/android.md) | Inspect the merged manifest and the WebView entry point |

Use synthetic dialogue in tests. Keep game images, account credentials, recordings, signing material and personal history outside commits. Attribute the art when sharing modifications. Report separately what ran in the browser, on the JVM and on hardware.

## Companion behavior

Keep one AIRI conversation path for game, video, voice, chat and spontaneous observations. Put expectations about when to react, interrupt, stay quiet, search, remember, roleplay or change tone in the system prompt and evaluation rubrics. The model decides how to respond and which tools to use. Do not implement keyword routers, local response templates, semantic vetoes or test case branches. Keep native code focused on permissions, privacy, transport, storage, timing, interruptions, delivery receipts and rendering. When a response is poor, inspect the actual input, tool calls and delivered speech. Test the same input with different model decisions.
