# 双工插话实验 · 2026 年 12 月 28 日

建议只在耳机等隔离环境试用，保留屏上立即停止。单独说“暂停”两种识别器均命中 6/6，单字“停”均漏掉 6/6。无参考对白与同音量的玩家在 24 组中产生完全相同的暂缓、取消和收包记录。外放时退回按键会同时放弃自动接话。

## 回声和开头

[EchoFilter](echo.py) 每次接收 20 毫秒的麦克风与实际播放帧，只在过去 20 至 100 毫秒中搜索延迟。参考[正交匹配追踪](https://scikit-learn.org/stable/modules/linear_model.html#orthogonal-matching-pursuit-omp)，用预加重信号找延迟，原信号联合估计两路增益，疑似两人同时说话时保留旧估计。每次换路重新创建实例。

| 合成场景，每组 24 次 | 旧方案 | 联合估计 |
| --- | --- | --- |
| 稳定双路径，无玩家 | 误暂停 11 | 误暂停 0 |
| 噪声、极性变化，延迟和音量每 740 毫秒切换 | 误暂停 17 | 误暂停 2 |
| 上一组再叠加非线性失真 | 误暂停 18 | 误暂停 6 |
| 稳定双路径加轻声插话 | 玩家开口前误暂停 7 | 提前 0，24 次均取消旧播放 |
| 变化路径加轻声插话 | 提前 14 | 提前 0，24 次均取消，两次丢开头 |
| 失真加轻声插话 | 提前 13 | 提前 2，另 22 次正常取消 |

纯回声误暂停均未永久取消。稳定轻声的暂缓中位 110 毫秒，P95 为 268 毫秒，取消中位 730 毫秒。单线程桌面模拟耗时为音轨的 0.83%。变化路径的暂缓 P95 为 487 毫秒。将本地回填从 320 调到 960 毫秒，最大遗漏从 540 降到 0 毫秒，24 组送到本地接收器的 PCM 从 2880 增至 3351.2 KiB。按时间戳覆盖开头不保证声音无失真。

## 短命令

使用已有 AISHELL-3 的三种音色、两档语速合成 78 条，3 条“嗯”未达到起音阈值，余下 75 条逐个重放四种方案。命令含停、暂停、等等、等一下、别说了。对照含附和、“听”“别停”“不要停”。达到时限直接取消，否则静音 500 毫秒后仅对短声本地解码，完整命中命令才取消。时限从首次暂缓计至最后一次有声判定。

| 方案 | 命令漏检 / 30 | 误取消 / 45 | 单次解码中位 / P95，毫秒 |
| --- | --- | --- | --- |
| 600 毫秒，短声恢复 | 19 | 8 | 无 |
| 600 毫秒，Zipformer | 9 | 8 | 61 / 72.8 |
| 1000 毫秒，Zipformer | 14 | 0 | 64.4 / 97.4 |
| 1000 毫秒，SenseVoice | 9 | 0 | 176.9 / 244.2 |

1000 毫秒策略的长句取消中位增到 1120 毫秒。命令命中时，虚拟时钟加本次解码的中位估算分别为 1210 和 1365 毫秒。两种模型本次加载约 2.23 和 3.11 秒，未计入单次解码。优先试用已预热的 Zipformer。这里按短句整段解码，接入设备时应在独立线程处理，再按会话和当前播放编号检查结果是否仍有效。

## 复现

使用 NumPy、ONNX Runtime、sherpa-onnx 和已有语音包。合成声可能随运行变化。各方案在同一次运行中共用音频。音频只在内存中处理。

```sh
python experiments/duplex/compare.py /path/to/speech/sense/silero_vad_16k_op15.onnx /path/to/synth > compare.json
python experiments/duplex/compare.py /path/to/speech/sense/silero_vad_16k_op15.onnx /path/to/synth --preroll > preroll.json
python experiments/duplex/commands.py /path/to/speech /path/to/synth > commands.json
javac -encoding UTF-8 -d build/duplex android/src/DuplexGuard.java experiments/duplex/GuardReplay.java
java -cp build/duplex cn.xiaojing.duo.GuardReplay
```

[DuplexGuard](../../android/src/DuplexGuard.java) 的 JVM 回放验证默认关闭、试用确认、失去隔离条件、手动按键和过期回调。宿主需在撤权、换路、换片和退出时调用 `stop()`。仅用模拟回调检查队列清空。麦克风、Android 播放、移动功耗和联网延迟仍待验证。[Android 回声消除](https://developer.android.com/reference/android/media/audiofx/AcousticEchoCanceler)须检查设备支持。[获取上屏播放音频](https://developer.android.com/media/platform/av-capture)还受用户授权和来源应用策略限制。
