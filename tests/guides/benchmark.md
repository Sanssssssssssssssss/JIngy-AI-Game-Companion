# 两轮攻略评测

[bank_check.py](bank_check.py) 使用 Python 3 标准库，在本机检查[题库](bank/)、抽题并统计外部回答。它不会调用模型或联网。题库包含剧透。

在仓库根目录运行，先准备好输出目录 `build/`。

```sh
python -B tests/guides/bank_check.py
python -B tests/guides/bank_check.py --sample 32 --seed 20261229 --questions build/questions.jsonl --report build/audit.json
```

检查范围包括字段、题号、问句去重、事实组、照抄问题能否命中全部事实组、英文检索字段和来源网址格式。`coverage` 汇总全库，`selected` 汇总所选题目。两者均列出题库、平台、游戏、题材、难度、问法和来源分布。网址按原文去重，页数忽略协议、页内锚点和末尾斜杠。页面是否可用、内容是否支持答案还需查证。

默认逐层轮流抽取题库、难度、问法、游戏和题材，各层随机排列，某一类抽完后继续抽其他类。可用 `--strata platform difficulty style topic` 改为优先平衡平台。省略 `--sample` 取全库。`--bank` 可指定单份 JSONL。对比不同系统时固定题库版本并复用同一份提问集。

## PC 两轮实测

[benchmark.py](benchmark.py) 在 JVM 调用 PocketAgent，Node 运行项目内的 AIRI。准备 JDK 17+、Node 和指向 org.json JAR 的 `JSON_JAR` 环境变量。先运行 `python -B tests/guides/benchmark.py --offline`，用合成对话核对工具调用、用量累计、追问上下文、换题隔离与模拟 429。

`--live` 会产生费用。先在进程环境中设置 `COMMAND_CODE_API_KEY`。固定使用 Command Code 的 `deepseek/deepseek-v4.1-flash`，由模型选择是否搜索和读取公开网页。每组从桌面默认的「闲聊」开始，按已显示处理有效答复。这里测量文字会话，耗时不含窗口渲染和语音。

```sh
python -B tests/guides/bank_check.py --sample 4 --seed 20261229 --questions build/questions.jsonl
python -B tests/guides/benchmark.py --live --manifest build/questions.jsonl --limit 4 --results build/results.jsonl
python -B tests/guides/bank_check.py --manifest build/questions.jsonl --results build/results.jsonl --report build/score.json --blind build/blind.csv
```

独立两轮模式的 `--limit` 默认允许 1 组，超过上限会在请求前退出。一次回答可能调用模型多次。每次选用新的结果文件，逐轮写入。首问失败会跳过该组追问。评测关闭自动重试，遇到模型 HTTP 401、402、403 或 429 会立即停批并返回 2。可用原提问集对部分结果评分，未发送的轮次计入漏测。

- `history_pairs` 是首个模型请求携带的历史对数。`tools` 按调用顺序记录，`urls` 只列出本轮成功读取的网页。网页与回答的关系需人工核对。
- `progress` 记录发给前台的台词和相对毫秒数，`answer` 只取最终台词。存档包含中途台词时，`transcript` 给出合并后的全文。`ms` 计到完整答复或失败。
- `model_calls` 记录模型调用次数，`requests` 记录完成上传的次数。`usage_by_call` 按已解析的响应列出服务端用量，`usage` 汇总已报告的字段。缺项表示用量未知。

用 `--direct` 对照简短的通用助手提示，先用 `python -B tests/guides/benchmark.py --offline --direct` 验证。联网时沿用同一份 `--manifest`，为两组分别指定 `--results` 和 `--trace-dir`。通用组在测试桥里只换每次请求的首条系统消息，结果标注 `prompt_variant=direct`。两组共用 AIRI、工具、推理档位、时间与用量预算。后续搜索结果和对话历史会随模型选择而不同。研究单独的提示效果时，还需冻结相同的首答、追问和网页资料。

