const cues = {ready:"讲解", hi:"倾听", tease:"吐槽", stuck:"关心", hint:"思考", more:"讲解", clear:"开心"};
// A pose describes what she is doing. Only emotional poses carry over to a weak reply.
const moodHold = {开心:1450, 关心:2800, 吐槽:1650, 惊讶:650};

// All timers belong to the current line. Clothes can be changed without touching this state.
function createActing(display) {
  let tagged=false, current="倾听", holdUntil=0, carried=false, rest, beat;
  function change(tag) {
    current=tag;
    display(tag);
  }
  function cancel(reset=false) {
    clearTimeout(rest);
    clearTimeout(beat);
    if (reset) {holdUntil=0;change("倾听")}
  }
  function start(line,tag="",listening=false) {
    cancel();
    tagged=Boolean(tag);
    carried=false;
    const target=expression(line,tag,listening);
    // Don't smile through a correction, direct address or scene change.
    if (!tag && !listening && target==="倾听" && performance.now()<holdUntil &&
        /^(嗯+|好|对|是啊|真的|我知道了)[。！!， ]*$/.test(line)) {carried=true;return}
    change(target);
    holdUntil=performance.now()+(moodHold[target]||0);
  }
  function phrase(line,track) {
    if (tagged || reduced.matches || !track) return;
    const gap=/[12]0{4,}[12]/.exec(track);
    if (!gap || gap.index<6 || gap.index>track.length-13) return;
    const sentences=line.match(/[^。！？!?]+[。！？!?]?/g)||[];
    if (sentences.length!==2) return;
    const [first,tail]=sentences;
    const before=expression(first), after=expression(tail);
    if (after==="倾听" || before===after) return;
    change(before);
    beat=setTimeout(()=>start(tail,after),(gap.index+1)*80+100);
  }
  function finish(hold) {
    cancel();
    if (current==="倾听"&&hold==null) return;
    const delay=hold??(carried ? Math.max(0,holdUntil-performance.now()) : (moodHold[current]||1250));
    holdUntil=moodHold[current] ? performance.now()+delay : 0;
    rest=setTimeout(()=>change("倾听"),delay);
  }
  return {start,phrase,finish,cancel};
}

// Lip registration. Costume art can shift a few pixels relative to the master.
const faceOffsets = {
  sakura: [[-2,-5],[-8,-5],[-9,-7],[-3,-9],[0,-14],[-3,-10]],
  fox:    [[-2,-5],[0,-5],[-1,-8],[-2,-9],[10,-14],[0,-10]],
  echo:   [[0,-1],[0,-1],[0,-1],[0,0],[0,0],[0,0]],
  base:   [[0,0],[0,0],[0,0],[0,0],[0,0],[0,0]]
};
const lips = [[289,215],[279,213],[256,214],[295,211],[267,230],[263,210]];

