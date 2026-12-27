// The order is shared by all atlases. Each anchor is in a 512 px tile.
const poses = ["倾听", "思考", "讲解", "吐槽", "关心", "开心"];
const cues = {ready:"讲解", hi:"倾听", tease:"吐槽", stuck:"关心", hint:"思考", more:"讲解", clear:"开心"};
// A pose describes what she is doing. Only emotional poses carry over to a weak reply.
const moodHold = {开心:1450, 关心:2800, 吐槽:1650};
const aliases = {neutral:"倾听", happy:"开心", sad:"关心", angry:"关心",
  curious:"思考", question:"思考", think:"思考", awkward:"吐槽", surprised:"思考"};
const realization=/想通了|恍然大悟|原来如此|我想到了|原来是这样|我懂了|我明白了/;

function expression(line, tag="", listening=false) {
  if (poses.includes(tag)) return tag;
  if (Object.hasOwn(aliases,tag)) return aliases[tag];
  // Check the last correction before classifying a quoted success.
  const text=line.trim().split(/但是|不过[，,]|结果却|其实|后来/).at(-1).trim();
  if (/^(?:要是|如果|假如|等我|要怎么|怎么才|能不能)|(?:了吗|了没|了么|了嘛|过了|赢了)[？?]$|(?:了吗|了么|了没)[。]?$/.test(text)) return "思考";
  const lost=/没(?:有)?(?:赢|过关|打过|成功|抓到|通过|考过|修好|搞定|通关|做到)|没过(?!多久|一会|几天)|过不了|没能(?:过|赢)|不算赢|赢不了|不开心/;
  const hurt=/又死|输了|翻车|可惜|难受|委屈|好累|累死|心烦|烦死|崩溃|好疼|歇会|别急|没关系|不想打了/;
  if (lost.test(text) || hurt.test(text)) return "关心";
  if (/赢了|打过了|过关了|通关了|终于过|过啦|^(?:我)?过了[！!。]?$|抓到了|太好了|好耶|太棒|做到了|录取了|通过了|搞定了|修好了|成功了|好开心|太开心|恭喜|漂亮[！!]/.test(text)) return "开心";
  if (/差一点|还差点/.test(text)) return "关心";
  if (!listening && /我才没|我就知道|明明说|说好只|谁说|嘴硬|你管这|不是说好|才不/.test(text)) return "吐槽";
  if (!listening && realization.test(text) && !/[?？]$/.test(text)) return "讲解";
  if (/[?？]|怎么|为什么|要不要|能不能|让我想|好像|等一下|等会儿|等一等|我想想/.test(text)) return "思考";
  if (!listening && /试试|你看|先把|先去|按住|按下|往左|往右|弱[雷暗火冰]|用[雷火]|一环|三环|吸壶|第一步/.test(text)) return "讲解";
  return "倾听";
}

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
    if (current==="倾听") return;
    const delay=hold??(carried ? Math.max(0,holdUntil-performance.now()) : (moodHold[current]||1250));
    holdUntil=moodHold[current] ? performance.now()+delay : 0;
    rest=setTimeout(()=>change("倾听"),delay);
  }
  return {start,phrase,finish,cancel};
}

// Lip registration. Costume art can shift a few pixels relative to the master.
const faceOffsets = {
  sakura: [[-2,-5],[-8,-5],[-9,-7],[-3,-9],[0,-14],[-3,-10]],
  echo:   [[0,-1],[0,-1],[0,-1],[0,0],[0,0],[0,0]],
  base:   [[0,0],[0,0],[0,0],[0,0],[0,0],[0,0]]
};
const lips = [[289,215],[279,213],[256,214],[295,211],[267,230],[263,210]];

