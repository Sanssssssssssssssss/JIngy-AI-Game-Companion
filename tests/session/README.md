# 会话验证

[陪伴体验对照](companionship.md)记录主动接话、跨月回忆、演出和插话的实测结果及局限。[长时检查](endurance.md)列出浏览器复现和掌机采样方法。

[固定长对话](watch_bench.md)覆盖陪看、游戏和日常聊天，[攻略评测](../guides/benchmark.md)覆盖四类游戏。每个场景连续问 20 次。用 [context_audit.py](context_audit.py) 复核实际发给模型的内容。

需要 JDK 17+、Python 3.10+、Node 和 `JSON_JAR` 指向的 org.json JAR。浏览器检查需要 Playwright Chromium，必要时设置 `PW` 和 `NODE`。在仓库根目录运行，输出指向新的本地文件夹。

```sh
python tests/session/run.py --jvm --trace-dir build/session-check
python tests/session/run.py --web
node --test tests/airi.test.cjs
```

- JVM 使用真实的 Java 请求与随包 AIRI，Node 代替 WebView，HTTP 替身提供模型回答。相同观察分别返回静默和吐槽，验证宿主尊重模型选择。另测工具结果、进度、回拉、游戏隔离、取消、49,152 条归档与长记录检索。
- 三款合成游戏沿用原题，每款 195 轮，第 99 轮重开。模型回答与检索调用由夹具提供。每轮 JSONL 记录提问前后检查点、实际请求和预置答案。此项检查存取，回答质量要用真实模型另测。
- `--web` 检查三种屏幕、切换和删除存档、草稿、插话、旧消息和语音复用。`--wait` 单独跑交互与计时。
- `--endurance` 在同一页面快进 3 小时，连续切游戏、看番、提问和打断。见[长时检查与掌机采样](endurance.md)。
- `--dialogue` 从标准输入读取一行一个场景，每个模型请求返回 `request`。测试端可给 `{"reply":"文本"}` 或 `{"response":完整响应对象}`，循环至收到 `spoken`。线上凭据、私人对话和截图不得放进测试数据。

## 表现与语义

```sh
python tests/session/run.py --watch-only --conversation tests/session/persona.json --trace-dir build/persona-check
python tests/session/run.py --watch-only --conversation tests/session/companionship.json --trace-dir build/companion-check
python tests/session/run.py --watch-only --conversation tests/session/side-by-side.json --trace-dir build/side-by-side
python tests/session/run.py --watch-only --conversation tests/watchlistener/semantic.json --trace-dir build/semantic-check
```

默认回放 31 个上屏场景及 62 个连续对话案例。可指定其他题集替换后者。每题只把输入和已知历史交给模型，评分标准留在测试端。用同一个模型、同一份上下文盲评回应是否贴题、是否接住朋友的语气、信息有没有来处。对话判断失误应回看提示、现场输入和工具响应，不将预期答案写成应用分支。

`persona.json` 有 54 道题。q71 至 q94 涵盖偏好、改口、胜负与待机，q101 至 q112 检查反讽、承诺、分寸与个人口味，q121 至 q138 考察主动接话和留白。舞台回放同时记录实际语音、动作、打断和情绪，故意提供错误标签的样本需单独评价。

## 比较角色和工具说明

[side-by-side.json](side-by-side.json) 有三段连续聊天、六次日常互动和三对输赢互换的场景。单题复现用预填前情。连着聊时，按 `chain` 分组，把每轮的 `game` 和 `question` 交给 `--dialogue`，让小鲸自己的实答接进下一轮。换组前发 `{"reset":true}`。

每对输赢题只换前情中的一句话。把两题放在不同会话里，各自读完前情再判分。检查她认领了谁的动作、有没有接住玩笑，再看两条回答是否随结果改变。朋友想安静时还要检查暂停插话的工具回执。

[白露岛夜航](night-crossing.json) 是一局 58 轮的原创文字冒险。先让她自己押注、取船名，再用同局实答核对第 19、53 轮。第 49 轮改暗号，第 54 轮看新约定能否替换旧约。第 58 轮故意问一个没交代的名字。判分时检查送出的实际历史、检索结果和写入回执，尤其留意名字有没有在中途重现。

```sh
python tests/session/stories.py --offline --stories tests/session/night-crossing.json --out build/night-crossing.jsonl
```

离线检查只验证连续送达和窗口切换。要连续跑实答，把 `--offline` 换成 `--stdio`，换一个新的输出文件。遇到 `request` 时，测试端回传 `{"response":完整响应对象}`，也兼容 `{"reply":"文本"}`。每个工具步骤都会继续请求，直至收到本轮交付。评分文字留在本地。

核对记忆时，检查本轮首次请求里是否已经有答案，再看 `calls` 里的工具参数和下次请求里的工具结果。重放录好的结果只能证明传递和交付，别当作新一轮实答。

[companionship.json](companionship.json) 补充 12 个场景，覆盖人物动机、弹幕原话、主动陪看、日常玩笑、共同暗号、撤回和攻略追问。上面的命令只冻结请求，方便核对模型有没有收到资料。固定前情适合单独复现一题。需要验证实际记忆和网页复用时，按 c1–c3、m1–m3、g1–g2 分组，组内沿用同一会话和实答，组间换新档。

1. 固定模型和输入。保存首包、实际工具调用、第一段公开发言、最终答复、耗时和失败。把主动沉默、无响应、用户打断分别计数。
2. 每题打乱版本，按意图、事实和说话人、口语与留白、角色分寸四项各给 0–2 分。把进度播报和最终回复连起来听。超时照记，重跑另列。
3. 资料缺失先看请求。资料齐全时先改角色或工具说明。角色好坏用实答复测，工具是否执行看回执。用 [rapport.json](rapport.json) 中未参与调优的组另测迁移，避免围着几句台词打转。