// Anchors for the five generated frames of each expression, in 512 px cels.
// The smiling pose needs no blink. The last gesture closes just the open eye.
const eyeLines=[[277,175],[265,175],[244,171],[278,174],[251,189]];
const gestureEyes=[[271,192],[250,208],[249,172],[271,176],null,[249,180]];
const takes=new WeakMap();
// Retain just the current outfit and the shared gesture sheet. Returning to
// a static face must not wait for a fresh CSS image load after a blink.
const actorSheets={};
// In Android WebView the first crop of an HTML image can stall the main
// thread for four frames. Decode the bundled bytes off that path.
async function decodeSheet(src,low){
  if(location.origin==="https://appassets.androidplatform.net"&&window.createImageBitmap){
    const response=await fetch(src,{mode:"same-origin",credentials:"omit",redirect:"error"});
    if(!response.ok)throw Error("Missing sheet");
    return createImageBitmap(await response.blob());
  }
  return decodeImage(src,low);
}
async function decodeImage(src,low){
  const image=new Image();
  if(low)image.fetchPriority="low";
  image.src=src;
  await image.decode();
  return image;
}
function loadCelSheet(src,low=true){
  const sheet={src};
  // One image fallback also handles older WebViews or a failed prefetch.
  sheet.ready=decodeSheet(src,low).catch(()=>decodeImage(src,low))
    .then(image=>sheet.image=image,()=>null);
  return sheet;
}
function actorSheet(skin){
  const extra=skin==="extra",key=extra?"gesture":"outfit";
  if(actorSheets[key]?.skin!==skin){
    const sheet=loadCelSheet(extra?"collection/extra.webp":art(skin),extra);
    sheet.skin=skin;
    actorSheets[key]=sheet;
    sheet.ready.then(image=>{
      if(!image&&actorSheets[key]===sheet)delete actorSheets[key];
    });
  }
  return actorSheets[key];
}
// Register the incoming drawing at the previous gaze, then let it settle.
// Move the whole cel including the live lips. Never overlay a second face.
const gaze=new WeakMap();
let handoff,settling;
function clearHandoff(){
  handoff=null;
  settling?.animation.cancel();
  settling=null;
}
function handoffCel(node){
  if(handoff||!window.stageAct||document.hidden||reduced.matches||portrait.hasAttribute("data-manual"))return;
  if(node===portrait&&portrait.hasAttribute("data-gesture"))return;
  const old=node.querySelector("canvas.cel");
  const origin=gaze.get(node);
  if(!origin||old?.dataset.owner!==portrait.dataset.skin)return;
  const from=origin.slice();
  if(settling?.node===node){
    const progress=settling.animation.effect.getComputedTiming().progress??1;
    from[0]+=settling.x*(1-progress);
    from[1]+=settling.y*(1-progress);
  }
  clearHandoff();
  handoff=from;
  // The same beat can retire a gesture, update the underlying portrait
  // and start another drawing. Settle only the one that reached the screen.
  queueMicrotask(()=>{
    if(handoff!==from)return;
    handoff=null;
    const node=portrait.dataset.gesture?document.getElementById("gesture"):portrait;
    const to=gaze.get(node);
    if(!to||document.hidden||reduced.matches||node.dataset.loading!=null)return;
    const dx=from[0]-to[0],dy=from[1]-to[1],dist=Math.hypot(dx,dy);
    if(dist<2)return;
    const gain=Math.min(1,18/dist),x=dx*gain,y=dy*gain;
    const fit=node.style.transform;
    const animation=node.animate({transform:[
      `translate(${x/5.12}%,${y/5.12}%) ${fit}`,`translate(0%,0%) ${fit}`
    ]},{duration:165,easing:"cubic-bezier(.28,.12,.29,1)"});
    settling={node,animation,x,y};
    animation.onfinish=()=>{if(settling?.animation===animation)settling=null};
  });
}
function paintCel(node,{image,src},n){
  const canvas=node.querySelector("canvas.cel")||document.createElement("canvas");
  if(!canvas.parentNode){
    canvas.width=canvas.height=512;
    canvas.className="cel";
    canvas.setAttribute("aria-hidden","true");
  }
  const ctx=canvas.getContext("2d");
  if(!ctx){
    node.style.backgroundImage='url("'+src+'")';
    node.style.backgroundSize="300% 200%";
    node.style.backgroundPosition=n%3*50+"% "+Math.floor(n/3)*100+"%";
    return null;
  }
  if(node.style.backgroundImage)node.style.backgroundImage="";
  if(node===portrait)handoffCel(node);
  ctx.clearRect(0,0,512,512);
  ctx.drawImage(image,n%3*512,Math.floor(n/3)*512,512,512,0,0,512,512);
  canvas.dataset.sheet=src.split("/").pop();
  canvas.dataset.owner=portrait.dataset.skin;
  if(!canvas.parentNode)node.prepend(canvas);
  return ctx;
}
function loadTake(node,skin,n,onPaint){
  const take={step:0,ready:false,since:performance.now()};
  takes.set(node,take);
  const sheet=actorSheet(skin);
  const active=()=>takes.get(node)===take;
  const show=()=>{
    if(!active())return;
    delete node.dataset.loading;
    if(!sheet.image){
      take.failed=true;
      return;
    }
    const ctx=paintCel(node,sheet,n);
    onPaint?.();
    return ctx;
  };
  const loaded=!!sheet.image;
  if(!loaded)node.dataset.loading="";
  const painted=loaded?Promise.resolve(show()):sheet.ready.then(show);
  const extra=skin==="extra", line=(extra?gestureEyes:eyeLines)[n];
  const fail=()=>{take.failed=true};
  if(!line || (reduced.matches&&!node.hasAttribute("data-manual"))){
    painted.catch(fail);
    return;
  }
  if(!sheet.frames){
    sheet.frames=new Image();
    sheet.frames.onerror=()=>{delete sheet.frames};
    sheet.frames.src=art("eyes-"+skin);
  }
  const {frames}=sheet;
  const [dx,dy]=extra?[0,0]:faceOffsets[skin][n];
  const w=144,h=96,row=n===5?4:n;
  const left=line[0]+dx-w/2, top=line[1]+dy-h/2;
  take.loaded=Promise.all([painted,frames.decode()]).then(([ctx])=>{
    if(!active()||!ctx)return;
    if(frames.naturalWidth!==5*w||frames.naturalHeight!==5*h)throw Error("Blink sheet size");
    // The generated eye frames include the surrounding ink. Replace it 1:1.
    take.draw=step=>{
      ctx.clearRect(left,top,w,h);
      ctx.drawImage(frames,step*w,row*h,w,h,left,top,w,h);
      take.step=step;
    };
    take.draw(0);
    take.ready=true;
  }).catch(fail);
}
function aperture(node,amount){
  const take=takes.get(node), step=Math.round(amount*4);
  if(take?.ready&&step!==take.step)take.draw(step);
}

