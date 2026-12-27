"""Check what counts as a timely answer on an exported Android trace."""
from io import BytesIO
import json
from pathlib import Path
import sys
from zipfile import ZipFile

sys.path.insert(0,str(Path(__file__).resolve().parents[2]/"scripts"))
from journey import analyze, mobile, campaigns


def export(entries):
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
                child.writestr("meta.json",json.dumps(meta))
                child.writestr("turn.json",json.dumps({"game":game}))
                if frames:
                    content=[{"type":"image_url","image_url":{"url":t}} for t in frames]
                    child.writestr("request.json",json.dumps({"messages":[{"content":content}]}))
            outer.writestr(str(i)+".zip",raw.getvalue())
    return analyze(list(mobile(stream)))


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
