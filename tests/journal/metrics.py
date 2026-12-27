"""Check what counts as a timely answer on an exported Android trace."""
from io import BytesIO
import json
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
from zipfile import ZipFile

scripts=Path(__file__).resolve().parents[2]/"scripts"
sys.path.insert(0,str(scripts))
from journey import analyze, mobile, desktop, campaigns


def export(entries,usage=None,answers=None,extra=None,archive=None,lines=None):
    stream=BytesIO()
    with ZipFile(stream,"w") as outer:
        for i,(state,route,game,shown,audio,frames) in enumerate(entries):
            raw=BytesIO()
            with ZipFile(raw,"w") as child:
                meta=dict(id=str(i),journey="local",sequence=i+1,preview=True,full=bool(frames),
                          hasAnswer=False,kind="提问",stage=state,route=route,frames=len(frames),
                          shown=shown,audio=audio,byAudio=state=="仅音频",received=-1,
                          sent=-1 if state=="未发送" else 40,status=429 if state=="服务限流" else 0,
                          gaps=-1,remembered=False,omitted="")
                if extra:
                    meta.update(extra[i])
                if usage is not None:
                    meta["usage"]=usage[i]
                turn={"game":game}
                if lines:
                    turn.update(answer=lines[i],mood="倾听")
                if answers:
                    meta["hasAnswer"]=True
                    turn.update(answer="诶，天亮了。",mood="惊讶") if extra else turn.update(answer="原话")
                    child.writestr("answer.json",json.dumps({"content":answers[i],"finish_reason":"stop"}))
                child.writestr("meta.json",json.dumps(meta))
                child.writestr("turn.json",json.dumps(turn))
                if frames:
                    content=[{"type":"image_url","image_url":{"url":t}} for t in frames]
                    child.writestr("request.json",json.dumps({"messages":[{"content":content}]}))
            outer.writestr(str(i)+".zip",raw.getvalue())
    if archive:
        archive.write_bytes(stream.getvalue())
    rows=list(mobile(stream))
    assert "EXTRA_MARKER" not in json.dumps(rows)
    return analyze(rows)


turn=("已读","对话","A",800,900,"")
assert export([turn])["tokens"] is None
with TemporaryDirectory() as folder:
    archive=Path(folder)/"turns.zip"
    heard=Path(folder)/"heard.jsonl"
    report=export([turn,turn,("已取消","对话","A",-1,-1,""),turn,turn,turn],answers=["{}"]*6,
                  extra=[dict(projection="AIRI",requestedCue=11,retriedEmpty=True,intensity=3,beats=[dict(at=2,mood="开心",extra="EXTRA_MARKER")]),
                         dict(projection="字幕直读",requestedCue=0),dict(projection="超时",requestedCue=4),
                         dict(projection="EXTRA_MARKER",requestedCue=True),dict(requestedCue=12,intensity=True,beats=[dict(at=True,mood="EXTRA_MARKER")]),{}],archive=archive)
    audit=report["traceAudit"]["manual"]
    assert audit["requestedCue"]=={11:1,0:1} and audit["retriedEmpty"]==1
    assert audit["projection"]=={"AIRI":1,"字幕直读":1}
    subprocess.run([sys.executable,"-B",str(scripts/"journey.py"),str(archive),"--replay",str(heard)],
                   check=True,stdout=subprocess.DEVNULL)
    events=[json.loads(line) for line in heard.read_text("utf8").splitlines()]
    assert [r.get("cue") for r in events]==[11,None,None,None,None]
    assert events[0]["beats"]==[dict(at=2,mood="开心")] and events[0]["intensity"]==3
    assert all("intensity" not in r and "beats" not in r for r in events[1:])
    assert [r.get("reading",False) for r in events]==[False,True,False,False,False]
