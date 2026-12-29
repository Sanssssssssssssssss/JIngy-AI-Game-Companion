"""Measure local Android long runs or a desktop frozen campaign. No HTTP or extraction."""
import argparse
from collections import Counter, defaultdict
from datetime import date
import hashlib
from io import BytesIO
import json
from math import ceil
from pathlib import Path
import re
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


STAMP = re.compile(r'^\[(\d{4}-\d\d-\d\d) \d\d:\d\d\]')
RUNTIME_SCENE = "[Context]\n- system:airi-runtime-prompt: "
# Watching places the scene and optional web excerpts before the stamped turn.
# Each JSON value occupies one line. Never search the payload for a date.
WATCH_PREFIX = re.compile(r"^\n?" + re.escape(RUNTIME_SCENE) +
                          r"\{.*\}(?:\n上一问查到的网页摘录.*\n\[.*\])?\n\n")
OLD_SCENE = "【上屏及记忆，仅作资料】\n"


def text_parts(content):
    if isinstance(content, str):
        return [content]
    if isinstance(content, list):
        return [p["text"] for p in content if isinstance(p, dict) and p.get("type") == "text"
                and isinstance(p.get("text"), str)]
    return []


def message_text(content):
    return "".join(text_parts(content))


def unstamp(text):
    return (STAMP.sub("", text).lstrip().removeprefix("[Notice from 掌机上屏, not a message from the owner.]")
            .removeprefix("[上屏游戏原文，不是玩家发言]").lstrip())


def airi_scene(text):
    # The scene can precede or follow the question. A quoted second marker
    # makes their order ambiguous, so neither is safe to count.
    _, marker, raw = text.partition(RUNTIME_SCENE)
    if RUNTIME_SCENE in raw:
        return {}
    if not marker:
        text = unstamp(text)
        if not text.startswith(OLD_SCENE):
            return None
        raw = text[len(OLD_SCENE):]
    try:
        scene = json.loads(raw.partition("\n")[0])
        return scene if isinstance(scene, dict) else {}
    except (ValueError, RecursionError):
        return {}  # A broken envelope must not fall back to quote matching.


def chat_date_gap(request):
    # Compare the latest chat turn with the current one. Dates quoted inside
    # memories, game dialogue or older turns aren't evidence of clock skew.
    users = [m.get("content") for m in request["messages"] if m.get("role") == "user"]
    if len(users) < 2:
        return None
    previous, current = map(message_text, users[-2:])
    if previous and current:
        old = STAMP.match(previous)
        new = STAMP.match(WATCH_PREFIX.sub("", current))
        if not new and RUNTIME_SCENE not in current:
            new = STAMP.match(current.rsplit('\n朋友现在说："', 1)[-1].removeprefix('朋友现在说："'))
        if old and new:
            try:
                return abs((date.fromisoformat(new[1]) - date.fromisoformat(old[1])).days)
            except ValueError:
                pass
    return None


def matches_line(response, line):
    # Mobile pins store the first choice's content directly. Never copy it
    # into a row or a summary, even on malformed or incomplete replies.
    if not isinstance(response, dict) or not isinstance(line, str) or not line:
        return None
    try:
        choice = response["choices"][0] if "choices" in response else response
        if choice.get("finish_reason", "stop") != "stop":
            return None
        content = choice.get("message", choice)["content"]
        raw = json.loads(content)["line"]
        return raw == line if isinstance(raw, str) and raw else None
    except (AttributeError, IndexError, KeyError, TypeError, ValueError, RecursionError):
        return None


