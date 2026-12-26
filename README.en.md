[简体中文](README.md) · **English**

<a href="https://sanssssssssssssssss.github.io/xiaojing/"><img src="docs/cover.png" width="100%" alt="Xiaojing celebrating a win alongside a tiny version of herself in a thought bubble"></a>

# Xiaojing · 小鲸

Xiaojing is an AI game companion who speaks Chinese. Play a PSP game in PPSSPP on the top screen of your Android handheld. She watches from the lower screen, remembers the bet you made and sometimes gets more nervous than you do.

**[Play ten scenes](https://sanssssssssssssssss.github.io/xiaojing/)** · [Android build](docs/android.md) · [Agent map](AGENTS.md) · [Art credits](docs/art.md)

## 🎮 Meet her in the browser

Click the scene name or use the arrow keys. Try the close win, the caramel pudding and the nap. Watch the smaller Xiaojing in her thought bubble.

> “You won with one HP left! I was already looking for the load button.” — Xiaojing, in the opening scene

The silent demo uses scripted Chinese dialogue and a simulated speech clock. It works without an account. Open [duo/index.html](duo/index.html) directly, or run `python scripts/preview.py` in the repository and open the printed loopback URL.

## 🐳 Use a handheld

The Android app runs the conversation loop locally and calls a configured AMD Radeon Cloud endpoint for inference. Direct window capture targets PPSSPP on the Retroid Pocket Duo running Android 14 or newer. Pick the game title manually when changing games. Compatibility with other devices varies.

Choose spoken comments, expressive reactions or a mode that waits for a question. Use the conversation log to quote an earlier line. A player request interrupts ambient inference. Guide search is optional. The default build uses text. A voice build requires separately supplied speech dependencies.

## 🧠 Explore the code

Start with [the character](大肥鱼.md), [request construction](android/src/PocketAgent.java), [scene memory](android/src/SceneMemory.java) and [the director](duo/perform.js). The [scene skill](.agents/skills/xiaojing-scene/SKILL.md) explains how to add a reaction. A [machine readable index](https://sanssssssssssssssss.github.io/xiaojing/llms.txt) points to the demo and source.

Open a clone in Codex and try “Use `$xiaojing-scene` to add a beat where she freezes, then grins as I grab the last coin.” The [project index](duo/project.json) links to the stage, source and skill.

With Python 3.10+ and JDK 17+, run `python scripts/check.py` for offline checks of page history, memory and request scheduling. Use `python scripts/check_site.py` to validate local references.

## 🔎 Privacy and limits

Live requests may send game images, dialogue and relevant memory to the configured provider. Expression mode still calls the model. In ask mode, background frames stay local until you ask. Guide searches send search terms to third parties. Screen readings and numeric answers can be wrong. Check save prompts in the game itself.

By default the device retains up to eight recent turns across restarts, including model requests that may contain game screenshots. Up to five marked turns are kept separately. Use **＋ → 偏好设置 → 最近图文与标记 → 暂停记录** to pause capture and clear unmarked replay copies. Manage marked turns and game memory separately.

The repository excludes games, personal saves, voice models and signing keys. Character adaptations follow CC BY-NC-SA 4.0. See [art credits](docs/art.md) and [terms](LICENSE) for scope.
