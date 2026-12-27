# 在 Android 上运行 JIngy 小鲸

从仓库根目录执行 `python -B android/build.py`，默认生成 `build/android/JIngy-text-unsigned.apk`。文字版支持键盘、字幕演出、读屏和对话记录，无需录音权限或语音文件。安装前请用自己的签名证书签名。

普通构建已经包含 [AIRI 会话核心](../android/airi/README.md)。自动看屏只使用游戏内容和小鲸近期的主动发言。说「我想安静一会儿」可以暂停主动接话，下一次提问时恢复。

## 构建环境

准备 Python 3.10 及以上版本、JDK 17 或更高版本、Android SDK Platform 35 和 Build Tools 35.0.0。构建脚本只用 Python 标准库。构建临时文件和输出位于仓库内的 `build/android/`。

| 环境变量 | 指向的位置 |
| --- | --- |
| `JAVA_HOME` | JDK 根目录，包含 `bin/java` 和 `bin/javac` |
| `ANDROID_HOME` | Android SDK 根目录，也可用 `ANDROID_SDK_ROOT` |
| `ANDROID_BUILD_TOOLS` | 可选，默认使用 `35.0.0` |

路径请用绝对路径。若使用 SDK 命令行工具，可以先安装所需组件。

```sh
sdkmanager "platforms;android-35" "build-tools;35.0.0" "platform-tools"
python -B android/build.py
```

脚本会检查 ZIP 完整性和 APK 对齐。社区版的应用 ID 是 `cn.xiaojing.open`。Java 类继续使用 `cn.xiaojing.duo` 命名空间。与其他应用 ID 的版本并存时，密钥、草稿、对话记录和无障碍授权各自独立。

## 签名和安装

请将 JDK 的 `bin`、SDK 的 `build-tools/35.0.0` 和 `platform-tools` 加到 PATH。以下命令使用仓库外的 `../xiaojing-local.p12`。初次创建时按提示输入口令，妥善保存证书和口令。已有签名证书时跳过第一条命令，改用自己的路径和别名。升级需使用原证书。

```sh
keytool -genkeypair -keystore ../xiaojing-local.p12 -storetype PKCS12 -alias xiaojing -keyalg RSA -keysize 3072 -validity 10000 -dname "CN=Xiaojing Local"
apksigner sign --ks ../xiaojing-local.p12 --ks-key-alias xiaojing --out build/android/JIngy.apk build/android/JIngy-text-unsigned.apk
apksigner verify --verbose build/android/JIngy.apk
adb devices
adb install -r build/android/JIngy.apk
```

同时连接多台设备时，用 `adb -s 设备序列号 install -r build/android/JIngy.apk` 指定目标。文字版和语音版共用一个应用 ID，安装另一种构建会更新当前版本。

## 第一次使用

1. 点「＋」→「偏好设置」→「设置密钥」，在设备上输入自己的 Command Code Provider API 密钥。旧供应商的密钥不会迁移。问答、相关记忆和授权共享的游戏画面会发送给 Command Code 的 DeepSeek V4.1 Flash。模型对话需要联网。演出预览可以离线播放。
2. 将游戏放在上屏，点小鲸左上角的标题填写游戏名。支持双屏的 Retroid Pocket Duo 会尝试将小鲸开在下屏。
3. 读屏需要 Android 14 或更新版本。点「看上屏」，选择「单个应用」并选中游戏。如果系统只允许共享整个屏幕，请取消。RP Duo 上的 PPSSPP 或 PPSSPP Gold 还可以在系统无障碍设置里开启「JIngy 小鲸 · 社区版游戏伴读」，再回到小鲸选择看屏方式。
4. 在「偏好设置」中选「一起聊」「只做表情」或「等我问」。前两种模式会把选中的游戏画面发给模型。「等我问」平时在本机保留画面，提问时仍可能发送相关截图。切到私人信息前先停止看屏。

## 可选的离线语音版

语音版在 ARM64 设备上本地听写和合成语音，模型对话仍要联网。需自行准备与代码匹配且有权使用的运行库、模型和试听样本。仓库不提供语音包。缺少文件时构建脚本会列出缺项。

将文件放在仓库外的目录，例如 `../voice-pack/`，再执行以下命令。

```sh
python -B android/build.py --voice-pack ../voice-pack
```

签名时把输入文件换成 `build/android/JIngy-voice-unsigned.apk`。语音目录中的文件会打入该 APK。分享前请核对各模型和音色的授权。

| 语音目录下的路径 | 所需内容 |
| --- | --- |
| `sherpa-onnx.aar` | sherpa-onnx 静态链接 ONNX Runtime 的 Android AAR，构建验证使用 1.13.8 |
| `onnxruntime-android.aar` | ONNX Runtime Android AAR，构建验证使用 1.32.0 |
| `kotlin-stdlib.jar` | 与 sherpa-onnx 兼容的 Kotlin 标准库，验证使用 1.9 系列 |
| `speech/sense/` | SenseVoice 中文识别的 `model.int8.onnx`、`tokens.txt`，以及 `silero_vad_16k_op15.onnx` |
| `speech/stream/` | 中文 Zipformer2 CTC 流式识别的 `model.int8.onnx`、`tokens.txt` |
| `speech/suxin/` | `suxin.onnx`、`aishell3.onnx`、`lexicon.txt`、`tokens.txt`、`phone.fst`、`date.fst`、`number.fst`、`hojo_zh_f_01.bin` 和六个试听样本 |
| `speech/hojo/` | Hojo-TTS-Light-40M-V2 的兼容导出文件 `lm.onnx`、`fine.onnx`、`decoder.onnx`、`vocab.txt`、`voice.bin` |

两份 AAR 都要有 `classes.jar` 和 `jni/arm64-v8a/` 下对应的动态库。脚本按 [voice_assets.py](../android/voice_assets.py) 的文件清单打包。可随包放入 `speech/NOTICE.txt` 和 `speech/suxin/` 下的 `LICENSE`、`AISHELL3_MODEL_CARD`、`HOJO_MODEL_CARD`。

两个 VITS 音库共用拼音词典。AISHELL3 要支持说话人编号 52、98、166 和 22,050 Hz 输出。Hojo 需要与 [HojoVoice.java](../android/src/HojoVoice.java) 一致的张量接口和二进制布局。第二套音色 `hojo_zh_f_01.bin` 依次存放 16 × 512 和 192 个小端 float32。脚本接收已经转换好的文件，不负责从训练权重导出。

设备上可选灵动、贴耳、清音、轻快。贴耳使用灵动的离线音色，分句时调整语调和停顿。旧音色的偏好会保留，直到主动换声。合成与盲听方法见[声音对照](../tests/voice/README.md)。

试听样本使用 `preview-102.bin`、`preview-104.bin`、`preview-105.bin`、`preview-106.bin`、`preview-107.bin`、`preview-108.bin`。每份文件以两个大端 int32 记录采样率和样本数，随后是单声道大端 float32。采样率为 16,000 至 48,000 Hz，时长最多 5 秒。
