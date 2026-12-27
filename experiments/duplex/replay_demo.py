"""Render continuous synthetic calls and verify the actual PCM against playback events."""
import argparse
import csv
import json
from pathlib import Path
import wave

import numpy as np

from probe import FRAME, MS, RATE, clip
from replay import packet, replay

DURATION = 48000


def timeline():
    events = []

    def add(ms, *actions):
        for action in actions:
            if isinstance(action, int):
                event = dict(action="play", offsetMs=action)
            elif action == "trial":
                event = dict(action=action, consent=True)
            else:
                event = dict(action=action)
            events.append(dict(ms=ms, **event))

    add(0, "grant", "trial", 0)
    add(8800, 4000)
    add(10200, "cancel")
    add(10220, 6000)
    add(11200, "daily")
    add(11800, "press")
    add(13800, "release")
    add(14000, "trial", 8000)
    add(15480, "revoke")
    add(16100, "trial")
    add(16500, "press")
    add(17000, "grant")
    add(17200, "trial", 10000)
    add(25600, 14000)
    add(26400, "cancel")
    add(26420, 16000)
    add(31200, "daily")
    add(31600, "press")
    add(32600, "release")
    add(33200, "trial", 18000)
    add(41600, 22000)
    add(43200, "cancel")
    add(45000, "revoke")
    return dict(durationMs=DURATION, events=events)


def write(path, pcm, rate=RATE):
    with wave.open(str(path), "wb") as dst:
        dst.setparams((1 if pcm.ndim == 1 else 2, 2, rate, 0, "NONE", ""))
        dst.writeframes(packet(pcm))


