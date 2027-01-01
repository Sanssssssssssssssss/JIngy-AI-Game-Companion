# Android 本地插话

应用的有线耳机插话使用 EARLY_ACK 策略。最新的[宿主回放](../host/README.md)覆盖停顿后接话、打断清理和持续运行。下文保留早期各策略的对照记录。

## 2026-12-28 桌面回放

使用 24 条合成语音，一条一轮。每 20 毫秒输入 320 个单声道 PCM16 采样，Silero 每次处理 512 个新采样。桌面 ONNX Runtime 使用语音包中的 Silero 模型，连续两窗达到 0.56 后暂缓。模拟播放器每 20 毫秒检查一次状态。

| 输入 | 暂缓 | 续播 | 打断 | 暂缓中位 / P95 |
| --- | ---: | ---: | ---: | ---: |
| 等长静音 | 0 | 0 | 0 | — |
| 从起声算起保留 280 毫秒 | 24 | 24 | 0 | 120 / 200 毫秒 |
| 完整合成语音 | 24 | 0 | 24 | 120 / 200 毫秒 |

起声按首个 RMS 大于 0.01 的 20 毫秒帧计算。完整话语打断中位为 1160 毫秒。等待静音 500 毫秒时，长句中有两次过早续播。改为 704 和 896 毫秒都降到零，因此采用 704 毫秒，短声也要多等约 204 毫秒。三组桌面计算耗时均低于对应音轨时长的 1%。

这组测试用固定的本地识别回调回答“嗯”。[控制测试](BridgeCheck.java)另行注入停止、否定、超时、繁忙和过期结果。它还送入 48 万个采样，包含分段读取、字节流和缓冲回绕，核对了 937 个完整窗口，剩余 256 个采样未送入检测器。

## 本机 SenseVoice 复核

先暂停、后决定是否清空更适合试验。三种策略在同一批 88 条合成语音上的暂缓中位数均为 60 毫秒，P95 为 100 毫秒。按 20 毫秒轮询虚拟播放器，时间从起声算起。表内时延为中位数和 P95，单位为毫秒。

| 策略 | 继续说却误切 / 56 | 插话成功 / 32 | 成功插话至清空 | 续播前停顿 |
| --- | ---: | ---: | ---: | ---: |
| ORIGINAL 满 1 秒清空 | 19 | 28 | 1100 / 1120 | 1680 / 1844 |
| DELAYED 满 2 秒清空 | 0 | 9 | 2100 / 2112 | 1770 / 2140 |
| REVIEW 1 至 2 秒先复核 | 0 | 28 | 2110 / 2832 | 1770 / 2140 |

复核组 56 条要求继续的语音全部暂停过。4 次漏接都是较快的“这个我见过”，发声跨度不足 1 秒。复核组会等到 704 毫秒静音，保留当前播放头和未播内容。1 至 2 秒的发声在本机完整识别后，命中继续表达、空结果、繁忙或超时就续播，其余作为本地插话草稿。2 秒以上仍会直接清空。时间以首次暂缓到最后一个有声窗的跨度计算。

**换一批说法后仍会误切。** 三种新音色、两档语速的 48 条复合句里，REVIEW 误切 13/30。5 次在识别前达到 2 秒，另 8 次完整转写没有匹配到继续表达。追加的 CONFIRM 延长到 3 秒并接纳简短附和加继续请求。重新合成这 48 条，再加入两个新音色的 44 条测试，结果如下。

| 策略 | 92 条中误切 / 54 | 92 条中接话 / 38 | 其中新增 44 条误切 / 24 | 新增 44 条接话 / 20 |
| --- | ---: | ---: | ---: | ---: |
| ORIGINAL | 41 | 35 | 16 | 18 |
| DELAYED | 6 | 11 | 1 | 4 |
| REVIEW | 27 | 32 | 14 | 15 |
| CONFIRM | 11 | 35 | 10 | 18 |

CONFIRM 在 92 条上的暂缓中位数为 60 毫秒，续播前停顿中位数为 2080 毫秒，成功插话到清空为 2600 毫秒。10 条“不要停”里有 1 条识别成“不要听”后被误切。“说下去吧”和错听的“嗯你接着讲”也有误切。继续表达的词表很难覆盖口语变化，这些策略仍应留在实验中。

