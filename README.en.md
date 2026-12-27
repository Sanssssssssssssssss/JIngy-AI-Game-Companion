<h1 align="center">
  <img src="docs/jingy.svg" width="424" alt="JIngy"><br>
  <sub>AI Game Companion</sub>
</h1>

<p align="center"><a href="README.md">简体中文</a>　·　<strong>English</strong></p>

<p align="center">
  <a href="https://sanssssssssssssssss.github.io/JIngy-AI-Game-Companion/"><img src="docs/one-heart.webp" width="100%" alt="A crowned pixel whale makes the jump with one heart left. JIngy cheers beside the handheld and on its lower screen."></a>
</p>

<p align="center">
  <strong>You play on the top screen. JIngy keeps you company below.</strong><br>
  With one HP left, she's more nervous than you are. Once you win, she swears she knew all along.
</p>

<p align="center"><strong><a href="https://sanssssssssssssssss.github.io/JIngy-AI-Game-Companion/">▶ Play</a></strong>&ensp;<a href="https://sanssssssssssssssss.github.io/JIngy-AI-Game-Companion/?panel=looks">Wardrobe</a>&ensp;<a href="docs/art.md">Art</a>&ensp;<a href="docs/android.md">Android</a>&ensp;<a href="AGENTS.md">Agents</a></p>

<p align="center">
  JIngy (小鲸, “little whale”) is a Chinese AI game companion for dual screen Android handhelds. She can watch PPSSPP, remember a bet you made and look up a guide when you ask.
</p>

## 🎮 One HP left, or a long day

<p align="center">
<a href="https://sanssssssssssssssss.github.io/JIngy-AI-Game-Companion/?outfit=echo&amp;room=retro&amp;filter=clean#1"><picture><source media="(prefers-reduced-motion: reduce)" srcset="docs/last-heart.webp"><img src="docs/last-heart.gif" width="392" alt="JIngy celebrates a one HP win with a bouncing pixel heart in the retro game room"></picture></a>
<a href="https://sanssssssssssssssss.github.io/JIngy-AI-Game-Companion/?outfit=sakura&amp;room=bay&amp;filter=clean#6"><picture><source media="(prefers-reduced-motion: reduce)" srcset="docs/quiet.webp"><img src="docs/quiet.gif" width="392" alt="JIngy in a yukata hugs her plush whale by the lighthouse"></picture></a>
</p>

“I won! Look at my health bar!” A tiny JIngy in the bubble cheers first. Two beats of a pixel heart land on her reply. “You won with one HP left! I was already looking for the load button.”

Tell her you're tired and she offers to hold your controller. She finishes the line, then hugs her plush whale.

Click either GIF to replay that scene. The browser demo uses ten scripted Chinese exchanges with silent mouth animation. Choose a scene at the top left or use the arrow keys. You can also open [duo/index.html](duo/index.html) locally.

[Watch her blink in slow motion](https://sanssssssssssssssss.github.io/JIngy-AI-Game-Companion/blink.html?outfit=sakura&zoom=1&slow=1#4). Drag the slider to follow her sideways glance or [compare the five frames](duo/portraits/eyes-sakura.webp).

## 🪞 Outfits and rooms

<p align="center">
<a href="https://sanssssssssssssssss.github.io/JIngy-AI-Game-Companion/?panel=looks"><img src="docs/wardrobe.webp" width="392" alt="The three outfits in the wardrobe"></a>
<a href="https://sanssssssssssssssss.github.io/JIngy-AI-Game-Companion/?panel=rooms"><img src="docs/rooms.webp" width="392" alt="The six backdrops, from a handheld collection to Lighthouse Bay"></a>
</p>

Open **装扮** at the top right for three outfits, six backdrops and three display modes. [Take a nap in a yukata](https://sanssssssssssssssss.github.io/JIngy-AI-Game-Companion/?outfit=sakura&room=figures#10) or [try the headphones in the handheld collection](https://sanssssssssssssssss.github.io/JIngy-AI-Game-Companion/?outfit=echo&room=consoles#5). Outfits change the props and poses while keeping the same personality.

[See the art book](docs/art.md) for the six poses, blink frames and tiny expressions in the thought bubble.

## 🐳 On the handheld

<p align="center">
<img src="docs/chat.webp" width="392" alt="A reply on the lower screen about a cat following the fish in your left hand">
<img src="docs/log.webp" width="392" alt="The dialogue log lets you quote an earlier line about the cat and the fish">
</p>

These screens show the Android text edition with sample dialogue. Tap **＋ → 本局对白** to quote an earlier line and ask a follow-up. Did that cat like you, or the grilled fish in your hand?

The Android app runs the conversation loop locally and calls a configured AMD Radeon Cloud endpoint for inference. Direct window capture targets PPSSPP on the Retroid Pocket Duo running Android 14 or newer. Pick the game title manually when changing games. Compatibility with other devices varies.

Choose spoken comments, expressive reactions or a mode that waits for a question. Use the conversation log to quote an earlier line. A player request interrupts ambient inference. Guide search is optional. The default build uses text. A voice build requires separately supplied speech dependencies.

## 🧠 Explore the code

Start with [the character](大肥鱼.md), [request construction](android/src/PocketAgent.java), [scene memory](android/src/SceneMemory.java) and [the director](duo/perform.js). The [scene skill](.agents/skills/game-companion-scene/SKILL.md) explains how to add a reaction. A [machine readable index](https://sanssssssssssssssss.github.io/JIngy-AI-Game-Companion/llms.txt) points to the demo and source.

Open a clone in Codex and try “Use `$game-companion-scene` to add a beat where she freezes, then grins as I grab the last coin.” The [project index](duo/project.json) links to the stage, source and skill.

Run `python scripts/preview.py --port 0` at the repository root and open the printed address to preview a scene.

With Python 3.10+ and JDK 17+, run `python scripts/check.py` for offline checks of page history, memory and request scheduling. Use `python scripts/check_site.py` to validate local references.

## 🔎 Privacy and limits

Live requests may send game images, dialogue and relevant memory to the configured provider. Expression mode still calls the model. In ask mode, background frames stay local until you ask. Guide searches send search terms to third parties. Screen readings and numeric answers can be wrong. Check save prompts in the game itself.

By default the device retains up to eight recent turns across restarts, including model requests that may contain game screenshots. Up to five marked turns are kept separately. Use **＋ → 偏好设置 → 最近图文与标记 → 暂停记录** to pause capture and clear unmarked replay copies. Manage marked turns and game memory separately.

The repository excludes games, personal saves, voice models and signing keys. Character adaptations follow CC BY-NC-SA 4.0. See [art credits](docs/art.md) and [terms](LICENSE) for scope.
