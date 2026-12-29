# 玩家插话时，小鲸该看哪一帧

问「这是谁」时，可以在小鲸首次暂缓播放（HOLD）时留一份已有画面的引用，等整句确认后再用。**开口前刚切镜，缓存可能仍是上个人。** 这组实验不足以支持自动附图。

## 2026-12-28 桌面回放

以玩家起声时的镜头为准，每格依次为命中 / 错镜 / 无可用帧。三种选择共用同一轮语音判定和画面缓存。

| 切镜相对起声的时间 | 草稿就绪时取缓存 | 首次 HOLD 取缓存 | HOLD 后按估算起声时间过滤 |
| --- | --- | --- | --- |
| 早 400 毫秒，102 轮 | 64 / 0 / 38 | 20 / 44 / 38 | 18 / 44 / 40 |
| 晚 40、450 或 2100 毫秒，306 轮 | 44 / 148 / 114 | 190 / 2 / 114 | 186 / 0 / 120 |

[FrameReplay](FrameReplay.java) 用静音块驱动 [PcmBridge](../../../android/src/PcmBridge.java) 的 EARLY_ACK 策略。每 20 毫秒送一块，模拟两个连续 32 毫秒有声窗，识别回调延迟 180 毫秒。短句和长句分别持续 640 和 3840 毫秒，均在起声后 80 毫秒暂缓。短句在 1540 毫秒拿到草稿，长句在 3080 毫秒清空播放，到 4740 毫秒才拿到草稿。

画面用 [VisionReplay](../vision/VisionReplay.java) 的 80×48 亮度数组和单字节镜头编号。起声时上次采样距今 0 至 2500 毫秒，间隔 50 毫秒，共 51 种起点。此后每 850 毫秒按 WatchFrames.ready 检查一次。每轮只切镜一次，编号只用于计分。假设静音视频持续播放、被动采样可用，另测中断采样导致缺帧。

第三种策略从最后一个完整检测窗往前推 64 毫秒，交给 [SpeechScene.atFirstSound](../../../android/src/SpeechScene.java)。若检测额外落后 96 毫秒，短句起声后 40 毫秒切镜时，结果变成 29 / 1 / 21。这种回推依赖连续送样和固定轮询。没有测真人、识别模型、截图或设备调度。

当前版本复测通过 15 项时序检查。同片暂停可保留。倒带、换片、撤权、空白帧、采样间断、附和、停播、解码返回前取消、媒体干扰、识别超时和画面过期均未交出旧帧。旧实验会按“现在这是谁”“为什么”等问法丢弃开口帧。现在统一验证画面归属和时效，证据含义交给模型判断。长句打断后的解码期限为 2 秒，另测了 660 毫秒成功返回与 2020 毫秒超时。

## 在开口前后各看一次

第二轮把切镜放到起声前后各 40、120、400 毫秒，起声与上次采样的间隔每次加 10 毫秒。每个周期都独立覆盖全部相位，样本数不同。缓存只持有最近三份采样的引用。首次 HOLD 再取一次本地画面，和估算起声时刻之前的可用帧做 `PageHistory.sameLine` 对照。不同或缺失时放弃附图。

下表使用正常检测时序。每格依次是命中 / 错镜 / 缺图。每个周期对应一个独立实验。发布版的被动采样会随画面变化调整间隔。

| 固定采样周期 | 起声前缓存 | HOLD 即时取图 | 前后一致才用 |
| --- | --- | --- | --- |
| 2550 ms | 542 / 424 / 564 | 1275 / 255 / 0 | 381 / 0 / 1149 |
| 850 ms | 314 / 196 / 0 | 425 / 85 / 0 | 229 / 0 / 281 |
| 320 ms | 146 / 46 / 0 | 160 / 32 / 0 | 114 / 0 / 78 |
| 160 ms | 82 / 14 / 0 | 80 / 16 / 0 | 66 / 0 / 30 |

检测落后 96 毫秒时，两张图也可能都来自下一镜。320 毫秒周期下，一致才用会交出 100 张对图、6 张错图、放弃 86 次。再往前留 96 毫秒余量后变成 82 / 0 / 110。余量只覆盖这组已知延迟。画面模拟一次清晰切镜，未包含闪回、抖动、渐变或同背景细节变化。估算时序不能作镜头时间戳。

这项实验支持在不确定时只带时间点和已知内容。单靠提高频率很难同时保证时效和完整性。额外一次采样的真实调度和耗电需另测，主应用没有启用这项实验。

## 复现

在仓库根目录使用 PowerShell、JDK 17 以上和本地 Android SDK 35。将 TEMP 指到工作盘，运行时借用 android.jar 解析 JSON 类型。

```powershell
$out = Join-Path $env:TEMP "jingy-handoff"
$files = "WatchClock PageCadence PageHistory WatchFrames WatchMoment WatchMemory TextPrivacy AgentStore PlaySessions Backlog SceneMemory SpeechScene BiliFeed WatchPulse DuplexGuard PcmBridge".Split(" ") | ForEach-Object { "android/src/$_.java" }
$lab = "bridge/BridgeCheck vision/StillGate vision/VisionReplay handoff/FrameReplay".Split(" ") | ForEach-Object { "experiments/duplex/$_.java" }
javac --release 17 -encoding UTF-8 -cp "$env:ANDROID_HOME/platforms/android-35/android.jar" -d $out $files $lab
if ($LASTEXITCODE -eq 0) { java -ea -cp "$out;$env:ANDROID_HOME/platforms/android-35/android.jar" cn.xiaojing.duo.FrameReplay }
```
