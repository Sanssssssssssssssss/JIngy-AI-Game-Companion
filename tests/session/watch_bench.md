# 小鲸陪看、游戏与日常对话回放

[耳机里的对白](earshot.json) 用七组三轮对话测输赢后的接梗、托付和改口、即兴扮演、按需解释、读数与切镜。先跑 `python tests/session/stories.py --offline --stories tests/session/earshot.json --out build/earshot.jsonl` 核对请求。用 `python tests/session/watch_bench.py --live --stories tests/session/earshot.json --out build/earshot-live.jsonl` 向模型提问。比较时按各自首答追问，分别记内容、说话分寸和时间。朋友要一句口令和想听完整理由时，评价长短的尺度也要跟着换。

`opening` 表示开麦时的截图。给视频指定的 `previous` 是开口前同一播放窗口内的有效采样。游戏的开麦截图、拖动进度后的截图单独发送。用 `oracle.imageCount` 检查模型收到的图片数量。时间、采样有效性与窗口边界另由 JVM 验证。

同一故事内允许复用连接。`calls[].timing` 里的 `upload_ms`、`headers_ms`、`complete_ms` 都从本次请求发起计时，冷连接的上传耗时包含建连。跨轮节流在应用收到下一句前进行，同轮工具调用间的停顿另记在 `pace_ms`。服务返回明细时，`usage` 才有缓存命中和推理 token 数。

回放在发包前中止时，看 `.meter.json` 中的 `pending`、`step` 和 `issue`。它们给出轮次、该轮第几次请求以及被拦原因。被拦的内容不会进入报告。

按[会话验证](README.md)准备 JDK、Node、Python 和 `JSON_JAR`。在仓库根目录运行，每次用新的输出文件名。内置场景用原创文字画面卡、弹幕与评论测阅读、记忆和对话。卡片上的字无法验证模型能否从画面认出实物。实机采集、音轨与配音另测。

测视觉时，把自制的无字 RGB 截图和一份按 [handoff.json](handoff.json) 编写的故事放在同一文件夹。用 `"frame":["@jpeg","a1.jpg"]` 引用 1 MiB 以内的图片，`previous` 同理。先运行 `python tests/session/watch_bench.py --offline --stories build/stills/stories.json --out build/stills/dry.jsonl`。确认输入后可换 `--live` 和新输出文件名。线上请求会发送重编码后的图像，回放文件也包含图片，请只用可分享的素材。

| 选择 | 故事 | 轮数 | 观察点 |
| --- | ---: | ---: | --- |
| 默认 `smoke` | 5 | 16 | 切镜后追问、回拖、接梗、留白、人物动机 |
| `earshot` | 7 | 21 | 短句、口令、说完理由、角色约定和画面回忆 |
| `moments` | 10 | 10 | 只取每段开头一次主动观察。五个笑点、五个留白，分别记开口、抢话和画面笔记是否可用 |
| `mix` | 7 | 22 | 闲聊、游戏角色扮演、接梗、留白、引用归属、回拖和人物动机，含 19 次提问和 3 次自主观察 |
| `banter` | 6 | 18 | [合伙、压线与调包](banter.json)、游戏偏好、视频反转、离别留白。核对每一侧自己的选择、兑现、改口和情绪，含 16 次提问和 2 次自主观察 |
| `handoff` | 3 | 9 | [话轮交接](handoff.json)。玩家想自己猜时能否留白，换镜头后是否记得当时没说出口的细节，也看代读归属和四字笑话 |
| `full` | 36 | 112 | 含上述片段、换片、评论与弹幕归属，另标出 5 个适合接梗和 5 个适合留白的开场 |
| `marathon` | 2 | 40 | [楼道里的第二盏灯、旧衬衫改书袋](watch_bench_marathon.json)，各连续 20 次玩家发问 |
| `play` | 2 | 40 | [鼹鼠邮车、屋檐小院](play_bench_marathon.json)，各 20 轮。用 `game20` 看换班、改名与兑现约定，用 `chat20` 看朋友的兴趣、立场和撤回请求 |

```sh
python tests/session/watch_bench.py --list
python tests/session/watch_bench.py --offline --suite marathon --out build/watch/dry.jsonl
python tests/session/watch_bench.py --offline --suite play --out build/watch/play.jsonl
python tests/session/watch_bench.py --live --only game20,chat20,anime20,craft20 --out build/watch/long.jsonl
python tests/session/watch_bench.py --live --only anime20 --out build/watch/a.jsonl
python tests/session/watch_bench.py --live --only anime20 --out build/watch/b.jsonl
python tests/session/watch_bench.py --compare build/watch/a.jsonl build/watch/b.jsonl --only anime20 --out build/watch/blind.jsonl
```

`--only` 按逗号分隔的 ID 顺序跑整段，优先于 `--suite`。小样本固定为 `pf01,x19813,w18001,w18002,v25802`。每段重置会话，段内延续上次实际交付。通过 [stories.py](stories.py) 的 `--stdio` 回放，评分文字和旧版路由断言只留在评测端。

**费用与中止**　`--offline` 用固定回复验证传递，无法参加盲评。`--live` 会产生用量，从当前进程环境读取 `COMMAND_CODE_API_KEY`，仅请求 Command Code 的 `deepseek/deepseek-v4.1-flash`。`--max-calls` 默认是所选轮数的两倍，每轮最多 8 次，工具续问也计数。`--pace` 默认间隔 0.5 秒。遇到 HTTP 错误即停，429 的等待提示记录在 `retry_after`。

