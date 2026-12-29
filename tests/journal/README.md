# 长测记录的 JVM 回归

在项目根目录运行。需要 JDK 17 或以上和桌面版 org.json，验证版本为 20240303。第一个参数传本机 jar 路径，第二个参数传本地输出目录。

```powershell
python -B tests/journal/run.py $env:JSON_JAR build/journal-check
python -B tests/journal/metrics.py
```

每次生成独立目录。查看 `results.json` 获取逐项状态，`check.log` 保存失败堆栈。各题的 `journey.zip` 是应用导出的真实格式，向内一层是每轮独立的压缩包。运行使用虚拟时钟、合成输入和可控的串行写队列，实际调用 `TurnLog` 写盘、冷启动、导出，再读回每轮数据。全部文件保留在本机，勿提交。

| 检查维度 | 三种情形 |
| --- | --- |
| 长测 | 96、144、192 轮，按每 1、11、60 轮排空写队列，检查滚动窗口淘汰、序号、前情、回答与记忆回执 |
| 用量 | 实际零值和冷启动、无效字段、超大请求省略正文时保留有效计数 |
| 冻结 | 131072 字长上下文、手动标记后更新、结束后迟到事件 |
| 导出与解压 | 取帧失败保留游戏名、连续三段编号复位、最后一轮仍在写盘 |
| 冷启动 | 固定及滚动记录恢复、禁用记录后启动、接着录另一段 |
| 打断 | 主动取消、已准备但未开口、播放时打断 |
| 静音 | 直接确认、停止长测后收到回执、只读字幕 |
| 先听完再收到回执 | 正常播放、有卡顿、没有交付回执 |
| 语音首响 | 听写后发送、请求编号不符、跨长测。核对首个识别片段、录音结束、首块音频和播放头起动，迟到回调不得改写旧轮次 |
| 隐私 | 问句、请求体、回复分别带合成敏感标记，检查导出和冷启动后的记录 |
| 清理隔离 | 清空长测、暂停回看、录制中拒绝清空并独立删除固定记录 |

`scripts/journey.py` 汇总 `meta.json` 或桌面响应里 `usage` 的输入、输出和总 token 数。每项的 `n` 是有测量值的轮数，`sum` 和 `max` 分别是合计和峰值。桌面旧记录可沿用 `tokens`。缺少总数时显示 `null`。合成的 262144 只验证计数能写入和读回。

用 `python -B scripts/journey.py 路径/长测.zip` 查看 `speech`。各组的 `n` 是轮数，`ms` 里每段单独统计有效样本数、P50、P95 和最大值。缺少回执的时段跳过。

| 组别 | 读法 |
| --- | --- |
| `mic` | 开麦耗时、首个可闻信号到首个听写片段、语音检测末帧到录音结束、录音结束到转写完成 |
| `synthesis` | 合成排队到首块 PCM、首块到 Android 播放头前进、两段总和 |
| `linked` | 上一轮完成听写且本次发问明确携带对应编号时，串联草稿停留、发问、上传、回复和合成。没有共享画面或播放会话时，普通发送路径没有这个编号 |

`linked.ms.lastVoiceToPlayhead` 从语音检测末帧估算到播放头首次前进。它包含留稿等待，可结合 `draftToAsk` 和 `endpointToPlayhead` 查看。设备缓冲和背景声会影响估算。新增字段只记录相对毫秒数和长测内的轮次序号。实际扬声器出声时间需要另测。

这些检查覆盖本地日志写入和顺序。实机游戏、模型推理、Android 回调及 WebView 展示需另测。

## 离线索引一起看的长测

在项目根目录运行，示例用私有目录下的 `rounds.zip`。先列出含视频轮次的各趟记录，再选一趟生成索引和评分模板。省略 `--run $run` 可处理全部趟次。输出文件须用新路径。

```powershell
$zip = 'E:\私有目录\rounds.zip'
$out = Split-Path $zip
$info = python -B scripts/watch_cases.py $zip --list-runs | ConvertFrom-Json
$info.runs
$run = $info.runs[0].run
python -B scripts/watch_cases.py $zip "$out/cases.jsonl" --sha256 $info.sourceSha256 --run $run --template "$out/scores.jsonl"
# 人工填写 scores.jsonl 后运行
python -B scripts/watch_cases.py $zip "$out/rated.jsonl" --sha256 $info.sourceSha256 --run $run --ratings "$out/scores.jsonl"
```

同包各趟按首轮时间排列，时间相同参考滚动顺序。每趟独立按 `sequence` 排序，轮号可在新趟重新开始。同趟重号会报错。索引中的 `run` 和 `case` 是原包内有效的加盐哈希。保留原 ZIP，校验和变化后请重新生成。每案只填内容 `content` 和自然度 `natural`，取 0 至 2 的整数或 `null`，可只交部分行。

