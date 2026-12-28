# BiliDuo 联动

在 RP Duo 上屏打开视频，下屏的小鲸可以跟随片名、分集和播放进度。联动需要 Android 14 或更新版本，以及带「自动陪看」开关的 [JIngy Android 版](../../docs/android.md)。本目录只提供源码补丁、许可和构建说明。

联动版的包名为 `cn.xfangfang.biliduo.jingy`，与原版 `cn.xfangfang.biliduo` 分开安装，登录状态和设置各自保存。首次默认单上屏，后续沿用你选择的布局和手柄风格。联动版关闭了原版更新检查。

提交完整 BV 号（大写 BV 后接 10 位英文字母或数字），或在搜索历史、联想词和热搜中点选这样的编号，都能直接打开视频。其他关键词照常搜索。

## 选对小鲸版本

| 已安装的小鲸 | 构建 BiliDuo 时的参数 |
| --- | --- |
| 公开版 `cn.xiaojing.open` | `-PjingyTargetPackage=cn.xiaojing.open` |
| 私版 `cn.xiaojing.duo` | 默认值，可省略或指定 `-PjingyTargetPackage=cn.xiaojing.duo` |

一次构建只对接一个小鲸。该参数同时控制清单的 `<queries>`、定向广播和取帧请求的应用身份校验。两种构建共用联动版包名，切换目标时需重新构建并用同一签名更新。

## 应用补丁与构建

准备 Git、JDK 17 或 22、Android SDK Platform 35、Build Tools 35.0.0 和 Platform Tools，设置 `JAVA_HOME`、`ANDROID_HOME`。补丁使用 Gradle 8.9 和 Android Gradle Plugin 8.7.3。首次构建需要下载依赖。以下 PowerShell 命令从 JIngy 仓库根目录执行，使用新的同级源码目录。

```powershell
$base = 'bddd72050830c5c439299b1bd878a42e71a9dd4f'
$patch = (Resolve-Path ./integrations/biliduo/bili-duo-jingy.patch).Path
git clone --no-checkout https://github.com/0sour/bili-duo.git ../bili-duo-jingy-src
if ($LASTEXITCODE) { throw '请选择新的源码目录' }
Set-Location ../bili-duo-jingy-src
git switch --detach $base
if ($LASTEXITCODE) { throw '请核对上游提交' }
git apply --check --index --whitespace=error $patch
if ($LASTEXITCODE) { throw '补丁与当前源码不匹配' }
git apply --index --whitespace=error $patch
if ($LASTEXITCODE) { throw '补丁应用失败' }

# 公开版。私版将下一行的包名改为 cn.xiaojing.duo
$target = 'cn.xiaojing.open'
.\gradlew.bat :app:assembleDebug "-PjingyTargetPackage=$target" -PjingyApkOnly=true
if ($LASTEXITCODE) { throw '构建失败' }
```

`jingyApkOnly` 跳过上游对单元测试类路径的提前解析。执行上游单元测试时请省略。调试构建使用本地开发签名，请保留签名以便下次更新。

## 核验、安装和试播

继续在同一个 PowerShell 窗口操作。先核对签名、包名、目标小鲸和安装权限。

```powershell
$apk = (Resolve-Path ./app/build/outputs/apk/debug/app-debug.apk).Path
$tools = Join-Path $env:ANDROID_HOME 'build-tools/35.0.0'
$adb = Join-Path $env:ANDROID_HOME 'platform-tools/adb.exe'
& "$tools/apksigner.bat" verify --verbose --print-certs $apk
if ($LASTEXITCODE) { throw '签名验证失败' }
$info = & "$tools/aapt2.exe" dump badging $apk
$xml = & "$tools/aapt2.exe" dump xmltree $apk --file AndroidManifest.xml
if (!($info -match "^package: name='cn\.xfangfang\.biliduo\.jingy'")) { throw '联动版包名异常' }
if (!($xml -match [regex]::Escape('"' + $target + '"'))) { throw '目标小鲸未写入清单' }
if ($xml -match 'REQUEST_INSTALL_PACKAGES') { throw '存在意外的安装权限' }
& $adb devices
$serial = Read-Host '输入要安装的设备序列号'
& $adb -s $serial shell pm path $target
if ($LASTEXITCODE) { throw '请先安装匹配的小鲸版本' }
& $adb -s $serial install -r $apk
if ($LASTEXITCODE) { throw '安装失败，请核对设备和原有联动版签名' }
& $adb -s $serial shell pm path cn.xfangfang.biliduo.jingy
```