def synthesize(root, out):
    pairs = [(clip(p), clip(p.with_name(p.name.replace("-104.wav", "-109.wav"))))
             for p in sorted(root.glob("r*-104.wav"))]
    if len(pairs) < 3:
        raise ValueError("Need at least three paired synthetic clips")
    samples = DURATION * RATE // 1000
    near = np.zeros((DURATION // MS, FRAME), np.float32)
    for onset, index, length in ((1200, 0, 280), (3800, 1, 3600), (12000, 2, 1800), (15200, 0, 280),
                                 (16000, 2, 1000), (20200, 3, 3600), (26000, 0, 280), (28600, 0, 280),
                                 (31700, 4, 880), (34200, 0, 280), (36200, 5, 3600), (45400, 2, 2000)):
        x = pairs[index % len(pairs)][0]
        first = np.flatnonzero(np.mean(x**2, axis=1) > .0001)[0]
        speech = x[first:first + length // MS] * .65
        near[onset // MS:onset // MS + len(speech)] = speech
    write(out / "near.wav", near.ravel())
    reply = np.resize(np.concatenate([p[1] for p in pairs]), samples)
    write(out / "reply.wav", reply)
    screen = np.resize(np.concatenate([p[0] for p in reversed(pairs)]), samples)
    # Test independent stereo downmix and a non-integral conversion ratio.
    stereo = np.interp(np.arange(samples * 22050 // RATE) * RATE / 22050, np.arange(samples), screen)
    write(out / "screen.wav", np.column_stack((stereo, .85 * stereo)), 22050)


def read_frames(path):
    with wave.open(str(path), "rb") as src:
        return np.frombuffer(src.readframes(src.getnframes()), "<i2").reshape(-1, FRAME)


def preview(out, report):
    speaker, receiver = [read_frames(out / name).astype(np.float32) / 32768
                         for name in ("speaker.wav", "received.wav")]
    write(out / "mix.wav", ((speaker + receiver) * .5).ravel())
    peaks = [np.rint(np.max(np.abs(x), axis=1) * 100).astype(int).tolist() for x in (speaker, receiver)]
    return dict(peaks=peaks, events=report["events"], duration=report["durationMs"])


PAGE = """<!doctype html>
<html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; media-src 'self' file:; script-src 'unsafe-inline'; style-src 'unsafe-inline'">
<title>小鲸 · 双工回放</title>
<style>
*{box-sizing:border-box}body{font:15px system-ui,sans-serif;background:#0b1929;color:#e4f3fb;margin:auto;max-width:900px;padding:4vw}
small,p{color:#9eb9ce}h1{font-size:26px;margin:12px 0}nav,header{display:flex;gap:6px;flex-wrap:wrap;align-items:center}
button{background:#1a3048;border:1px solid #28445d;border-radius:10px;padding:9px 12px;font:inherit;color:inherit;cursor:pointer}
button:hover{border-color:#65dcce}button[aria-pressed=true]{background:#79ecdc;color:#07252d}
section{background:#11253b;padding:16px;margin:16px 0;border-radius:17px}
header{justify-content:space-between}b{color:#78efdc}strong{color:#ffbb79}time{font-variant-numeric:tabular-nums}
canvas{display:block;width:100%;height:120px;cursor:pointer}audio{width:100%;margin-top:10px;height:38px}
#list{display:grid;gap:5px;grid-template-columns:repeat(auto-fit,minmax(155px,1fr))}#list button{text-align:left;font-size:14px}
#list button.active{border-color:#ffbb79}#list time{color:#90acbf;margin-right:8px}
</style>
<small>JIngy　/　离线语音实验</small><h1>听听小鲸在什么时候停下来</h1>
<p>合成录音，48 秒。切换场景对照同一段发言，点击波形或下方事件定位。仅播放本地文件。</p>
<nav id="routes"></nav>
<section><header><nav id="channels"></nav><time id="clock"></time></header>
<p><b>上轨　小鲸播放</b>　　 <strong>下轨　接收器</strong></p>
<canvas width="1600" height="240" aria-label="上下两路音频波形"></canvas>
<audio controls preload="metadata"></audio><p id="state"></p></section>
<small>事件定位　/　点击跳到事件前半秒</small><p id="list"></p>
<script>
const data=__DATA__, q=s=>document.querySelector(s), player=q('audio'), canvas=q('canvas'), ctx=canvas.getContext('2d');
const labels={hold:'暂缓',resume:'接着播放',play:'新回复',complete:'播完',rejected:'拒收旧帧'};
const modes={trial:'试用',daily:'日常',manual:'按键录入'};
const reasons={button:'按键取消',voice:'人声打断',daily:'切回日常',revoke:'撤权',no_screen_reference:'缺少参考',permission:'未授权'};
let route='screen', channel='mix', marks=[], last=-1;
const fmt=ms=>(ms/1000).toFixed(2)+'s';
function select(id, choices, value, set) {
  const target=q(id);
  for(const [key,title] of Object.entries(choices)) {
    const button=document.createElement('button'); button.textContent=title;
    button.setAttribute('aria-pressed',key===value);
    button.onclick=()=>{for(const b of target.children)b.setAttribute('aria-pressed',b===button);set(key);load()};
    target.appendChild(button);
  }
}
function label(e) {
  if(e.event==='mode')return modes[e.mode]+(e.reason==='no_screen_reference'?' · 缺参考':e.reason==='permission'?' · 未授权':'');
  if(e.event==='cancel')return reasons[e.reason]||'取消';
  return labels[e.event];
}
function load(){
  const pos=player.currentTime||0; player.pause(); player.src=route+'/'+channel+'.wav'; player.currentTime=pos;
  marks=data[route].events.filter(e=>label(e)&&e.reason!=='eof'); q('#list').replaceChildren(); last=-1;
  for(const e of marks){
    const b=document.createElement('button'), t=document.createElement('time');t.textContent=fmt(e.ms);
    b.append(t,label(e));b.onclick=()=>{player.currentTime=Math.max(0,e.ms/1000-.5);draw()}; q('#list').appendChild(b);
  }
  draw();
}
function draw(){
  const now=1000*player.currentTime, item=data[route];
  q('#clock').textContent=fmt(now)+' / '+fmt(item.duration);
  ctx.clearRect(0,0,1600,240);
  item.peaks.forEach((track,i)=>{
    ctx.fillStyle=i?'#ffbb79':'#78efdc';
    track.forEach((x,j)=>{const h=Math.max(1,Math.min(54,Math.sqrt(x)*6));ctx.fillRect(j*1600/track.length,60+120*i-h,1,h*2)});
  });
  ctx.fillStyle='#fff';ctx.fillRect(1600*now/item.duration,0,3,240);
  const index=marks.findLastIndex(e=>e.ms<=now);
  if(index!==last&&index>=0){
    if(last>=0)q('#list').children[last].classList.remove('active');
    q('#list').children[index].classList.add('active');last=index;
    const e=marks[index], mode=marks.slice(0,index+1).reverse().find(r=>r.event==='mode');
    let text=modes[mode.mode]+'　'+fmt(e.ms)+'　'+label(e);
    if(e.queued!=null)text+='，保留 '+e.queued+' 帧';
    if(e.discarded!=null)text+='，丢弃 '+e.discarded+' 帧';
    if(e.sourceMs!=null)text+='，音源位置 '+fmt(e.sourceMs);
    q('#state').textContent=text;
  }
}
canvas.onclick=e=>{player.currentTime=e.offsetX/canvas.clientWidth*data[route].duration/1000;draw()};
select('#routes',{headphones:'耳机',speaker:'双路径外放',screen:'上屏有参考',unreferenced:'上屏无参考'},route,v=>route=v);
select('#channels',{mix:'合听',speaker:'小鲸',received:'接收器'},channel,v=>channel=v);
player.ontimeupdate=player.onseeked=draw;load();
</script></html>"""


def verify(out, report, blocked):
    events = report["events"]
    with (out / "frames.csv").open(encoding="utf8") as f:
        rows = list(csv.DictReader(f))
    actual = read_frames(out / "speaker.wav")
    receiver = read_frames(out / "received.wav")
    original = read_frames(out.parent / "reply.wav")
    near = read_frames(out.parent / "near.wav")
    assert len(rows) == len(actual) == len(receiver) == DURATION // MS
    positions = {e["reply"]: e["sourceMs"] // MS for e in events if e["event"] == "play"}
    cancelled = {e["reply"]: e["ms"] for e in events if e["event"] == "cancel"}
    accepted = 0
    for i, r in enumerate(rows):
        ms = i * MS
        assert int(r["ms"]) == ms
        manual = 11800 <= ms < 13800 or 31600 <= ms < 32600
        trial = not blocked and (ms < 11200 or 14000 <= ms < 15480 or
                                 17200 <= ms < 31200 or 33200 <= ms < 45000)
        assert r["mode"] == ("manual" if manual else "trial" if trial else "daily")
        if manual or trial:
            accepted += 1
            assert r["bytes"] == "640"
            if report["route"] == "headphones":
                assert np.array_equal(receiver[i], near[i])
        else:
            assert r["bytes"] == "0" and not receiver[i].any()
        if r["sourceFrame"]:
            reply = int(r["reply"])
            assert ms < cancelled.get(reply, DURATION)
            assert int(r["sourceFrame"]) == positions[reply]
            assert np.array_equal(actual[i], original[positions[reply]])
            positions[reply] += 1
        else:
            assert not actual[i].any()
    assert accepted == report["packets"]
    for event in events:
        if event["event"] == "resume":
            at = event["ms"] // MS
            assert int(rows[at]["sourceFrame"]) * MS == event["sourceMs"]
    rejected = {e["reply"] for e in events if e["event"] == "rejected"}
    expected = {e["reply"] for e in events if e["event"] == "cancel" and e["discarded"]}
    assert rejected == expected
    holds = [e for e in events if e["event"] == "hold"]
    resumes = [e for e in events if e["event"] == "resume"]
    voice = [e for e in events if e["event"] == "cancel" and e["reason"] == "voice"]
    if blocked:
        assert not holds and not resumes and not voice
    else:
        assert resumes and voice
    return dict(holds=len(holds), resumes=len(resumes), voiceCancels=len(voice),
                buttonCancels=sum(e.get("reason") == "button" for e in events),
                rejected=len(rejected), packets=accepted, KiB=accepted * 640 / 1024,
                computeMs=report["computeMs"])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("vad", type=Path)
    parser.add_argument("synth", type=Path)
    parser.add_argument("out", type=Path)
    args = parser.parse_args()
    args.out.mkdir(parents=True, exist_ok=False)
    synthesize(args.synth, args.out)
    script = timeline()
    (args.out / "timeline.json").write_text(json.dumps(script, indent=2), encoding="utf8")
    summary, media = {}, {}
    for name, route, screen in (("headphones", "headphones", False), ("speaker", "speaker", False),
                                ("screen", "reference", True), ("unreferenced", "speaker", True)):
        out = args.out / name
        report = replay(args.vad, args.out / "near.wav", args.out / "reply.wav", script, out,
                        screen=args.out / "screen.wav" if screen else None, route=route, render=True)
        summary[name] = verify(out, report, name == "unreferenced")
        media[name] = preview(out, report)
    (args.out / "summary.json").write_text(json.dumps(summary, indent=2), encoding="utf8")
    (args.out / "index.html").write_text(PAGE.replace("__DATA__", json.dumps(media)), encoding="utf8")
    print(json.dumps(summary, indent=2))


if __name__ == "__main__":
    main()
