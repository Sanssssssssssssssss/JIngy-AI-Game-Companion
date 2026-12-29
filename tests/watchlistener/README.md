# 播放会话检查

按[基准环境](../../docs/benchmark.md)准备 JDK、Android SDK 35 和 org.json，设置 `ANDROID_HOME` 与 `JSON_JAR`，从仓库根目录运行。

```sh
python tests/watchlistener/run.py
```

先将系统监听服务对照 Android SDK 编译。JVM 用可控的时钟、播放器会话和页面替身，运行真实的 WatchParty、WatchClock、WatchMoment 和本地记录读写。测试覆盖倍速、暂停、前后拖动、过时回复、分 P、跨作品回忆、敏感标题与时间过滤。全部为虚构数据，不开启社区请求。弹幕评论解析另见 [watchfeed](../watchfeed/run.py)。

安装项目使用的 Playwright 和 Chromium 后运行 `node tests/watchlistener/stage.cjs`。在 480、640 和 960 像素宽的窗口中检查手动对时、倍速、弹幕开关、窗口共享确认、切回自动进度和未答完的问题。听写检查覆盖游戏与视频、丢失否定词、延迟候选、手动换稿、保留输入及撤销后的旧回调。浏览器注入识别事件，实际收音和语音模型需另测。页面截图保存在 `WATCH_TEST_OUT` 指定目录，默认写入 `build/watch-test`。

## 真机检查

1. 先关闭通知使用权。小鲸应能继续手动陪看。打开授权页后取消，仍然可以返回，不应自动申请录屏。
2. 同意使用权后分别试普通版和 HD。先核对标题、时间与分 P，再拖到中间，切至 1.5 倍速、暂停、倒退、续播。换集时上一集的进度应立即失效。若客户端缺少公开媒体标识或时间，检查手动入口。
3. 切换到其他播放器，确认它的标题和进度不会出现。播放中撤销权限，再检查上一次的快照能否触发表演。退出陪看后应释放订阅。

参阅[权限与降级](../../docs/watch-session.md)。通知类别的配置遵循 [Android 系统的过滤实现](https://github.com/aosp-mirror/platform_frameworks_base/blob/main/services/core/java/com/android/server/notification/NotificationManagerService.java)，设备授权和厂商播放器兼容性需单独验证。

## 播放时序与长存档

`python tests/watchlistener/run.py --depth` 在上述测试后写入 12,299 条合成记录，使用正式 `Backlog` 和 `WatchMemory.search`，检查时间、回拉、相邻回合、查询、取消及清档。详见[实验说明](../../experiments/watch/README.md)。

播放时钟按时间、暂停、代际、用户发言与已送达的内容节流。连续普通弹幕也能进入观察周期。模型决定是否接话。这个测试会核对每个周期，无法衡量笑点是否自然。

## 陪看请求与回答

在仓库根目录运行下列离线命令。每次指定新目录，避免混入上次数据。除 JDK、SDK 和 org.json 外还需 Node.js。

```sh
python tests/session/run.py --watch-only --trace-dir build/watch-sample
python tests/session/run.py --watch-only --conversation tests/watchlistener/semantic.json --trace-dir build/watch-semantics
```

脚本把[场景](scenes.json)与[连续对话](conversation.json)送入正式 AIRI 请求构造器，分别在 `watch`、`conversation` 目录冻结模型请求。`--conversation` 可换成[语义回归题](semantic.json)，覆盖同音名字、追问指向、观众和事实、剧情保密、说话人、台词原文、闲聊切换、创作和引用，每组 3 题。对话历史按用户、小鲸交替排列。`frame` 的首项是合成画面的标题，后面是字幕。`expect` 和 `fail` 只供评答。

旧的本地判词、同音改写和按问题删证据已移除，原来依赖这些函数的断言改为时间和来源检查，语义要求移到上面的独立题组。[来源选择](sources.json)和[画面题](vision.json)保留作早期实验材料。离线脚本使用替身回复，检查请求构造及评分标签隔离。回答是否切题、是否引用错误、是否剧透、是否该安静要另做模型评测，首轮空答与重试结果分开记。
