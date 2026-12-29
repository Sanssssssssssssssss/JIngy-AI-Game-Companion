# 看屏频率怎样影响字幕召回

静止菜单可以降频。短字幕多的场景应保留原节奏。只有上游已经能低成本提供缩略图时，才值得试着多看几眼字幕区。

## 离线复现

在仓库根目录使用 JDK 17 或更新版，设置 `ANDROID_HOME`。编译时借用 Android 35 的类型声明，运行只用 JVM。以下为 PowerShell 命令。

```powershell
$out = Join-Path $env:TEMP "jingy-vision"
$files = "WatchClock PageCadence PageHistory WatchFrames WatchMoment WatchQuestion WatchMemory WatchNames TextPrivacy PlaySessions Backlog DialogueContext SceneMemory".Split(" ") | ForEach-Object { "android/src/$_.java" }
$lab = (Get-ChildItem experiments/duplex/vision/*.java).FullName
javac --release 17 -encoding UTF-8 -cp "$env:ANDROID_HOME/platforms/android-35/android.jar" -d $out $files $lab
if ($LASTEXITCODE -eq 0) { java -cp $out cn.xiaojing.duo.VisionReplay }
```

每类模拟三段 180 秒。台词与切镜头从第 25.130、26.101、27.072 秒起分别出现，周期也错开 137 毫秒，末尾放不完的事件不计。输入是程序生成的 80×48 亮度数组，范围 0 至 1020，与 `Companion.signature` 对齐。只有画面进入被动历史才算命中，游戏页还要通过稳定性确认。片段编号只用于计分，程序不读字幕轨。

| 方案 | 采样方式 |
| --- | --- |
| BASE | 游戏用 `PageCadence` 的 Duo 模式，视频每 850 毫秒检查 `WatchFrames.ready`。纯视觉主动轮次沿用 `WatchClock` 和 `WatchFrames.offer` |
| SLOW | 对同一签名保持 12 秒后，被动游戏采样间隔至少 3 秒，视频至少 6.8 秒。手问、主动视觉轮次照常新取 |
| BAND | 在 SLOW 的间隙每 850 毫秒另读一张缩图。比较第 32 至 44 行、4 至 74 列，亮度差至少 145 的点达到 7 个且横跨至少 16 列时，再处理这一帧。游戏预留 360 毫秒窗口限频 |

## 三段合计

下列数字均按 BASE、SLOW、BAND 排列。读屏包含缩图探测，完整帧包含被升级的探测。同一张图只读一次。

| 场景 | 窗口读取次数 | 完整帧数 | 被动历史命中 |
| --- | --- | --- | --- |
| 游戏静态菜单 | 318 / 207 / 720 | 318 / 207 / 207 | 静态，SLOW 少读 111 次 |
| 播放中画面固定 | 117 / 93 / 636 | 117 / 93 / 93 | 静态，SLOW 少读 24 次 |
| 游戏台词页约 5 秒 | 517 / 507 / 710 | 517 / 507 / 533 | 87 / 87 / 87，共 87 页 |
| 游戏台词页 1.25 秒 | 417 / 350 / 694 | 417 / 350 / 460 | 15 / 7 / 23，共 28 页 |
| 视频字幕约 4.8 秒 | 203 / 201 / 636 | 203 / 201 / 213 | 93 / 93 / 93，共 93 条 |
| 视频字幕 1.25 秒 | 133 / 104 / 636 | 133 / 104 / 172 | 12 / 5 / 28，共 28 条 |
| 上半屏短切镜 3 秒 | 150 / 136 / 636 | 150 / 136 / 136 | 23 / 19 / 19，共 27 次 |

BAND 把较长视频字幕的最长入历史延迟从 4378 毫秒降至 994 毫秒。短字幕用了 507 次局部探测，其中 43 次升级为完整帧。每次最多比较 923 个亮度值，额外保留一份约 15 KiB 的签名。现有窗口读取仍需取得画面，若取图路径先压 JPEG，探测同样付出压缩开销。建议先评估已获授权的本地缩图流。

横向状态条也像台词。宽 23 格的状态条导致 BAND 额外升级 39 次。两格见方的数字改动在三组中都采到了 57 次，但 `PageHistory.sameLine` 均视为同一行。上半屏切镜不会唤醒字幕探测。

输出中 `reads = full + probe - up`。`seen` 统计入历史，`noticed` 额外要求相对已确认画面被判为变化，`noise` 是内容不变时的误判，`maxLagMs` 只统计命中的等待。视频 `slot` 是主动时机，`ask` 是其中画面去重后剩余的候选。三个方案的候选数相同。游戏只测本地采样。

另有三组暂停、手问、恢复、倒带、换片、换游戏和撤权检查。模拟中手问新取画面，同场景暂停仍可对照此前画面。1800 毫秒及以上的迟到取图、旧窗口回调和倒带前的回答丢弃。代码只在实验目录，运行不捕获屏幕、不联网。结果未计真实截图、压缩、线程等待、答复时间和设备耗电。

[RP Duo 位图测速](android/README.md)比较原有 JPEG 流程、直接缩小整幅画面和仅采样字幕区的本地开销。

[数字变化与短字幕](detail/README.md)用三帧一组的合成输入，检查局部细节、闪现字幕和界面干扰。

[短字幕回看](flash/README.md)比较笔画初选、消失确认和等距条纹过滤，记录分段进度条与文字奖励的误报。
