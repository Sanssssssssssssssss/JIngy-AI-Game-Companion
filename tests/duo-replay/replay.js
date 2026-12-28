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
  async function run(c){
    interrupt();fill("");
    mute.setAttribute("aria-pressed","false");
    if(c.skin!==outfit){
      openCloset();
      el("looks").querySelector('[data-skin="'+c.skin+'"]').click();
      await frame();
    }
    if(!c.auto)ask("你说。");
    await wait(490);
    send("reply",{line:c.line,mood:c.mood,beats:c.beats||[],intensity:c.intensity||2,cue:c.cue||0});
    if(!speaking||last.auto!==!!c.auto||portrait.dataset.skin!==c.skin)throw Error("setup");
    const {id,group,skin}=c;
    const row={id,group,skin,level:last.score.level,action:last.score.action,auto:last.auto,
      drop:0,edgeLate:0,state:[],mouth:[],eyelids:[],frames:0,empty:0,stalls:[]};
    let active=true,prev=0,edge=0,aligned=false;
    send("pcm",{track:c.delay?"":c.track});
    const start=performance.now(),clock=()=>Math.round(performance.now()-start);
    row.start=Math.round(start);
    function sample(){
      if(!active)return;
      const ms=clock(),ink=takes.get(portrait);
      const body=portrait.dataset;
      const style=getComputedStyle(portrait);
      const paint=style.visibility==="visible"&&+style.opacity>.95&&!body.gesture;
      note(row.eyelids,ms,paint&&ink?.ready?ink.step:-1);
      note(row.state,ms,body.gesture||body.variant||body.pose);
      if(paint&&!portrait.querySelector("canvas")?.width)row.empty++;
      if(ms-prev>36)row.stalls.push([prev,ms,body.gesture||body.variant||body.pose]);
      row.frames++;
      row.drop=Math.max(row.drop,ms-prev);
      prev=ms;
      requestAnimationFrame(sample);
    }
    requestAnimationFrame(sample);
    while(clock()<c.duration){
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
      const next=Math.min(c.duration,c.edges[edge]?.[0]??Infinity,c.delay&&!aligned?c.delay:Infinity);
      await wait(Math.max(1,next-clock()));
    }
    active=false;
    row.actual=clock();
    send("end");
    await frame();
    row.closed=portrait.dataset.mouth==="0"&&!stageAct.speaking;
    return row;
  }
  try{
    save();
    if(document.readyState!=="complete")await new Promise(r=>addEventListener("load",r,{once:true}));
    await frame();
    if(reduced.matches)throw Error("reduced motion");
    send("watch",{on:true});
    for(const c of cases){
      stats.rows.push(await run(c));
      save();
    }
    stats.status="done";
  }catch(e){
    stats.status="failed";
    stats.failure=e.name;
    if(["save","setup","reduced motion"].includes(e.message))stats.reason=e.message;
  }
  save();
})();
