# 小鲸的双工语音

在[语音版的实时聊天入口](../../docs/android.md#实时聊天)切换。两种模式共用 AIRI 会话、记忆、工具和演出。实时模式复用现有的本机 VAD、流式听写、离线复核及播放通道，发送文字给模型。

有线插话移植了 [OpenSkydive 的 Overlap.playback 与 ACK_UNDER_S](https://github.com/ThinkFlowLab/openSkydive/blob/e5a5ddf33499aec9885e6b051786c23e87346106/bridge/openskydive_bridge/voice_overlap.py)。检测到人声时先把后续 PCM 降到 1/64，短附和期间回到 1/8，600 ms 窗口后交给原来的打断判定。系统媒体音量不变。Android 不运行上游 Python 服务。

### 调整通话

- [Listen](../../android/src/Listen.java) 采用上游[起声前保留一小段录音](https://github.com/ThinkFlowLab/openSkydive/blob/e5a5ddf33499aec9885e6b051786c23e87346106/bridge/openskydive_bridge/speech_detect.py)的办法。安静时只跑本地语音检测，复用同一个录音对象和缓冲区。起声后才给流式识别送入包含开头的语音。
- [VoicePause](../../android/src/VoicePause.java) 在两路识别一致时采用上游 500 ms 的停顿参数。复核结果提前到达时直接使用。出现续音、犹豫或听写分歧时保留原来的等待和留稿行为。
- [播放器](../../android/src/Speech.java) 合成首段时继续收音。发声前如果对方先开口，就让对方讲完。耳机下的压音与恢复由 [PcmBridge](../../android/src/PcmBridge.java) 管理。[对照实验](bridge/README.md)将首次压音和完整停播分开计时。
- 已授权的看屏在后台刷新本地缓存，当前问题仍使用开口当时的快照。AIRI 决定何时调用搜索与阅读，取消旧问题会释放等待中的会话线程。工具结果按原来的轮次交付。

`node tests/watchlistener/livechat.cjs` 用两种下屏尺寸回放静默、连续说话、合成期间补充、回执迟到及挂断。这里的原生桥由脚本模拟，实际收音和耳机路由仍需在设备上验证。`python tests/session/run.py --jvm` 覆盖连续两次打断工具后立即提问、切换存档与旧请求迟到。

## 直接跑 OpenSkydive

[对照脚本](openskydive_replay.py)从 [OpenSkydive 固定版本](https://github.com/ThinkFlowLab/openSkydive/tree/e5a5ddf33499aec9885e6b051786c23e87346106/bridge/openskydive_bridge)直接导入 `speech_detect`、`voice_overlap` 和 `voice_decide`。用 [commands.py](commands.py) 的报告和[合成通话](REPLAY.md)的输出目录复现。使用上游支持的 Python 环境，安装 NumPy、sherpa-onnx 和 onnxruntime。

```sh
PYTHONPATH=/path/to/openSkydive/bridge OPENSKYDIVE_VAD_MODEL=/path/to/sense/silero_vad_16k_op15.onnx \
  python experiments/duplex/openskydive_replay.py commands.json replay > compare.json
```

四组各 48 秒，按原始 20 毫秒帧送入检测器。只读取连续收音获准的区段，切换时重建检测器。耳机、外放和带参考的上屏混声每组检测到 8 次起声。耳机组 Floor 和 Confirm 首次报告距标记起点 40～60 毫秒，Silero 为 140～240 毫秒。没有上屏参考的那组未进入连续收音。起声时间不含识别和播放延迟。

对 75 条有声样本中两种识别器均有结果的 72 条分别调用上游 `possible_ack`，传入原报告的有效声段长度作为时长估计。下表统计被视为可能附和的条数，斜线前为叫停指令（越少越好），后为希望续播的话（越多越好）。

| 短声阈值 | 参考原文 | SenseVoice | 流式听写 |
| --- | --- | --- | --- |
| 600 毫秒（上游默认） | 7 / 30 | 13 / 32 | 8 / 14 |
| 500 毫秒 | 5 / 26 | 11 / 26 | 7 / 10 |
| 400 毫秒 | 1 / 23 | 7 / 23 | 3 / 8 |

每列分母分别是 30 条叫停和 42 条续播。只计候选，不代表实际恢复播放。两组的 `accounts_for` 均未标出过短听写。本批是短句，验证不了长句只听到开头的情形。缩短阈值会同时漏掉更多续播，本轮保留掌机原配置。

## 小鲸说到一半，玩家插话

RP Duo 在偏好设置里选「耳机插话」，小鲸说话时才打开收音。默认留稿。选「接着聊」会把本次明确的插话作为下一句语音提问。失焦或断开耳机会撤销自动发送。

沿用 OpenSkydive 在[插话时关联上一轮](https://github.com/ThinkFlowLab/openSkydive/blob/e5a5ddf33499aec9885e6b051786c23e87346106/bridge/openskydive_bridge/live_voice.py#L1959-L1973)和[交接声音与画面](https://github.com/ThinkFlowLab/openSkydive/blob/e5a5ddf33499aec9885e6b051786c23e87346106/bridge/openskydive_bridge/live_voice.py#L2221-L2245)的思路。掌机使用本地 PCM、Silero 与离线听写，云端收到的是文字和获准的画面。

[播放器](../../android/src/Interruption.java)在暂停时记下实际播放头，扣除静音探测和未播放的队列。[下屏](../../android/standalone.inc.html)按本句口型时间轴估算播到的字数。确认是追问后，[AIRI 的场景输入](../../android/src/PocketAgent.java)带上「插话时机」，供模型区分说出口的部分和可能提前看到的字幕。只传进度，字界为估计值。恢复播放、转为草稿、换视频和新问题都不会继承上一次暂停位置。

长句、短附和与干扰的[掌机实测](android-lab/README.md)使用合成输入。[主机回放](host/README.md)控制检测器、声卡与识别器的先后次序。[下屏回放](../../tests/duo-replay/README.md)检查接话和动作有没有互相干扰。

[插话时的画面](handoff/README.md)对照刚切镜、倒带、撤权和解码迟到，分别记录命中、错镜与缺图。

实验回答两个问题。小鲸说话时，玩家能多快插进来？上屏视频或小鲸自己的声音会不会让她反复停顿？

[双路径、短命令和切换实测](RESULTS.md)记录了新版原型。稳定双路径的误暂停由 11/24 降至 0/24。缺少上屏对白参考时，24/24 仍会误打断，外放建议回到按键说话。

[OpenSkydive 的实时语音说明](https://github.com/ThinkFlowLab/openSkydive/blob/main/docs/live-voice.md)介绍了连续传入 20 毫秒音频、本地检测语音、播放时允许插话，以及打断时丢弃旧音频的做法。这里用小鲸已有的 Silero 模型与合成音频验证本地链路。[Silero 的参考实现](https://github.com/snakers4/silero-vad/blob/master/src/silero_vad/utils_vad.py)说明了 16 kHz 输入的窗口与上下文。

[双路混声对照](RESULTS.md#上屏和小鲸同时播放)用同一批合成对白测量延迟漂移、误停和插话识别。需要两条数字参考音轨。

[四组音频回放](REPLAY.md)可以逐段对照扬声器声音、麦克风输入和打断时机。

## 复现

使用已有的 Python 3、NumPy 和 ONNX Runtime。准备至少三组自制合成语音，每组两种音色，文件命名为 `r1-104.wav`、`r1-109.wav` 等。输入为单声道 PCM16 WAV，建议用 16 kHz，其他采样率以线性插值重采样。

```sh
python experiments/duplex/probe.py /path/to/silero_vad_16k_op15.onnx /path/to/synth > result.json
```

脚本只读指定的合成素材和模型，不开启麦克风，不联网。换一条合成音轨模拟小鲸正在说话。每 20 毫秒输入 320 个采样，Silero 每次消费 512 个新采样并保留 64 个历史采样。检测到连续 64 毫秒语音时暂缓播放，补送之前 320 毫秒的 PCM，再把每帧交给本地二进制接收器。整个打断路径不依赖转写。

持续说话约 600 毫秒后清空播放队列，递增世代号，拒收旧回调。队列最多保留 400 毫秒。短声后静音达到 500 毫秒时恢复播放。这个短声策略仅用于对照，真实交互必须另行判断是“嗯”还是“停”。脚本断言暂停后扬声器静音、预留帧没有重复、取消后旧数据被拒绝。

## 如何看数据

| 字段 | 单位与含义 |
| --- | --- |
| holdMedian、holdP95 | 从干净输入首个 RMS 超过 0.01 的帧到暂缓播放的毫秒数 |
| cancelMedian | 从同一起点到旧音频失效的毫秒数 |
| lostOnsetMax | 回填后最多遗漏的开头毫秒数，只统计已送出的语音 |
| holds、cancels、resumed | 出现过相应事件的样本数。长句里也可能先短暂恢复再打断 |
| realtimeRatio | 桌面模拟计算耗时与音轨时长之比，含合成混音和调度 |
| pcmKiB | 本地接收器收到的 PCM 数据量，未经过网络 |

`echo`、`overlap` 与 `quiet` 使用已知 60 毫秒回声延迟。用 `wrong_delay` 故意将参考偏移一帧。带 `align_` 前缀的实验在已经播放的音频里搜索延迟，取相关性最高的一条路径。`two_paths` 增加第二条反射，`dual_` 再对残差搜索一次。`background` 在麦克风混入一段外部说话声，不向消回声模块提供这段参考。

## 产品约束

日常模式继续按键说话。实验入口应明确显示麦克风状态，先用耳机验证。切换模式、暂停、撤权或切视频时清空预留帧、VAD 状态和旧队列。真实扬声器环境需要系统回声消除，同时验证上屏音轨会不会被当成人声指令。这里的模拟仅检查本地时序，无法证明设备回声消除、说话人识别、实时语音模型或联网延迟。

## 连续看屏的调用预算

[读屏节奏对照](vision/README.md)使用三套策略重放 13 类画面。静态游戏菜单的读取从 318 次降至 207 次。对 28 条短字幕，降低采样率会让命中从 12 条降到 5 条，局部探测能保住 28 条，但读取从 133 次升到 636 次。完整截图比小图更贵，这几组也没有减少自动发给模型的候选数。主应用继续使用原来的节奏。


在仓库根目录运行以下命令。实验复用 Android 的 WatchClock，不需要联网或读取屏幕。

```sh
javac -encoding UTF-8 -d build/watch-cost android/src/WatchClock.java experiments/duplex/ScreenBudget.java
java -cp build/watch-cost cn.xiaojing.duo.ScreenBudget
```

每条时间线模拟 30 分钟，每 850 毫秒查看一次本地播放状态。无来源没有主动请求。只分享画面最多调度 21 次。弹幕每秒都有且已共享画面时最多调度 47 次。混合样本包含暂停、玩家接话和两次请求期间的回拉。两条迟到的回复都应失效。调度次数包含模型可能决定安静的轮次，不包含手动提问或公开讨论下载。此实验只能估算自动发往模型的画面数上限，无法衡量设备功耗、本地捕获次数或推理费用。

## 切换入口草案

建议放在「＋ → 陪伴方式」里。默认「日常」按键开麦，「SkyDive 试用」先选择耳机和音频输入，再单独确认常驻麦克风。下屏麦克风常亮，点一次即退回按键模式。画面共享单独选择。用同一段会话切换，模式切换取消在途音频，并等待旧流结束再开新流。上屏对白的误打断通过设备实测前，入口仅作设计参考。

[本地插话回放](bridge/README.md)比较误停、续播和识别结果。[独立 Android 实验](android-lab/README.md)提供按键与耳机插话两个入口。每次手动测试一轮，退出后停止收音。也可以构建无权限的静音回放包，在掌机上比较附和、停止和转话题的处理。
