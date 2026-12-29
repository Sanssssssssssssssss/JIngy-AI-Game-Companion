# B 站公开信息

[联动版播放器](watch-input.md)可直接提供 AID、CID、分 P 和当前片段已播过的弹幕。播放器给了弹幕窗口时，即使内容为空也不再查弹幕池。下文也涵盖只拿到公开链接时的流程。

打开陪看并允许读取公开讨论后，[BiliFeed](../android/src/BiliFeed.java) 才用视频编号查询 B 站。同一时间只看当前分集和分 P。播放器只给标题、进度未知、接口返回空值时，小鲸仍可以按已知信息聊天。

## 数据边界

| 来源 | 请求 | 本地保留 |
| --- | --- | --- |
| [投稿元数据](https://github.com/bilibili-plugins/bilibili-api-collect/blob/master/docs/video/info.md) | `x/web-interface/view`，BV 或 av 号 | 核对稿件编号，按页码取 CID、标题和时长 |
| [番剧元数据](https://github.com/Chilfish/bilibili-API/blob/master/docs/bangumi/info.md) | `pgc/view/web/season`，ep 号 | 仅取指定 EP 的 AID、CID、时长与系列名。省去分集副标题、简介和后续剧情 |
| [弹幕池](https://github.com/bilibili-plugins/bilibili-api-collect/blob/master/docs/danmaku/danmaku_xml.md) | `x/v1/dm/list.so`，CID | 核对 chatid，取播放时间和普通文本。仅在缺少播放器弹幕窗口时查询，解压上限 2 MiB |
| [评论](https://github.com/Ricozero/bilibili_spider) | `x/v2/reply`，AID，热度排序首页 | 最多检查 12 条主评论。跳过回复楼层、作者和账号资料 |

联动版确认普通单段投稿、当前为 P1 且带播放器弹幕窗口时，还可按 AID 请求 `x/web-interface/view/detail/tag`。最多检查前 32 项，只从 `channel` 和 `old_channel` 中取最多 8 个不同标签。标签查询在本轮剩余时间内最多分配 1.3 秒，失败时保留已有内容。

每次加载最多发出三个 GET 请求。接口限于 `https://api.bilibili.com/`，不跟随跳转，不读取浏览器登录信息，不请求视频或音频。缓存仅在内存保留最近三个分集或分 P，15 分钟后过期。停止陪看会清空缓存、撤销在途结果。接入依赖社区整理的接口，服务端可能调整字段、限流或关闭访问。

## 怎么按进度和问题选取

1. 先检查播放时间。通常在过去 5.5 秒的弹幕和 10 秒内到点的热评中挑主引文，按需要补充附近不同时间的说法。手动泛问弹幕时可能向前找 15 秒，指定词句或上一条时最多回看 45 秒。播放器提供的实时窗口只有最近 27 秒，最多 64 条。拖回前面后按新时间重新选择。
2. 热评须以 `mm:ss` 或 `hh:mm:ss` 开头，等对应秒结束再用。多 P 还要有匹配的 `P2` 这类前缀。普通单 P 短评无时间码时，手动问及具体话题可以匹配一条，注明无时间码。通过元数据查到时长的单 P 投稿也可在片尾选用。无时间戳的 EP 和多 P 热评跳过。
3. 优先选带具体观察、因果或人物细节的文字，跳过超过 48 个 UTF-16 单元、重复刷屏、明显泄底、含命令或外链的内容。弹幕和评论始终作为观众看法，不能替代眼前事实。过滤有漏判风险，关闭公开讨论可以彻底停用这条来源。
4. 单问原句可在本地直读，解释时再取当时的线索。后台上传和实际接话分别限频，详见[陪看输入和倍速](watch-input.md)及[离线回放](../tests/watchfeed/README.md)。

## 等待与测试

后台等待 250 毫秒确认换片，两个任务至少间隔 2.5 秒。先公布标题与时长，再分批加入讨论。单次连接和读取超时各 1.45 秒，整轮用 5 秒软预算，线程阻塞时可能超出。原始响应中标签按 64 KiB、评论按 192 KiB、其余按 1 MiB 封顶，解压最多两倍上限。元数据、弹幕或评论请求失败时缓存 60 秒，HTTP 412 或 429 全局冷却 120 秒。部分接口失败不会触发额外模型调用。

设置 `JAVA_HOME` 和 `JSON_JAR` 后运行 `python tests/watchfeed/run.py`。合成夹具覆盖拖动进度、切集、丢弃过期结果、时间戳与分 P 不匹配、没有时间线、拒收异常 XML 和同一内容重复预热。