1. 上屏启动「BiliDuo 联动」。下屏打开小鲸的「＋ → 一起看」，开启「自动陪看」。先关闭「看画面」和「读弹幕和热评」。
2. 播放一段可公开讨论的普通点播视频，核对片名、分集和进度。暂停或拖动后，进度应跟着变化。切换分集，检查小鲸是否换到新的一集。
3. 需要看图时再开启「看画面」。用一段有明显颜色变化的自制视频提问。关掉自动陪看或让小鲸进入后台，应停止接收播放信息。

详见[双端验证步骤](CHECK.md)和[小鲸收到什么、会把什么发给模型](../../docs/watch-input.md)。

小鲸在前台开启「自动陪看」后向播放器订阅。播放信息在两个应用间本地传递。没有有效订阅时，播放器只通知小鲸已就绪，不附片名、进度和画面。联动不上时，请确认两端都已更新到支持订阅的版本，并核对上面选择的目标包名。

外放看视频时，主动开始听写会让当前视频暂时静音，画面继续播放。小鲸判断声音走耳机时，播放器照常出声。结束或取消听写、切换分段、退出播放或关闭联动，都会解除静音。听写中调整过播放器音量，就沿用新音量。系统和其他应用的音量不变。

听写期间，小鲸每秒向当前分段续订一次静音，播放器在播放状态有效时立即回传新的截止时间。若小鲸失联，播放器从最后一次有效请求起计，3.5 秒后自动解除静音。长句中途恢复出声时，请核对两端都已更新。

静音确认只表示播放器读回的音量为零。播放中会从这次确认的时间起给扬声器留出 160 毫秒，再开始收音。如果人声只出现在开头约三分之一秒内，听写结果需要手动确认。房间里其他设备的声音仍可能被话筒收进来。蓝牙音箱也可能被系统归为耳机。若小鲸未能确认本轮静音，先核对听写草稿再发送。

画面取自播放器的视频表面，不包含整屏、弹幕浮层或音轨。直播不接入，受保护的视频不取帧。小鲸在接话时可能把相关内容和获授权的画面、讨论发给 Command Code。只在可信设备上安装来源明确的两个应用。

取图成功时，播放器可以在 JPEG 回执中附两项 `Long`。发起本次 `PixelCopy` 前，`framePositionMs` 记录播放器的片内进度，`frameStampMs` 记录同一设备的 `SystemClock.elapsedRealtime()`，单位均为毫秒。它们给出采样时的播放头位置，精度受播放器与表面显示的时差影响。不要用回执到达时间推算画面，也不要把采样位置当作解码帧的精确 PTS。

暂停在开头时进度 0 有效。取图失败、进度异常或旧版播放器会省略这两个字段，接收方应兼容原有的 `cid` 和 `jpeg`。取图期间发生跳转、切换分段或撤销授权时，播放器会丢弃旧画面。

## 上游与许可

补丁基于 [0sour/bili-duo 的 bddd720](https://github.com/0sour/bili-duo/tree/bddd72050830c5c439299b1bd878a42e71a9dd4f)，版本 0.2.0-rc73。上游基座 [bilibili-pure-apk](https://github.com/yearzen1/bilibili-pure-apk) 版权归 2026 yearzen1 所有，采用 MIT，见 [LICENSE](LICENSE) 和 [NOTICE](NOTICE)。上游的 DanmakuFlameMaster 0.9.25 采用 Apache-2.0，见 [许可](danmaku/LICENSE) 和 [声明](danmaku/NOTICE)。

维护补丁时，在独立 BiliDuo 仓库提交联动改动后执行以下命令。按实际相对位置调整输出路径。提交前请在全新的上游检出中再次运行上面的补丁检查。

```powershell
git diff --binary --full-index --no-ext-diff --no-textconv --output=../ai-game-companion/integrations/biliduo/bili-duo-jingy.patch bddd72050830c5c439299b1bd878a42e71a9dd4f HEAD
```
