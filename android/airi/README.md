# 小鲸的会话核心

小鲸在本地 WebView 里运行 [AIRI 的会话调度器](https://github.com/moeru-ai/airi/blob/556cb608d3dd60d256e61c63288700164a2a031e/packages/core-agent/src/runtime/chat-orchestrator-runtime.ts)。普通 Android 构建直接使用 [airi.js](airi.js)，运行时无需 Node 服务。上游版本和依赖许可见 [NOTICE.txt](NOTICE.txt)。

## 从一句主动吐槽到下一次追问

1. Android 从当前游戏和当前存档的记录里取出已经送达的对话。日志序号决定先后，时间用于过期判断。只有画面、没有发言的记录留在场景记忆中。[DialogueContext](../src/DialogueContext.java) 先按成本保留完整轮次。普通聊天最多 24 轮，玩家问画面最多 8 轮，主动看屏最多 2 轮。AIRI 另留一轮给当前输入，避免超窗后再次裁剪。
2. [session.ts](session.ts) 在每个 WebView 中创建一次 AIRI 调度器。游戏标识和存档编号共同决定队列，每一轮有独立编号。玩家开口会打断旁观，迟到的旁观请求和旧回执不能抢走当前对话。
3. 自动看屏只读最近两次主动发言及对应的游戏文字。原生端和 AIRI 都会过滤私聊。游戏原文标成 notice，小鲸插话保留助手身份。只有本次主动看屏的末条 notice 带有允许安静的提示。
4. [AiriSession.java](../src/AiriSession.java) 核对编号、角色、原文、提示后缀和完整轮次。核对后再给模型标明谁是玩家、谁是小鲸。普通聊天、看屏、点选旧句和整局回顾都经过调度器。档案证据和截图由 Android 单独加入请求，纯字幕直读直接走识别路径。
5. 工作线程等候超过 180 毫秒，或投影未就绪、返回空值、缺轮、时间不符时，Android 从同一个窗口组包。两条路径共用请求开始时的时钟，保留相同的时间、发言人和看屏提示。日志记录原因，回退不会额外调用模型。
6. 字幕显示或语音确认送达后才提交这一轮。暂停时主线程直接发送取消指令。下次请求会带上已结束的轮次编号，即使 WebView 漏掉取消，恢复后的首次看屏也能继续。迟到的回复不能提交。每轮结束释放历史游标，下一轮由本机日志提供上下文。小本子按游戏保留，和游玩记录分开清理。

## 开发与检查

在仓库根目录运行 `node --test tests/airi.test.cjs`。测试直接运行 APK 同款脚本，覆盖抢占、切档、连续对话、暂停时漏掉回执、满窗历史、跨分钟输入与旁观隔离。按[会话测试说明](../../tests/session/README.md)配置 SDK 后，运行 `python -B tests/session/run.py --jvm` 检查 Android 侧的轮数、成本上限及异常回包。桌面检查不能代替掌机上的麦克风噪声、切屏和真实音频时序测试。

只有修改会话脚本时需要重新构建。使用 Node 22 或更新版本，先准备 [AIRI 源码](https://github.com/moeru-ai/airi/tree/556cb608d3dd60d256e61c63288700164a2a031e) 的干净副本，无需安装上游工作区依赖。以下命令在本目录执行，最后一个参数指向包含 `packages/` 和 `LICENSE` 的目录。

```sh
npm ci --ignore-scripts
node build.cjs /path/to/airi
```

提交前检查生成的脚本和许可清单。上游更新时同时核对消息角色、通知来源、窗口裁剪与取消规则。
