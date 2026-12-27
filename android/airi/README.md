# 小鲸的会话核心

小鲸在本地 WebView 里运行 [AIRI 的会话调度器](https://github.com/moeru-ai/airi/blob/556cb608d3dd60d256e61c63288700164a2a031e/packages/core-agent/src/runtime/chat-orchestrator-runtime.ts)。普通 Android 构建直接使用 [airi.js](airi.js)，运行时无需 Node 服务。上游版本和依赖许可见 [NOTICE.txt](NOTICE.txt)。

## 从一句主动吐槽到下一次追问

1. Android 从当前游戏和当前存档的记录里取出已经送达的对话。日志序号决定先后，时间用于过期判断。只有画面、没有发言的记录留在场景记忆中。
2. [session.ts](session.ts) 把游戏原文标成 AIRI 的 notice，把小鲸的插话作为她自己的回复。玩家追问时，这两条会和后来对话一起进入历史。自动看屏只读最近两次主动发言及对应的游戏文字，原生端和 AIRI 的 contextScope 都会过滤私聊。
3. [AiriSession.java](../src/AiriSession.java) 核对编号、角色、原文和完整轮次。图片、密钥和模型请求留在 Android。工作线程等候超过 180 毫秒就使用同一份本地对话，模型只请求一次。读对白、点选旧句和整局回顾各自使用专门的取证路径。
4. 字幕可见，或遮挡时语音完整播放，才确认送达。打断会撤销等待中的回合。重新载入时以本机记录为准，浏览器没有另一份持久历史。
5. 小本子按游戏保留玩家写下的原文。旧窗口提交前要核对版本，防止覆盖新编辑或恢复已删内容。清空小本子和清除游玩记录是两个独立操作。

## 开发与检查

在仓库根目录运行 `node --test tests/airi.test.cjs` 和 `python -B scripts/check.py`。前者直接运行 APK 同款脚本，后者检查本地场景记忆、话轮停顿和传输。桌面检查不能代替掌机上的麦克风噪声、切屏和真实音频时序测试。

只有修改会话脚本时需要重新构建。使用 Node 22 或更新版本，先准备 [AIRI 源码](https://github.com/moeru-ai/airi/tree/556cb608d3dd60d256e61c63288700164a2a031e) 的干净副本，无需安装上游工作区依赖。以下命令在本目录执行，最后一个参数指向包含 `packages/` 和 `LICENSE` 的目录。

```sh
npm ci --ignore-scripts
node build.cjs /path/to/airi
```

提交前检查生成的脚本和许可清单。上游更新时同时核对消息角色、通知来源、窗口裁剪与取消规则。
