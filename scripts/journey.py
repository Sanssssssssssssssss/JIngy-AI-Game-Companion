"""Measure local Android long runs or a desktop frozen campaign. No HTTP or extraction."""
import argparse
from collections import Counter, defaultdict
import hashlib
from io import BytesIO
import json
from math import ceil
from pathlib import Path
from zipfile import ZipFile


TOKEN_FIELDS = ("prompt_tokens", "completion_tokens", "total_tokens")


def valid_tokens(n):
    return type(n) is int and 0 <= n <= 2**31-1


def token_counts(raw, legacy_total=None):
    counts = {}
    if isinstance(raw, dict):
        counts = {key: raw[key] for key in TOKEN_FIELDS if valid_tokens(raw.get(key))}
    # Older desktop traces recorded only a total in event.json.
    if "total_tokens" not in counts and valid_tokens(legacy_total):
        counts["total_tokens"] = legacy_total
    return counts


def packed(z, name, limit):
    entry = z.getinfo(name)
    if entry.file_size > limit or entry.is_dir():
        raise ValueError("invalid record size")
    return z.read(entry)


def current_frame(request):
    # The previous frame precedes the current one on comparison turns.
    if not request:
        return ""
    parts=request["messages"][-1].get("content")
    if isinstance(parts,list):
        for part in reversed(parts):
            if isinstance(part,dict) and part.get("type")=="image_url":
                return hashlib.sha256(part["image_url"]["url"].encode()).hexdigest()
    return ""


def mobile(source):
    # The exported file contains the same individual ZIPs as the pin viewer.
    with ZipFile(source) as outer:
        for item in outer.infolist():
            if item.file_size > 8*1024*1024:
                raise ValueError("oversized turn")
            with ZipFile(BytesIO(outer.read(item))) as z:
                meta = json.loads(packed(z, "meta.json", 16384))
                if item.filename != meta["id"]+".zip" or not meta["journey"]:
                    raise ValueError("record identity mismatch")
                turn = json.loads(packed(z, "turn.json", 262144)) if meta["preview"] else {}
                request = json.loads(packed(z, "request.json", 6*1024*1024)) if meta["full"] else None
                if request is not None and not request.get("messages"):
                    raise ValueError("missing model input")
                if meta["hasAnswer"]:
                    json.loads(packed(z, "answer.json", 524288))
                usage = token_counts(meta.get("usage"))
                yield dict(id=meta["id"], run=meta["journey"], index=meta["sequence"]-1,
                           usage=usage, tokens=usage.get("total_tokens"),
                           game=turn.get("game",""), question=turn.get("question",""),
                           auto=meta["kind"]=="旁观", line=turn.get("answer",""),mood=turn.get("mood",""),
                           frameHash=current_frame(request),byAudio=meta.get("byAudio",False),
                           folds=meta.get("folds",-1),muted=meta.get("muted",False),
                           status=meta["stage"], route=meta["route"], frames=meta["frames"],
                           delivered=meta["shown"]>=0, audible=meta["audio"]>=0,
                           audio=meta["audio"], shown=meta["shown"], ms=meta["received"],
                           submitted=meta.get("sent",-1)>=0, http=meta.get("status",0),
                           gaps=meta["gaps"], remembered=meta["remembered"],
                           full=meta["full"], omitted=meta["omitted"], kind=meta["kind"])


def desktop(source):
    prior = {}
    for raw in (source/"plan.jsonl").read_text("utf8").splitlines():
        plan = json.loads(raw)
        key = plan["id"]
        directory = (source/"events"/key).resolve()
        if directory.parent != (source/"events").resolve():
            raise ValueError("invalid event id")
        def read(name):
            return json.loads((directory/(name+".json")).read_text("utf8"))
        v = read("event")
        if any(v.get(f)!=plan[f] for f in ("id","index","question","game")):
            raise ValueError(key+" scope mismatch")
        request, response = read("request"),read("response")
        if not request.get("messages") or v["ms"]!=response["ms"]:
            raise ValueError(key+" incomplete trace")
        run = v["game"]
        before,after = read("before"),read("after")
        if v["index"] and prior[run]!=before:
            raise ValueError(key+" discontinuous checkpoint")
        prior[run]=after
        usage = token_counts(response.get("usage"), v.get("tokens"))
        yield dict(v, usage=usage, tokens=usage.get("total_tokens"), run=run, status=v["state"], full=True, delivered=v["state"]=="delivered",
                   http=response.get("status",0),frameHash=current_frame(request))