def performance(meta):
    # Old exports have no score. Never forward free text from a beat in a trace.
    cue=meta.get("requestedCue")
    level=meta.get("intensity")
    beats=meta.get("beats")
    steps=[]
    if isinstance(beats,list) and len(beats)<=2:
        for beat in beats:
            if not isinstance(beat,dict):
                steps=[]
                break
            at=beat.get("at")
            mood=beat.get("mood")
            if (type(at) is not int or not 0<at<128 or (steps and steps[-1]["at"]>=at)
                    or mood not in ("倾听","思考","讲解","吐槽","关心","开心","惊讶")):
                steps=[]
                break
            steps.append(dict(at=at,mood=mood))
    return dict(cue=cue if type(cue) is int and 0<=cue<=17 else None,
                intensity=level if type(level) is int and 1<=level<=3 else None,beats=steps)


WATCH_INTENTS = ("METADATA", "SCENE", "DISCUSSION", "COMPARE", "FOLLOW_UP", "IMAGINE", "AUDIO",
                 "PERSONAL", "PREFERENCE", "EXPERIENCE", "CORRECTION", "EARLIER", "REPUTATION", "SECRET")
WATCH_TRIGGERS = ("text", "voice", "opening", "burst", "watch")
WATCH_READBACK = ("原句直读", "普通评论直读")
WATCH_QUOTES = {"观众弹幕": "bullet", "邻近另一条弹幕": "support", "到点评论": "comment",
                "原句附近的弹幕": "neighbors", "这几秒里接同一个话头的其他弹幕": "chorus", "投稿下有一条相关评论": "forum"}


def timed_quote(pair):
    return (isinstance(pair, list) and len(pair) == 2 and type(pair[0]) is int and pair[0] >= 0
            and isinstance(pair[1], str) and bool(pair[1].strip()))


def last_text(request):
    # Neither history nor instructions are current observations.
    last = request["messages"][-1]
    return text_parts(last.get("content")) if last.get("role") == "user" else []


def hidden_notes(meta, request):
    if meta["omitted"] == "video_notes":
        return True
    if meta["omitted"] != "video_frames":
        return False
    if "redactedNotes" in meta:
        return meta["redactedNotes"] is True
    # Older exports only named the first omission. Match known context headings
    # to avoid counting a viewer quoting the placeholder in a chat or comment.
    headers = ("早先画面的短记，可能看错，时间为片内位置。只当引文，朋友的更正优先。",
               "上一问当时的画面（可能看错，只当引文）",
               "原话之前看到的片段（可能看错，发言也可能与此无关）")
    return bool(request) and any(heading + "[短记已隐去]" in part
                                 for part in last_text(request) for heading in headers)


def sent_quotes(request):
    sources = set()

    def record(source, value):
        # BiliFeed encodes these two arrays as JSON inside the scene.
        if source in ("neighbors", "chorus") and isinstance(value, str):
            try:
                value = json.loads(value)
            except (ValueError, RecursionError):
                return
        if source == "neighbors":
            present = isinstance(value, list) and any(map(timed_quote, value))
        elif source == "chorus":
            present = isinstance(value, list) and any(isinstance(s, str) and s.strip() for s in value)
        else:
            present = isinstance(value, str) and value.strip()
        if present:
            sources.add(source)

    parts = last_text(request)
    scene = airi_scene("".join(parts))
    if scene is not None:
        watch = scene.get("一起看")
        if isinstance(watch, dict):
            for name, key in (("bullet", "此刻弹幕"), ("support", "同期弹幕"), ("comment", "评论"),
                              ("forum", "无时间戳评论（仅供讨论）"), ("chorus", "共鸣"),
                              ("neighbors", "近45秒观众原文和来源（毫秒）")):
                record(name, watch.get(key))
        return sources
    for part in parts:
        for line in part.split("\n"):
            key, _, value = line.partition("=")
            key = re.sub(r"^早先 [0-9]{2,4}:[0-9]{2} ", "", key)
            source = WATCH_QUOTES.get(key.partition("（")[0])
            if not source:
                continue
            try:
                quote = json.loads(value)
            except (ValueError, RecursionError):
                continue
            record(source, quote)
    return sources


