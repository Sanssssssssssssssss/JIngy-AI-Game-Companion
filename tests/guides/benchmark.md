# 两轮攻略评测

[bank_check.py](bank_check.py) 使用 Python 3 标准库，在本机检查[题库](bank/)、抽题并统计外部回答。它不会调用模型或联网。题库包含剧透。

在仓库根目录运行，先准备好输出目录 `build/`。

```sh
python -B tests/guides/bank_check.py
python -B tests/guides/bank_check.py --sample 32 --seed 20261229 --questions build/questions.jsonl --report build/audit.json
```

检查范围包括字段、题号、问句去重、事实组、照抄问题能否命中全部事实组、英文检索字段和来源网址格式。`coverage` 汇总全库，`selected` 汇总所选题目。两者均列出题库、平台、游戏、题材、难度、问法和来源分布。网址按原文去重，页数忽略协议、页内锚点和末尾斜杠。页面是否可用、内容是否支持答案还需查证。

默认逐层轮流抽取题库、难度、问法、游戏和题材，各层随机排列，某一类抽完后继续抽其他类。可用 `--strata platform difficulty style topic` 改为优先平衡平台。省略 `--sample` 取全库。`--bank` 可指定单份 JSONL。对比不同系统时固定题库版本并复用同一份提问集。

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
