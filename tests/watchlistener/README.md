# 播放会话检查

按[基准环境](../../docs/benchmark.md)准备 JDK、Android SDK 35 和 org.json，设置 `ANDROID_HOME` 与 `JSON_JAR`，从仓库根目录运行。

```sh
python tests/watchlistener/run.py
```

先将系统监听服务对照 Android SDK 编译。JVM 用可控的时钟、播放器会话和页面替身，运行真实的 WatchParty、WatchClock、WatchMoment 和本地记录读写。测试覆盖倍速、暂停、前后拖动、过时回复、分 P、跨作品回忆、敏感标题与时间过滤。全部为虚构数据，不开启社区请求。弹幕评论解析另见 [watchfeed](../watchfeed/run.py)。

安装项目使用的 Playwright 和 Chromium 后运行 `node tests/watchlistener/stage.cjs`。在 480、640 和 960 像素宽的窗口中检查手动对时、倍速、弹幕开关、窗口共享确认、切回自动进度和未答完的问题。页面截图保存在 `WATCH_TEST_OUT` 指定目录，默认写入 `build/watch-test`。

## 真机检查

1. 先关闭通知使用权。小鲸应能继续手动陪看。打开授权页后取消，仍然可以返回，不应自动申请录屏。
2. 同意使用权后分别试普通版和 HD。先核对标题、时间与分 P，再拖到中间，切至 1.5 倍速、暂停、倒退、续播。换集时上一集的进度应立即失效。若客户端缺少公开媒体标识或时间，检查手动入口。
3. 切换到其他播放器，确认它的标题和进度不会出现。播放中撤销权限，再检查上一次的快照能否触发表演。退出陪看后应释放订阅。

参阅[权限与降级](../../docs/watch-session.md)。通知类别的配置遵循 [Android 系统的过滤实现](https://github.com/aosp-mirror/platform_frameworks_base/blob/main/services/core/java/com/android/server/notification/NotificationManagerService.java)，设备授权和厂商播放器兼容性需单独验证。

## 小屏与剧情回归

运行 node tests/watchlistener/stage.cjs 在 480、640 和 960 像素宽下操作真实页面。Android 桥由测试替身提供。基准脚本会把截图放在输出目录的 watch-stage 下。

[自编陪看题](scenes.json)覆盖人物动机、改口、跟问、观众误导和拒绝剧透。previous 按玩家、小鲸轮流排列。expect 只供评分，不能送入模型。弹幕与评论用同一时刻的公开来源角色标记，不能替代画面证据。

运行 `python tests/session/run.py --jvm --trace-dir build/trace-sample`。需要 Node、JDK、Android SDK 及 org.json，环境设置见会话测试。watch 子目录中每个文件都是 JVM 通过实际 AIRI 脚本生成的离线请求体，不含密钥。用新目录避免混入旧快照。历史轮次带有当前时间，对比两轮时可忽略历史发言前的日期和时分。

在 scenes.json 追加一行即可扩展测试。aside 表示自主插话，includeAudience 表示允许包含经过过滤的观众内容。回归检查发言顺序、观众内容、评分标准泄漏和会话来源。模型回答的好坏需要另外评分。

快速生成请求可用 `python tests/session/run.py --watch-only --trace-dir build/watch-sample`。watch 收录文字题，vision 收录由 [自编画面](vision.json) 在 JVM 生成的两幕对照与单张题。检查当前帧与之前帧的顺序、数量、来源和评分信息隔离。没有连接模型。若要人工复看，确保系统有中文字体。时间、前后台切换、回拉和黑屏另由 JVM 夹具检查。