def distribution(values):
    a=sorted(x for x in values if x>=0)
    return dict(n=len(a),p50=(a[(len(a)-1)//2]+a[len(a)//2])/2,p95=a[ceil(len(a)*.95)-1],max=a[-1]) if a else None


def campaigns(runs):
    # Never give credit for resuming a counter already at 20, a missing
    # measurement, or switching to a different game with a higher counter.
    result=[]
    for turns in runs.values():
        scopes=defaultdict(list)
        for r in turns:
            if r["game"]:
                scopes[r["game"]].append(r)
        for group in scopes.values():
            last=None
            checkpoints=[]
            resets=0
            for r in group:
                for n in (r.get("folds",-1),r.get("post",-1)):
                    if n<0:
                        continue
                    if last is not None:
                        if n>last:
                            checkpoints.append(r["id"])
                        elif n<last:
                            resets+=1
                    last=n
            images=[r["frameHash"] for r in group if r.get("frameHash")]
            result.append(dict(start=group[0]["id"],turns=len(group),foldEvents=checkpoints,
                               counterResets=resets,frames=len(images),distinctFrames=len(set(images))))
    return result


def analyze(rows):
    runs=defaultdict(list)
    for r in rows:
        runs[r["run"]].append(r)
    if not runs:
        raise ValueError("no turns")
    if len({r["id"] for r in rows})!=len(rows):
        raise ValueError("duplicate id")
    for group in runs.values():
        group.sort(key=lambda r:r["index"])
        if [v["index"] for v in group]!=list(range(len(group))):
            raise ValueError("lost or duplicate turn")
    guide=[r for r in rows if r.get("route")=="搜索"]
    controls={"等玩家开口","主动安静","已取消","主动取消","起声前取消"}
    asks=[r for r in rows if not r["auto"] and r.get("kind","提问") in ("提问","重试")
          and r.get("route")!="搜索" and r["status"] not in controls]
    pairs=[(a["frameHash"],b["frameHash"]) for vals in runs.values() for a,b in zip(vals,vals[1:])
           if a.get("frameHash") and b.get("frameHash") and a["game"] and a["game"]==b["game"]]
    def first(r):
        if not r["delivered"]:
            return -1
        return min((t for t in (r.get("shown",r["ms"]),r.get("audio",-1)) if t>=0),default=-1)
    auto=[r for r in rows if r["auto"]]
    flagged=[r["id"] for r in rows if r.get("remembered") and not r["delivered"]]
    counters=defaultdict(list)
    for row in rows:
        for key,n in token_counts(row.get("usage"),row.get("tokens")).items():
            counters[key].append(n)
    usage={key:dict(n=len(v),sum=sum(v),max=max(v)) for key,v in counters.items()}
    return dict(campaigns=campaigns(runs),turns=len(rows),runs=len(runs),games=len({r["game"] for r in rows if r["game"]}),
                requests=sum(r["full"] for r in rows),tokens=usage.get("total_tokens",{}).get("sum"),usage=usage,
                direct=len(asks),delivered=sum(r["delivered"] for r in asks),
                localCompany=[r["id"] for r in asks if r.get("route")=="本机陪伴"],
                providerUnanswered=[r["id"] for r in asks if r.get("submitted",True) and
                                    r.get("http") in (0,200) and (r["ms"]<0 or r["status"]=="error")],
                providerRejected=Counter(r["http"] for r in asks if r.get("http",0)>=400),
                guides=Counter(r["status"] for r in guide),excludedControls=Counter(
                    r["status"] for r in rows if r["status"] in controls and r.get("route")!="搜索" and not r["auto"]),
                omitted=Counter(r["omitted"] for r in rows if r.get("omitted")),
                maxFolds=max((r["folds"] for r in rows if r.get("folds",-1)>=0),default=None),
                ambient=len(auto),interruptions=sum(r["delivered"] for r in auto),
                unconfirmedMemory=flagged,statuses=Counter(r["status"] for r in rows),
                dropouts=sum(r.get("gaps",-1)>0 for r in rows),
                requestMs=distribution(r["ms"] for r in rows),
                directMissed10s=[r["id"] for r in asks if not 0<=first(r)<=10000],
                firstResponseMs=distribution(first(r) for r in asks),
                subtitleMs=distribution(r.get("shown",-1) for r in asks if not r.get("byAudio")),
                voiceMs=distribution(r.get("audio",-1) for r in asks),
                imagePairs=len(pairs),repeatedImages=sum(a==b for a,b in pairs) if pairs else None)


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source",type=Path)
    parser.add_argument("--min-folds",type=int,default=0,
                        help="Require this many observed compactions per game in each recording, without counter resets")
    parser.add_argument("--replay",type=Path,help="Local file for tests/performance.cjs. Contains private dialogue.")
    args=parser.parse_args()
    rows=list(mobile(args.source) if args.source.is_file() else desktop(args.source))
    stats=analyze(rows)
    print(json.dumps(stats,ensure_ascii=False,indent=2))
    if args.replay:
        # Android writes one ZIP per UUID. Filesystem order is not turn order.
        runs={name:i for i,name in enumerate(dict.fromkeys(r["run"] for r in rows))}
        previous=None
        sequence=-1
        with args.replay.open("x",encoding="utf8") as output:
            for r in sorted(rows,key=lambda r:(runs[r["run"]],r["index"])):
                scope=(r["run"],r["game"])
                if scope!=previous:
                    sequence+=1
                    previous=scope
                if r["delivered"] and r.get("line"):
                    event={k:r.get(k) for k in ("line","question","auto")}
                    event["session"]=sequence
                    event["mood"]=r.get("mood") or "倾听"
                    print(json.dumps(event,ensure_ascii=False),file=output)
    if args.min_folds and (not stats["campaigns"] or any(
            len(c["foldEvents"])<args.min_folds or c["counterResets"] for c in stats["campaigns"])):
        raise SystemExit("long run did not demonstrate enough compactions in every game")
    if stats["unconfirmedMemory"]:
        raise SystemExit(1)


if __name__=="__main__":
    main()
