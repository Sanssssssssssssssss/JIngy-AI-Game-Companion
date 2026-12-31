// The desktop host owns AIRI and all service calls. Only the current visible
// reply may hand the portrait director over to a live voice.
(()=>{
  "use strict";
  const api=window.jingy, stage=el("stage"), game=el("game"), watch=el("watch");
  const tools=el("desktopTools").content;
  document.title="小鲸 · JIngy";
  mute.hidden=true;
  el("wardrobe").title="装扮和滤镜";
  game.prepend(tools.querySelector(".controller"));
  game.setAttribute("aria-label","选择游戏或闲聊");
  watch.replaceChildren(tools.querySelector(".monitor"),document.createElement("span"));
  stage.querySelector("nav").append(tools.querySelector("#historyOpen"));
  stage.querySelector("footer").append(tools.querySelector("#compose"));
  stage.append(tools);
  const words=el("words"), send=el("send"), sessions=el("sessions"), log=el("logDesk");
  const historyDesk=el("historyDesk"), choose=el("chooseScreen"), notice=el("noticeDesk");
  const drafts=new Map();
  let state=null, loading=false, closed=false, active=null, nextId=0, saving=false;
  let last=null, playing=null, endTimer, started, hideTimer;
  let stream=null, selecting=false, generation=0;
  const text=(id,s)=>{el(id).textContent=s};
  function inform(line=""){
    clearTimeout(hideTimer);
    notice.hidden=!line;
    notice.textContent=line;
    if(line)hideTimer=setTimeout(()=>inform(),4200);
  }
  function message(error,fallback){
    return /[\u4e00-\u9fff]/.test(error?.message)?error.message:fallback;
  }
  function update(){
    const busy=loading||saving||closed;
    const ready=!!state?.configured&&!busy&&!selecting;
    game.disabled=busy;
    el("wardrobe").disabled=busy||!state;
    el("historyOpen").disabled=!state||loading;
    words.disabled=closed||loading||!state?.configured;
    send.disabled=!ready||!!active||!words.value.trim();
    watch.disabled=!stream&&(!ready||!!active);
    watch.setAttribute("aria-pressed",!!stream);
    watch.lastChild.textContent=stream?"停止分享":selecting?"选择中…":"分享画面";
    words.placeholder=stream?"发送时附上当前画面…":state&&!state.configured?"试穿模式 · 可以换装和布景":"和小鲸聊两句…";
    text("remaining",words.maxLength-words.value.length);
    el("remaining").hidden=words.value.length<210;
  }
  // A visible reply is acknowledged once. Replaying a line only restarts gestures.
  const voice=desktopVoice(api,()=>{if(playing?.live)endShow("complete")},inform,voiceUnavailable,()=>{
    if(active)active.canRead=false;
    if(nextId&&!closed)void api.stopVoice(nextId,true).catch(()=>{});
  });
  function voiceUnavailable(show){
    if(closed||mute.hidden)return;
    voice.available(false);
    if(!show||playing!==show||document.hidden)return;
    // Keep this caption and its gestures without a second receipt or history entry.
    perform(show);
    inform("朗读暂时用不了，先看文字吧。");
  }
  Object.assign(audio,{native:true,paused:true,playbackRate:1,duration:0});
  Object.defineProperty(audio,"currentTime",{get:()=>playing?.live?voice.position:
    Math.min(audio.duration,(performance.now()-started)/1000)});
  audio.pause=()=>{
    audio.paused=true;
    audio.dispatchEvent(new Event("pause"));
  };
  const plain=line=>line.replace(/\s+/g," ").trim();
  const cap=el("caption");
  function progress(){
    const amount=100*cap.scrollTop/Math.max(cap.scrollHeight-cap.clientHeight,1);
    el("action").style.setProperty("--progress",amount+"%");
  }
  cap.addEventListener("scroll",progress);
  new ResizeObserver(progress).observe(cap);
  new ResizeObserver(([{target}])=>{
    stage.style.setProperty("--editor",target.offsetHeight+"px");
  }).observe(el("compose"));
  function endShow(reason="stop"){
    clearTimeout(endTimer);
    voice.stop();
    if(reason==="reset")direct("idle");
    else if(playing){
      audio.pause();
      direct("rest",{...playing,interrupted:reason!=="complete"});
      text("choice","再看");
    }
    playing=null;
  }
  function idle(){
    endShow("reset");
    text("choice",!state?"重试":state.configured?"说两句":"挑一套");
    reader.layout(!state?"还没连上，点这里再试试。":!state.configured?
      "今天穿什么？你帮我挑一套吧。":last?.line||"来啦。今天想聊点什么？");
    reader.rewind();
  }
  function perform(reply,live=false){
    // Keep the question in the director through planning and the first cue.
    if(stage.dataset.beat!=="wait")endShow("reset");
    const {line,mood,cue,intensity,beats,routine}=reply;
    const track=Array.from(line,c=>/[。？！…]/.test(c)?"000":/[，、]/.test(c)?"00":"11").join("");
    const m={line,mood,cue,intensity,beats,routine,agent:true,track,live,estimated:live};
    m.score=stageAct.plan(m);
    direct("speak",m);
    reader.rewind();
    text("choice","停下");
    playing=m;
    started=performance.now();
    audio.duration=track.length*.08;
    if(live)return m;
    audio.paused=false;
    stageAct.play(m);
    audio.dispatchEvent(new Event("playing"));
    endTimer=setTimeout(()=>endShow("complete"),track.length*80+90);
    if(reduced.matches)endShow();
  }
  function cancel(){
    if(!active)return;
    const {id,question}=active;
    active=null;
    if(!words.value)words.value=question;
    idle();
    update();
    api.cancel(id).catch(()=>inform("已停下，没能确认服务状态。"));
  }
  function historyPair({question,answer}){
    const row=document.createElement("div");
    for(const [name,s] of [["你",question],["小鲸",answer]]){
      const label=document.createElement("strong"),line=document.createElement("p");
      label.textContent=name;line.textContent=s;
      row.append(label,line);
    }
    log.append(row);
  }
  function far(){return log.scrollHeight-log.clientHeight-log.scrollTop>32}
  function bottom(){log.scrollTop=log.scrollHeight;el("latest").hidden=true}
  log.onscroll=()=>{el("latest").hidden=!far()};
  el("latest").onclick=bottom;
  el("historyOpen").onclick=()=>{
    text("historyGame",state.title);
    log.replaceChildren();
    for(const row of state.history)historyPair(row);
    historyDesk.showModal();
    bottom();log.focus({preventScroll:true});
  };
  historyDesk.onclose=()=>log.replaceChildren();
  async function deliver(){
    const turn=active;
    if(!turn?.reply||document.hidden||closed||document.querySelector("dialog[open]"))return;
    const {id,question,reply}=turn;
    active=null;
    if(reply.silent){
      idle();update();
      if(reply.routine)stageAct.react(reply.routine,reply.intensity);
      return;
    }
    saving=true;
    last=reply;
    const show=perform(reply,voice.enabled&&turn.canRead);
    state.history.push({question,answer:reply.transcript?plain(reply.transcript):reply.line});
    update();
    try{
      const receipt=await api.shown(id,reply.ticket);
      if(receipt?.voice===false)voiceUnavailable(show);
      else if(show&&playing===show&&!closed&&!document.hidden)voice.play(reply,show);
    }catch{
      if(show&&playing===show)endShow();
      if(!closed)inform("这句没能确认保存，先留在这里。");
    }
    finally{saving=false;update()}
  }
  window.addEventListener("jingy-progress", ({detail:{id,line}})=>{
    if(active?.id!==id||active.reply||closed||document.hidden)return;
    stage.removeAttribute("data-question");
    reader.layout(plain(line));reader.rewind();
  });
  async function ask(){
    const question=words.value.trim();
    if(send.disabled||document.hidden||!question||document.querySelector("dialog[open]"))return;
    // Read one frame only in this explicit submit. Never store the JPEG on a turn.
    let jpeg="";
    try{if(stream)jpeg=frame()}
    catch{inform("还没取到画面，请稍后再发，或先停止分享。");return}
    const turn=active={id:++nextId,question,canRead:voice.enabled};
    endShow("reset");
    words.value="";
    update();
    words.focus();
    inform();
    direct("wait",{question});
    reader.layout(plain(question));reader.rewind();
    text("choice","取消");
    try{
      const response=api.ask(turn.id,question,jpeg,turn.canRead);
      jpeg="";
      const reply=await response;
      if(active!==turn||closed)return;
      if(reply.id===turn.id&&reply.silent){
        turn.reply=reply;
        return deliver();
      }
      if(reply.id!==turn.id||!reply.line?.trim())throw Error("没收到这句的回复，请再试试。");
      // DesktopVoice.confirm limits the original line before display whitespace folding.
      turn.canRead=turn.canRead&&reply.line.length<=90;
      turn.reply={...reply,line:plain(reply.line)};
    }catch(e){
      if(active!==turn||closed)return;
      active=null;
      if(!words.value)words.value=question;
      idle();
      update();
      inform(message(e,"没能收到回复，请再试试。"));
      return;
    }
    deliver();
  }
  el("compose").onsubmit=e=>e.preventDefault();
  send.onclick=e=>{if(e.isTrusted)ask()};
  words.oninput=update;
  words.onkeydown=e=>{
    if(e.key!=="Enter"||e.shiftKey||e.isComposing||e.keyCode===229)return;
    e.preventDefault();
    if(e.isTrusted&&!e.repeat)ask();
  };
  el("touch").onclick=()=>words.focus();
  el("talk").onclick=e=>{
    if(e.target.closest("#caption")&&el("caption").tabIndex===0)return;
    if(active)cancel();
    else if(playing)endShow();
    else if(!state&&!loading)load();
    else if(state&&!state.configured&&!loading)el("wardrobe").click();
    else if(stage.dataset.beat==="rest"&&last)perform(last);
    else words.focus();
  };
  document.addEventListener("keydown",e=>{
    if(e.key!=="Escape"||e.isComposing||document.querySelector("dialog[open]"))return;
    if(active)cancel();else if(playing)endShow();
  });
  document.addEventListener("visibilitychange",()=>{
    if(document.hidden){endShow();voice.close()}
    else deliver();
  });

  // Sessions share the wardrobe, never the drafts or the screen selection.
  async function load(title){
    if(loading||saving||closed)return;
    loading=true;
    cancel();
    stopSharing();
    if(state)drafts.set(state.title,words.value);
    endShow("reset");
    stageAct.watch(false);
    update();
    inform();
    text("choice","稍等");
    reader.layout("等我一下。");
    try{
      const fresh=await (title?api.select(title):api.start());
      if(closed)return;
      state=fresh;
      voice.available(state.configured&&state.voice===true);
      text("title",state.title);
      game.title=state.title+" · 切换对话";
      words.value=drafts.get(state.title)||"";
      if(Object.hasOwn(skins,state.skin))outfit=state.skin;
      if(Object.hasOwn(rooms,state.room))setRoom(state.room);
      const previous=state.history.at(-1)?.answer;
      last=previous?{line:plain(previous),mood:"倾听"}:null;
    }catch(e){inform(message(e,"没连上小鲸，请再试试。"))}
    finally{loading=false;idle();update()}
  }
  game.onclick=()=>{
    if(!state)return load();
    el("recent").replaceChildren();
    for(const name of new Set(["闲聊",state.title,...state.titles])){
      const button=document.createElement("button");
      button.textContent=name;
      button.setAttribute("aria-current",name===state.title);
      button.onclick=()=>switchTo(name);
      el("recent").append(button);
    }
    el("nameGame").value="";
    sessions.showModal();
  };
  function switchTo(name){
    if(!name)return;
    sessions.close();
    if(name!==state.title)load(name);
  }
  el("newGame").onsubmit=e=>{e.preventDefault();switchTo(el("nameGame").value.trim())};
  document.querySelectorAll("dialog.sheet").forEach(d=>{
    d.querySelector(".heading button").onclick=()=>d.close();
    d.onclick=e=>{
      if(e.target!==d)return;
      const {left,right,top,bottom}=d.getBoundingClientRect();
      if(e.clientX<left||e.clientX>right||e.clientY<top||e.clientY>bottom)d.close();
    };
  });
  for(const d of document.querySelectorAll("dialog"))d.addEventListener("close",deliver);
  closet.addEventListener("click",async e=>{
    if(!e.target.closest("#looks button,#rooms button"))return;
    const room=stage.dataset.room;
    if(!state||state.skin===outfit&&state.room===room)return;
    state.skin=outfit;state.room=room;
    if(!active)idle();
    try{await api.look(outfit,room)}catch{inform("装扮暂时只在这里生效。")}
  });

  const video=document.createElement("video");
  video.muted=true;
  video.playsInline=true;
  function frame(){
    const [track]=stream.getVideoTracks();
    const w=video.videoWidth,h=video.videoHeight;
    if(!w||!h||video.readyState<2||video.paused||track?.readyState!=="live"||track.muted||!track.enabled)
      throw Error();
    const scale=Math.min(1,720/Math.max(w,h));
    const canvas=document.createElement("canvas");
    canvas.width=Math.max(1,Math.round(w*scale));
    canvas.height=Math.max(1,Math.round(h*scale));
    try{
      canvas.getContext("2d").drawImage(video,0,0,canvas.width,canvas.height);
      const data=canvas.toDataURL("image/jpeg",.77);
      if(!data.startsWith("data:image/jpeg;base64,"))throw Error();
      return data.slice(data.indexOf(",")+1);
    }finally{canvas.width=canvas.height=0}
  }
  function stopSharing(){
    generation++;
    selecting=false;
    if(stream){
      const old=stream;
      stream=null;
      for(const track of old.getTracks())track.stop();
      video.pause();
      video.srcObject=null;
      stageAct.watch(false);
    }
    update();
  }
  watch.onclick=()=>{
    if(stream){stopSharing();inform("已停止分享。");return}
    if(!navigator.mediaDevices?.getDisplayMedia)return inform("当前浏览器无法分享画面。可以继续聊文字。");
    choose.showModal();
  };
  el("skipShare").onclick=()=>choose.close();
  el("pickScreen").onclick=async e=>{
    if(!e.isTrusted||!choose.open||closed||selecting||stream)return;
    choose.close();
    const token=++generation;
    selecting=true;
    update();
    try{
      const selected=await navigator.mediaDevices.getDisplayMedia({video:true,audio:false});
      if(generation!==token||closed){for(const t of selected.getTracks())t.stop();return}
      stream=selected;
      update();
      const [track]=stream.getVideoTracks();
      track.onended=()=>{
        if(token!==generation)return;
        stopSharing();inform("画面分享已结束。");
      };
      video.srcObject=stream;
      await video.play();
      if(token!==generation)return;
      stageAct.watch(true);
      inform("每次发送会附上当时的一张画面。");
    }catch(e){
      if(token===generation){
        stopSharing();
        inform(e.name==="NotAllowedError"?"没有分享画面。":"没能打开画面，可以继续聊文字。");
      }
    }finally{if(token===generation){selecting=false;update()}}
  };
  addEventListener("pagehide",()=>{
    closed=true;
    active=null;
    stopSharing();
    endShow("reset");
    voice.close();
    api?.close();
  });
  load();
})();
