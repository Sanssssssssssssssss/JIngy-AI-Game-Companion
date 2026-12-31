# 攻略与联网评测

[题库](bank/)包含 1,120 组游戏问题，每组有首问和追问。[评分与盲评说明](benchmark.md)提供抽样、导出、判分和复核命令。答案、后续问题和参考网址留在评测端。

[PC 两轮实测](benchmark.md#pc-两轮实测)使用 PocketAgent 和 AIRI，记录每轮答复、工具、网页、耗时与用量。可先用 `python -B tests/guides/benchmark.py --offline` 检查会话隔离和限流停机。加 `--marathon` 运行[每款游戏连续 20 问](benchmark.md#每款游戏连续-20-问)。

## 工具检查

在仓库根目录使用 Python 3 和 JDK 17 或更新版本。默认检查全库字段、重复问句和参考网址格式，并在 JVM 运行 [WebResearch 的离线检查](../webresearch/README.md)。

```sh
python -B tests/guides/run.py --output build/guides.json
python -B tests/guides/run.py --live --output build/online.json
```

先创建输出目录。`--live` 额外执行四次中英日公开搜索和三次正文直读，逐项记录耗时与链接。搜索检查是否返回候选链接，直读检查正文是否包含预期片段。缺项时脚本保留报告并以非零状态退出。搜索相关性、版本和证据是否足够仍需核对。两条命令都不调用模型。

## 会话检查

[场景集](scenarios.json)保留了口语求助、感叹、撤回、换话题、隐私、追问和换游戏等合成题。按实际上下文评估选择，不为每种说法指定检索词。用 `context` 的问题和答复建立会话，逐条独立测试 `follow` 与 `change`。也可以在撤销之后重放相同追问，检查是否误用旧会话。隐私题使用本地工具替身核对发出的关键词。

评估模型时，逐轮记录玩家原话、小鲸真正说出的内容、模型选择的工具和公开网页、是否被打断、首次有用回应及最终答复的耗时。归档时移除凭据和个人数据。只有在新首答后原会话内继续问，才能验证连续追问。
