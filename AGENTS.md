# Working with JIngy

Open [the stage](duo/index.html) locally or run `python scripts/preview.py --port 0`. The browser runs scripted Chinese scenes on the real portrait director. The Android app owns live capture, audio, game sessions, model calls and optional search.

| Task | Entry point | Check |
|---|---|---|
| Chibi moods and timing | `duo/perform.js`, `duo/perform.css`, `duo/preview.js` | Follow [the scene skill](.agents/skills/game-companion-scene/SKILL.md) at 480×360 and 640×480 |
| Change character voice or initiative | `大肥鱼.md`, `android/src/PocketAgent.java`, `Companion.java` | Compare a win, a loss, an idle menu and an interrupted answer |
| Eyelids and mouth | `duo/actor.js`, `duo/stage.css` | Open [blink.html](duo/blink.html), scrub the side glance and wink, then interrupt a spoken line mid vowel |
| Memory and capture | `SceneMemory.java`, `DialogueContext.java`, `PlaySessions.java`, `GameReader.java` under `android/src` | Run `python scripts/check.py` with JDK 17 or newer |
| Conversation and interruptions | [AIRI session](android/airi/README.md), `AiriSession.java`, `Companion.java` | Run `node --test tests/airi.test.cjs` and `python scripts/check.py` |
| Packaging | [Android build](docs/android.md) | Inspect the merged manifest and the WebView entry point |

Use synthetic dialogue in tests. Keep game images, account credentials, recordings, signing material and personal history outside commits. Attribute the art when sharing modifications. Report separately what ran in the browser, on the JVM and on hardware.
