# 离线声音基准

「灵动」104 和「贴耳」109 使用同一次 Hojo 合成。贴耳模式按声音里的停顿调整语速、音高和音量。一句话最多重新起势三次，后两次需要更长的停顿，重音也轻一些。三字以内的短语和讲解在两种模式下保持一致。

[基础语料](lines.tsv) 有七类情绪和一组短语。[连续对话](turns.tsv) 增加应声、吐槽、回顾和接梗。每类前 3 句用来调试，后 3 句用来复测。用过的失败案例保留作回归，检验泛化时另选新题。公开测试只收合成对白。

## 运行

常规的 `python scripts/check.py` 会检查各情绪的分块连续性、延迟重音、断句和对照样本。完整合成还需要 JDK 17 或以上、Android SDK 的 android.jar、桌面版 ONNX Runtime Java 包、含 Hojo 与 SenseVoice 的[语音包](../../docs/android.md)以及安装了 numpy 和 sherpa-onnx 的 Python 环境。

在项目根目录使用 PowerShell，把 `ANDROID_JAR` 和 `ORT_JAR` 指向这两个 jar，把 `SPEECH` 指向含 hojo 和 sense 的目录。为 `VOICE_OUT` 选一个新的本地输出目录。样本音频和模型留在本地。

```powershell
$classes = Join-Path $env:VOICE_OUT "classes"
New-Item -ItemType Directory -Force -Path $classes | Out-Null
$cp = "$classes;$env:ANDROID_JAR;$env:ORT_JAR"
javac -encoding UTF-8 -cp $cp -d $classes android/src/HojoVoice.java android/src/VoiceCurve.java tests/voice/VoicePairs.java
java -cp $cp cn.xiaojing.duo.VoicePairs "$env:SPEECH/hojo" tests/voice/lines.tsv $env:VOICE_OUT
python -B tests/voice/score.py $env:VOICE_OUT "$env:SPEECH/sense"

$turns = Join-Path $env:VOICE_OUT "turns"
java -cp $cp cn.xiaojing.duo.VoicePairs "$env:SPEECH/hojo" tests/voice/turns.tsv $turns
python -B tests/voice/score.py $turns "$env:SPEECH/sense" --turns
```

## 长句和打断

在前面的 PowerShell 会话中运行。语音包的 `sherpa-onnx.aar` 和 `kotlin-stdlib.jar` 与 `speech` 目录同级。第二个音色文件用于在清音长句的第二段打断，紧接着比对灵动的每块音频是否与原先一致。测试在内存中进行。

```powershell
$pack = Split-Path $env:SPEECH -Parent
python -B -c "import zipfile,sys; zipfile.ZipFile(sys.argv[1]).extract('classes.jar',sys.argv[2])" "$pack/sherpa-onnx.aar" $classes
$deps = "$cp;$classes/classes.jar;$pack/kotlin-stdlib.jar"
$sources = (Get-ChildItem android/src/*.java).FullName
javac --release 8 -encoding UTF-8 -cp $deps -d $classes $sources
javac --release 17 -encoding UTF-8 -cp $deps -d $classes tests/voice/StreamCheck.java
java -ea -cp $deps cn.xiaojing.duo.StreamCheck "$env:SPEECH/hojo" "$env:SPEECH/suxin/hojo_zh_f_01.bin"
```

## 读结果

`audio/` 中每个编号有两条 WAV。`bench.tsv` 依次记录编号、情绪、原文、首个解码块的毫秒数，以及两种曲线各自消耗的微秒数。`results.json` 包含逐句听写、字符编辑距离、响度、活动区间和总时长。首块时间从开始合成计到收到首块 PCM，排除模型加载、对话推理和实际扬声器启动。

测试在出现削波、静音、对照组变声、活动区间偏差大于 5% 或某组少于三句时失败。活动区间按首末幅度超过 0.012 的样本计时，同时保留总时长，便于发现首尾静音变化。自动听写按字母和数字字符计算编辑距离，保留汉字。亲近感、懂梗和自然度请通过隐去版本的成对试听判断，单看编辑距离无法判定偏好。
