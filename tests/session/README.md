# 会话验证

需要 JDK 17+、Python 3.10+、Node 和 `JSON_JAR` 指向的 org.json JAR。浏览器检查需要 Playwright Chromium，必要时设置 `PW` 和 `NODE`。在仓库根目录运行，输出指向新的本地文件夹。

```sh
python tests/session/run.py --jvm --trace-dir build/session-check
python tests/session/run.py --web
node --test tests/airi.test.cjs
```

- JVM 使用真实的 Java 请求与随包 AIRI，Node 代替 WebView，HTTP 替身提供模型回答。相同观察分别返回静默和吐槽，验证宿主尊重模型选择。另测工具结果、进度、回拉、游戏隔离、取消、49,152 条归档与长记录检索。
- 三款合成游戏沿用原题，每款 195 轮，第 99 轮重开。模型回答与检索调用由夹具提供。每轮 JSONL 记录提问前后检查点、实际请求和预置答案。此项检查存取，回答质量要用真实模型另测。
- `--web` 检查三种屏幕、切换和删除存档、草稿、插话、旧消息和语音复用。`--wait` 单独跑交互与计时。
- `--dialogue` 从标准输入读取一行一个场景，每个模型请求返回 `request`。测试端可给 `{"reply":"文本"}` 或 `{"response":完整响应对象}`，循环至收到 `spoken`。线上凭据、私人对话和截图不得放进测试数据。

## 表现与语义

```sh
python tests/session/run.py --watch-only --conversation tests/session/persona.json --trace-dir build/persona-check
python tests/session/run.py --watch-only --conversation tests/watchlistener/semantic.json --trace-dir build/semantic-check
```

默认回放 31 个上屏场景及 62 个连续对话案例。可指定其他题集替换后者。每题只把输入和已知历史交给模型，评分标准留在测试端。用同一个模型、同一份上下文盲评回应是否贴题、是否接住朋友的语气、信息有没有来处。对话判断失误应回看提示、现场输入和工具响应，不将预期答案写成应用分支。

`persona.json` 有 54 道题。q71 至 q94 涵盖偏好、改口、胜负与待机，q101 至 q112 检查反讽、承诺、分寸与个人口味，q121 至 q138 考察主动接话和留白。舞台回放同时记录实际语音、动作、打断和情绪，故意提供错误标签的样本需单独评价。
