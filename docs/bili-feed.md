# B 站公开信息

[联动版播放器](watch-input.md)可直接提供 AID、CID 和分 P，省去查询作品信息的一步。下文也涵盖只拿到公开链接时的流程。

打开陪看并允许读取公开讨论后，[BiliFeed](../android/src/BiliFeed.java) 才用视频编号查询 B 站。同一时间只看当前分集和分 P。播放器只给标题、进度未知、接口返回空值时，小鲸仍可以按已知信息聊天。

## 数据边界

| 来源 | 请求 | 本地保留 |
| --- | --- | --- |
| [投稿元数据](https://github.com/bilibili-plugins/bilibili-api-collect/blob/master/docs/video/info.md) | `x/web-interface/view`，BV 或 av 号 | 核对稿件编号，按页码取 CID、标题和时长 |
| [番剧元数据](https://github.com/Chilfish/bilibili-API/blob/master/docs/bangumi/info.md) | `pgc/view/web/season`，ep 号 | 仅取指定 EP 的 AID、CID、时长与系列名。省去分集副标题、简介和后续剧情 |
| [弹幕池](https://github.com/bilibili-plugins/bilibili-api-collect/blob/master/docs/danmaku/danmaku_xml.md) | `x/v1/dm/list.so`，CID | 核对 chatid，取播放时间和普通文本。最多保留 4096 个时点 |
| [评论](https://github.com/Ricozero/bilibili_spider) | `x/v2/reply`，AID，热度排序首页 | 最多检查 12 条主评论。跳过回复楼层、作者和账号资料 |

每次加载最多发出三个 GET 请求，分别读取元数据、弹幕和评论。接口限于 `https://api.bilibili.com/`，不跟随跳转，不读取浏览器登录信息，不请求视频或音频。缓存仅在内存保留最近三个分集或分 P，15 分钟后过期。停止陪看会清空缓存、撤销在途结果。接入依赖社区整理的接口，服务端可能调整字段、限流或关闭访问。

## 怎么挑一条

1. 先检查播放时间。只看最近 5.5 秒的弹幕和 10 秒的热评，各取一条。进度缺失或超出时长时只返回标题与时长。拖回前面后按新时间重新选择。
2. 热评须以 `mm:ss` 或 `hh:mm:ss` 开头，等对应秒结束再用。多 P 还要有匹配的 `P2` 这类前缀。没有时间戳的普通单 P 短评只在播放位置到达片尾时可见。无时间戳的 EP 和多 P 热评跳过。
3. 优先选带具体观察、因果或人物细节的文字，跳过超过 48 个 UTF-16 单元、重复刷屏、明显泄底、含命令或外链的内容。弹幕和评论始终作为观众看法，不能替代眼前事实。过滤有漏判风险，关闭公开讨论可以彻底停用这条来源。
4. 手动问观众的看法时可以引用筛过的讨论。自动插话进入冷却后至少等 38 秒，有明确细节的反应优先，普通反应再等 9 秒或 20 秒。等待期间每次按当前进度重选，过时就丢弃。见[插话回放对比](../experiments/watch/README.md)。

## 等待与测试

后台等待 250 毫秒确认换片，两个任务至少间隔 2.5 秒。先公布标题与时长，再分批加入讨论。单次连接和读取超时各 1.45 秒，整轮用 5 秒软预算，线程阻塞时可能超出。接口原始响应按 1 MiB、评论按 192 KiB 封顶，解压最多两倍上限。元数据失败缓存 60 秒，HTTP 412 或 429 全局冷却 120 秒。部分接口失败不会触发额外模型调用。

设置 `JAVA_HOME` 和 `JSON_JAR` 后运行 `python tests/watchfeed/run.py`。合成夹具覆盖拖动进度、切集、丢弃过期结果、时间戳与分 P 不匹配、没有时间线、拒收异常 XML 和同一内容重复预热。