保留 `--trace-dir build/guide-inputs` 后可以离线追查每轮在哪一步中断。盲评表的回答列按先后列出中途发言和最终台词，只有中途发言的轮次标注最终未交付。词面分数仍按最终台词计算。

```sh
python -B tests/session/context_audit.py build/results.jsonl --guide-traces build/guide-inputs --out build/audit.jsonl
```

先用 `missing_prior`、`missing_reply` 核对问答历史，再看 `path.timeline` 里的上轮摘录、网页结果数和带链接的结果数。结合 `calls[].hits` 核对字面证据在哪个请求出现、在哪个请求消失。`path.unanswered` 标出已上传但未收到完整响应的请求序号，旧日志没有计时则无法细分。网页带链接和文字命中都无法证明答案正确。复核时把中途台词和最终台词一起看，并检查追问是否沿用了首问的错误细节。

### 从请求追到工具原文

开启 `--trace-dir` 后，在本地用同一题号和轮次对照以下记录。包含网页原文的文件留在本地，不提交到仓库。

|记录|能核对什么|
|---|---|
|`<题号>.<轮次>.<请求序号>.json`|实际发给模型的角色、旧摘录、工具调用与结果。先看 `check` 和 `query` 是否保留用户要查的关系，再查相同 ID 的 `tool` 内容。|
|`web/<题号>.<轮次>.json`|原生返回的搜索摘要或正文，以及各次尝试的主机、HTTP 状态、耗时、条数、失败阶段。HTTP 200 也可能没有卡片、结果不相关或格式不支持。|
|`timing[].budget`|本次发包前的累计软预算 `limit`、已用 `consumed`、输入估算 `input_estimate`、单次最大输出 `output_limit` 和从本问开始计的时限 `deadline_ms`。实际用量在 `usage_by_call`。|
|`path.deliveries`|以 xsAI 调用编号关联工具原文与后续每包。可区分原样送达、压缩、重复提示和其他变化。没有后续请求时看 `next_request`。旧版无原始回执时整个字段为 null。|

传统搜索页进入本地解析后，`attempts[].stages` 记录实际检查的候选数。按 `parsed`（识别结果结构）、`public`（有标题、可用的公开链接）、`site`（通过站点范围检查）、`relevant`（通过相关性筛选）逐步对照。解析前失败、读取正文或使用托管服务时没有这组计数。Exa 的 `count` 按返回摘录中的链接标记估算。检查 HTTP 状态时也看 `status`，服务可能在 HTTP 200 下报告工具错误。

比较失败回执时，取同一包中失败的调用编号，仅改对应的 `tool.content`。保留同时成功的结果、前文、预算和工具定义。分开统计下一次选择、实际取回的证据和整题正确率。连续重试可能属于同一题，报告时同时给出题数和现场数。

