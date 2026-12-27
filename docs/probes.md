# 提问前，小鲸手里有哪些线索

用冻结的模型请求检查剧情、旧梗和两者结合的题。全部文字锚点出现只表示请求里带了线索。回答是否正确、接梗是否自然，需要另评。

先选轮次、标出正确答案、写好正则，再看模型回复。桌面端传含 `plan.jsonl` 和 `events/` 的完整目录，Android 传长测导出的 ZIP。在项目根目录运行，省略 `--output` 会打印 JSON。输出文件须为新文件。

```powershell
python -B scripts/probes.py ./campaign ./rubric.json --output ./coverage.json
python -B scripts/probes.py ./journey.zip ./mobile-rubric.json
python -B tests/journal/probes.py
```

题目以轮次 ID 为键。下面是虚构的桌面样例，移动端换成对应 UUID。

```json
{
  "demo-017": {
    "expected": "改口后叫夜航班，约在码头会合。",
    "anchors": ["夜航班", "码头|渡口"],
    "kind": "mixed",
    "label": "updated"
  },
  "demo-028": {
    "expected": "当前结算牌显示 95 分。",
    "anchors": ["95|九十五"],
    "kind": "story",
    "current": true
  }
}
```

`kind` 选 `story`、`joke` 或 `mixed`。`label` 以英文字母开头，限 24 位字母数字，默认沿用桌面事件的标签。ID 用数字、形如 `demo-017` 的编号或 UUID。报告保留 ID 和标签，请使用匿名编号。让 `expected` 和冻结原件留在本地。正则来自可信的本地题库，按 Python 语法逐段匹配。每条正则必须在某段证据里命中，同题各条可以分布在不同片段。订正题写新称呼，否定题要确保“没有吃下”不会匹配“最终吃下”。

## 读报告

只取本次请求里的历史玩家发言、上屏摘录、上一页原文和明确引用的笔记、订正、进度、约定。跳过系统提示、指令、图片、本页识别、当前问题及小鲸的所有回答。旧问题里的推测仍可能包含关键词。正则无法判断事实真伪或因果。

| 字段 | 含义 |
| --- | --- |
| `total` | 可测题数 `n`、全部命中题数 `hit`、比例 `rate`。分母为零时比例为 `null` |
| `byKind`、`byLabel` | 分题型和标签统计 |
| `byFold` | 提问前还没压缩 `before`、至少压缩一次 `after`、计数不明 `unknown` |
| `byDelivery` | 按本轮回答有无送达回执统计，未送达仍可检查请求 |
| `excluded` | 依赖现场 `current`、找不到指定轮次 `missing`、未保存完整请求 `noRequest` 各有多少题 |
| `probes` | 每题的命中锚点数 `matched`、锚点总数 `anchors`、是否全中、压缩次数、送达与排除状态 |

桌面使用请求前的 `folds`。Android 在送达时会更新计数，遇到已送达且计数大于零的题，取同次长测、同一游戏紧邻上一轮的计数。缺少依据或计数回退就记为未知。切换同名游戏的存档时建议另起长测。比较两个版本时应对齐可测 ID，并同时检查排除数。