**核查记录**　`a.jsonl` 逐轮保存原始场景、实际请求、公开回复、工具调用、用量和最终交付。`ms` 是本轮模型请求耗时之和。`a.meter.json` 汇总尝试次数、已完成轮数、未完轮次和服务返回的 token 数。`silent` 为安静，`paused` 为暂停期间未发请求，`notice` 和 `empty` 另计。完整日志保存在本地。

**看实际演出**　用 `node tests/performance.cjs --replay-only --turns build/watch/a.jsonl --output build/watch/stage.json` 直接播放合成测试中已送达的最后一句。相同故事沿用同一页，保留动作冷却。`replay-N` 对应第 N 行，跳过未发声的行。浏览器使用模拟音轨，按台词连续播放，不含模型等待和进度播报。

`replay.acting` 按台词计数。`directed` 是含表情转折的台词数，`changedFace` 是其中发声时实际看见至少两种指定表情的条数。`multipleCues` 记录看见两个以上不同编号动作的台词，`supportingMotion` 记录句中轻动作。`results[].spokenFaces` 只记录发声时的可见表情。`results[].seen` 还含等候和收尾，可用来核对动作顺序和冷却。

**复盘长对话**　有 `delivered.transcript` 时优先看完整台词，其中包含进度发言。否则看 `delivered.spoken`。再查首包和后续 `calls` 里的历史、工具结果及附图。`oracle.has` 标出应能找到的原话，内层列表是几种可接受的写法。`lacks` 标出需要核对的内容。旧题有时把同屏的新弹幕列为干扰项，先核对播放时间再判断是否泄露了未来的信息。字幕可能只在先前的回答中留下转述。原始 `danmaku` 含将来行，只按播放位置以前的证据判断。

```sh
python tests/session/context_audit.py build/watch/a.jsonl --out build/watch/a-inputs.jsonl
python tests/session/context_audit.py build/long-results.jsonl --guide-traces build/long-inputs --out build/guide-inputs.jsonl
```

`missing_prior` 列出首包缺少的历史提问，`missing_reply` 列出提问还在、对应的已交付台词缺失或不同的轮次。按实际角色配对，重复提问逐次核销，回拖后跳过将来的问答。重述和摘要可能造成字面差异。查漏时可核对存储、隐私过滤和历史窗口。来源细分到 `history`、`jingy`、`observations`、`readback`、此刻弹幕、近期观众和之前的画面等字段。只用在这里的合成样本上。

每个实际发出的请求会列出问题是否存在、图片数和线索来源。攻略只核对工具返回与上轮网页。按首次齐备的时点区分 `initial` 和 `later`。若末包丢了线索会标 `dropped`。遇到 `no_exact_match` 时先检查同义说法和画面。分数低又命中文字时，对照原作者、时间和版本。核对完再判断是资料缺失、被别的线索带偏，还是评测误判。

**盲评**　两份完整实答须使用相同的题目与顺序。`--compare` 对每段随机分配左右，`.key` 留待评分后解盲。按每轮 `expect` 给 0–2 分，分别表示答偏、接住一部分、贴题且有依据。开场按接梗和留白分组看，留白也可以得满分。核对预测时以这侧先前实际回答为准。另记语气是否自然、有没有抢话，故障单列。

## 从小样本选择版本

先用 `--suite mix` 保存两份实答，分歧集中在哪一类，就用 `--only` 追加同类的完整片段。比较前先冻结分组，两侧用不同会话。测试端禁用外部网页，若模型尝试查网会收到连接失败回执。查攻略的效果另用[联网评测](../guides/benchmark.md)衡量。

```sh
python tests/session/watch_bench.py --suite mix --compare build/watch/a.jsonl build/watch/b.jsonl --out build/watch/pairs.jsonl
python tests/session/experience.py build/watch/a.jsonl build/watch/b.jsonl --blind build/watch/pairs.jsonl --reviews build/watch/one.tsv build/watch/two.tsv
```

让每位评审只看 `pairs.jsonl`，独立交一份 UTF-8 TSV。每行从左到右填题号、左分、右分、口语偏好（L、R 或 =）、简短理由，不加表头。口语偏好与答对与否分开。保留两份原始打分，复查 `review` 中的争议轮次。

| 玩家感受 | 看什么 |
|---|---|
| 问了有回应 | `delivered / asked` 只数主动发问，主动观察单列在 `initiative` |
| 等得值 | `full_within_5s / asked` 统计模型请求累计不超过五秒、成功交付且每位评审都打满分的回答。五秒是复盘刻度，录音、播音和设备渲染另计 |
| 能接上下句 | 先核对 `missing_history` 和 `prompts_visible`。再看 `visible_but_partial` 中字面线索齐全却未获一致满分的题。能在输入里找到线索不代表模型理解了它 |
| 该说时说 | 回看 `initiative`，把接梗和留白分开。超时、空回答和播放器暂停都不能算主动留白 |
| 愿意继续聊 | `preferred` 统计所有评审的逐轮偏好票数。比较时连同具体理由看，同题多票不能当作独立样本 |

延迟中位数和 P95 只统计交付的玩家回答，超时单列在 `problems`。小样本容易受网络和模型采样波动影响，先检查逐轮差异。参照 [LongMemEval](https://github.com/xiaowu0162/LongMemEval) 按时间、改口和信息不足分开出题，用 [AIRI](https://github.com/moeru-ai/airi/blob/main/packages/core-agent/README.md) 的会话与提示接口承接场景。

手动问游戏截图时，第一份答复可使用该帧原有的 24 秒期限。视频仍为 16 秒。发现首轮超时时，先看是否收到了完整回复，再查下一轮实际发出的上下文。可保留超时前的输入、首轮原始回包和用时，离线验证能否送达，然后只重新请求受影响的追问。分别标明哪些轮次复用了旧回答，避免把回放计为新的模型成绩。