只核对脱敏后的内容。失败回执也能原样送入，`exact` 仅代表传递一致。判断证据是否足够时，还要核实原文是否支持问题里的版本、对象和条件。模型实际注意到什么无法直接观测。预算和自动重试条件见 [AIRI 接入说明](../../android/airi/README.md#攻略的来源和预算)。

### 每款游戏连续 20 问

`--marathon` 在每份题库中选题目最多的游戏，同数时取先出现的游戏。按难度、问法和题材分层抽 10 组，种子为 `20261229/题库名`，按题号顺序连续提问，换游戏才重置会话。当前是《缩小帽》《女神异闻录3 携带版》《黑暗之魂：重制版》《博德之门3》，共 40 组、80 轮。可以加 `--domain gba`、`psp`、`souls` 或 `bg3` 只测一款。

```sh
python -B tests/guides/benchmark.py --offline --marathon
python -B tests/guides/benchmark.py --live --marathon --manifest build/long.jsonl --results build/long-results.jsonl --trace-dir build/long-inputs
python -B tests/guides/bank_check.py --manifest build/long.jsonl --results build/long-results.jsonl --report build/long-score.json
```

长测会生成提问集，复用时校验题面和顺序。默认上限为所选场景的组数。`scene_turn` 标明原定轮次，`scene` 和 `game` 供复核。用 `ok`、`failed`、`missing` 确认实际完成量。离线模式用固定答复检查上下文连续性，攻略质量需看实测。

实测可选 `--trace-dir`，指定一个新的本地私有目录。`题号.轮次.调用序号.json` 保存每次实际上传的请求正文，包含可见历史、当前问题、工具和返回的网页片段，移除私有推理字段并过滤凭据。核查失误时，先对照该轮最后一次请求的 `messages` 和结果文件的 `answer`，再往前看搜索词和阅读内容。请勿提交原始记录。

`timing` 中每次请求的 `written_ms` 和 `answered_ms` 分别记录上传完成和收到模型响应的时刻。差值含网络与服务等待。相邻两次请求之间还可能有工具执行和上传时间。结合 `progress[].ms` 查看首次中途发言，在[逐轮输入检查](../session/watch_bench.md)里查上轮原话缺失和查到资料后又丢失的情况。

## 外部作答

提问集只有 `id`、`q`、`follow`。编号只供记录。每组新开对话，首轮只发 `q`，收到回答后在原对话只发 `follow`。评测端保管题库、检索词、参考网址和评分报告。避免把整行、编号、后续问题或答案提示送入模型和检索器。

每次实际请求在 `build/results.jsonl` 记录一行，`ms` 从发送计到完整回复或失败，`urls` 填实际引用的网址。下面两行仅演示记录格式。

```jsonl
{"id":"example-001","turn":1,"answer":"往南走。","ms":1260,"urls":["https://example.org/route"],"status":"ok"}
{"id":"example-001","turn":2,"answer":"","ms":20000,"urls":[],"status":"timeout"}
```

```sh
python -B tests/guides/bank_check.py --manifest build/questions.jsonl --results build/results.jsonl --report build/score.json --blind build/blind.csv
```

`--manifest` 确定本次分母，检查题号和题面。重复记录、未知题号、非法轮次或耗时会中止评分。未提交的轮次记为漏测。两轮都测完的组才有整组耗时。

## 读分与盲评

| 指标 | 口径 |
| --- | --- |
| `score` / `by` / `details` | 总体、各类和逐题结果，分 `first` 首问、`follow` 追问、`pair` 整组 |
| `planned` | 计划数等于完成数 `ok`、失败数 `failed`、漏测数 `missing` 之和。状态为 `ok` 且回答非空才算完成。整组缺任一轮算漏测，两轮均有记录且有失败算失败 |
| `hits` / `proxy` | 全部事实组命中的完成数及其占计划数的比例。首问核对 `must`，追问核对 `then`，每个数组元素记一个事实，元素内用 `\|` 分隔候选表达。整组须两轮全部命中 |
| `p50_ms` / `p95_ms` | 只取完成项，耗时升序后按百分位乘样本数向上取整。整组为两轮毫秒数之和 |
| `within_10s` / `within_20s` | 分别统计在 10 秒、20 秒内完成的数量，含边界。计算达标率时除以计划数 |

**词面命中仅供筛查，不能当作正确率。** 评分跳过正文里的网址。`missed` 列出已完成回答中未命中的事实组序号，从 1 开始。`flags` 标出否定、冲突措辞、疑似旧版、复述题面、缺少上文和引用异常。引用了参考页以外的地址会标记 `source_mismatch`。这些线索可能误报，也会漏掉条件颠倒、数字归属错误或其他译名。标记不改变词面分数。

将随机排序的 `blind.csv` 单独交给评审。两轮事实各评 0、1、2 分，分别表示错误或无有效回答、部分正确且缺关键条件、正确完整。承接给 0 或 1 分，检查追问是否沿用正确的游戏、版本和任务进度。记录理由和独立核查链接，遇到分歧时复核原文。收表后按 `details[].blind` 对回题号，结合执行状态单列漏测和失败。人工整组通过要求两轮各 2 分且承接 1 分。
