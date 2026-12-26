**简体中文** · [English](README.en.md)

<a href="https://sanssssssssssssssss.github.io/xiaojing/"><img src="docs/cover.png" width="100%" alt="小鲸闭着眼握拳庆祝，思考云朵里的迷你小鲸笑得更开心"></a>

# 小鲸 · Xiaojing

小鲸是住在双屏掌机下屏的 AI 游戏搭子。你在上屏用 PPSSPP 玩游戏，她记着你们刚打的赌，紧张起来还嘴硬。

**[试玩十幕](https://sanssssssssssssssss.github.io/xiaojing/)**　[Android 构建](docs/android.md)　[给 Agent 的入口](AGENTS.md)　[美术来源](docs/art.md)

## 🎮 先看她怎么接话

打开在线演示，点左上角选场景，或用左右方向键换幕。试试「残血反杀」「双份焦糖」和「打个盹」。留意她头发旁边的云朵，里面那个小家伙也有自己的表情。

> 「一滴血反杀！我刚都在找读档键了。」　—— 小鲸，《残血反杀》

演示用十段预写对白和模拟口型，静音运行，无需账号。下载后直接打开 [duo/index.html](duo/index.html) 也能玩。需要本地网址时，在仓库根目录运行 `python scripts/preview.py`，打开终端打印的地址。

## 🐳 到了掌机上

| 你在做什么 | 小鲸能做什么 |
| --- | --- |
| 盯着游戏 | 授权后采样上屏。可以选「一起聊」「只做表情」「等我问」。 |
| 问刚才发生了什么 | 按游戏和会话保留对白，从「＋ → 本局对白」选一句追问。 |
| 想自己推剧情 | 先看画面和本局记录。需要攻略再手动搜索。 |
| 她还在想，你又开口了 | 手动提问优先。过时的插话会丢弃，未发送的文字留在输入框。 |

Android 端在掌机运行，实时推理使用你配置的 AMD Radeon Cloud 接口，模型可用性和速率取决于服务。RP Duo 的直接读屏针对 Android 14 及以上的 PPSSPP 游戏窗口，游戏名可以手动切换。其他设备的窗口共享、手柄路由和兼容性需单独验证。

默认构建是独立的文字版。语音版需要自行提供匹配的离线依赖。仓库不含游戏、语音模型、签名密钥或个人存档。

## 🧠 拆开看看

| 入口 | 内容 |
| --- | --- |
| [人物设定](大肥鱼.md) · [请求与回答](android/src/PocketAgent.java) | 人物语气、画面证据、对话与主动反应 |
| [演出](duo/perform.js) · [场景](duo/preview.js) | 表情、口型、道具、等待与打断 |
| [记忆](android/src/SceneMemory.java) · [上下文](android/src/DialogueContext.java) | 最近对话、剧情回顾、改口与临时约定 |
| [调度](android/src/Companion.java) · [网络](android/src/ReplyTransport.java) | 看屏节奏、用户优先、过期丢弃与限流 |
| [场景 Skill](.agents/skills/xiaojing-scene/SKILL.md) · [机器可读索引](https://sanssssssssssssssss.github.io/xiaojing/llms.txt) | 用自己的台词制作一次反应 |

用 Codex 打开克隆后的仓库，可以试着说「用 `$xiaojing-scene` 给小鲸加一幕，玩家捡到最后一颗金币，她先愣一下再偷笑」。[项目索引](duo/project.json) 也列出了试玩、源码和 Skill 地址。

有 Python 3.10+ 和 JDK 17+ 时，运行 `python scripts/check.py` 可以离线检查翻页、记忆和请求调度。运行 `python scripts/check_site.py` 核对页面和文档入口。

## 🔎 隐私和边界

看屏模式可能把游戏帧、对话和相关记忆发送给模型服务。「只做表情」也会使用模型。「等我问」把平时的画面留在本机，提问时再发出相关内容。联网攻略会向第三方发送搜索词。文字识别、计数和场景判断会出错，涉及存档时请以游戏原文为准。

设备默认保留最近 8 轮图文，可能包含模型请求和游戏截图，重启后仍可查看。另可标记 5 轮。打开「＋ → 偏好设置 → 最近图文与标记 → 暂停记录」可清除未标记的回看副本。标记和游戏记忆需单独管理。

人物改绘沿用 CC BY-NC-SA 4.0，署名和适用范围见[美术说明](docs/art.md)。源码及第三方材料的权利说明见 [LICENSE](LICENSE)。
