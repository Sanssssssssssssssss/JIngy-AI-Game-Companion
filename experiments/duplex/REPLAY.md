# 连续回放与打断

桌面原型只读本地 WAV 和模型。它把授权窗口内的每一帧直接交给本地接收器，包括双方同时说话和停顿。语音检测控制播放队列。程序没有麦克风、扬声器设备或网络接口。页面播放已生成的录音。

## 听四组对照

在仓库根目录运行。依赖与[原探针](README.md)相同，使用至少三对合成语音和一个尚不存在的输出目录。

```sh
python experiments/duplex/replay_demo.py /path/to/speech/sense/silero_vad_16k_op15.onnx /path/to/synth /path/to/demo
```

打开输出目录下的 `index.html`。先听“上屏有参考”，点击“暂缓”或“人声打断”跳到事件前半秒。切换到“上屏无参考”会在同一时间暂停，点播放即可对照。

| 本次 48 秒回放 | 暂缓 | 恢复 | 人声取消 | 按键取消 | 拒收旧帧 | 实收 PCM 帧 |
| --- | --- | --- | --- | --- | --- | --- |
| 耳机 | 8 | 3 | 3 | 3 | 9 | 2074 |
| 双路径外放 | 8 | 3 | 3 | 3 | 9 | 2074 |
| 上屏有参考 | 8 | 3 | 3 | 3 | 9 | 2074 |
| 上屏无参考 | 0 | 0 | 0 | 3 | 9 | 150 |

使用 24 对合成音生成 4 条连续回放，逐帧核对 9600 帧。上屏有参考时，1.36 秒暂缓，2.02 秒从原位置恢复。3.98 秒再次暂缓，4.58 秒丢弃 10 帧，4.64 秒拒收旧回调。另两次暂缓分别被撤权和按键取消终止。无上屏参考时只在两次按键期间接收，共 3 秒，自动插话也随之停用。

## 换成自制音轨

输入为单声道或立体声 PCM16 WAV。近端轨只放玩家，回复轨只放小鲸。可选上屏轨只放背景对白。程序把实际播放的声音混入模拟麦克风，两路反射延迟约 45 和 89 毫秒。三轨分别按需读取，播放暂停时只有回复轨停在原位置。

```sh
python experiments/duplex/replay.py /path/to/silero_vad_16k_op15.onnx near.wav reply.wav timeline.json /path/to/new-run --screen screen.wav --route reference --render
```

默认 `speaker` 外放。有上屏音轨时需明确选择 `reference` 提供这条轨的同步副本，或选 `headphones` 模拟隔离，才允许试用。可选 `--commands /path/to/speech` 用本地 Zipformer 复核短声，详见[短命令实测](RESULTS.md)。

时间线按 20 毫秒对齐，同一时刻依照数组顺序执行。完整示例在生成的 `timeline.json`。

```json
{
  "durationMs": 10000,
  "events": [
    {"ms": 0, "action": "grant"},
    {"ms": 0, "action": "trial", "consent": true},
    {"ms": 0, "action": "play", "offsetMs": 0},
    {"ms": 2400, "action": "cancel"},
    {"ms": 3000, "action": "daily"},
    {"ms": 3600, "action": "press"},
    {"ms": 4500, "action": "release"},
    {"ms": 5200, "action": "trial", "consent": true},
    {"ms": 5200, "action": "play"},
    {"ms": 8000, "action": "revoke"}
  ]
}
```

`grant` 仅模拟授权。`trial` 还要求本次明确同意。`cancel` 清空播放，保留接收。`daily` 退出试用，`press` 与 `release` 控制手动接收。`revoke` 立即清队列并拒收后续输入，重新授权后需再次进入。

`events.json` 记录时间戳和播放编号。`frames.csv` 记录每帧模式、收包字节、原始帧序号和队列长度。16 kHz 单声道 PCM16 每帧 640 字节。仅加 `--render` 时另存 `speaker.wav` 与 `received.wav`，未接收区间补零以对齐时间。合成演示另生成合听文件。

回放使用虚拟时钟和固定房间模型。迟到回调由脚本注入，授权由时间线控制。没有验证系统权限、硬件回声消除、远端语音服务或实时网络时延。
