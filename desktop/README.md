# JIngy 桌面版

聊天时按 Enter 发送，Shift + Enter 换行，Esc 停下。左上角切换游戏，每个游戏分别保留草稿和对话，记录可回看最近 50 轮。点一下「分享画面」选窗口，发送时才会带上一张最长边 720 像素的 JPEG。发完可以继续打字，切换游戏会结束分享。

当前桌面版使用文字、立绘和表情演出，语音、自动陪看和攻略检索仍在掌机端。关闭这扇窗口会结束这次连接。重新打开请再次运行启动器。

## 启动

在仓库根目录，用 Python 3.10 以上和 JDK 17 以上。把 `JSON_JAR` 指向 [org.json 20240303](https://repo.maven.apache.org/maven2/org/json/json/20240303/json-20240303.jar)，启动器核验文件摘要。需要安装 Edge、Chrome 或 Chromium，必要时用 `--browser` 指定程序路径。

```powershell
$env:JSON_JAR = 'E:\tools\json-20240303.jar'
python -B desktop/launch.py --data E:\JIngyData
```

在终端的隐藏输入框中填入 Command Code 密钥，或用凭据管理器通过 `--key-stdin` 发送一行。用 `--preview` 可以离线试穿装扮。请选自己有权限的本地资料目录，放在仓库外，避开共享和同步文件夹。

## 资料与测试

桌面程序复用掌机的 PocketAgent、AIRI 会话、剧情记忆、图像处理和演出。浏览器连接到本机临时端口，凭据由 Java 端持有。提问、选中的上下文和发送时附带的图片交给模型服务。确认显示后的对话和画面文字摘要留在资料目录的 `private` 下，原始截图不写入对话记录。请把本地记录当作私人资料保管。

离线检查还需要 JDK 21 以上、Node 和带 Chromium 的 Playwright，可用 `PW` 指向已安装的 Playwright 模块。检查使用临时资料目录，覆盖取消、切换、重开、AIRI、窗口权限和试穿模式。

```powershell
python -B desktop/tests/window.py
node desktop/tests/stage.cjs
```