// Each pose specifies a fixed cover for the original ink, then the
// angle, width and height of the mouth in the same 512px coordinate space.
const articulation = [
  [22,13,-15,26,13], [23,16,-22,27,12], [24,19,-18,29,19],
  [25,17,-26,29,12], [14, 8,-13,15,10], [26,23,-17,35,25]
];
// The conversational drawings have closed mouths and their own lip anchors.
const chatLips={
  base:[[292,219,-22],[278,212,-23],[272,217,-19],null,[269,222,-18],[272,221,-21]],
  fox:[[291,215,-22],[274,208,-25],[268,213,-17],null,[268,220,-14],[269,216,-16]],
  sakura:[[293,215,-22],[276,209,-25],[269,214,-18],null,[269,220,-16],[271,219,-16]],
  echo:[[293,218,-23],[277,212,-24],[270,216,-20],null,[270,222,-17],[271,221,-19]]
};
function facial(skin,n,startled=false,variant) {
  const extra=startled&&skin==="base";
  const [dx,dy]=variant?[0,0]:faceOffsets[skin][n], [x,y]=variant||(extra?[263,218]:lips[n]);
  const [rx,ry,tilt,width,height]=variant?[20,12,variant[2],n===4?16:23,n===4?11:14]:extra?[9,10,-14,14,17]:articulation[n];
  const unit=v=>(v/5.12)+"cqw";
  const soft=n===4||startled, gasp=startled&&!extra, smile=!variant&&!extra&&(n===2||n===5);
  // The corners stay in the face's coordinate system, including at a
  // syllable boundary. No frame samples or stretches the cheek or jaw.
  let result=`<i class="lip${smile||gasp?" smile":""}" aria-hidden="true"
    style="left:${unit(x+dx-26)};top:${unit(y+dy-23)};width:${unit(52)};height:${unit(46)}">
    <svg viewBox="-26 -23 52 46">
      <defs><radialGradient id="lipTint">
        <stop offset=".8" stop-color="#fcdfd7"/><stop offset="1" stop-color="#fcdfd7" stop-opacity="0"/>
      </radialGradient></defs>
      <ellipse rx="${rx}" ry="${ry}" fill="url(#lipTint)"/>
      <g transform="rotate(${tilt}) scale(${gasp ? .58 : width/28} ${height/15})">
      ${gasp?'<ellipse class="seam" fill="#ac6363" rx="6.8" ry="4.2"/>':""}
      ${smile?'<path class="seam" fill="#985959" d="M-14 -1C-12 2 6 4 13 -2C10 3 -11 5 -14 0Z"/>':""}
      <g class="vowel">
        ${soft?`
        <path fill="#995958" d="M-13 2C-13 -7 12 -7 12 0C12 11 -11 12 -13 2"/>
        <path fill="#e98d8b" d="M-11 3C-8 -2 6 -3 10 0C9 10 -9 10 -11 3"/>`:`
        <path fill="#934e52" d="M-14 -1Q-1 -7 13 -3C16 12 -8 18 -14 -1"/>
        <path fill="#d97878" d="M-11 0Q2 -4 12 -2C14 12 -8 16 -11 0"/>
        <path fill="#ffa297" d="M-10 4Q-2 -.5 11 3C8 12 -6 13 -10 4"/>
        <path fill="#fff8f0" d="M-10 -2Q-1 -5 10 -3Q6 -1.5 -10 -2"/>`}
      </g>
    </g></svg>
  </i>`;
  if (n===2&&!extra&&!variant) result+='<svg class="doodle" viewBox="0 0 80 55" fill="none" stroke="currentColor" stroke-width="2.35" stroke-linecap="round" stroke-linejoin="round"><path pathLength="1" d="M12 37C7 26 17 15 32 18S54 41 64 25Q58 18 61 12Q68 13 69 21Q73 14 78 16Q77 26 68 28C57 56 21 51 12 37M12 35Q19 39 24 34M26 29h1M38 37q4 8 10 2"/><path pathLength="1" d="M25 12Q21 5 16 9M29 12Q29 2 35 5M34 13Q41 7 43 12"/></svg>';
  return result;
}

