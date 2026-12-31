# 在掌机上看小鲸怎么接话

这套 APK 把演出页装到设备自己的 WebView 里。台词和语音节拍来自本地合成样本。台词按普通问答、主动插话两条路径进入页面。每次回放记录眼睑开合、嘴型信号、立绘切换和绘制间隔。回放包不申请任何权限，不接账号，不播放声音。切到别的应用会结束测试。

## 打包

使用 Android SDK 35、Build Tools 35.0.0、JDK 17 或更新版本和 Python 3。设置 `ANDROID_HOME` 与 `JAVA_HOME`。仓库根目录执行以下命令，得到 1 段启动问答、8 段换装短对白和 3 段[命名动作](../../docs/performance.md)回放。

```sh
python -B tests/duo-replay/profiles.py --output cases.json
python -B tests/duo-replay/build.py --cases cases.json --output build/stage-replay
```

完整测试先按[离线声音基准](../voice/README.md)分别合成 `lines.tsv`、`turns.tsv`，将上面的第一条命令换成下方命令。两个路径按顺序传入生成的目录，各自含有 `audio/` 子目录。APK 会带入用例的台词和节拍，只使用公开合成题。

```sh
python -B tests/duo-replay/profiles.py --voice path/to/lines path/to/turns --output cases.json
```

## 运行

用本机测试证书签名并安装输出的 `StageReplay-unsigned.apk`。应用没有桌面图标。下例假设用 `adb shell dumpsys display` 确认下屏编号是 2。使用单屏设备时可以省略 `--display 2`。

```sh
adb shell am start -W --display 2 -n cn.xiaojing.skydive.stage/cn.xiaojing.duo.StageReplay
adb exec-out run-as cn.xiaojing.skydive.stage cat files/result.json > result.json
python -B tests/duo-replay/report.py cases.json result.json
```

每演完一段，设备会更新一次 `result.json`。取回时确认 `status` 为 `done`。统计脚本核对输入顺序、段数和结束状态，定位提前闭眼、没有睁开、撞到换脸、嘴型未收住或整组都缺少动作的情况。取回结果后可用 `adb uninstall cn.xiaojing.skydive.stage` 移除测试包。

## 如何解读

| 记录 | 观察范围 |
| --- | --- |
| `cold` | 页面载入后的首帧直接发问，490 毫秒后回复。对白期间逐帧检查空画布和仍在等待替换的旧画面。 |
| `natural` | 合成音频有至少 400 毫秒的句中停顿。冷却、动作冲突或节拍送晚时会跳过。 |
| `turn`、`before`、`late` | 换脸附近的动作，或在不同时间才拿到完整节拍。 |
| `short`、`tail` | 短停和句尾静音，均应跳过眨眼。 |
| `aside` | 同一组台词连续换装。动作共享冷却，轻声不该突然比耶。 |
| `routine` | 「被我逮到」说话时侧头、愣住，收到结束事件后捂嘴，再靠近倾听。 |
| `cut` | 重新开启看屏，复演同一句。开口约 620 毫秒后点击对话框，再送达旧口型和结束事件，检查动作是否重现。 |
| `silent` | 「默默扶额」保留原字幕，两拍动作都可见，配音请求为零。 |
| `stalls` | 超过 36 毫秒的绘制间隔，附开始时间、结束时间和当时的姿势。 |
| `slow` | WebView 支持长动画帧事件时，额外记录启动至本帧的时间以及脚本和布局耗时。 |

报告中 `startup.activityMs` 从测试 Activity 的 `onCreate` 计到首次采到可见的基础立绘画布。其余启动时间从页面导航开始计，`firstFrameMs` 是加载后的首帧，`askMs` 是发问时刻，`canvasMs` 是画布出现时刻，`blankFrames` 是此前采样到的空帧数。要测冷启动，先结束测试包的进程再启动。

`routines` 列出采样到的动作编号、手势出现时刻和配音请求次数。时间从该段开始计，单位为毫秒。完整演出的 `comic-0` 是捂嘴，出现时间应在 `endMs` 之后。

播放节拍按 80 毫秒一格，从音频提取嘴型时按 42 毫秒间隔和约 56 毫秒采样窗生成。整段节拍的到达时刻由用例指定。每一段的 `frames` 来自页面的动画回调。测试不覆盖实际扬声器、硬件合成器最终显示、网络延迟和真人交谈。

## RP Duo 实测

2027 年 1 月 1 日，Android 16，640 × 480。末轮 12 段共记录 2,159 次绘制回调，最大帧间隔 68 毫秒，嘴型事件最晚迟到 6 毫秒。启动到首次检测到立绘用时 1,778 毫秒。前几轮曾采到启动空帧，启动时间单列。8 段换装短对白都在发声前完成眨眼，含开场的最短余量为 149 毫秒。「被我逮到」依次显示 9、7、12、8，在 621 毫秒打断时只显示 9。扶额的两步都出现，语音请求为零。

最后加测一次耳机插话。测试窗口先获取下屏焦点，注入暂停、恢复、第二次暂停、打断和两份相同的识别结果。1,600 毫秒的播放位置映射到约 5 / 17 字，追问仅发送一次，旧口型停止。临时包在 Android 端比对上一轮 cancel 和下一轮 askSpoken 的请求号。实测覆盖 WebView 和测试桥接，未开麦、未调云模型。

2026 年 12 月 28 日，用两种音色合成 144 段对白，选出 31 段带句中长停顿的样本，加 14 段时序控制和 8 段主动插话。下屏 WebView 页面为 640 × 480。53 段连续播放记录 12,924 次绘制回调，34 次眨眼都在下一次发声前完成，最短余量 40 毫秒。两组短停和两组尾静音均未触发眨眼。两段长故事、两种音色均在末句切到了另一张立绘。

同设备用 22 段换装回放检查第一张手势。直接绘制整幅图集时，有 4 段出现超过 36 毫秒的长帧。先从图片裁一格会把停顿移到开口，长帧增至 8 段。通过 WebView 读取 APK 内的图集字节并异步解码后，只剩第一个开场有一次 63 毫秒间隔。此轮手势仍出现 8 次。53 段全量回放的最大帧间隔为 56 毫秒。两次结果来自各一次连续回放，机型、缓存和调度都会影响数值。
