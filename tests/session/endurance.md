# 长时检查

从仓库根目录运行。浏览器复用 [wait.cjs](wait.cjs) 的 Android 桥和实际随包资源，两个尺寸分别只载入一次页面。无需模型密钥。

```sh
python tests/session/run.py --wait
python tests/session/run.py --endurance
```

`--wait` 逐拍检查语音前后、无声回应、切后台、拖动进度和玩家插话。位图由 Chromium 异步解码，先等待真实图集加载，再推进到手势帧。

`--endurance` 每个尺寸连续跑 60 轮，共 180 分钟虚拟时间。每轮从游戏接话切到看番，再带着迟到回包、过期片段和重复票据回游戏。检查播报、送达次数、输入框、字幕、页面重载与旧对白释放。长间隔用 Playwright 快进，逾期计时器每次快进最多执行一次。输出的 `wallMs` 是实际运行耗时。实际帧率、WebView 进程、音频设备与续航需要另测。

对比旧资产可用 `node tests/session/endurance.cjs <旧版资源目录> 60 --baseline`。基线发送单个表情，新版每轮增加有声动作串、旁观动作串和一次纯动作回答。两个版本共用换场、回包、打断和资源检查。

## 动作串接入时的对比

每个版本各跑 480×360、640×480 两个窗口。表中 JS 堆为第 10 轮到末轮的回收后增量，两列数值按窗口顺序排列。耗时是两个窗口合计的真实时间。

| 版本 | 每窗口轮数 | 每窗口虚拟时长 | JS 堆增量 | 末轮节点数 | 合计耗时 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 旧版单次表情 | 60 | 3 小时 | 105 / 106 KiB | 3,248 | 15.0 秒 |
| 新版动作串 | 60 | 3 小时 | 191 / 191 KiB | 3,253 | 21.7 秒 |
| 新版延长检查 | 240 | 12 小时 | 404 / 391 KiB | 3,253 | 87.5 秒 |

首轮定位到普通动作误读手势图集导致的异常，修复后 7 项逐拍检查通过。延长检查共 480 次语音打断、960 次语音交付。每个采样点的旧回复均已释放，预热后监听器在 196 到 198 之间，最后 30 轮 JS 堆分别增长 5 和 3 KiB。新增动作让浏览器做了更多工作，耗时不能直接换算成掌机延迟。掌机采样器目前只验证了模拟数据解析和超时处理。

## 资源检查取自哪些实现

- 参考 memlab 的[重复回收](https://github.com/meta/memlab/blob/63c8623c75df72c8697ab8b8956b36ae5fd45584/packages/e2e/src/E2EInteractionManager.ts#L501-L523)和[对象释放测试](https://github.com/meta/memlab/blob/63c8623c75df72c8697ab8b8956b36ae5fd45584/packages/lens/src/tests/visual/overlay.dispose.test.ts#L45-L71)，在回到游戏后请求三次回收，再用 `WeakRef` 检查旧番剧回复。对比第 10 轮与末轮，文档数、监听器增长、节点增加超过 50 或 JS 堆增加超过 1 MiB 会报错。这些阈值用于发现回归，无法覆盖所有泄漏。
- 直接使用 [Playwright 的 requestGC](https://github.com/microsoft/playwright/blob/v1.57.0/packages/playwright-core/src/server/chromium/crPage.ts#L226-L228) 和 Chromium 调试接口。指标取自 Puppeteer 的 [metrics 读取方法](https://github.com/puppeteer/puppeteer/blob/puppeteer-v24.20.0/packages/puppeteer-core/src/cdp/Page.ts#L759-L764)与[字段表](https://github.com/puppeteer/puppeteer/blob/puppeteer-v24.20.0/packages/puppeteer-core/src/cdp/Page.ts#L1208-L1222)。数据只覆盖浏览器页面，不含系统和安卓原生堆。

## 掌机连续采样

先启动小鲸，确认 ADB 设备序列。每次指定新输出文件。建议固定亮度、音量与网络，分开跑单独播放、双屏看番、双屏游戏三组，记录暂停、换集、切后台和打断的时刻。若测续航，用无线 ADB 并拔掉电源。

```sh
python tests/session/device_soak.py --serial SERIAL --out build/soak/anime.jsonl --minutes 180 --interval 60
```

[采样器](device_soak.py) 仅读取三个系统服务，可用 `--adb` 指定现有工具路径。逐条写出数值和供电状态，末尾打印进程变化、缺测数和峰值。文件不保存账号、序列号、聊天或系统转储原文。

- 按 AOSP [BatteryService](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-15.0.0_r1/services/core/java/com/android/server/BatteryService.java#L1233-L1254) 的单位换算电池温度与电量。充电、供电状态未知或任一次缺测时，整机每小时耗电百分点留空。该数值包含上屏和系统耗电。
- 按 [ThermalManagerService](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-15.0.0_r1/services/core/java/com/android/server/power/ThermalManagerService.java#L658-L668) 读取系统热状态。传感器未就绪或人为覆盖状态时记缺测。电池温度与芯片温度含义不同。
- 按 [ActivityManagerService](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-15.0.0_r1/services/core/java/com/android/server/am/ActivityManagerService.java#L12726-L12734) 定位小鲸主进程，再按 [ActivityThread](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-15.0.0_r1/core/java/android/app/ActivityThread.java#L3475-L3485) 提取 PSS 和 RSS，以 KiB 计。PID 变化代表进程更换，具体原因需查当时记录。WebView 独立渲染进程需另行分析。