// Eye geometry in the open cel. The local X axis follows the head tilt.
const eyeLines = [
  [277,175,.30,[-51,-14,0,12], [14,52,1,13]],
  [265,175,.35,[-53,-15,0,11], [13,49,-2,12]],
  [244,171,.33,[-51,-14,0,14], [14,52,1,15]],
  [278,174,.32,[-51,-14,2,12], [14,51,-1,11]],
  [251,189,.30,[-51,-14,0,12], [14,52,0,13]]
];
const gestureEyes = [
  [271,192,.22,[-51,-15,-4,12],[17,55,-4,13]],
  [250,208,.24,[-54,-17,-4,12],[14,52,-5,14]],
  [249,172,.30,[-54,-17,0,14],[15,55,0,15]],
  [271,176,.35,[-54,-17,0,14],[14,53,0,15]],
  null,[249,180,.30,[-54,-17,0,14]]
];
// Frame rectangles in portraits/eyelids. One eye occupies 380 px per row.
// Y, height, reference line, ink scale, lid offset and upper arc height.
const lidKeys=[
  null, [192,104,62,.15,1,7.3], [296,68,35,.235,3.5,4.3],
  [364,44,22,.27,5.5,1.5], [408,62,26,.25,4,0]
];
const takes=new WeakMap();
function loadTake(node,skin,n){
  const take={step:0,ready:false,since:performance.now()};
  takes.set(node,take);
  const extra=skin==="extra", line=(extra?gestureEyes:eyeLines)[n];
  if(!line || (reduced.matches&&!node.hasAttribute("data-manual")))return;
  const open=new Image(), lids=new Image();
  open.src=extra?"collection/extra.webp":art(skin);
  lids.src=art("eyelids");
  const canvas=document.createElement("canvas");
  canvas.width=canvas.height=512;
  canvas.className="cel";
  canvas.setAttribute("aria-hidden","true");
  const ctx=canvas.getContext("2d");
  if(!ctx)return;
  ctx.imageSmoothingQuality="high";
  const [x,y,slope,...eyes]=line;
  const [dx,dy]=extra?[0,0]:skin==="sakura"?[[-5,-6],[-9,-6],[-10,-8],[-5,-10],[0,-16]][n]:faceOffsets[skin][n];
  const ox=n%3*512,oy=Math.floor(n/3)*512;
  const drawOpen=()=>ctx.drawImage(open,ox,oy,512,512,0,0,512,512);
  // The two rows of skin bases have no eyes or eyelashes. Feather only the
  // outer edge once, clear of the pupils, before the first blink.
  const plate=document.createElement("canvas");
  plate.width=144;
  plate.height=96;
  const mask=plate.getContext("2d");
  if(!mask)return;
  function prepare(){
    mask.save();
    mask.translate(72,48);
    mask.transform(1,-slope,0,1,0,0);
    mask.filter="blur(1.6px)";
    for(const [a,b,edge,depth] of eyes){
      mask.beginPath();
      if(mask.roundRect)mask.roundRect(a-6,edge-depth-5,b-a+12,depth*2+10,11);
      else mask.rect(a-6,edge-depth-5,b-a+12,depth*2+10);
      mask.fill();
    }
    mask.restore();
    mask.globalCompositeOperation="source-in";
    mask.drawImage(lids,Math.min(n,4)*144,extra?96:0,144,96,0,0,144,96);
  }
  take.squint=extra?n===0||n===1:n===3;
  // Keep the same pixels for both irises, even during a sidelong glance.
  // Only the opening and the lash drawing change as the eye closes.
  take.draw=step=>{
    ctx.globalCompositeOperation="copy";
    drawOpen();
    take.step=step;
    if(!step)return;
    ctx.globalCompositeOperation="source-atop";
    ctx.drawImage(plate,x+dx-72,y+dy-48);
    ctx.save();
    ctx.translate(x+dx,y+dy);
    ctx.transform(1,-slope,0,1,0,0);
    const [src,h,baseline,scale,drop,rise]=lidKeys[step];
    for(const [i,[a,b,edge,depth]] of eyes.entries()){
      const c=(a+b)/2, cy=edge+drop;
      const lower=edge+depth*(step===3 ? .79 : 1);
      if(step!==4){
        ctx.save();
        ctx.beginPath();ctx.moveTo(a+3,cy);
        ctx.quadraticCurveTo(c,cy-2*rise,b-3,cy);
        ctx.quadraticCurveTo(c,2*lower-cy,a+3,cy);
        ctx.clip();ctx.resetTransform();drawOpen();ctx.restore();
      }
      // A second ink pass retains tapered tips at small display sizes.
      for(let pass=0;pass<2;pass++)
        ctx.drawImage(lids,i*380,src,380,h,a,cy-baseline*scale,b-a,h*scale);
    }
    ctx.restore();
  };
  take.loaded=Promise.all([open.decode(),lids.decode()]).then(()=>{
    if(takes.get(node)!==take)return;
    prepare();
    take.draw(0);
    node.querySelector(".cel")?.remove();
    node.prepend(canvas);
    node.style.backgroundImage="none";
    take.ready=true;
  }).catch(()=>{take.failed=true});
}
function aperture(node,amount){
  const take=takes.get(node);
  if(!take?.ready)return;
  const step=amount<.1 ? 0 : amount<.38&&!take.squint ? 1 : amount<.69 ? 2 : amount<.94 ? 3 : 4;
  if(step!==take.step)take.draw(step);
}

