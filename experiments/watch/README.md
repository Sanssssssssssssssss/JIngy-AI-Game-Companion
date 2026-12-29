# 陪看插话时机

在独立的六条时间线中，新策略把自动调度从 96 次降到 81 次。命中现有细节词的次数从 24 次增至 44 次。另用一份独立词表检查动作、物件和因果，命中从 13 次降到 12 次。是否更合适开口仍需实际观看判断。

## 2026-12-28 匿名回放

通过[公开讨论接口](../../docs/bili-feed.md)取科普、分 P 和分集样本。按一倍速每 850 毫秒查询一次，关闭画面输入，不模拟用户打断。两种策略都用 [WatchClock](../../android/src/WatchClock.java)，同一份候选按时间顺序回放。

| 组别 | 策略 | 调度 | 细节词 | 独立词表 | 闲聊或重复 | 冷却期错过更高分 |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| 开发 | 首条即取 | 134 | 28 | 21 | 16 | 85 |
| 开发 | 按分等待 | 113 | 55 | 28 | 7 | 47 |
| 留出 | 首条即取 | 96 | 24 | 13 | 4 | 62 |
| 留出 | 按分等待 | 81 | 44 | 12 | 4 | 33 |

开发组五条时间线用来比较去重和五种等待长度。确定规则后再抓取七个新条目，其中一个未取得元数据，另一个有时长但没有候选，按零次计入。开发组按已入选的文本检测重复，留出组使用正式解析器，按播放时间检查同一来源的所有有效条目。

1. 原策略在 38 秒冷却结束后取首条有效讨论。新策略在冷却、换片稳定期和用户发言保护期结束后，带细节词的内容可立即触发，普通长句再等 9 秒，少于 10 个 UTF-16 单元的普通短句再等 20 秒。每次重新检查当前内容，过时的候选自然消失。
2. 以原有长度和细节评分排序，含细节词的候选至少 16 分。相同来源在三分钟内重复的文字不触发插话。手动问弹幕仍可读到它。去重在加载时按时间顺序计算，只参考更早的记录。
3. “冷却期错过更高分”指调度后 38 秒内出现至少高 4 分的有效候选，每次调度最多计一次。该统计只在离线回放中计算。独立词表剔除闲聊和重复，未参与打分。词表有误判，细节词也是选点规则本身，不能用它单独验证效果。

现场样本只在播放中选到弹幕，定时评论另用合成数据验证。次数表示可发起模型请求的时机。实验未请求音视频或模型，也未测试设备功耗和回复质量。

## 复现

用 JDK 17 或更新版本，设置 `JSON_JAR`。从仓库根目录运行。离线检查包含回拉、暂停、重复刷屏、评论时间和画面回退。

```powershell
python tests/watchfeed/run.py
javac -encoding UTF-8 -cp $env:JSON_JAR -d build/watch-clock android/src/WatchClock.java android/src/TextPrivacy.java android/src/BiliFeed.java android/src/WatchPulse.java experiments/watch/Sample.java experiments/watch/Compare.java
```

联网采样需要显式传入 `--live`，另设 `BILI_ID` 为公开 BV、av 或 ep 编号。末尾的 `/1` 指分 P 页码。用新目录收集自己选择的样本，每份 CSV 只记录候选时间、分值、分类标志和原策略选择。公开讨论会变化。

```powershell
java -cp "build/watch-clock;$env:JSON_JAR" cn.xiaojing.duo.Sample --live build/watch-samples "sample:${env:BILI_ID}/1"
java -cp build/watch-clock cn.xiaojing.duo.Compare build/watch-samples
```

## 长记录回放

在仓库根目录按[陪看测试](../../tests/watchlistener/README.md)设置 JDK、Android SDK 和 JSON_JAR，运行 `python tests/watchlistener/run.py --depth`。它用正式存档写入 12,299 条合成记录，检查本集早期约定、上集梗、改口、回拉、追加、清档和存档隔离。输出含首次和重复检索耗时。首次深查有约两秒预算，过慢时先用本片信息，之后再追问才继续建索引。这里不调用模型。
