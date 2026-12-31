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

1. [AiriSession.java](../src/AiriSession.java) 把当前游戏、存档或视频范围内的对话，以及这轮可用的场景信息交给调度器。视频历史里的玩家问题标出当时的播放进度。最近三条画面笔记通过隐私检查后各保留最多 240 字。较新一帧如果缺少笔记，旧笔记旁只标出缺失的时间。主动观察仅带上屏历史和小鲸的主动发言。
2. 模型可直接回答、保持安静或调用工具。[AIRI 的工具循环](https://github.com/moeru-ai/airi/blob/556cb608d3dd60d256e61c63288700164a2a031e/packages/core-agent/src/runtime/text-stream.ts) 将结果与原调用配对，交给模型继续决定。网页请求、设备数据、凭据与语音播放由 Android 管理。
3. 说出口的内容可用纯文本或带有情绪和动作的 JSON。终答确认送达后，发给前台的中途台词与终答合并成一条历史，播放仍各用自己的台词。合并超过 8,192 个 UTF-16 单元时优先保留终答。进度事件只表明前台收到这段话，无法证明语音播完。玩家插话时旧任务取消，晚到的工具结果按轮次和请求编号丢弃。
4. 提问时查到的网页片段暂存在当前 WebView 中，最多 8,192 个 UTF-16 单元。只有下一次前台提问的会话范围和最近一轮问答都匹配，才可接着用。切换范围、取消或清理后不再沿用。网页内容作为外部资料处理。

服务返回 429 时，优先读取 `Retry-After`。Command Code 只在错误正文给出恢复时间时，读取其中的 UTC 时间。短暂拒绝最多重试一次。较长的等待会保留输入并提示本地恢复时间，在本次运行中暂停该账号的请求。没有恢复时间时，自动陪看退避 30 秒，仍可手动发问。

按 [Command Code 会话约定](https://commandcode.ai/docs/provider)，当前 AIRI 对话使用一个随机编号。工具续问与下一句沿用这个编号。切换游戏、存档、视频、连接配置或重置时换号。本机的会话标识和游戏名不写入该请求头。

手动提问时，连续看屏产生的观察记录可能挤掉最近的对白。客户端会在同一范围内向前补取，详见[记忆窗口](../../docs/benchmark.md)。发出请求前，沿用 AIRI 的字节估算，若历史过长，则在这次请求中从最早的完整对话开始收起，为当前提问和工具回执留出空间。原记录仍可由 `recall` 查到。

### 朋友后来改口了

[AIRI](https://github.com/moeru-ai/airi/blob/556cb608d3dd60d256e61c63288700164a2a031e/packages/core-agent/src/runtime/chat-orchestrator-runtime.ts#L700-L783) 给玩家每句话标出当地时间，按完整轮次收起历史。小鲸的历史台词带当时的表情。本轮场景另附距最近一次已送达问答的时间，方便她自己拿捏上一句的余韵。主动观察收不到朋友的私聊和这段间隔。

查旧梗时，[WatchMemory](../src/WatchMemory.java) 参考了 [LlamaIndex 的前后文检索](https://github.com/run-llama/llama_index/blob/84453fa82764fb8053e4ab9e32d68be486f1230d/llama-index-core/llama_index/core/postprocessor/node.py#L102-L228)。关键词命中玩家对白后，除了紧邻的记录，还会隔着读屏记录找前后各一次玩家发言，去重后按当时的顺序交给模型。遇到记录断档、切片或越过播放进度就停。相隔多轮的更正仍可能需要再次检索。

回忆里的每条记录都把上屏观察和对白分开。对白沿用 AIRI 的 `user` 和 `assistant` 身份，连同时间和情绪作为工具结果返回。旧话不会变成新的请求。

[十二段对话](../../tests/session/afterglow.json)共 33 轮，覆盖两个人的暗号、情绪转折和猜错以后的反应。`stories.py --offline` 只检查送入模型的内容。评台词时用 `--stdio` 接入模型，按每轮的 `expect` 回看，并留意她有没有给自己编一段没发生过的往事。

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

安卓、桌面和会话测试默认使用 Command Code 的普通档 `deepseek/deepseek-v4.1-flash`。前台纯文字提问默认轻量推理，攻略研究按需提高推理强度，整个过程沿用同一模型。开始批量评测前，先核对[模型用量和分时价格](https://commandcode.ai/docs/resources/pricing-limits)。离线回放无需调用模型。

### 攻略的来源和预算

模型自行选择直接答、查网页、换来源或追问。检索走 [WebResearch](../src/WebResearch.java)，不向模型提供评测题库或参考答案。

|阶段|单次最大输出|本问累计软预算|推理|
|---|---:|---:|---|
|首包|8,192|65,536|玩家提问 low，后台自主观察 off|
|请求 `consider` 后|8,192|65,536|high|
|调用 `search` 或 `read` 后|8,192|131,072|high|

单位均为 tokens。单次输出包含推理、工具参数和回答。每次重发的历史和工具结果也计入累计用量。以提供商回执为准，未回报时使用估算。发包前用 AIRI 估算本次输入并预留输出，收起较早的整轮对话后余量仍不足时，优先缩短旧工具结果，保留调用编号。AIRI 默认每问至多 30 个决策步骤，一步可含多个工具。

从玩家提问开始计时。前台纯文字提问最多等 100 秒，游戏看屏和视频提问都给 16 秒。视频主动插话仍受较短的现场时限约束。进入研究后整问共用 180 秒，切换来源不会重新计时。玩家可随时打断。

1. `search(query, objective?, source?)` 默认使用 [Exa 官方 MCP](https://github.com/exa-labs/exa-mcp-server) 的 `web_search_exa`，发送公开查询和可选公开目标，取 4 个结果。匿名端点有限流。模型可选 `WIKI` 搜 StrategyWiki 标题，或用 `CHAPTERS` 列出一个游戏的前 50 个章节。另有 `auto` 传统检索和单引擎选项。工具参数中的 `check` 留在对话里，`tell` 交给台词通道，两者都不发送给搜索站点。
2. `read(url, find?, source?)` 默认从设备读取公开 HTTPS 页面并在本机定位原文。`EXA` 使用 `web_fetch_exa`，网址和定位词会发送给 Exa。两种 Exa 调用最多保留 16,000 个 UTF-16 单元。`WIKI` 通过 StrategyWiki 或 bg3.wiki 的 MediaWiki API 读取渲染后的文章，保留模板里的条件。标题、目录和正文三个操作参考 [walkthrough-mcp 的接口](https://github.com/mrfentmen/walkthrough-mcp/blob/main/src/api.ts)，Android 直接访问站点，无需启动 Node 服务。模型可自由选择来源。仅显式选择[传统 auto 选项](../../tests/webresearch/README.md)时，工具内部按固定顺序尝试引擎。
3. xsAI 用同一调用编号把结果作为 `tool` 消息交回模型。本机与 Wiki 读页会附上正文中可见的同站链接，标明尚未访问，方便模型按需打开。没有取得内容时，回执列出各次尝试的来源、耗时、失败原因和实际收到的 HTTP 状态。模型自行决定是否继续查。上次已交付问答的网页在下一次前台提问时跟在场景后、当前问题前，附上原问题与来源类型。搜索词只在原调用中，避免把模型猜测混进摘录。
4. 原生前台请求最多共享一次自动修复。允许写入前部分连接故障、明确的短暂 502/503 或 429、收到完整 HTTP 响应但文本为空时修复。须在最初 4.5 秒内，涉及画面则为 2.5 秒内，重发还有请求大小等条件。已上传后状态未知时不自动重发。截断的调用参数不执行，保留用量与结束原因。模型主动换查询词或来源另计。

用[攻略评测的请求与网页回执](../../tests/guides/benchmark.md)复核一次回答。PC 评测关闭自动网络修复，保留首次失败。

### 当前轮的证据

打字、语音和带画面的玩家提问都保留推理。小鲸自己决定是否用工具。首次调用 `search`、`read` 或 `consider` 后，本问余下请求都用 `high`，即使检索没有命中或来源限流。可以在下一次检索的 `tell` 里先说有把握的发现。

从本地恢复的对话只有已播出的台词和演出信息。AIRI 的运行时提示会说明这一点，告诉小鲸本轮仍能查证。上一问的网页附带原问题，换游戏、撤销交付或上下文不符时丢弃。模型决定是否需要重新查证。

陪看时，弹幕带有播放时刻。最近观众原文与已播出的引文逐字吻合时，给对应历史台词附上来源，保留当时的提问和同秒画面笔记。拖回进度后只关联当时可见的记录。游戏画面可以由模型用 `seen` 留下观察。用[逐轮输入检查](../../tests/session/watch_bench.md)区分记录缺失、读错人和被新画面带偏。

`search` 和 `read` 支持可选的 `tell`。模型可以把已经核实的提示交给原有的 `progress` 通道，再等待网页。网页调用后的请求附带已等秒数、累计用量与预算，何时开口由模型决定。

## 构建和检查

通常只需使用已提交的脚本。更改源码时，请准备一份[对应版本的 AIRI 源码](https://github.com/moeru-ai/airi/tree/556cb608d3dd60d256e61c63288700164a2a031e)，放在没有其他 `node_modules` 的目录，使用 Node 26。进入本目录执行以下命令。

```sh
npm ci --ignore-scripts
node build.cjs /path/to/airi
node --test ../../tests/airi.test.cjs
```

测试使用 APK 同款 JavaScript 和模拟的模型、工具响应，覆盖多步调用、插话、历史隔离、网页复用和送达确认。联网答案质量、麦克风和掌机时序需要另外实测。