print("PASS delivered cue and direct reading survive export, cancelled and invalid gestures do not")
with TemporaryDirectory() as folder:
    archive=Path(folder)/"local.zip"
    heard=Path(folder)/"local.jsonl"
    routes=["本机原文","本机原文","未找到上页","本机说话人","本机原文"]
    lines=["这一句。","上一句。","上一句我没赶上。","小航。","打断的原文。"]
    report=export([("已显示字幕" if i<4 else "已取消",route,"A",60 if i<4 else -1,-1,"") for i,route in enumerate(routes)],
                  extra=[dict(sent=-1,projection=p) for p in ("字幕直读","","","","字幕直读")],
                  archive=archive,lines=lines)
    assert report["requests"]==0
    subprocess.run([sys.executable,"-B",str(scripts/"journey.py"),str(archive),"--replay",str(heard)],
                   check=True,stdout=subprocess.DEVNULL)
    events=[json.loads(line) for line in heard.read_text("utf8").splitlines()]
    assert [r["line"] for r in events]==lines[:4]
    assert [r.get("reading",False) for r in events]==[True,True,False,False]
print("PASS local current and legacy previous captions replay as readings only after delivery")
for invalid in [False,-1,"500",1.25,2**31,None]:
    report=export([turn]*3,[
        {"prompt_tokens":262144,"completion_tokens":0,"total_tokens":262144,"extra":"EXTRA_MARKER"},
        {"prompt_tokens":42,"completion_tokens":invalid,"total_tokens":invalid},
        {"prompt_tokens":invalid,"completion_tokens":4,"total_tokens":100}])
    assert report["tokens"]==262244
    assert report["usage"]=={"prompt_tokens":dict(n=2,sum=262186,max=262144),
                             "completion_tokens":dict(n=2,sum=4,max=4),
                             "total_tokens":dict(n=2,sum=262244,max=262144)}
assert export([turn],[{"total_tokens":0}])["tokens"]==0

with TemporaryDirectory() as folder:
    root=Path(folder)
    plan=[]
    for i in range(3):
        entry=dict(id=str(i),index=i,question="",game="A")
        plan.append(json.dumps(entry))
        path=root/"events"/str(i)
        path.mkdir(parents=True)
        response=dict(ms=10)
        if i==1:
            response["usage"]={"prompt_tokens":10,"completion_tokens":3,"total_tokens":13,"extra":"EXTRA_MARKER"}
        event=dict(entry,ms=10,state="delivered",tokens=[9,999,"EXTRA_MARKER"][i])
        for name,data in [("event",event),("response",response),("request",{"messages":[{}]}),("before",{}),("after",{})]:
            (path/(name+".json")).write_text(json.dumps(data),"utf8")
    (root/"plan.jsonl").write_text("\n".join(plan),"utf8")
    rows=list(desktop(root))
    assert [r["tokens"] for r in rows]==[9,13,None]
    assert "EXTRA_MARKER" not in json.dumps(rows)
print("PASS optional usage, invalid counts, real zeros and legacy desktop totals")

with TemporaryDirectory() as folder:
    root=Path(folder)
    plan=[]
    for i,day in enumerate(["2023-11-15","2026-12-26","2026-12-27","2026-02-31",None]):
        entry=dict(id=str(i),index=i,question="私密问题",game="私密游戏",png="私密路径.png")
        plan.append(json.dumps(entry))
        path=root/"events"/str(i)
        path.mkdir(parents=True)
        text='旧笔记「[2010-03-01 21:00] 私密约定」\n朋友现在说："[2026-12-27 00:01] 私密问题"'
        content=[dict(type="text",text=text)]
        if i!=1:
            content.append(dict(type="image_url",image_url={"url":"私密图片"}))
        request=dict(messages=[dict(role="user",content="[2019-01-17 09:03] 私密经历"),
                               dict(role="user",content=f"[{day} 23:59] 私密历史"),dict(role="user",content=content)])
        message=dict(content=json.dumps(dict(line="私密回答")))
        response=dict(ms=10,choices=[dict(message=message,finish_reason="length" if i==3 else "stop")])
        event=dict(entry,ms=10,auto=i>=2,state="timeout" if i in (2,4) else "delivered",line="改写" if i==1 else "私密回答")
        for name,data in [("event",event),("response",response),("request",request),("before",{}),("after",{})]:
            if name=="request" and day is None:
                continue
            (path/(name+".json")).write_text(json.dumps(data),"utf8")
    (root/"plan.jsonl").write_text("\n".join(plan),"utf8")
    report=analyze(list(desktop(root)))
    assert "私密" not in json.dumps(report,ensure_ascii=False)
    manual,auto=(report["traceAudit"][k] for k in ("manual","auto"))
    assert manual==dict(n=2,frameReferences=2,frameWithoutImage=1,
                        requestImage=dict(attached=1,textOnly=1,unknown=0),
                        rawLine=dict(same=1,changed=1,incomparable=0),chatDateGap=dict(checked=2,overOneDay=1))
    assert auto["requestImage"]==dict(attached=2,textOnly=0,unknown=1) and auto["rawLine"]["incomparable"]==3
    assert not auto["frameWithoutImage"] and report["requests"]==4
    assert auto["chatDateGap"]==dict(checked=1,overOneDay=0)