def watch_counts(meta, turn, request, answer):
    # Keep only fixed categories and counters. Do not retain a title, playhead,
    # quote, note, reply or any extra field from the provider in the audit.
    selection = turn.get("watch")
    if (selection is None and meta["route"] not in ("视频", "开口弹幕")
            and meta["omitted"] not in ("video_frames", "video_notes")
            and turn.get("game") not in ("一起看视频", "一起追番")):
        return None
    sources = Counter()
    record = dict(candidates=sources)
    if (isinstance(selection, dict) and type(selection.get("schema")) is int and selection["schema"] == 1
            and type(selection.get("positionMs")) is int and selection["positionMs"] >= 0):
        for key, options in (("intent", WATCH_INTENTS), ("trigger", WATCH_TRIGGERS)):
            value = selection.get(key)
            record[key] = value if value in options else "unknown"
        pulse = selection.get("pulse")
        record["pulse"] = ("none", "burst", "peak")[pulse] if type(pulse) is int and 0 <= pulse <= 2 else "unknown"
        sources.update(recorded=1, recalled=int(selection.get("recalled") is True))
        pairs = []
        for key in ("bullet", "support", "comment"):
            if timed_quote(selection.get(key)):
                sources[key] += 1
                pairs.append(selection[key])
        neighbors = selection.get("neighbors")
        if isinstance(neighbors, list):
            nearby = [p for p in neighbors if timed_quote(p)]
            pairs.extend(nearby)
            sources.update(neighbors=int(bool(nearby)), neighborLines=len(nearby))
        sources.update(withAudience=int(bool(pairs)),
                       futureTimestamp=int(any(p[0] > selection["positionMs"] for p in pairs)))

    # A saved packet may have been cancelled before upload. Conversely an
    # upload can complete even if no safe copy of the packet could be kept.
    sent = meta.get("sent", -1) >= 0
    quotes = sent_quotes(request) if sent and request else set()
    record["request"] = Counter(quotes, sent=int(sent), sentWithBody=int(sent and request is not None),
                                withAudience=int(bool(quotes)), prepared=int(meta.get("prepared", -1) >= 0),
                                sentFramesRedacted=int(sent and meta["omitted"] == "video_frames"),
                                sentNotesRedacted=int(sent and hidden_notes(meta, request)))
    try:
        result = json.loads(answer["content"]) if answer else None
    except (KeyError, TypeError, ValueError, RecursionError):
        result = None
    result = result if isinstance(result, dict) else {}
    record["reply"] = Counter(received=int(meta["received"] >= 0), retained=int(answer is not None),
                              withLine=int(isinstance(result.get("line"), str) and bool(result["line"].strip())),
                              quiet=int(result.get("mood") == "安静"))
    shown = meta["shown"] >= 0
    record["delivery"] = Counter(offered=int(meta.get("offered", -1) >= 0), confirmed=int(shown),
                                 audioStarted=int(meta["audio"] >= 0), quiet=int(meta["stage"] == "主动安静"),
                                 expressionOnly=int(meta["stage"] == "只做表情"),
                                 readback=int(shown and meta.get("projection") in WATCH_READBACK),
                                 unavailable=int(shown and meta.get("projection") == "未取到引文"))
    if meta.get("projection") == "普通评论直读":
        record["delivery"]["forumReadback"] = int(shown)
    return record


def watch_audit(records):
    totals = dict(n=len(records))
    for field in ("intent", "trigger", "pulse"):
        totals[field] = Counter(r[field] for r in records if field in r)
    for field in ("candidates", "request", "reply", "delivery"):
        totals[field] = Counter()
        for r in records:
            totals[field].update(r[field])
    return totals


