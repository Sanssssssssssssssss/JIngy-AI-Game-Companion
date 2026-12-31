# SkyDive 离线插话实验

独立应用 `cn.xiaojing.skydive.lab`，支持 ARM64、Android 9 及以上。仅声明麦克风权限。耳机界面和真实路由还需在设备上验收。实验包未签名。

## 使用

1. 连接有线耳机或系统标识为 USB 耳机的设备。点“授权麦克风”，授权后仍需手动开始。
2. “日常按键”按住说话，松开后在本页显示本机识别结果。最长 30 秒。没有绑定手柄按键。
3. “SkyDive 本地插话”点“测试一次”。本机合成一段示例，确认耳机输出后开麦。说“嗯”试原地续播，说“暂停”试打断，也可以插话问个长问题，等本页显示识别结果。每轮最多约 25 秒。
4. “停止测试”或“关闭实验”随时结束。失焦、切后台、耳机移除或收到系统切换外放预告也会结束。重新连接不会重启收音。

## 数据和边界

使用 [AndroidTrial](../../../android/src/AndroidTrial.java) 和 [PcmBridge](../../../android/src/PcmBridge.java) 的 EARLY_ACK 策略。复用 [PocketVoice](../../../android/src/PocketVoice.java)、[Listen](../../../android/src/Listen.java) 及语音包里的 Suxin、Silero 和 SenseVoice。实验版 [Recorder](Recorder.java) 仅使用麦克风。识别结果仅在本页显示，录音和文字都不落盘。应用没有联网权限、后台服务或屏幕采集组件。

播放前发现有别的媒体在播，先用「日常按键」。示例中途出现声音时，小鲸先暂停。等自己的播放状态消退后，收音线程才检查系统的媒体活动。有其他媒体在播或信号不稳定时，放弃本轮录音，继续原句。系统状态无法识别说话人，有可能漏掉跟视频同时说话的玩家。260 毫秒起采样的参数来自一台 RP Duo 的静音测试。

持续说话约 3 秒时，播放器清掉旧回复。同一条录音继续到检测到 704 毫秒停顿或单段满 12 秒，识别提交和等待本机结果共用 650 毫秒，到期放弃草稿。本轮总时限仍优先。说“暂停”会直接结束，撤销或失焦会丢弃未显示的结果。

