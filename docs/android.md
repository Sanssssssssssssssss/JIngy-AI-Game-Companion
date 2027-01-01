# 在 Android 上运行 JIngy 小鲸

从仓库根目录执行 `python -B android/build.py`，默认生成 `build/android/JIngy-text-unsigned.apk`。文字版支持键盘、字幕演出、读屏和对话记录，无需录音权限或语音文件。安装前请用自己的签名证书签名。

普通构建已经包含 [AIRI 会话核心](../android/airi/README.md)。游戏、视频、语音和主动观察都进入同一个会话内核。主动观察默认不附带玩家私聊。小鲸可以自己选择上网搜索、读网页、查记忆、暂停插话或直接回答。默认搜索会把公开搜索词和检索目标发给 [Exa](https://exa.ai/docs/get-started/exa-mcp)，选用 Exa 读页时还会发送网址和定位词。直接读页会访问对应站点。要确定她保持安静，可直接选「等我问」。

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

1. 打开「＋ → 偏好设置 → 隐私与数据 → 对话服务」。默认账号使用自己的 Command Code Provider API 密钥调用 DeepSeek。演出预览可以离线播放。
2. 将游戏放在上屏，点小鲸左上角的标题填写游戏名。支持双屏的 Retroid Pocket Duo 会尝试将小鲸开在下屏。
3. 读屏需要 Android 14 或更新版本。点「看上屏」，选择「单个应用」并选中游戏。如果系统只允许共享整个屏幕，请取消。RP Duo 上的 PPSSPP 或 PPSSPP Gold 还可以在系统无障碍设置里开启「JIngy 小鲸 · 社区版游戏伴读」，再回到小鲸选择看屏方式。
4. 在「偏好设置」中选「一起聊」「只做表情」或「等我问」。前两种模式会把选中的游戏画面发给模型。「等我问」平时在本机保留画面，提问时仍可能发送相关截图。切到私人信息前先停止看屏。

## 实时聊天

离线语音版先点一次「说话」授权话筒，再从 **＋ → 偏好设置 → 实时聊天** 接通。挂断旁的绿点亮起后就能说话。小鲸回答完会继续听，等她回答时也可以补一句。点「挂断」回到日常。每次重开都要手动接通。

戴有线耳机时可以插话。外放时轮流说，上屏也在外放时请接有线耳机。换视频、切换游戏、离开下屏或拔下耳机会结束通话。听写有分歧时会留下草稿。

话筒在通话期间持续待命。语音在设备上识别，确认的文字会自动发送给所选对话服务。已开启看屏时，仍按原来的授权附带画面。请留意附近其他人的讲话也可能被识别。

## 从下屏开 PSP 游戏

先存好上屏进度。在 RP Duo 下屏点左上角游戏名 →「开 PSP」，从系统选择器挑一个本机的 ISO、CSO 或 PBP。小鲸用文件名建议游戏名。想接上以前的聊天，填当时用的名字，再点「上屏打开」。

上屏进入游戏后点「接着聊这局」，再按需开启看屏。若 PPSSPP 1.17 只回到菜单，从模拟器内退出程序，点下屏的「再打开」。关闭下屏确认页会保留原来的会话和草稿。已发出的启动请求会停止旧的看屏。

小鲸按 [PPSSPP 的 Android 接口](https://www.ppsspp.org/docs/reference/front-end-integration/) 把选中的单个文件临时授权给模拟器读取。文件地址留在 Android 端。直接在模拟器里换游戏时，有些版本只显示 PPSSPP，点「换游戏」可手动对齐记忆。

## 选择对话服务

内置服务和两种自选接口分别保存。密钥由 Android Keystore 保护。设为当前服务后，对话、相关记忆和允许共享的画面会发往这个地址。移除当前密钥后需要手动选择可用服务。

| 选项 | 填写内容 |
| --- | --- |
| 默认 · DeepSeek | 只填自己的密钥。内置地址和模型固定 |
| OpenAI 兼容 | HTTPS 地址、模型 ID 和该服务的密钥。使用 Chat Completions |
| Claude 兼容 | HTTPS 地址、模型 ID 和该服务的密钥。使用 Messages |

根地址或以 `/v1` 结尾的地址会自动补齐请求路径。也可以填包含 `/chat/completions` 或 `/messages` 的完整接口地址。更换地址时重新输入对应的密钥。自选服务需支持非流式 JSON 回答并回传模型名，想看画面还需要支持图片。不同服务的上下文、费用和图片处理方式取决于服务商。遇到短暂故障时，同一轮有一次自动补试机会，可能另计费。

内置服务没有密钥时也可选「USB 导入」。用可信电脑通过 USB 连接一台已授权调试的设备，将 adb 放入 PATH。在终端运行 `python -B scripts/import-usb.py`，依次输入掌机上的一次性配对码和密钥。两分钟内有效，关闭弹窗立即作废。用完可关闭 USB 调试。

## 翻对话和追番

在人物上向下滑或点「＋ → 对话记录」，先看最新 50 轮，继续往上翻能看更早的对话。按住顶部「对话记录」往上轻推即可收起。轻点一句就能引用，已有草稿时会先让你确认。这里只展示实际说过的话和朗读内容。诊断和导出在「偏好设置 → 隐私与数据 → 管理记录」里。

[联动版 BiliDuo](../integrations/biliduo/README.md)可以在上屏打开视频时自动同步。下屏点「＋ → 一起看」，分别选择要不要看画面、要不要看弹幕和热评。[了解送到模型的内容](watch-input.md)。

外放时，开麦会临时静音联动播放器，录完恢复。识别到耳机拔插、正在外放但无法确认静音，或播放器版本太旧时，「说完即发」可能改为先留稿。请核对后发送。普通游戏或别的播放器无法单独静音，外放时仍可能串音。

## 可选的离线语音版

语音版在 ARM64 设备上本地听写和合成语音，模型对话仍要联网。需自行准备与代码匹配且有权使用的运行库、模型和试听样本。仓库不提供语音包。缺少文件时构建脚本会列出缺项。

联动播放器时，按下话筒会同时请求播放器静音并开始收音。抢在静音前开口、小鲸听到两种相反的意思，或只听到一小截时，即使开着「即发」也会先让你确认。看清输入框里的字再发送。点「换这句」可以在两种听法间切换，只有开头几个字有差异时可以点「去掉它」或「加回来」。同一房间的其他人声仍可能被收进来。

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
