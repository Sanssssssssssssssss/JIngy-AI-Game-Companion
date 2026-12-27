# 连续陪看测试

默认六组原创场景，每组连续五轮。另有两套留出题，分别用 --scenes tests/campaign/transfer.json（14 组 22 轮）和 --scenes tests/campaign/sources.json（8 组 22 轮）选择。每组独立建档，预置另一部作品及游戏的干扰记忆。真实的 PocketAgent 读取 WatchMemory 和 Backlog，调用随包 AIRI 脚本组装请求，由产品解析器处理回复。只有已经说出的台词会写回记忆。

| 组 | 主要核对项 |
| --- | --- |
| s1 | 以实际押注为准复盘输赢，回退到揭晓之前 |
| s2 | 更正外号、跨集追问、退回更正之前 |
| s3 | 动机推断、更正人物、伤感场面留白 |
| v1 | 插入前置工序，更正材质，回退时隔离新信息 |
| v2 | 同名不同视频、指定回忆、切回原视频 |
| v3 | 区分观众猜测与字幕、缺少音轨、普通打卡留白 |

## 运行

从项目根目录运行。依赖与 tests/session 相同，需要 JDK、Node、ANDROID_HOME 和 JSON_JAR。用 --only s1,v2 可单独选组。--out 指向本次输出文件，每轮刷新一次。

~~~powershell
python -B tests/campaign/campaign.py --offline --out build/campaign/fixture.jsonl
python -B tests/campaign/campaign.py --stdio --out build/campaign/transcript.jsonl
python -B tests/campaign/campaign.py --recheck build/campaign/transcript.jsonl --out build/campaign/signals.jsonl
~~~

--offline 完全使用 scenes.json 中的模拟台词，检查上下文和离线测试程序。--stdio 从调用方逐轮读取回复，来源会记为 stdin。两种模式均在本机拦截网络请求，使用测试凭据。stdin 来源本身不能证明曾调用模型。

--recheck 按原顺序读取现成记录，单独写出编号与新旧信号。复核留出题时带上相同的 --scenes 参数。--offline 和 --recheck 均会先运行独立的判据测试。

## 交互协议

标准输出与标准输入均用 UTF-8 JSONL。运行摘要写入标准错误。每行输出含 id、case、turn、clip、name、ms、aside、query、check 和 body。只有 body 是完整模型请求。check 是人工评审标准，禁止拼入提示词。

回传一行标准 chat completion 对象，保留 model 与 choices。也可只传消息内容对象或编码后的 JSON 字符串，测试程序会按当前模型名补齐外壳。下例仅用于演示输入格式。

~~~json
{"mood":"思考","line":"我押伞。"}
~~~

每轮只读一次。错误回包会记录为 rejected，后续上下文中跳过该轮。输入流提前关闭会停止运行，保留已写入记录。

## 阅读记录

| 字段 | 含义 |
| --- | --- |
| projection、pairs、expectedHistory、issues | AIRI 来源、实际历史对数、期望入选的轮次与上下文错误。按顺序核对用户问题和实际台词，跨作品回答须带来源标记 |
| raw、spoken、line、status | 原始消息文本、产品解析结果、最终台词、spoken 或 silent 或 rejected |
| rawSignal、signal | 原始消息和最终台词的初筛。match 为字词命中，review 需复查，ambiguous 为押注不明，open 为开放题 |

报告按 check 逐项人工复核。字词命中不能证明推理正确。旁观题从给定弹幕开始，测模型开口意愿与本地过滤。此处只模拟文字、播放时刻和弹幕，不覆盖实机取帧、播放器监听、实际冷却或网络延迟。