const portrait=document.getElementById("portrait");
const reduced=matchMedia("(prefers-reduced-motion: reduce)");
function art(id) {return "portraits/"+id+".webp"}
// [uniform scale, left, top] in the source cel's 512-unit square.
// Register against this outfit's resting face. Move the ink and lips together.
const poseFit={
  fox:{
    portrait:{0:[.98,6,4],1:[.98,5,4],2:[.98,26,9],3:[.98,2,10],4:[.98,11,6],5:[.97,24,12],gasp:[.98,6,9]},
    chat:[[0.97,9,2],[0.947,26,11],[0.938,33,9],[0.951,20,7],[0.944,32,4],[0.935,35,7]],
    comic:[[0.975,7,0],[0.912,33,21],[0.944,26,5],[0.98,5,4],[0.907,35,6],[0.901,36,22]]
  },
  base:{
    portrait:{2:[1,21,4],3:[1,-4,3],4:[1,13,0],5:[1,17,6]},
    chat:[[0.933,21,11],[0.924,33,16],[0.93,36,12],[0.917,32,14],[0.917,41,11],[0.905,44,14]],
    comic:[[0.957,13,4],[0.896,39,26],[0.926,32,10],[0.95,15,10],[0.907,36,7],[0.906,36,23]]
  },
  sakura:{
    portrait:{2:[1,24,6],3:[1,-4,5],4:[1,9,0],5:[.98,21,9],gasp:[1,0,4]},
    chat:[[0.969,8,3],[0.949,24,11],[0.942,32,7],[0.95,21,7],[0.942,32,4],[0.927,37,7]],
    comic:[[0.973,8,0],[0.919,31,20],[0.951,24,4],[0.979,5,4],[0.93,29,1],[0.908,34,21]]
  },
  echo:{
    portrait:{2:[1,21,3],3:[1,-4,2],4:[1,13,0],5:[1,17,5],gasp:[1,0,1]},
    chat:[[0.934,21,9],[0.918,34,17],[0.923,38,12],[0.927,29,11],[0.914,41,11],[0.901,45,13]],
    comic:[[0.98,7,-1],[0.905,37,23],[0.935,29,7],[0.978,7,4],[0.916,34,4],[0.933,29,17]]
  }
};
// Eye centres on the 512px drawings, including closed-eye reactions.
const chatEyes=[[273,177],[262,171],[261,174],[263,179],[260,182],[254,177]];
const comicEyes=[[273,181],[255,158],[246,183],[270,178],[258,200],[246,162]];
function registerCel(node,skin,sheet,i){
  const fit=poseFit[skin]?.[sheet]?.[i];
  const [scale,left,top]=fit||[1,0,0];
  const pose=i==="gasp"?0:i;
  const eyes=sheet==="chat"?chatEyes[i]:sheet==="comic"?comicEyes[i]:
    sheet==="portrait"?(i==="gasp"&&skin==="base"?gestureEyes[2]:eyeLines[pose]||[249,174]):
    !sheet?gestureEyes[i]||[250,195]:null;
  if(eyes){
    const [dx,dy]=sheet==="portrait"?faceOffsets[skin][pose]:[0,0];
    gaze.set(node,[left+(eyes[0]+dx)*scale,top+(eyes[1]+dy)*scale]);
  }else gaze.delete(node);
  if(!fit){
    node.style.transformOrigin="";
    node.style.transform="";
    return;
  }
  const [s,x,y]=fit;
  node.style.transformOrigin="0 0";
  node.style.transform=`translate(${x/5.12}%,${y/5.12}%) scale(${s})`;
}
function setFace(html){
  // Leave the previous full drawing in place until the next one is ready.
  portrait.querySelectorAll(".lip,.doodle").forEach(node=>node.remove());
  portrait.insertAdjacentHTML("beforeend",html);
}
function conversationPose(still) {
  const {skin,i,sheet}=still;
  const anchor=chatLips[skin]?.[i];
  if(!anchor||!sheet.image||portrait.dataset.skin!==skin||portrait.hasAttribute("data-gesture"))return false;
  resetLids();
  takes.delete(portrait);
  paintCel(portrait,sheet,i);
  registerCel(portrait,skin,"chat",i);
  portrait.dataset.variant="chat-"+i;
  delete portrait.dataset.loading;
  setFace(facial(skin,i,false,anchor));
  return true;
}
// The pointing cel has its own eyelids. Other outfits reuse the resting
// drawing for a gasp, with extra space above it for the upward movement.
function drawing(skin,tag){
  const startled=tag==="惊讶", extra=startled&&skin==="base";
  const n=startled?(extra?2:0):poses.indexOf(tag);
  return {startled,extra,n};
}
function showPose(skin,tag,refresh=false) {
  if(!refresh&&portrait.dataset.skin===skin&&portrait.dataset.pose===tag&&!portrait.dataset.variant&&!takes.get(portrait)?.failed)return;
  const {startled,extra,n}=drawing(skin,tag);
  delete portrait.dataset.variant;
  resetLids();
  if(portrait.dataset.skin!==skin){
    clearHandoff();
    delete portrait.dataset.gesture;
    const sticker=document.querySelector('#charm[data-atlas="moods"]');
    if(sticker)sticker.hidden=true;
  }
  portrait.dataset.skin=skin;
  portrait.dataset.pose=tag;
  loadTake(portrait,extra?"extra":skin,n,()=>{
    registerCel(portrait,skin,"portrait",startled?"gasp":n);
    setFace(facial(skin,n,startled));
  });
  if (!window.stageAct && !reduced.matches) {
    // The standalone viewer has no director. In chat the director already
    // moves the whole figure on the syllable, leaving the cel free to breathe.
    for(const a of portrait.getAnimations())if(!a.animationName)a.cancel();
    if(tag==="开心"||tag==="关心"){
      const lift=tag==="开心"?-1.65:.58;
      portrait.animate([{translate:"0 0"},{translate:"0 "+lift+"%",offset:.32},{translate:"0 0"}],
        {duration:tag==="开心"?410:620,easing:"ease-out"});
    }
  }
}
const blinkDuration=236;
let blinkFrame=0, lastBlink=-Infinity;
function resetLids(){
  cancelAnimationFrame(blinkFrame);
  aperture(portrait,0);
}
// Give all three passing drawings at least 20 ms on the way down.
// A quicker close and slower reopening fit the same pause in a spoken line.
const blinkCuts=[12,32,54,76,116,144,178,216];
function blinkAmount(t){
  const i=blinkCuts.findIndex(cut=>t<cut);
  return i<0?0:Math.min(i,8-i)/4;
}
function blink(){
  setTimeout(blink,3200+Math.random()*3600);
  if(mouthTimer||window.stageAct?.speaking||portrait.hasAttribute("data-gesture")||
     portrait.parentElement.hasAttribute("aria-busy"))return;
  tryBlink(portrait);
}
// All automatic blinks share a cooldown, including the separate gesture cels.
function tryBlink(node,elapsed){
  const now=performance.now(), take=takes.get(node);
  if(!take?.ready||now-take.since<350||now-lastBlink<3100)return;
  blinkOnce(node,elapsed);
}
function blinkOnce(node,elapsed){
  const take=takes.get(node);
  if(!take?.ready)return;
  if(node.hasAttribute("data-manual")||document.hidden||reduced.matches)return;
  const start=performance.now();
  lastBlink=start;
  let next=0;
  function schedule(){
    const id=requestAnimationFrame(tick);
    if(node===portrait)blinkFrame=id;
  }
  function tick(now){
    if(takes.get(node)!==take)return;
    const t=elapsed?elapsed():Math.max(0,now-start);
    if(t>=blinkDuration||document.hidden||reduced.matches)return aperture(node,0);
    // A missed refresh can span two cels. Show one per paint while the
    // older one is still timely. Catch up on long stalls or a seek.
    while(next<blinkCuts.length&&t-blinkCuts[next]>40)next++;
    if(next<blinkCuts.length&&t>=blinkCuts[next]){
      aperture(node,blinkAmount(blinkCuts[next++]));
    }
    schedule();
  }
  schedule();
}
setTimeout(blink,2600);
document.addEventListener("visibilitychange",resetLids);
document.addEventListener("visibilitychange",clearHandoff);
reduced.addEventListener("change",()=>{
  clearHandoff();
  resetLids();
  if(portrait.dataset.variant)showPose(portrait.dataset.skin,portrait.dataset.pose);
  else if(!reduced.matches&&portrait.dataset.skin&&!takes.get(portrait)?.ready)
    showPose(portrait.dataset.skin,portrait.dataset.pose,true);
});
let mouthTimer;
function closeMouth() {
  clearTimeout(mouthTimer);
  mouthTimer=0;
  portrait.dataset.mouth="0";
}
// Each step lasts 80 ms. Sleep through rests and sustained vowels.
function mouthShapes(track) {
  return track.replace(/2{3,}/g,run=>"2"+"3".repeat(run.length-2)+"2");
}
function speak(track,clock) {
  closeMouth();
  if (reduced.matches || !track) return;
  resetLids();
  // Open further on a held vowel, easing back for its release.
  const shapes=mouthShapes(track);
  function tick() {
    const now=Math.max(0,clock()*1000), i=Math.floor(now/80);
    if (i>=shapes.length) return closeMouth();
    if (!document.hidden) portrait.dataset.mouth=shapes[i];
    let j=i+1;
    while (shapes[j]===shapes[i]) ++j;
    mouthTimer=setTimeout(tick,Math.max(18,80*j-now));
  }
  tick();
}