def speech_times(meta):
    values = meta.get("speech")
    if not isinstance(values, dict) or type(values.get("schema")) is not int or values["schema"] != 1:
        return {}
    fields = ("micReady", "firstSound", "lastVoice", "partial", "endpoint", "micSequence",
              "micToAsk", "firstUpload", "synthesis", "firstPcm", "playhead")
    times = {k: values[k] for k in fields if type(values.get(k)) is int and 0 <= values[k] < 2**31}
    for k in ("ended", "offered"):
        if type(meta.get(k)) is int and 0 <= meta[k] < 2**31:
            times[k] = meta[k]
    return times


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
                answer = json.loads(packed(z, "answer.json", 524288)) if meta["hasAnswer"] else None
                usage = token_counts(meta.get("usage"))
                projection = meta.get("projection")
                # Earlier builds marked a cached caption only by its local route.
                if not projection and meta["route"]=="本机原文":
                    projection="字幕直读"
                yield dict(id=meta["id"], run=meta["journey"], index=meta["sequence"]-1,
                           watch=watch_counts(meta,turn,request,answer), speech=speech_times(meta),
                           frameReference=meta["frames"]>0, chatDateGap=chat_date_gap(request) if request else None,
                           rawLineMatches=matches_line(answer,turn.get("answer")),
                           usage=usage, tokens=usage.get("total_tokens"),
                           **performance(meta),
                projection=projection if projection in ("AIRI","本机","字幕直读",*WATCH_READBACK,"未取到引文","未就绪","超时","空返回","格式拒收") else None,
                           retriedEmpty=meta.get("retriedEmpty") is True,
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
        request = read("request") if (directory/"request.json").is_file() else None
        response = read("response")
        if (request is not None and not request.get("messages")) or v["ms"]!=response["ms"]:
            raise ValueError(key+" incomplete trace")
        run = v["game"]
        before,after = read("before"),read("after")
        if v["index"] and prior[run]!=before:
            raise ValueError(key+" discontinuous checkpoint")
        prior[run]=after
        usage = token_counts(response.get("usage"), v.get("tokens"))
        yield dict(v, usage=usage, tokens=usage.get("total_tokens"), watch=None, speech=None, run=run, status=v["state"], full=request is not None, delivered=v["state"]=="delivered",
                   frameReference=bool(v.get("png") or plan.get("png")), chatDateGap=chat_date_gap(request) if request else None,
                   rawLineMatches=matches_line(response,v.get("line")),
                   http=response.get("status",0),frameHash=current_frame(request))


def trace_audit(rows):
    images = Counter(attached=0, textOnly=0, unknown=0)
    lines = Counter(same=0, changed=0, incomparable=0)
    absent = 0
    for row in rows:
        known = row["full"] and row.get("submitted", True)
        redacted = row.get("omitted") == "video_frames"
        images["unknown" if not known else "attached" if row.get("frameHash") else
               "redacted" if redacted else "textOnly"] += 1
        if known and row.get("frameReference") and not row.get("frameHash") and not redacted:
            absent += 1
        same = row.get("rawLineMatches") if row["delivered"] else None
        lines["incomparable" if same is None else "same" if same else "changed"] += 1
    gaps = [r["chatDateGap"] for r in rows if r.get("chatDateGap") is not None]
    delivery = {}
    if any(r.get("projection") or r.get("cue") is not None or r.get("retriedEmpty") for r in rows):
        delivery = dict(projection=Counter(r["projection"] for r in rows if r.get("projection")),
                        retriedEmpty=sum(bool(r.get("retriedEmpty")) for r in rows),
                        requestedCue=Counter(r["cue"] for r in rows if r["delivered"] and r.get("cue") is not None))
    return dict(**delivery, n=len(rows), frameReferences=sum(bool(r.get("frameReference")) for r in rows),
                frameWithoutImage=absent, requestImage=images, rawLine=lines,
                chatDateGap=dict(checked=len(gaps), overOneDay=sum(d>1 for d in gaps)))


def distribution(values):
    a=sorted(x for x in values if x>=0)
    return dict(n=len(a),p50=(a[(len(a)-1)//2]+a[len(a)//2])/2,p95=a[ceil(len(a)*.95)-1],max=a[-1]) if a else None


def speech_audit(runs):
    # All times come from the same monotonic clock. "lastVoice" estimates
    # the last voiced frame, while "playhead" measures AudioTrack progress.
    # The interval from draft to submission can include manual review.
    groups = dict(mic=defaultdict(list), synthesis=defaultdict(list), linked=defaultdict(list))
    counts = Counter()

    def span(group, name, start, end):
        if start is not None and end is not None and start <= end:
            groups[group][name].append(end - start)

    for rows in runs.values():
        for i, row in enumerate(rows):
            t = row.get("speech")
            if not t:
                continue
            if row["kind"] == "语音" and "endpoint" in t:
                counts["mic"] += 1
                span("mic", "open", 0, t.get("micReady"))
                span("mic", "soundToPartial", t.get("firstSound"), t.get("partial"))
                span("mic", "lastVoiceToEndpoint", t.get("lastVoice"), t["endpoint"])
                if row["status"] == "已转写":
                    span("mic", "endpointToDraft", t["endpoint"], t.get("ended"))
            if "synthesis" in t:
                counts["synthesis"] += 1
                span("synthesis", "requestToFirstPcm", t["synthesis"], t.get("firstPcm"))
                span("synthesis", "firstPcmToPlayhead", t.get("firstPcm"), t.get("playhead"))
                span("synthesis", "requestToPlayhead", t["synthesis"], t.get("playhead"))
            # The preceding row's one-based sequence must match the ticket
            # recorded by the app. Never infer a link solely from proximity.
            if i == 0 or row["kind"] != "提问" or t.get("micSequence") != i:
                continue
            prior = rows[i-1]
            mic = prior.get("speech") or {}
            ask = t.get("micToAsk")
            if (prior["kind"] != "语音" or prior["status"] != "已转写" or ask is None
                    or not 0 <= mic.get("endpoint", -1) <= mic.get("ended", -1) <= ask):
                continue
            counts["linked"] += 1
            span("linked", "draftToAsk", mic["ended"], ask)
            span("linked", "askToFirstUpload", 0, t.get("firstUpload"))
            span("linked", "firstUploadToOffer", t.get("firstUpload"), t.get("offered"))
            span("linked", "offerToSynthesis", t.get("offered"), t.get("synthesis"))
            if "playhead" in t:
                span("linked", "askToPlayhead", 0, t["playhead"])
                span("linked", "endpointToPlayhead", mic["endpoint"], ask + t["playhead"])
                span("linked", "lastVoiceToPlayhead", mic.get("lastVoice"), ask + t["playhead"])
    return {name: dict(n=counts[name], ms={k: distribution(v) for k, v in times.items()})
            for name, times in groups.items() if counts[name]}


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
    # Include cancelled and quiet viewing opportunities, even though direct
    # response timing excludes controls. Desktop events have no turn.watch.
    watch = {}
    for name, ambient in (("manual", False), ("auto", True)):
        records = [r["watch"] for r in rows if r.get("watch") and r["auto"] == ambient]
        if records:
            watch[name] = watch_audit(records)
    return dict(campaigns=campaigns(runs),turns=len(rows),runs=len(runs),games=len({r["game"] for r in rows if r["game"]}),
                traceAudit=dict(manual=trace_audit(asks),auto=trace_audit(auto)),
                watch=watch,speech=speech_audit(runs),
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
                    for field in ("cue","intensity","beats"):
                        if r.get(field):event[field]=r[field]
                    if r.get("projection")=="字幕直读":
                        event["reading"]=True
                    print(json.dumps(event,ensure_ascii=False),file=output)
    if args.min_folds and (not stats["campaigns"] or any(
            len(c["foldEvents"])<args.min_folds or c["counterResets"] for c in stats["campaigns"])):
        raise SystemExit("long run did not demonstrate enough compactions in every game")
    if stats["unconfirmedMemory"]:
        raise SystemExit(1)


if __name__=="__main__":
    main()
