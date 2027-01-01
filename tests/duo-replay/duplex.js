// One focused WebView, one conversation. Retain the real editor, playback
// clock, animation queue and native handoff counter between interruptions.
function headsetReplay(send,wait){
  const game=current,video="一起看视频",item="paper-boat";
  const media=generation=>send("media",{state:{group:video,item,generation,
    name:"纸船",playing:true,ms:generation===3?5800:24700}});
  const signal=(text,args={})=>send("interruption",{text,...args});
  let previous,turn,row;
  function manual(title,text,retry=false){
    row.manual++;
    if(title!==current||text!==turn.ask||retry)row.errors.push("unexpected manual send");
  }
  function begin(){
    interrupt();saveRetry();fill("");
    mute.setAttribute("aria-pressed","false");
    Object.assign(Pocket,{
      ask:manual,askVideo:manual,retry:manual,changeGame(){},
      askSpoken(from,next,title,q,key,generation,later,offset,length){
        row.sent++;
        row.offset=offset;row.length=length;
        if(!Replay.handoff(from,next)||from!==row.ticket||next!==rid)row.errors.push("ticket");
        if(q!==turn.text||later||title!==current||generation!==(turn.generation??-1)||
            key!==(turn.generation?item:""))row.errors.push("wrong question or source");
      }
    });
    el("headsetMode").click();signal("on");
  }
  function late(ticket){
    // These packets belong to a retired recognizer and player.
    const old={rid:ticket};
    send("interruptionTurn",{...old,text:previous.text});
    send("interruptionDraft",{...old,text:"过期的听写"});
    signal("held",old);signal("cut",old);signal("stopped",old);signal("done",old);
    send("mouth",{...old,shape:"3"});send("end",old);
    send("reply",{...old,line:"这句已经过期了。",mood:"开心"});
  }
  return async c=>{
    if(!turn)begin();
    turn=c;
    const start=performance.now(),clock=()=>Math.round(performance.now()-start);
    const {id,group,line,heard,text}=c;
    row={id,group,manual:0,sent:0,frames:0,drop:0,errors:[]};
    const check=(ok,key)=>{if(!ok&&!row.errors.includes(key))row.errors.push(key)};
    const speech=Pocket.speechRequests;
    if(!follow)el("followMode").click();
    check(follow&&followSurface()==="window","focus");
    check(current===(c.generation?video:game)&&film?.generation===c.generation,"source");
    if(c.replay){
      check(words.value===c.draft,"missing draft before replay");
      el("talk").click();
    }else{
      if(c.ask){
        fill(c.ask);el("ask").requestSubmit();
      }else check(waiting&&previous.next===rid&&pendingText===previous.text,"broken chain");
      check(waiting,"missing question");
      await wait(280);
      send("reply",{line,mood:c.routine?"吐槽":"关心",routine:c.routine});
    }
    // Use the bridge's last accepted request for every late callback.
    // The page is allowed to advance rid inside the synchronous receiver.
    const ticket=Replay.currentRequest();
    row.ticket=ticket;
    check(ticket===rid,"request start");
    const track="11223300".repeat(heard?9:3);
    send("pcm",{track});signal("listening");
    check(speaking&&last?.line===line&&interruption&&
          (c.replay||mayFollow(interruption)),"listener");
    if(previous){
      check(previous.ticket!==ticket,"reused request");
      late(previous.ticket);
      check(speaking&&last?.line===line&&!audio.paused&&interruption,"late packet stopped next line");
    }
    let active=true,quiet=false,prev=clock();
    function sample(){
      if(!active)return;
      const now=clock(),body=portrait.dataset;
      row.frames++;row.drop=Math.max(row.drop,now-prev);prev=now;
      const cue=el("touch").getAnimations().find(a=>a.id.startsWith("cue-"));
      if(cue?.id==="cue-9"&&!quiet)row.started=true;
      if(body.mouth!=="0"&&!quiet)row.voiced=true;
      check(!body.gesture?.startsWith("comic-"),"old hand drawing");
      if(quiet)check(!speaking&&!stageAct.speaking&&body.mouth==="0"&&!cue,"old performance resumed");
      requestAnimationFrame(sample);
    }
    sample();
    async function speakFor(ms){
      const until=clock()+ms;
      while(clock()<until){
        const i=Math.floor(audio.currentTime*1000/80);
        send("mouth",{shape:track[i]||"0"});
        await wait(Math.max(1,Math.min(80,until-clock())));
      }
    }
    async function hold(heardMs){
      signal("held",{heardMs});
      send("mouth",{shape:"3"});
      await wait(160);
      row.heldMs=Math.round(audio.currentTime*1000);
      check(row.heldMs===heardMs&&audio.paused&&speaking&&portrait.dataset.mouth==="0","freeze");
    }
    if(c.resume){
      await speakFor(450);await hold(320);
      signal("resumed");send("mouth",{shape:"2"});
      row.resumed=speaking&&!audio.paused&&portrait.dataset.mouth==="2"&&
        Math.abs(audio.currentTime-.32)<.1&&!row.sent;
    }
    if(!heard){
      signal("done");
      await speakFor(track.length*80-320);
      send("end");
    }else{
      await speakFor(c.resume?1400:heard+100);
      await hold(heard);
      signal("cut");quiet=true;
      check(!speaking&&audio.paused&&!stageAct.speaking&&portrait.dataset.mouth==="0","cut");
      await wait(260);
      if(id==="to-video")media(3);
      if(id==="seek"){send("mediaChange",{seek:true});media(4)}
      if(id==="to-game")el("returnGame").click();
      const result={rid:ticket,text};
      if(id==="missed")signal("missed");
      else send(id==="review"?"interruptionDraft":"interruptionTurn",result);
      send("interruptionTurn",result);
      signal("done",{rid:ticket});
      if(Replay.currentRequest()!==ticket){
        send("mouth",{rid:ticket,shape:"3"});send("end",{rid:ticket});
        send("reply",{rid:ticket,line:"刚才那句作废了。",mood:"开心"});
      }
      if(id==="revoke"){
        send("error",{text:"CMD_429:1"});
        check(waiting,"retry not queued");
        const pending=Replay.currentRequest();
        await wait(150);el("headsetMode").click();
        send("reply",{rid:pending,line:"已经取消了。",mood:"倾听"});
        check(Replay.currentRequest()!==pending&&!waiting&&!follow,"request not revoked");
        await wait(1200);
      }
      if(id==="seek")
        send("reply",{watchGeneration:3,ticket:13,line:"旧进度的旁白。",mood:"开心"});
      if(["to-game","to-video","seek"].includes(id))check(!follow&&ticket!==Replay.currentRequest(),"stale authorization");
      if(id==="missed")check(!el("notice").hidden&&el("notice").textContent.includes("没听清"),"missing review notice");
    }
    await wait(380);
    active=false;
    check(!speaking&&!interruption&&!stageAct.speaking&&portrait.dataset.mouth==="0","unfinished");
    check(Pocket.speechRequests===speech+1,"extra or missing voice request");
    row.draft=!!words.value;
    check(words.value===(c.draft||""),"editor changed");
    row.waiting=waiting;
    row.elapsed=clock();
    previous={ticket,text,next:Replay.currentRequest()};
    row.advanced=previous.next-ticket;
    check(previous.next===rid,"request end");
    delete row.ticket;
    return row;
  };
}