开始时用静音确认实际输出。[AudioTrack.getRoutedDevice](https://developer.android.com/reference/android/media/AudioTrack#getRoutedDevice()) 只在播放时有效。暂停期间持续监听[设备移除](https://developer.android.com/reference/android/media/AudioDeviceCallback#onAudioDevicesRemoved(android.media.AudioDeviceInfo%5B%5D))和[外放预告](https://developer.android.com/reference/android/media/AudioManager#ACTION_AUDIO_BECOMING_NOISY)，检查原设备 ID 是否仍在。暂缓时保存已经听到的位置，清掉尚未播出的音频缓冲。续播先写静音，确认播放头走动且输出仍是原耳机，再从保存的位置继续。800 毫秒内无法确认就退出。系统事件可能延迟，实机需检查拔插瞬间是否有声音漏出。撤销后会丢弃晚到的识别结果，进行中的本地模型计算可能稍后才退出。

[桌面实验](../bridge/README.md)中“不要停”曾被误听成“不要听”。单字“停”、长附和和背景对白仍可能误判。真人响应时间、权限弹窗、音频缓冲、锁屏、功耗和硬件路由没有实测。

## 构建

从仓库根目录使用已有 JDK 17 或以上、SDK 35、Build Tools 35.0.0 和[本地语音包](../../../docs/android.md)。设置 `JAVA_HOME`、`ANDROID_HOME` 和临时目录，指定新输出目录。

```sh
python -B experiments/duplex/android-lab/build.py --voice-pack /path/to/pack --output /path/to/new-directory
```

构建先运行 [DisconnectCheck](DisconnectCheck.java) 验证播放位置、撤销和过期回调，再检查最终包的清单、DEX 类定义、模型、ZIP 完整性和对齐。输出未签名 APK、`manifest.txt`、`badging.txt` 和 `dex.txt`。

只测桌面控制流可运行 `python -B experiments/duplex/bridge/run.py`。虚拟时钟下用 2.8、3.2、6、11.8 秒的测试信号检查首尾各 80 毫秒是否完整。另测迟到、超时、失焦、断开和取消，识别回调由测试注入。

## 无声回放

[SilentReplay](SilentReplay.java) 是独立的无权限应用 `cn.xiaojing.skydive.replay`。它把本地合成语音按 20 毫秒一帧实时送进 Silero、SenseVoice 和 [PcmBridge](../../../android/src/PcmBridge.java)，用模拟播放头记录暂停、终止、续播和草稿。两套策略共用每条音频，逐条交替先后顺序。没有麦克风、音频输出或网络请求。只保存用例编号、布尔结果、次数和耗时。

```sh
python -B experiments/duplex/android-lab/build.py --replay --voice-pack /path/to/pack --output /path/to/new-directory
```

用自己的测试证书签名并安装后，点一下开始，保持页面可见，等到显示“回放结束”。提前退出会取消本轮。再次运行前请取回上一轮结果，核对末行的轮数和耗时。

```sh
adb exec-out cat /sdcard/Android/data/cn.xiaojing.skydive.replay/files/timing.txt
```

RP Duo 在 30 组配对合成输入上，CONFIRM 符合预期 21 组，CONVERSE 为 30 组。包含静音 3 组、附和或请继续 9 组、要求停止 6 组、应留下新话的 12 组。草稿只验有无，内容准确度需另测。

| CONVERSE | 样本 | 中位数 | P95 |
| --- | ---: | ---: | ---: |
| 起声至暂缓信号 | 27 | 121 ms | 181 ms |
| 识别提交至返回 | 27 | 124 ms | 240 ms |
| 暂缓至恢复 | 9 | 1800 ms | 2320 ms |
| 起声至终止原句 | 18 | 1781 ms | 3141 ms |

起声指首个 RMS 超过 0.01 的音频帧。时长包含实际输入话语，首轮模型准备另用 5255 毫秒。这些样本曾用于调试，复跑合成声音可能不同。真人说话、上屏串音、耳机路由与实际出声都没有经过这套回放。日常模式仍按键收音，CONVERSE 只用于对照。

## 短附和与句中停顿

在无权限回放包里，指定 `early_ack` 自动运行 39 对本地合成输入。CONVERSE 和 EARLY_ACK 交替先行，使用同一份 PCM。保持页面可见，等末行显示 `done=39`。汇总脚本使用 NumPy，核对成对顺序和用例完整性。

```sh
adb shell am start -W -S -n cn.xiaojing.skydive.replay/cn.xiaojing.duo.SilentReplay --es suite early_ack
adb exec-out cat /sdcard/Android/data/cn.xiaojing.skydive.replay/files/timing-early.txt > timing-early.txt
python experiments/duplex/android-lab/timing.py timing-early.txt
```

RP Duo 首轮两套都符合 39/39。6 条短附和从暂缓到恢复的中位数为 1040 和 930 毫秒，逐对快 100 至 120 毫秒。含较长附和的 15 条整体 P95 均约 2.05 秒。320、480、560 毫秒停顿后继续提问的三条都没有提前续播。两组各 21 条需要停止的输入，从起声到终止中位数都为 1981 毫秒。

识别提交从 36 次增到 52 次，解码累计耗时从 4974 增到 6740 毫秒。该轮解码器无忙拒，测试未接麦克风或播放声音。首轮结果只说明合成输入下的控制流和耗时，不能代表上屏串音环境。

## 解码忙时会不会漏接

把启动参数换成 `--es suite busy`，读取 `files/timing-busy.txt`。在上面的命令中将两处本地文件名也换成 `timing-busy.txt`。末行应为 `done=14`。

首轮 7 对延迟 EARLY_ACK 的预识别回调，实际解码工作线程会占用到正式端点。第二轮 7 对在完整端点最多注入两次拒绝，接下来才交给真实解码器。CONVERSE 遇到拒绝直接放弃。第一轮的解码耗时包含人为延迟，不能用来比较吞吐量。

RP Duo 上，第一轮两组动作分别符合 6/7 和 7/7，第二轮 1/7 和 7/7。第二轮实际完成整句识别为 0/7 和 7/7。一次放弃识别后恰好续播也会命中动作，所以应同时看 `finalDecoded`。EARLY_ACK 第二轮从首次被拒到再次被接受中位 99 毫秒。合成输入只检查是否留下草稿，不评价识别文字。

## 旧回复停下后，问题能否听完

使用上面的无权限回放包。[HandoffReplay](HandoffReplay.java) 把六条合成提问依次送入本机检测和识别，用虚拟播放头走 [LabSession](LabSession.java) 同一条 `finishCut` 路径。保持页面可见，等末行显示 `done=6`。

```sh
adb shell am start -W -S -n cn.xiaojing.skydive.replay/cn.xiaojing.duo.SilentReplay --es suite handoff
adb exec-out cat /sdcard/Android/data/cn.xiaojing.skydive.replay/files/timing-handoff.txt > timing-handoff.txt
python -B experiments/duplex/android-lab/timing.py timing-handoff.txt
```

`host` 检查在问题说完前终止旧回复、继续收音、只识别一次并取走一份草稿。`whole_pcm` 逐采样校验送识别的片段，与合成原音比对，要求覆盖首尾幅度达到约 2% 的样本。`prefix` 和 `suffix` 去掉标点与空白后逐字检查题目首尾，前三句分别以“不要”“不是”“别”开头。这只能发现指定词丢失或误认，不能代表整句语义正确率。汇总中的 `cutToSubmitMs` 含剩余说话和停顿时间，`submitToDraftMs` 才是识别提交到拿到草稿的耗时。


## 同一段合成语音的句首对照

使用上面的无权限回放包，保持页面可见，等末行显示 `done=24`。

~~~sh
adb shell am start -W -S -n cn.xiaojing.skydive.replay/cn.xiaojing.duo.SilentReplay --es suite onset
adb exec-out cat /sdcard/Android/data/cn.xiaojing.skydive.replay/files/timing-onset.txt > timing-onset.txt
python -B experiments/duplex/android-lab/timing.py timing-onset.txt
~~~

前 6 组和 handoff 相同。第 1、6 组按从零开始的编号对照“不是”和“博士”。另有“不许”和“必须”、“别停”和“别听”及口语提问。每组只合成一次。Silero 与 PcmBridge 按 handoff 的 CONFIRM 策略切出首个片段，再由同一个 PocketVoice 分别识别原片段（raw）与开头连续近零样本最多保留 120 毫秒的片段（lead120）。每组交换识别顺序。连续近零指采样绝对值小于 0.00005。

结果文件只写编号、处理方式、采样数、耗时和命中标志。汇总中的 incompletePCM 给出未完整覆盖原音的编号，changedPCM 计入实际裁剪的组数。去掉标点和空白后按题目指定的句首、句尾与整句分别判分。fixed 和 lost 列出修对和改错的编号。加速回放的 decodeMs 仅计本地识别与文字清理耗时。真实麦克风的底噪可能使前导处理完全不生效。

### 其他媒体也在播

在无权限包运行下面的命令。18 组合成输入各跑两遍，交替先后，使用 EARLY_ACK。两边语音完全相同，实验侧额外注入模拟播放状态。看到 `done=18` 才算跑完。

```sh
adb shell am start -W -S -n cn.xiaojing.skydive.replay/cn.xiaojing.duo.SilentReplay --es suite media
adb exec-out cat /sdcard/Android/data/cn.xiaojing.skydive.replay/files/timing-media.txt
```

STOP 和 LONG 模拟持续的外部媒体，ASK 在暂停 360 毫秒后才出现其他播放。ACK 和 PAUSE 只有小鲸自己的播放尾巴。TURN 模拟玩家和媒体同时开口，退回手按属于漏接。看结果时分别数误停、误写草稿和漏接。该回放没有采集真实串音。

## RP Duo 回放记录

2027 年 1 月 1 日，Android 16。无权限 APK 在掌机上运行本地语音模型。输入是合成音频，播放状态与解码器拥塞由实验注入。每一行独立计数。

| 场景 | 结果 |
| --- | --- |
| 39 组实时配对 | CONVERSE 和 EARLY_ACK 都通过 39 组。后者 36 次暂时停声的中位数 122 ms，P95 为 181 ms。21 次确认打断的中位数 2020 ms |
| 短附和 | 6 组恢复说话的中位数从 1070 降至 960 ms，逐对节省中位数 109.5 ms。整套解码由 36 次增至 53 次 |
| 解码器忙 | 14 组中 CONVERSE 通过 7 组，EARLY_ACK 通过 14 组 |
| 长追问 | 6 组均保留到末尾并形成草稿，1 组首词不符 |
| 缩短前导静音 | 24 组的首词从 23 到 24，整句从 21 到 22。未改默认听写 |
| 其他媒体 | 18 组中误打断从 9 到 0，误填草稿从 6 到 0。同时说话的 3 组全部漏接。该策略用于实验 |

暂停、确认打断、拿到转写和下一句出声是四个时刻。此处没有测真人声学回路或云端首音。
