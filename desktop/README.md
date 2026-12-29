# JIngy 桌面版

聊天时按 Enter 发送，Shift + Enter 换行，Esc 停下。左上角切换游戏，每个游戏分别保留草稿和对话，记录可回看最近 50 轮。点一下「分享画面」选窗口，发送时才会带上一张最长边 720 像素的 JPEG。发完可以继续打字，切换游戏会结束分享。

桌面版支持文字、立绘、表情和可选的本地朗读。小鲸能按需检索公开攻略、读取网页、记笔记和回忆本局对话。查资料时，她可以把先查到的结果发到对白框，确认显示后的最终答复才会进入对话记录。自动陪看仍在掌机端。关闭窗口会结束这次连接。重新打开请再次运行启动器。

## 启动

在仓库根目录，用 Python 3.10 以上和 JDK 17 以上。把 `JSON_JAR` 指向 [org.json 20240303](https://repo.maven.apache.org/maven2/org/json/json/20240303/json-20240303.jar)，启动器核验文件摘要。需要安装 Edge、Chrome 或 Chromium，必要时用 `--browser` 指定程序路径。

```powershell
$env:JSON_JAR = 'E:\tools\json-20240303.jar'
python -B desktop/launch.py --data E:\JIngyData
```

在终端的隐藏输入框中填入 Command Code 密钥，或用凭据管理器通过 `--key-stdin` 发送一行。用 `--preview` 可以离线试穿装扮。请选自己有权限的本地资料目录，放在仓库外，避开共享和同步文件夹。

## 本地朗读

默认静音。已有可信的 Hojo 104 语音包时，启动时加 `--voice-dir` 并指定包目录。点开扬声器后，下一次提问会在等待回复时加载本地语音模型。按 Esc、发下一条或切换游戏会停下。关掉扬声器或隐藏页面会释放语音进程，回来后需再点开扬声器。语音不可用时仍可看文字。

此目录需包含以下文件。启动器核对模型和 ONNX Runtime 的 SHA-256。专用 JRE 会在本机执行，请只使用自己核实过的运行环境。

```text
jre/bin/java.exe
onnxruntime-1.32.0.jar
models/voice.bin
models/vocab.txt
models/lm.onnx
models/fine.onnx
models/decoder.onnx
```

语音包单独保存在本机。专用 JRE 需支持 Java 17 以上和本机的 ONNX Runtime。Windows 上已验证包含 java.base、java.logging、java.management 和 jdk.unsupported 的精简运行时。编译时从共享的 HojoVoice 临时副本移除 Android 资源适配器，桌面端不需要 Android SDK。

开启后只朗读本窗口刚确认显示的答复，每条一次，最长 90 个 UTF-16 单元。历史和重播只做文字演出。独立进程沿用掌机的 Hojo 104 声线和语气曲线，按实际采样率向本机窗口提供单声道音频。朗读不需要麦克风，音频只在内存中传递。

## 资料与测试

桌面程序复用掌机的 PocketAgent、[AIRI 会话和工具](../android/airi/README.md)、剧情记忆、图像处理和演出。浏览器连接到本机临时端口，凭据由 Java 端持有。提问、选中的上下文和发送时附带的图片交给模型服务。检索时，搜索词交给搜索服务，网页由本机读取。确认显示后的对话和画面文字摘要留在资料目录的 `private` 下，原始截图不写入对话记录。请把本地记录当作私人资料保管。

离线检查还需要 JDK 21 以上、Node 和带 Chromium 的 Playwright，可用 `PW` 指向已安装的 Playwright 模块。检查使用临时资料目录，覆盖取消、切换、重开、AIRI、窗口权限和试穿模式。

```powershell
python -B desktop/tests/window.py
node desktop/tests/stage.cjs
```

用 `python -B desktop/tests/voice.py` 检查静音、票据和语音进程启动失败时的文字回退。加上同一组 `--voice-dir` 参数可用正式模型检查并行预热、流式合成、停止、换游戏、关声后清理和进程退出。测试使用合成对白及本机回环，不播放或保存音频。
