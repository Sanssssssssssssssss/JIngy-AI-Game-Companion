// All dialogue stays intact for voice, emotion and copying. Only the visible page changes.
window.reader=(()=>{
  const stage=el("stage"), box=el("talk"), cap=el("caption");
  box.insertAdjacentHTML("beforebegin",'<div id="dialogue"></div>');
  el("dialogue").append(box);
  const probe=cap.cloneNode(false);
  probe.id="measureLine";probe.removeAttribute("aria-live");
  probe.setAttribute("aria-hidden","true");el("dialogue").append(probe);
  const glyphs=typeof Intl.Segmenter==="function"?new Intl.Segmenter("zh",{granularity:"grapheme"}):null;
  let full="",starts=[],page=0,following=false,pageTimer,width=0,leading=0,rows=2;
  const words=typeof Intl.Segmenter==="function"?new Intl.Segmenter("zh",{granularity:"word"}):null;
  // Measure a single unwrapped run. Group the writing by spoken phrase,
  // keeping punctuation, words and the end of a sentence together when possible.
  function typeset(line,available){
    if(!line)return [];
    const offsets=glyphs?Array.from(glyphs.segment(line),g=>g.index):[];
    if(!glyphs){let i=0;for(const c of line){offsets.push(i);i+=c.length}}
    offsets.push(line.length);
    const bounds=new Set(words?Array.from(words.segment(line),s=>s.index):offsets);
    probe.textContent=line;
    const range=document.createRange();
    range.setStart(probe.firstChild,0);
    const px=offsets.map(n=>{range.setEnd(probe.firstChild,n);return range.getBoundingClientRect().width});
    probe.textContent="";
    const n=offsets.length-1,cost=[],to=[];
    cost[n]=0;
    const penalty=offsets.map((at,k)=>{
      if(k===n)return 0;
      const a=line.slice(0,at), b=line.slice(at);
      if(/[（「【《“‘『(]$/u.test(a)||/^[、，。？！；：…,.!?:;）】》”’」』)\s]/u.test(b))return 900;
      if(/[。！？!?」』”]$/u.test(a))return -6;
      if(/[…，、,；：;:]$/u.test(a))return 0;
      const bad=!bounds.has(at)||/[这那一几][把张个只条位件次本]$/u.test(a)||/[这那再第把被的]$/u.test(a)
         ||/^[了的着吗呢吧呀啊嘛么]/u.test(b)||a.at(-1)===b[0];
      return bad?65:18;
    });
    for(let i=n-1;i>=0;i--){
      let best=Infinity;
      for(let j=i+1;j<=n;j++){
        const fill=(px[j]-px[i])/available;
        if(fill>1&&j>i+1)break;
        const orphan=fill<.24&&i>0?40:0;
        const score=12+orphan+18*(1-fill)**2+penalty[j]+cost[j];
        if(score<=best){best=score;to[i]=j}
      }
      cost[i]=best;
    }
    const lines=[];
    for(let i=0;i<n;i=to[i])lines.push(line.slice(offsets[i],offsets[to[i]]));
    return lines;
  }
  function jump(i,smooth){
    page=Math.max(0,Math.min(starts.length-rows,i));
    cap.scrollTo({top:page*leading,behavior:smooth&&!reduced.matches?"smooth":"instant"});
  }
  function layout(line=full){
    const same=full===line,w=cap.getBoundingClientRect().width;
    const h=parseFloat(getComputedStyle(cap).lineHeight);
    const room=Math.max(1,Math.min(2,Math.floor((box.clientHeight-8)/h)));
    if(same&&width===w&&leading===h&&room===rows)return;
    const anchor=same?starts[Math.round(cap.scrollTop/leading)]||0:0;
    clearTimeout(pageTimer);
    if(!same)following=true;
    full=line;width=w;leading=h;rows=room;
    let count=0;starts=[];
    const lines=typeset(line,Math.max(w-1,1));
    cap.style.height=Math.min(rows,lines.length)*h+"px";
    cap.replaceChildren(...lines.map(text=>{
      starts.push(count);count+=text.length;
      const row=document.createElement("span");row.textContent=text;return row;
    }));
    cap.tabIndex=lines.length>rows?0:-1;
    jump(starts.findLastIndex(n=>n<=anchor),false);
    if(same)sync();
  }
  function manual(){if(starts.length>rows){clearTimeout(pageTimer);following=false}}
  for(const event of ["pointerdown","wheel","touchstart"])cap.addEventListener(event,manual,{passive:true});
  cap.addEventListener("keydown",e=>{
    if(["ArrowUp","ArrowDown","PageUp","PageDown"].includes(e.key)){
      e.preventDefault();manual();jump(Math.round(cap.scrollTop/leading)+(/Up/.test(e.key)?-1:1),true);
    }
  });
  function sync(){
    clearTimeout(pageTimer);
    if(!following||starts.length<=rows||!Number.isFinite(audio.duration)||audio.paused)return;
    const start=i=>window.stageAct?.timeFor?.(starts[i])??audio.duration*starts[i]/full.length;
    const now=audio.currentTime+(reduced.matches?0:.09);
    let i=0;
    while(i+1<starts.length&&start(i+1)<=now)i++;
    const target=Math.max(0,i+1-rows);
    if(target!==page)jump(target,true);
    if(i+1<starts.length)pageTimer=setTimeout(sync,Math.max(25,1000*(start(i+1)-now)/audio.playbackRate));
  }
  function rewind(){following=true;jump(0,false)}
  for(const event of ["playing","timeupdate","seeked","ratechange"])audio.addEventListener(event,sync);
  audio.addEventListener("pause",()=>clearTimeout(pageTimer));
  const source=document.createElement("button");source.id="origin";source.hidden=true;
  function cite(m={}){
    source.hidden=true;source.onclick=null;
    if(!m.via)return;
    source.textContent=m.via;
    source.onclick=()=>showSources(m);
    if(m.source?.startsWith("https://"))source.textContent+=" · "+new URL(m.source).hostname.replace(/^www\./,"")+" ↗";
    else if(m.candidates?.length)source.textContent="查看 "+m.candidates.length+" 条相关攻略";
    source.title=source.textContent;
    source.setAttribute("aria-label",source.title);

    source.hidden=false;
  }
  layout(cap.textContent);
  new ResizeObserver(()=>layout()).observe(cap);
  return {layout,cite,source,rewind};
})();