两轮各 114 条独立合成的短词测试分别命中 34/45 与 32/45，均无永久误切，69 条对照各有 61 与 62 次暂缓后续播，均有 4 条“嗯”低于起声阈值。“暂停”和“等一下”合计各 18/18，“别说了”17/18，有一次解码超时。“等等”12/18，单个“停”仅 1/18。首轮若把识别出的“听”也当成“停”，只能补回 2 次，还会新增 3 次误切。单独的慢速附和压力测试触发原策略 18/30 次误切，均早于解码。

[CommandReplay](CommandReplay.java) 运行真实 Java 桥与 Silero，经匿名管道把每次端点切出的片段交给 [recognize.py](recognize.py)。本机 sherpa-onnx 1.13.8 使用同一语音包中的 SenseVoice int8、中文、逆文本规范化与 3 个 CPU 线程。每条配对复用相同 PCM、识别结果和单次实测耗时，耗时计入 400 毫秒期限。88 条配对的解码中位数为 151 毫秒，P95 为 203 毫秒。首次加载约 1.95 秒，试验使用预热后的模型。合成和跨进程传输时间不计入。合成有随机波动，虚拟播放不包含真机路由、回声、调度或缓冲延迟。

## 插话、附和与新问题

CONVERSE 先让小鲸停住。听完整句后，明确的停止指令结束播放，附和与继续请求恢复播放，短问题、改口和新话题留下本地草稿。单独一个“听”不会被当成“停”。端点等待 704 毫秒，异步识别留 650 毫秒。CONFIRM 的识别期限为 400 毫秒。两者发声达到 3 秒都先清空，因此长附和仍可能被截。

| 配对合成回放 | CONFIRM 接话 | CONVERSE 接话 | CONFIRM 误切 | CONVERSE 误切 |
| --- | ---: | ---: | ---: | ---: |
| 短句、请求与否定 120 条 | 25/60 | 55/60 | 14/60 | 0/60 |
| 复跑历史 92 条 | 34/38 | 37/38 | 10/54 | 4/54 |

每条的两种策略共用音频和识别耗时。这两批曾用于调试，重新合成会有差异。此表只判断有没有切断，保留草稿与直接停止在[掌机回放](../android-lab/README.md)中分开检查。120 条里“别播了”被听成了“也播了”等，92 条里“嗯你接着讲”和“别停你继续说”仍有误切。实验没有判断声音来自玩家还是游戏。

## 短附和预识别

[独立耳机实验](../android-lab/README.md)使用 EARLY_ACK，常规应用仍由玩家点按说话。发声跨度不足 1 秒、静音达到 224 毫秒时，复制一份音频并补静音，提前做一次本地识别。只接受完整的“嗯”“好的”等附和。继续发声就作废，原音频留到 704 毫秒端点。其余情况仍由 CONVERSE 的整句规则裁决。预识别占用单个解码器，耗时超过 480 毫秒时可能挤掉正式识别。此时只暂存一份完整音频，沿用播放与收音时钟，至少隔 40 毫秒再试。期限仍从第一次提交算起，650 毫秒到期、再次开口或撤销时清掉待提交数据，超时仍可能漏接。

桌面用 3 个音色、2 档语速配对合成 108 条。两策略都接住 41/42，误切 0/66。“别说了”都被听成“也说了”。42 条短附和有 37 条触发暂缓，停顿中位数由 1220 降到 1120 毫秒，P95 由 1440 降到 1304 毫秒。单字“嗯”只有 1/6 触发，停顿从 800 降到 700 毫秒。整组提交识别从 103 增到 139 次。输入音频配对，只有完全相同的识别片段才共享结果和耗时。

另把“好”或“好的”与后续问题隔开 260、380、500、560 毫秒。曾试过 512 毫秒就续播，24 条里抢话 8 次。保留原端点后重新合成的 24 条都能接话，均未提前续播。另测 3 条有参考的双路径回声，经 EchoFilter 处理后两组都没暂停。缺少参考的外部对白“请暂停”两组均误切 3/3。只建议掌机静音对照，需关注解码器繁忙和额外功耗。

