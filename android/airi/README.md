# 小鲸如何决定下一步

Android 的 WebView 直接运行 [AIRI 会话调度器](https://github.com/moeru-ai/airi/blob/556cb608d3dd60d256e61c63288700164a2a031e/packages/core-agent/src/runtime/chat-orchestrator-runtime.ts) 和 [AIRI 生成服务](https://github.com/moeru-ai/airi/blob/556cb608d3dd60d256e61c63288700164a2a031e/packages/core-agent/src/runtime/llm-service.ts)。[session.ts](session.ts) 负责接入会话，[provider.ts](provider.ts) 在每次推理时把 xsAI 消息交给 Android 请求模型。APK 使用编译好的 [airi.js](airi.js)，无需 Node 服务。依赖及许可见 [NOTICE.txt](NOTICE.txt)。

## 调小鲸的性格

| 听起来哪里不对 | 先看哪里 |
|---|---|
| 说话像客服、碰到分歧总顺着你 | [大肥鱼.md](../../大肥鱼.md) 是角色底稿。AIRI 通过 `getSystemPrompt` 读取。 |
| 旁观太吵、弄错谁说了什么、闲聊突然查攻略 | [provider.ts](provider.ts) 的补充提示和工具说明。旁观使用 AIRI 的 `notice`，发言和工具选择都由模型决定。 |
| 回答对了，动作没跟上 | [Performance.java](../src/Performance.java) 描述表情和动作，台词与表演提示通过 `getSystemPromptSupplement` 一起交给模型。 |
| 上屏信息遗漏或串局 | [AIRI 的场景提供器](https://github.com/moeru-ai/airi/blob/556cb608d3dd60d256e61c63288700164a2a031e/packages/stage-ui/src/stores/chat/context-providers/runtime-prompt.ts) 和 [上下文注册表](https://github.com/moeru-ai/airi/blob/556cb608d3dd60d256e61c63288700164a2a031e/packages/core-agent/src/runtime/context-registry.ts) 在发出前将资料附在最后一条消息的 `[Context]` 下。检查本轮的请求、来源和播放位置。 |

这里复用 AIRI 的会话和生成代码及一个 Stage UI 场景提供器。存档、时间轴、长期笔记和召回仍由 Android 提供。没有引入 Stage UI 的整套角色卡界面或自动压缩服务。原生网络层目前按完整响应交付，每次调用模型都需等该次响应返回。研究中的阶段性发言和逐字流式播放是两种不同的能力。

## 一次对话

1. [AiriSession.java](../src/AiriSession.java) 把当前游戏、存档或视频范围内的对话，以及这轮可用的场景信息交给调度器。玩家输入和上屏观察使用不同身份。主动观察仅带上屏历史和小鲸的主动发言。
2. 模型可直接回答、保持安静或调用工具。[AIRI 的工具循环](https://github.com/moeru-ai/airi/blob/556cb608d3dd60d256e61c63288700164a2a031e/packages/core-agent/src/runtime/text-stream.ts) 将结果与原调用配对，交给模型继续决定。网页请求、设备数据、凭据与语音播放由 Android 管理。
3. 说出口的内容可用纯文本或带有情绪和动作的 JSON。只有屏幕或播音确认送达，才提交这条回答。玩家插话时旧任务取消，晚到的工具结果按轮次和请求编号丢弃。
4. 提问时查到的网页片段暂存在当前 WebView 中，最多 8,192 个 UTF-16 单元。只有下一次前台提问的会话范围和最近一轮问答都匹配，才可接着用。切换范围、取消或清理后不再沿用。网页内容作为外部资料处理。

服务返回 429 时，优先读取 `Retry-After`。Command Code 只在错误正文给出恢复时间时，读取其中的 UTC 时间。短暂拒绝最多重试一次。较长的等待会保留输入并提示本地恢复时间，在本次运行中暂停该账号的请求。没有恢复时间时，自动陪看退避 30 秒，仍可手动发问。

### 画面往前走，话题留在上一幕

陪看时，传给模型的最后一条消息先放图和 AIRI 的 `runtime-context`，再放带时间的玩家原话或上屏通知。这个顺序只在发请求时调整。人物对话历史仍按实际送达顺序保存。

模型可在 `seen` 里记一句所见。共享窗口暂存最近三条画面笔记，最多四分钟。当前窗口给出最近 45 秒的选段，近期观众记录补上前六次观察里已经离开窗口的原话。相同来源的原话去重，弹幕和评论分开，按播放时间排列。播放进度相距超过 75 秒或实际经过超过 90 秒时，整次观察一同过期，让铺垫和笑点留在一起。拖动进度或切片时重置临时记录。

核对追问时，先看最后一条请求有没有带上前一幕的动作、观众原话和朋友实际说的话，再看小鲸接住的是哪一句。选哪句、开不开口和怎么回答由模型决定。

| 能力 | 模型可调用的工具 |
|---|---|
| 查公开网页、换关键词、读正文 | `search`、`read` |
| 回想已有记录、记下新发现 | `recall`、`remember` |
| 再看场景资料 | `observe` |
| 请求更多推理预算 | `consider` |
| 先说已核实的发现、应邀暂停主动发言 | `progress`、`quiet` |

AIRI 的 `getContextWindow` 设为 51，含本轮。超过窗口时，上游保留 45 对历史和本轮。日志用 `readHistory` 统计实际发出的对话。窗口放不下全部历史时，系统提示会告诉小鲸可以通过 `recall` 翻找原话。

有舞台时，历史中的每条回答按 `{"line":"…","mood":"开心","cue":6,"intensity":2}` 传给模型。台词以送达回执为准。对话记录只在原有五列末尾追加可选的动作和强度，旧记录不补造动作。编号代表当时的演出请求，实际出场仍受冷却和打断影响。

安卓、桌面和会话测试默认使用 Command Code 的普通档 `deepseek/deepseek-v4.1-flash`。日常聊天关闭额外推理。攻略研究按需提高推理强度，整个过程沿用同一模型。开始批量评测前，先核对[模型用量和分时价格](https://commandcode.ai/docs/resources/pricing-limits)。离线回放无需调用模型。

日常输出上限为 2,048 tokens。模型调用 `search`、`read`、`consider` 后，本轮请求高推理和最多 8,192 tokens。下一问可以直接沿用资料，也可以重新调用工具。每轮按 65,536 tokens 估算用量，含已报告的输入和输出。接近预算时，先缩短发给模型的旧工具结果，保留来源、表头和最近一次结果的更多正文。实际用量受提供商分词与图片计价影响。AIRI 默认还有 30 步的上限。

### 当前轮的证据

普通 Flash 在前台陪看且历史台词含观众原文标注时用 `low` 区分说话人，研究工具仍用 `high`。这里没有用关键词猜意图。前台陪看沿用界面的 12 秒时限，首次读取为回调留出 300 毫秒。进入工具环节后沿用研究时限，打断随时生效。

从本地恢复的对话只有已播出的台词和演出信息。AIRI 的运行时提示会说明这一点，告诉小鲸本轮仍能查证。上一问的网页附带原问题，换游戏、撤销交付或上下文不符时丢弃。模型决定是否需要重新查证。

陪看时，弹幕带有播放时刻。最近观众原文与已播出的引文逐字吻合时，给对应历史台词附上来源，保留当时的提问和同秒画面笔记。拖回进度后只关联当时可见的记录。游戏画面可以由模型用 `seen` 留下观察。用[逐轮输入检查](../../tests/session/watch_bench.md)区分记录缺失、读错人和被新画面带偏。

`search` 和 `read` 支持可选的 `tell`。模型可以把已经核实的提示交给原有的 `progress` 通道，再等待网页。搜索引擎只收到查询词。查证达到 25 秒或用量过半时，在下次请求中提示耗时与剩余额度，工具仍可用。能否及时先说一句取决于模型。

## 构建和检查

通常只需使用已提交的脚本。更改源码时，请准备一份[对应版本的 AIRI 源码](https://github.com/moeru-ai/airi/tree/556cb608d3dd60d256e61c63288700164a2a031e)，放在没有其他 `node_modules` 的目录，使用 Node 26。进入本目录执行以下命令。

```sh
npm ci --ignore-scripts
node build.cjs /path/to/airi
node --test ../../tests/airi.test.cjs
```

测试使用 APK 同款 JavaScript 和模拟的模型、工具响应，覆盖多步调用、插话、历史隔离、网页复用和送达确认。联网答案质量、麦克风和掌机时序需要另外实测。
