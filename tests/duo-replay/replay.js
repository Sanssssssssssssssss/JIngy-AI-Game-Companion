// Exercise the shipping page on the device's own compositor, using measured
// timings from local synthetic speech. Save transitions, never line content.
(async()=>{
  const cases=window.stageCases;
  const stats={width:innerWidth,height:innerHeight,expected:cases.length,status:"running",rows:[]};
  // Keep only numeric timings. WebView support for long animation frames varies.
  if(window.PerformanceObserver?.supportedEntryTypes?.includes("long-animation-frame")){
    stats.slow=[];
    new PerformanceObserver(list=>{
      for(const f of list.getEntries()){
        if(stats.slow.length<100)stats.slow.push({at:Math.round(f.startTime),ms:Math.round(f.duration),
          script:Math.round(f.scripts.reduce((total,v)=>total+v.duration,0)),
          layout:Math.round(f.duration-(f.styleAndLayoutStart-f.startTime))});
      }
    }).observe({type:"long-animation-frame"});
  }
  const save=()=>{if(!Replay.save(JSON.stringify(stats)))throw Error("save")};
  const wait=t=>new Promise(r=>setTimeout(r,t));
  const frame=()=>new Promise(requestAnimationFrame);
  const send=(type,args={})=>whaleReceive({type,rid,...args});
  const note=(list,t,value)=>{if(list.at(-1)?.[1]!==value)list.push([t,value])};
  const dialogue=headsetReplay(send,wait);
  const replayLog={asks:0,receipts:0};
  if(cases[0]?.group==="repeat"){
    Pocket.ask=()=>replayLog.asks++;
    Pocket.delivered=()=>replayLog.receipts++;
  }
  // A load event does not wait for createImageBitmap. Ask on the first
  // interactive frame and observe the initial drawing without deferring speech.
  function firstPaint(){
    const s=stats.startup={firstFrameMs:Math.round(performance.now()),blankFrames:0};
    function sample(){
      const canvas=portrait.querySelector("canvas.cel");
      if(canvas?.width&&canvas.offsetWidth&&canvas.dataset.sheet==="base.webp"&&
          getComputedStyle(portrait).visibility==="visible"){
        s.canvasMs=Math.round(performance.now());
        s.activityMs=Replay.uptime();
      }else if(performance.now()-s.firstFrameMs<5000){
        s.blankFrames++;
        requestAnimationFrame(sample);
      }
    }
    sample();
  }
  async function run(c){
    const {id,group,skin,routine}=c;
    const repeat=group==="repeat",again=repeat&&c.replay;
    if(!again){
      interrupt();fill("");
      mute.setAttribute("aria-pressed","false");
    }
    if(c.skin!==outfit){
      openCloset();
      el("looks").querySelector('[data-skin="'+c.skin+'"]').click();
      await frame();
    }
    // Replay the same named scene twice in separate watch sessions so its
    // cooldown cannot hide the first beat of the interrupted line.
    if(c.cut&&!again){send("watch",{on:false});send("watch",{on:true})}
    if(!again&&!c.auto)ask("你说。");
    if(c.group==="cold"){
      if(!waiting)throw Error("setup");
      stats.startup.askMs=Math.round(performance.now());
    }
    if(!again)await wait(490);
    const speech=Pocket.speechRequests,caption=el("caption").textContent;
    if(c.line){
      if(again){
        const button=el("choice");
        if(!button.offsetWidth||button.textContent!=="再听听")throw Error("replay button");
        button.click();
      }else send("reply",{line:c.line,mood:c.mood,beats:c.beats||[],intensity:c.intensity||2,cue:c.cue||0,
                          routine,ticket:repeat?72:0});
      if(!speaking||last.auto!==!!c.auto||last.line!==c.line)throw Error("setup");
    }else send("routine",{routine,auto:c.auto});
    if(portrait.dataset.skin!==skin)throw Error("setup");
    const row={id,group,skin,auto:!!c.auto,
      drop:0,edgeLate:0,state:[],mouth:[],eyelids:[],frames:0,empty:0,pending:0,stalls:[]};
    if(routine)Object.assign(row,{cues:[],hands:[],resumed:false});
    const props=repeat&&document.querySelectorAll("#touch .decal,#charm");
    if(repeat)row.props=[];
    let active=true,prev=0,edge=0,aligned=false;
    if(c.line){
      Object.assign(row,{level:last.score.level,action:last.score.action});
      send("pcm",{track:c.delay?"":c.track});
    }
    const start=performance.now(),clock=()=>Math.round(performance.now()-start);
    row.start=Math.round(start);
    function sample(){
      if(!active)return;
      const ms=clock(),ink=takes.get(portrait);
      const body=portrait.dataset;
      const style=getComputedStyle(portrait);
      const paint=style.visibility==="visible"&&+style.opacity>.95&&!body.gesture;
      if(c.line&&row.actual==null)note(row.eyelids,ms,paint&&ink?.ready?ink.step:-1);
      note(row.state,ms,body.gesture||body.variant||body.pose);
      if(repeat){
        const visible=[...props].filter(p=>!p.hidden&&+getComputedStyle(p).opacity>.25);
        note(row.props,ms,visible.map(p=>p.id).join("+"));
      }
      if(routine){
        const touch=el("touch"),hand=el("gesture");
        const cue=touch.getAnimations().find(a=>a.id.startsWith("cue-"));
        const drawn=body.gesture?.startsWith("comic-")&&hand.offsetWidth&&hand.querySelector("canvas")?.dataset.sheet;
        if(drawn)note(row.hands,ms,drawn);
        if(cue&&(paint||drawn)&&getComputedStyle(touch).transform!=="none")note(row.cues,ms,+cue.id.slice(4));
        if(row.actual!=null&&(speaking||stageAct.speaking||body.mouth!=="0"||
            c.cut&&(cue||body.gesture||body.pose!=="倾听")))row.resumed=true;
      }
      if(paint&&!portrait.querySelector("canvas")?.width)row.empty++;
      else if(paint&&body.loading!==undefined)row.pending++;
      if(ms-prev>36)row.stalls.push([prev,ms,body.gesture||body.variant||body.pose]);
      row.frames++;
      row.drop=Math.max(row.drop,ms-prev);
      prev=ms;
      requestAnimationFrame(sample);
    }
    requestAnimationFrame(sample);
    const until=c.cut||c.duration;
    while(clock()<until){
      const ms=clock();
      if(c.delay&&!aligned&&ms>=c.delay){
        send("cadence",{text:ms+"|"+c.track});aligned=true;
      }
      while(edge<c.edges.length&&ms>=c.edges[edge][0]){
        const [due,shape]=c.edges[edge++];
        send("mouth",{shape});
        note(row.mouth,clock(),shape);
        row.edgeLate=Math.max(row.edgeLate,ms-due);
      }
      const next=Math.min(until,c.edges[edge]?.[0]??Infinity,c.delay&&!aligned?c.delay:Infinity);
      await wait(Math.max(1,next-clock()));
    }
    row.actual=clock();
    if(c.cut){
      const old=Replay.currentRequest();
      el("choice").click();
      row.cancelled=Replay.currentRequest()!==old&&!speaking&&portrait.dataset.mouth==="0";
      send("mouth",{rid:old,shape:"3"});
      await wait(c.duration-row.actual);
      send("end",{rid:old});
    }else if(c.line)send("end");
    if(routine){
      await wait(c.observe);
      row.rested=!waiting&&!speaking&&!portrait.dataset.gesture&&portrait.dataset.pose==="倾听";
      row.requests=Pocket.speechRequests-speech;
      if(!c.line)row.keptCaption=caption===el("caption").textContent;
    }
    active=false;
    await frame();
    if(repeat)Object.assign(row,replayLog,{sameCaption:el("caption").textContent===c.line});
    row.closed=portrait.dataset.mouth==="0"&&!stageAct.speaking;
    return row;
  }
  try{
    save();
    if(document.readyState!=="complete")await new Promise(r=>addEventListener("load",r,{once:true}));
    await frame();
    if(reduced.matches)throw Error("reduced motion");
    if(cases[0]?.group==="cold")firstPaint();
    else send("watch",{on:true});
    for(const c of cases){
      // Start one new session after the portrait tests. The same named
      // motion otherwise remains on cooldown during the second interruption.
      if(c.group==="duplex"&&stats.rows.length&&stats.rows.at(-1).group!=="duplex"){
        send("watch",{on:false});send("watch",{on:true});
      }
      stats.rows.push(await (c.group==="duplex"?dialogue(c):run(c)));
      save();
      if(c.group==="cold")send("watch",{on:true});
    }
    stats.status="done";
  }catch(e){
    stats.status="failed";
    stats.failure=e.name;
    if(["save","setup","replay button","reduced motion"].includes(e.message))stats.reason=e.message;
  }
  save();
})();