## 接入前要解决的四件事

1. [Companion.openMic](../../../android/src/Companion.java) 会先调用 `abort()`。[Speech.stop](../../../android/src/Speech.java) 会同时停止录音、取消草稿、暂停并清空播放。短暂缓时必须保留这一轮，让播放线程在写入前调用 `poll()`。HOLD 停止写入、口型推进和完成通知，PLAY 从原播放头继续，CUT 清队列并让旧合成失效。同步处理原生 32.5 秒和[页面](../../../android/standalone.inc.html) 35 秒超时，打断后不得补记完整送达。
2. [AndroidTrial](../../../android/src/AndroidTrial.java) 为普通回复绑定唯一音轨。宿主须在已有录音权限、本次明确同意、前台和隔离输出都成立时才进入。入口仅接受有线或 USB 耳机。宿主提供跨线程有效状态，换路、撤权、后台、换片、结束或切回手动时立即 `close()`。在同一个 `Speech.capture` 队列执行一次 `capture()`，待旧录音释放再交给手动输入。不开第二路录音，不改音频焦点，不注册手柄按键。
3. [PcmBridge](../../../android/src/PcmBridge.java) 复用 [DuplexGuard](../../../android/src/DuplexGuard.java)，保留 960 毫秒开头，单段限制 12 秒，环形缓冲 416,000 字节。原回放保留 ORIGINAL。适配器要求宿主显式选择策略，可传入 `PcmBridge.Policy.REVIEW`。短声只在停顿后交给 [PocketVoice](../../../android/src/PocketVoice.java) 做一次本机复核，400 毫秒内完整命中才停止，超时或繁忙就恢复。每个宿主共用一个 LocalAsr，没有排队槽。在途原生解码可能继续，返回时清空音频并检查会话。长句草稿仅供本地确认。[LiveDraft.finish](../../../android/src/LiveDraft.java) 超时可能返回部分识别，不能用它单独裁定“停”和“别停”。
4. 接入前仍需实测权限弹窗、拔耳机、上屏对白、失去焦点、手柄输入、音频回声和持续耗电。主机要监控路由，实际录音的 30 秒检查发生在两次读取之间，阻塞读取需由宿主主动停止。当前适配器还依赖宿主处理播放器结束和草稿交接。已有桌面实验无法区分无参考的上屏对白和玩家，外放保留按键说话。

### 暂缓期间的耳机拔插