image=("已播完","看屏","A",800,900,"ab")
audit=export([image,image,turn,("未发送","看屏","A",-1,-1,"c")],
             answers=[json.dumps({"line":"原话"}),json.dumps({"line":"EXTRA_MARKER"}),"bad","{}"])["traceAudit"]["manual"]
assert audit["requestImage"]==dict(attached=2,textOnly=0,unknown=2)
assert audit["frameReferences"]==3 and not audit["frameWithoutImage"]
assert audit["rawLine"]==dict(same=1,changed=1,incomparable=2)
print("PASS manual and ambient image attachment, raw reply, clock span and summary privacy")


for state in ["已找到","未找到","已取消"]:
    report=export([(state,"搜索","A",-1,-1,""),("等玩家开口","本机","A",-1,-1,""),
                   ("请求失败","看屏","A",-1,-1,"")])
    assert report["guides"]=={state:1} and report["direct"]==1 and report["directMissed10s"]==["2"]
    assert report["repeatedImages"] is None
for ms in [9999,10000,10001]:
    report=export([("仅音频","对话","A",11000,ms,""),("已显示字幕","对话","A",ms,-1,""),
                   ("播放已打断","对话","A",-1,ms,"")])
    assert report["subtitleMs"]["n"]==1 and report["delivered"]==2
    assert report["directMissed10s"]==(["2"] if ms<=10000 else ["0","1","2"])
for title,frames,expected in [("A","bc",1),("A","ad",0),("B","ac",None)]:
    report=export([("已播完","看屏","A",1200,1800,"ac"),("已播完","看屏",title,900,1200,frames)])
    assert report["repeatedImages"]==expected
for shown in [7600,10020,-1]:
    report=export([("已显示字幕","本机陪伴","A",shown,-1,"a")])
    assert report["providerUnanswered"]==report["localCompany"]==["0"]
    assert report["directMissed10s"]==([] if shown==7600 else ["0"])
for state,missing in [("服务限流",[]),("未发送",[]),("等回复超时",["0"])]:
    report=export([(state,"对话","A",-1,-1,"a")])
    assert report["providerUnanswered"]==missing and report["directMissed10s"]==["0"]
    assert report["providerRejected"]==({429:1} if state=="服务限流" else {})
for sequence,events,resets in [([21,21,-1,22],1,0),([2,3,0,1],2,1),([4,4,4,4],0,0)]:
    history=[dict(id=str(i),game="A",folds=n) for i,n in enumerate(sequence)]
    history.insert(1,dict(id="other",game="B",folds=70))
    first,second=campaigns({"one":history})
    assert len(first["foldEvents"])==events and first["counterResets"]==resets
    assert not second["foldEvents"]
print("PASS resumed, reset and unchanged fold counters")
print("PASS guide and quiet exclusions, delivery timing, current frame comparisons, local company, network errors (3 each)")