// Each pose specifies a fixed cover for the original ink, then the
// angle, width and height of the mouth in the same 512px coordinate space.
const articulation = [
  [22,13,-15,26,13], [23,16,-22,27,12], [24,19,-18,29,19],
  [25,17,-26,29,12], [14, 8,-13,15,10], [26,23,-17,35,25]
];
function facial(skin,n) {
  const [dx,dy]=faceOffsets[skin][n], [x,y]=lips[n];
  const [rx,ry,tilt,width,height]=articulation[n];
  const unit=v=>(v/5.12)+"cqw";
  const soft=n===4, smile=n===2||n===5;
  // The corners stay in the face's coordinate system, including at a
  // syllable boundary. No frame samples or stretches the cheek or jaw.
  let result=`<i class="lip${smile?" smile":""}" aria-hidden="true"
    style="left:${unit(x+dx-26)};top:${unit(y+dy-23)};width:${unit(52)};height:${unit(46)};--rx:${unit(rx)};--ry:${unit(ry)}">
    <svg viewBox="-26 -23 52 46"><g transform="rotate(${tilt}) scale(${width/28} ${height/15})">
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
  if (n===2) result+='<svg class="doodle" viewBox="0 0 80 55" fill="none" stroke="currentColor" stroke-width="2.35" stroke-linecap="round" stroke-linejoin="round"><path pathLength="1" d="M12 37C7 26 17 15 32 18S54 41 64 25Q58 18 61 12Q68 13 69 21Q73 14 78 16Q77 26 68 28C57 56 21 51 12 37M12 35Q19 39 24 34M26 29h1M38 37q4 8 10 2"/><path pathLength="1" d="M25 12Q21 5 16 9M29 12Q29 2 35 5M34 13Q41 7 43 12"/></svg>';
  return result;
}

const portrait=document.getElementById("portrait");
const reduced=matchMedia("(prefers-reduced-motion: reduce)");
function art(id) {return "portraits/"+id+".webp"}
function showPose(skin,tag) {
  const n=poses.indexOf(tag);
  if (portrait.dataset.skin===skin && portrait.dataset.pose===tag) return;
  resetLids();
  if(portrait.dataset.skin!==skin){
    delete portrait.dataset.gesture;
    const sticker=document.querySelector('#charm[data-atlas="moods"]');
    if(sticker)sticker.hidden=true;
  }
  portrait.dataset.skin=skin;
  portrait.dataset.pose=tag;
  portrait.style.backgroundImage='url("'+art(skin)+'")';
  portrait.style.backgroundPosition=(n%3*50)+"% "+Math.floor(n/3)*100+"%";
  portrait.innerHTML=facial(skin,n);
  loadTake(portrait,skin,n);
  if (!window.stageAct && !reduced.matches) {
    // The standalone viewer has no director. In chat the director already
    // moves the whole figure on the syllable, leaving the cel free to breathe.
    for(const a of portrait.getAnimations())if(!a.animationName)a.cancel();
    if(tag==="开心"||tag==="关心"){
      const lift=tag==="开心"?-1.65:.58;
      portrait.animate([{transform:"none"},{transform:"translateY("+lift+"%)",offset:.32},{transform:"none"}],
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
function blinkAmount(t){
  const ease=x=>x*x*(3-2*x);
  return t<=0||t>=blinkDuration?0:t<86?ease(t/86):t<106?1:1-ease((t-106)/130);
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
  function schedule(){
    const id=requestAnimationFrame(tick);
    if(node===portrait)blinkFrame=id;
  }
  function tick(now){
    if(takes.get(node)!==take)return;
    const t=elapsed?elapsed():Math.max(0,now-start);
    if(t>=blinkDuration||document.hidden||reduced.matches)return aperture(node,0);
    aperture(node,blinkAmount(t));
    schedule();
  }
  schedule();
}
setTimeout(blink,2600);
document.addEventListener("visibilitychange",resetLids);
reduced.addEventListener("change",()=>{
  resetLids();
  if(!reduced.matches&&portrait.dataset.skin&&!takes.get(portrait)?.ready)loadTake(portrait,portrait.dataset.skin,poses.indexOf(portrait.dataset.pose));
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