Android 的 [AudioTrack.getRoutedDevice()](https://developer.android.com/reference/android/media/AudioTrack#getRoutedDevice()) 仅在音轨正在播放时有效，暂停后会返回空值。首播时应记录实际输出设备 ID。宿主应提前向 [AudioManager](https://developer.android.com/reference/android/media/AudioManager#registerAudioDeviceCallback(android.media.AudioDeviceCallback,%20android.os.Handler)) 注册插拔监听，暂停时继续监听。[onAudioDevicesRemoved](https://developer.android.com/reference/android/media/AudioDeviceCallback#onAudioDevicesRemoved(android.media.AudioDeviceInfo%5B%5D)) 收到原设备移除事件后立即撤销本轮资格并关闭收音，禁止旧回调恢复外放。重新插入需重新确认。退出时注销监听。

插拔事件只能证明设备是否连接。发生其他路由变化、监听失效或输出不确定时也应结束试用，恢复播放后重新核对实际输出。[独立耳机实验](../android-lab/LabSession.java)已接入系统回调，硬件拔插仍需验证。

## 有线实时聊天

实时模式沿用 EARLY_ACK 的本地识别，播放端移植 [OpenSkydive 的短附和窗口与压音](https://github.com/ThinkFlowLab/openSkydive/blob/e5a5ddf33499aec9885e6b051786c23e87346106/bridge/openskydive_bridge/voice_overlap.py#L11-L25)及 [Overlap.playback 的两档增益](https://github.com/ThinkFlowLab/openSkydive/blob/e5a5ddf33499aec9885e6b051786c23e87346106/bridge/openskydive_bridge/voice_overlap.py#L75-L94)。起声时，新写入的声音先降到 1/64，初步识别到附和后改为 1/8，确认后恢复。单块 20 毫秒，最多排队四块。口型和字幕照常跟随播放头。发声跨度达到 600 毫秒后再暂停。短命令也可以直接切断。关闭实时聊天或拔下耳机会撤销本轮录音。

桌面 Silero 和 SenseVoice 在同一批 108 条合成语音上对比。42 条短附和中，暂停从 36 次降到 3 次。66 条希望续播的样本均未误切，42 条停止指令和追问都切断。6 条单字没有达到能量参考起点，另有 2 条有起点却未触发。余下 100 条从起声到下发压音的中位数是 80 毫秒，P95 是 161 毫秒。短附和从压音到恢复原音的中位数是 1170 毫秒，期间的台词仍可能听不清。实际切断的中位数仍是 2110 毫秒。这里按虚拟播放时钟计时，未计入耳机缓冲。切断成功也不能证明听写正确。

### 实时模式的静音等待

参考 OpenSkydive [按停顿收句和保留续句窗口](https://github.com/ThinkFlowLab/openSkydive/blob/e5a5ddf33499aec9885e6b051786c23e87346106/bridge/openskydive_bridge/speech_detect.py#L81-L145)。有线实时压音成功后，500 毫秒对齐到 Silero 的 512 毫秒。不到 600 毫秒的短声或已识别的附和多等到 640 毫秒，初判仍在执行时保留 704 毫秒。提前交给识别器的片段补等长静音，沿用原来的超时截止点。

重新合成同一组 108 条并固定波形。另测 24 条“好 / 好的”停顿 260、380、500、560 毫秒后追问的合成语音。两版的 185 次识别输入逐字节一致，共享本地转写和耗时。下表仅比较本轮配对回放，时间为虚拟时钟中位数。

| 项目 | 原有实时模式 | 调整后 |
| --- | ---: | ---: |
| 起声到切断 | 2300 ms | 2130 ms |
| 压音到恢复 | 1330 ms | 1260 ms |
| 短附和压音到恢复 | 1210 ms | 1140 ms |
| 正确打断 / 误切 | 42/42 · 0/66 | 42/42 · 0/66 |
| 停顿后接住追问 | 23/24 | 24/24 |

9 条缺少起声参考，另有 1 条有起声但未触发。压音到恢复只统计有起声参考且确实压音和恢复的样本。上轮 2110 毫秒与本轮使用不同合成波形及解码耗时。真人耳机延迟仍需实测。

## 离线复现

在仓库根目录运行。基础测试只需要 JDK 17 或更高版本。可选 Android 检查使用本地 SDK 和[语音包](../../../docs/android.md)，将实验适配器同应用源码一起编译并用 D8 生成最低 API 28 的临时 DEX。桌面 Silero 需要 `ORT_JAR`、`SPEECH` 以及含标准 44 字节 WAV 头的合成 `r*-104.wav`。可用 `ORT_JAVA` 指定与本机 ONNX Runtime 兼容的 Java 程序。

```sh
python experiments/duplex/bridge/run.py
python experiments/duplex/bridge/run.py --voice-pack /path/to/pack --synth /path/to/synthetic/wav
```

以下命令需要相同的桌面 ONNX Runtime、Python 的 numpy、sherpa-onnx 及含 suxin、sense 的本地语音包。全部语音由 AISHELL-3 在内存中新生成，报告只写合成文本和计时。每次指定新的输出文件。

```sh
python -B experiments/duplex/bridge/recognize.py /path/to/pack/speech commands.json
python -B experiments/duplex/bridge/recognize.py /path/to/pack/speech sustained.json --sustained
python -B experiments/duplex/bridge/recognize.py /path/to/pack/speech paired.json --compare
python -B experiments/duplex/bridge/recognize.py /path/to/pack/speech challenge.json --challenge
python -B experiments/duplex/bridge/recognize.py /path/to/pack/speech holdout.json --holdout
python -B experiments/duplex/bridge/recognize.py /path/to/pack/speech conversation.json --conversation
python -B experiments/duplex/bridge/recognize.py /path/to/pack/speech early.json --early
python -B experiments/duplex/bridge/recognize.py /path/to/pack/speech live.json --live
```