`candidates` 记录候选和取帧，`selected` 保存入选引文的摘要，`request.sentFields` 是上传内容中可核对的字段，`reply` 和 `delivery` 分别代表返回和交付。帧只记数量。`follow.sameSpokenQuote` 核对追问主引文与同段上次播完的原话，证据不足时为 `null`。断点按媒体戳和时间窗口推断。以上统计不衡量回答正确率。用 `python -B tests/journal/test_watch_cases.py` 跑合成回归。

新版 `candidates.frameChoice` 记录用图决策。`LIVE`、`CACHE`、`MIC` 分别表示现场、缓存、开口时的画面，`frameAgeMs` 记录被选中的画面有多旧。`playing` 记录取样时的播放状态。没有请求、未授权、没取到、过晚、过期和不可用分开计。旧记录缺字段时不推断原因。是否带图仍以实际请求为准。

## 核对请求中的对话历史

使用同一个累计 ZIP 和新的输出路径。两个 JSONL 的轮次指纹与同包 `watch_cases.py` 一致。保留在本机。

```powershell
$report = python -B scripts/watch_alignment.py $zip --sha256 $info.sourceSha256 --details "$out/alignment.jsonl" --requests "$out/requests.jsonl" | ConvertFrom-Json
$report.requests.runs[-1].followUp
python -B tests/journal/test_watch_alignment.py
```

`--details` 保留已发送追问的末句文字核对。相同台词可能在多趟重复，`oldSameClip` 只表示同片别段出现过这句话。可选的 `--requests` 逐轮记录已发送的普通提问 `first`、追问 `followUp` 和主动 `auto`。提问类型缺失时另列 `unknown`。本地直读有交付回执时可成为引文来源，未上传的轮次不计入发送次数。

`ordered` 按请求顺序保留历史问答指纹。缺请求体时为 `null`，空数组配合 `complete=true` 表示没有历史。按片源、角色、片内毫秒、原问或旁观标题、答复与交付时间唯一匹配后，`source` 指向原轮次，`origin` 为本趟 `same` 或更早趟 `older`，`sameSegment` 标识同一连续段。校时需要包内至少两条不同的同趟交付回执，且各回执推得的时差一致。缺证或多解标为 `unknown`。`beforeRun` 仅看历史分钟是否早于本趟首条记录的分钟，同分钟或不能校时留空。

汇总 `requests` 可按趟查看。`pairs` 按历史对计，`olderRequests` 按含已核实旧趟历史的请求计，`previousLast` 统计最后一对确实来自同段上一条交付的请求。`current` 和 `prior` 分别检查本题与同段上一条已交付的问题，遇到主动发言留空。

| 字段 | 读法 |
| --- | --- |
| `olderDifferent` | 包内更早趟已有同片同问且答复不同 |
| `includedDifferent` | 这次实际发送的历史中有已核实的上述异答 |
| `multipleAnswers` | 这次历史中同问出现多种答复，不限来源 |

只比对原文完全相同的问题。明细中证据不足留 `null`，前两项汇总另列 `Unknown` 计数。统计仅说明已留存的请求和交付记录，无法判断模型采信了哪句或答案是否正确。

## 合并累计导出并按视频留出

每次把要保留的原包一起传入，用新文件名重建索引。下例将第 0 折留作验证，其余已分折的样本用于开发。

```powershell
$out = 'E:\私有目录'
python -B scripts/watch_library.py "$out/early.zip" "$out/later.zip" --index "$out/library.jsonl" --folds 5
$rows = Get-Content -Encoding UTF8 "$out/library.jsonl" | ForEach-Object { $_ | ConvertFrom-Json }
$holdout = $rows | Where-Object { $_.fold -eq 0 }
$dev = $rows | Where-Object { $null -ne $_.fold -and $_.fold -ne 0 }
python -B tests/journal/test_watch_library.py
```

首次成功建库在索引旁创建随机盐 `.watch-library.salt`。换目录时用 `--salt-file` 指向原文件。保管好盐、原包和索引，全部留在本机。沿用相同盐和折数，新增导出或改变包的顺序都不会改变已有的趟次、轮次、视频指纹及分折。单包评分表继续配合 `watch_cases.py` 使用。

相同 SHA-256 的包只计一次。跨包按趟次、轮号、记录标识和完整记录内容去重，忽略 ZIP 打包差异与 JSON 对象键序。同趟重号、标识错位或内容冲突会报错并停止写出。先合并再逐趟分段和连接引文。每个陪看轮次只占一行，`sourceSha256` 是包含该轮的所有原包摘要数组。汇总的 `appearances`、`duplicates` 和 `turns` 统计所有记录，`cases`、`runs` 和 `segments` 只统计陪看。

同一媒体戳中的视频标识对应同一个 `video` 指纹，跨段、跨趟仍分在同一折。`folds` 按折号从 0 起列出轮数，各折样本量可能不同。缺失媒体戳的 `fold` 为 `null`，计入 `unassigned`，两侧都排除。同一内容若被重新发布为不同视频标识，需另行核对。
