# SkyDive 离线插话实验

独立应用 `cn.xiaojing.skydive.lab`，支持 ARM64、Android 9 及以上。仅声明麦克风权限。界面和真实路由还需在设备上验收。实验包未签名。

## 使用

1. 连接有线耳机或系统标识为 USB 耳机的设备。点“授权麦克风”，授权后仍需手动开始。
2. “日常按键”按住说话，松开后在本页显示本机识别结果。最长 30 秒。没有绑定手柄按键。
3. “SkyDive 本地插话”点“测试一次”。本机合成一段示例，确认耳机输出后开麦。说“嗯”试短暂停顿与原地续播，说“暂停”试打断。播放结束或约 25 秒后结束本轮。
4. “停止测试”或“关闭实验”随时结束。失焦、切后台、耳机移除或收到系统切换外放预告也会结束。重新连接不会重启收音。

## 数据和边界

使用 [AndroidTrial](../bridge/AndroidTrial.java) 和 [PcmBridge](../bridge/PcmBridge.java) 的 CONFIRM 策略。复用 [PocketVoice](../../../android/src/PocketVoice.java)、[Listen](../../../android/src/Listen.java) 及语音包里的 Suxin、Silero 和 SenseVoice。实验版 [Recorder](Recorder.java) 仅使用麦克风。手动结果仅显示在当前页，插话结果仅用于本轮判断。录音和识别结果都不落盘。应用没有联网权限、后台服务或屏幕采集组件。

开始时用静音确认实际输出。[AudioTrack.getRoutedDevice](https://developer.android.com/reference/android/media/AudioTrack#getRoutedDevice()) 只在播放时有效。暂停期间持续监听[设备移除](https://developer.android.com/reference/android/media/AudioDeviceCallback#onAudioDevicesRemoved(android.media.AudioDeviceInfo%5B%5D))和[外放预告](https://developer.android.com/reference/android/media/AudioManager#ACTION_AUDIO_BECOMING_NOISY)，检查原设备 ID 是否仍在。续播后写入新采样前再核对实际输出。系统事件可能延迟，实机需检查拔插瞬间是否有声音漏出。撤销后会丢弃晚到的识别结果，进行中的本地模型计算可能稍后才退出。

[桌面实验](../bridge/README.md)中“不要停”曾被误听成“不要听”。单字“停”、长附和和背景对白仍可能误判。真人响应时间、权限弹窗、音频缓冲、锁屏、功耗和硬件路由没有实测。

## 构建

从仓库根目录使用已有 JDK 17 或以上、SDK 35、Build Tools 35.0.0 和[本地语音包](../../../docs/android.md)。设置 `JAVA_HOME`、`ANDROID_HOME` 和临时目录，指定新输出目录。

```sh
python -B experiments/duplex/android-lab/build.py --voice-pack /path/to/pack --output /path/to/new-directory
```

构建先运行 [DisconnectCheck](DisconnectCheck.java) 验证播放位置、撤销和过期回调，再检查最终包的清单、DEX 类定义、模型、ZIP 完整性和对齐。输出未签名 APK、`manifest.txt`、`badging.txt` 和 `dex.txt`。
