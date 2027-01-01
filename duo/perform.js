// A line has at most two turns of its own. Read the voice clock, never the
// duration of the network request. Character offsets match DOM string offsets.
const spokenLength=s=>s.replace(/[，。？！…、,!?；;\s]/gu,"").length;
function clauseStarts(line){
  line=beatPunctuation(line);
  return Array.from(line.matchAll(/[，。？！…、,!?；;]+/gu),m=>m.index+m[0].length)
    .filter(i=>spokenLength(line.slice(0,i))&&spokenLength(line.slice(i)));
}
function speechTimes({line,track="",marks=[],turn}){
  line=beatPunctuation(line);
  const first=track.search(/[123]/), voiced=[];
  for(let i=0;i<track.length;i++)if(+track[i])voiced.push(i*80);
  const start=first<0?0:first*80, end=(voiced.at(-1)??0)+80;
  let points=[[0,start]];
  for(const [i,t] of marks){
    if(i<0||i>=line.length||t<0||t>end+100||i<points.at(-1)[0])continue;
    if(i===0)points[0][1]=t;
    else if(t>=points.at(-1)[1])points.push([i,t]);
  }
  // Offline voices have only amplitude samples. Match clause starts to nearby
  // re-entries after a pause, with voiced time as a fallback for the other words.
  if(!marks.length&&voiced.length){
    // Punctuation occupies caption offsets, never voiced frames. A trailing
    // “?!” must not pull a short last clause ahead of the actual breath.
    const count=spokenLength(line)||1,cuts=clauseStarts(line);
    const breaths=voiced.filter((t,j)=>j&&t-voiced[j-1]>=240);
    for(const [n,i] of cuts.entries()){
      // A slower first clause can take far more than its share of characters.
      // If every boundary has its own pause, pair the onsets in speech order.
      if(breaths.length===cuts.length){points.push([i,breaths[n]]);continue}
      const estimate=Math.min(voiced.length-1,Math.round(spokenLength(line.slice(0,i))/count*voiced.length));
      const reach=Math.max(2,Math.round(.12*voiced.length));
      let best=estimate;
      for(let d=0;d<=reach;d++){
        const near=[estimate+d,estimate-d].find(j=>voiced[j]-voiced[j-1]>=240);
        if(near!==undefined){best=near;break}
      }
      if(voiced[best]>points.at(-1)[1])points.push([i,voiced[best]]);
    }
  }
  // A native pitch turn identifies one phrase. Keep the other measured
  // breaths wherever their order is consistent with that anchor.
  if(turn&&turn[1]>start){
    const [cut,ms]=turn;
    points=[...points.filter(([i,t])=>i<cut&&t<ms),turn,...points.filter(([i,t])=>i>cut&&t>ms)];
  }
  points.push([line.length,Math.max(end,points.at(-1)[1])]);
  return offset=>{
    const j=points.findIndex(([i])=>i>offset);
    if(j<0)return points.at(-1)[1];
    if(j===0)return points[0][1];
    const [a,t]=points[j-1], [b,u]=points[j];
    return Math.round(t+(u-t)*(offset-a)/(b-a));
  };
}
// Each cue belongs to one audible turn. Only local, named assets can be played.
window.stageAct=(()=>{
  const touch=el("touch"), thought=el("thought");
  touch.append(el("stickers").content.cloneNode(true));
  thought.append(el("littleWhale"));
  thought.insertAdjacentHTML("beforeend", `
    <g class="pages" stroke="#754652" stroke-width="2" stroke-linejoin="round">
      <path fill="#ffd38f" d="M36 23Q47 21 55 26Q63 21 74 23V44Q65 42 55 46Q47 42 36 44Z"/>
      <path fill="#fffdf3" d="M38 19Q47 18 55 24Q63 18 72 19V39Q63 38 55 44Q48 38 38 39Z"/>
      <path d="M55 24V44M42 25L49 27M42 31L49 33M61 27L68 25M61 33L68 31"/>
      <path fill="#ffefd1" d="M55 24Q62 17 70 16V36Q63 36 55 44Z"/>
    </g>
    <g class="memory" fill="#ffe4a5" stroke="#644357" stroke-width="2" stroke-linejoin="round">
      <path d="M34 22L63 14L69 39L40 46Z"/>
      <path fill="#fffef5" d="M44 18L76 22L72 46L40 42Z"/>
      <path fill="#8ec5ef" d="M45 37L54 28L59 34L64 31L69 40Z"/>
      <circle cx="66" cy="27" r="3"/>
    </g>
    <g class="bearings">
      <g transform="translate(55 32) scale(.444)"><use href="#tideDial"/><use class="needle" href="#northFin"/></g>
    </g>
    <g class="loot">
      <use href="#tideChest" transform="translate(50 33) scale(.42)"/>
      <g class="key"><use href="#tideKey" transform="translate(73 24) rotate(24) scale(.52)"/></g>
    </g>
    <g class="hug" stroke="#624257" stroke-width="3">
      <use href="#love" fill="#ffa49a" transform="translate(55 31) scale(.55)"/>
      <path fill="none" d="M45 27Q46 23 49 23" stroke="#fffceb" stroke-width="2.4" stroke-linecap="round"/>
    </g>
    <g class="swimmer" stroke="#464569" stroke-width="2" stroke-linejoin="round" stroke-linecap="round">
      <path fill="#8ec5ef" d="M32 35C32 19 52 16 60 28Q66 34 69 33Q66 26 71 24L76 27Q85 24 81 31Q79 39 69 37C59 48 34 47 32 35Z"/>
      <path d="M38 37Q48 40 56 35" fill="none" stroke="#fff6de" stroke-width="3.5"/>
      <circle cx="43" cy="31" r="1.4"/><path d="M36 31l2 1" stroke="#ff9593" stroke-width="2.5"/>
      <path class="spout" d="M43 19Q42 13 37 15M44 18Q49 10 53 14" fill="none"/>
    </g>`);
  const motions=new Set();
  const pending=new Set();
  let bodyMotion;
  actorSheet("extra"); // Preload, but never hold on to a failed image.
  const frame=document.createElement("span");
  frame.id="gesture";
  touch.append(frame);
  let question="",firstWord=false,beatName="",entered=0,interrupted=-Infinity,glanced=-Infinity;
  let partialTimer,heardMood="",idleIndex=0,glanceKind="",prefix=0;
  // A short visual cooldown, never a copy of the dialogue. Only a cue that
  // reached its syllable counts. Interrupting the setup doesn't consume it.
  const recentAccents=[];
  let noticing=false,waitAccent,glanceAccent,careUntil=0,lingering=false;
  // The editor emits a stream of changing hypotheses. Ack the first words,
  // then require a stable emotional cue before changing pose, once per phrase.
  document.addEventListener("input",e=>{
    if(beatName!=="listen"||e.target.id!=="words"||!e.target.readOnly||
       el("recording")?.hidden!==false||reduced.matches||document.hidden)return;
    const text=e.target.value.slice(prefix).trim();
    if(firstWord){
      if(!text)return;
      firstWord=false;
      // A first word can land before the listening arcs have faded out.
      // Hand over the same space beside the ear instead of stacking decals.
      for(const id of ["listenMark","question"])
        for(const a of el(id).getAnimations({subtree:true}))a.cancel();
      move(touch,{translate:["0","0 1.45%","0 -.27%","0"]},490);
      pop("heard",0,840);
    }
    const face=listeningFace(text);
    if(face===heardMood)return;
    heardMood=face;
    clearTimeout(partialTimer);
    if(face===portrait.dataset.pose)return;
    partialTimer=setTimeout(()=>{
      if(beatName==="listen"&&!document.hidden&&!reduced.matches){
        hideGesture();
        acting.start("",face);
        move(touch,{rotate:["0","-1.15deg","0"]},760);
      }
    },face==="开心"?650:face==="思考"?490:310);
  },true);
  function hideGesture(){
    if(portrait.dataset.gesture)handoffCel(frame);
    takes.delete(frame);
    delete portrait.dataset.gesture;
  }
  let actingOut=false;
  function cancel(hold=false){
    actingOut=false;
    noticing=false;
    delete touch.dataset.dream;
    delete touch.dataset.focus;
    delete touch.dataset.slow;
    clearTimeout(partialTimer);
    clearTimeout(alarm);clearTimeout(take?.release);take=null;closeMouth();
    for(const id of pending)clearTimeout(id);
    for(const anim of motions)anim.cancel();
    pending.clear();motions.clear();
    if(!hold)hideGesture();
    resetLids();
  }
  function later(ms,fn){
    const id=setTimeout(()=>{pending.delete(id);fn()},Math.max(0,ms));
    pending.add(id);
  }
  function move(node,keys,duration,delay=0,iterations=1,easing="ease-in-out"){
    if(reduced.matches||document.hidden)return;
    // The first word can interrupt the listening lean, and the first syllable
    // can arrive during a breath. Only one of them should steer her shoulders.
    if(node===touch)bodyMotion?.cancel();
    const a=node.animate(keys,{duration,delay,iterations,easing});
    if(node===touch)bodyMotion=a;
    if(take)a.playbackRate=audio.playbackRate;
    motions.add(a);
    a.onfinish=a.oncancel=()=>motions.delete(a);
    return a;
  }
  function pop(id,delay=0,duration=1540,direction=1){
    const node=el(id);
    if(!node)return;
    if(id==="startle"){
      move(node,[
        {opacity:0,transform:"translate(-9px,9px) scale(.4)"},
        {opacity:1,transform:"translate(2px,-2px) scale(1.1)",offset:.14},
        {opacity:1,transform:"none",offset:.26},
        {opacity:1,transform:"none",offset:.68},
        {opacity:0,transform:"translate(5px,-5px) scale(.95)"}
      ],820,delay,1,"linear");
      [...node.children].forEach((ray,i)=>move(ray,
        [{scale:0,opacity:0},{scale:1.13,opacity:1,offset:.14},{scale:1,opacity:1,offset:.24},{scale:1,opacity:1}],
        820-32*i,delay+32*i,1,"ease-out"));
      return;
    }
    if(id==="snicker"||id==="doubleTake"){
      const laugh=id==="snicker";
      // The strokes already ease in. A second slow ramp on their parent
      // made the reaction appear a quarter second after the face changed.
      move(node,[{opacity:0},{opacity:1,offset:.11},{opacity:1,offset:.72},{opacity:0}],
        laugh?880:1050,delay,1,"linear");
      [...node.children].forEach((stroke,i)=>move(stroke,[
        {opacity:0,scale:.32,translate:"6px 4px"},
        {opacity:1,scale:1.18,translate:"-2px -1px",offset:.22},
        {opacity:1,scale:.96,translate:"-5px -3px",offset:.64},
        {opacity:0,scale:.8,translate:"-9px -6px"}
      ],laugh?342:764,delay+i*71,laugh?2:1,"ease-out"));
      return;
    }
    if(id==="glimmer"){
      // Two glints catch the light in succession, once, on the punchline.
      move(node,{opacity:[0,1,1,1,0]},960,delay);
      [...node.children].forEach((star,i)=>move(star,[
        {opacity:0,scale:.05,rotate:"-34deg"},{opacity:1,scale:1.18,rotate:"2deg",offset:.34},
        {opacity:1,scale:1,rotate:"8deg",offset:.72},{opacity:0,scale:.05,rotate:"34deg"}
      ],730,delay+i*145));
      return;
    }
    if(id==="tangle"){
      move(node,{opacity:[0,1,1,1,0],translate:["0 5px","0","0 -5px"]},1300,delay);
      move(node,{strokeDasharray:["1","1"],strokeDashoffset:[1,0]},560,delay);
      return;
    }
    if(id==="bead"){
      move(node,[
        {transform:"translate(-5px,-10px) scale(.18)",opacity:0},
        {transform:"translate(-1px,1px) scale(1.08)",opacity:1,offset:.17},
        {transform:"translate(0,0) scale(1)",opacity:1,offset:.35},
        {transform:"translate(2px,4px)",opacity:1,offset:.77},
        {transform:"translate(3px,10px) scale(.86)",opacity:0}
      ],duration,delay,1,"linear");
      return;
    }
    const soft=id==="tea"||id==="cheeks"||id==="nest";
    move(node,[
      {opacity:0,transform:soft?"translateY(5px)":"scale(.52) rotate(-13deg)"},
      {opacity:1,transform:soft?"none":"scale(1.06) rotate(2deg)",offset:.16},
      {opacity:1,transform:"none",offset:.29},
      {opacity:1,transform:"translateY(-2px)",offset:.78},
      {opacity:0,transform:"translateY(-8px)"}
    ],duration,delay,1,"linear");
    if(id==="rubber")move(node.querySelector(".rub"),{translate:["0","-9px 3px","0"]},214,delay+350,4);
    if(id==="tea")move(node.querySelector(".steam"),{translate:["0","0 -7px"],opacity:[0,1,0]},800,delay+260,2);
    if(id==="memo"){
      move(node.querySelector(".scrawl"),{strokeDasharray:["1","1"],strokeDashoffset:[1,0]},1120,delay);
      move(node.querySelector(".pencil"),{translate:["-17px -27px","3px -30px","-15px -10px","3px -12px","-9px 0","3px 1px"]},1120,delay);
    }
    if(id==="lensProp")move(node,{translate:["0","-12px 4px","0"]},1050,delay+100);
    if(id==="compass"){
      const needle=node.querySelector(".needle");
      const rotate=[-42,58,21,34].map(angle=>angle*direction+"deg");
      needle.style.rotate=rotate.at(-1);
      move(needle,{rotate},840,delay);
    }
    if(id==="treasure"){
      move(node.querySelector(".key"),{translate:["-10px 16px","2px -3px","0"],rotate:["-24deg","8deg","0"]},630,delay);
      move(node.querySelector(".shine"),{scale:[0,1.28,0]},540,delay+380);
    }
    if(id==="shower"||id==="eureka")move(node,{rotate:["-7deg","7deg","-7deg"]},500,delay+180,2);
    if(id==="finder"){
      move(node.querySelector(".dart"),{translate:["11px 1px","-6px -2px","0"]},670,delay);
      move(node.querySelector(".flash"),{scale:[0,1.24,1],opacity:[0,1,1]},duration-320,delay+320);
    }
    if(id==="tickets")move(node.querySelector(".stub"),{rotate:["0","-29deg","-23deg","-23deg","0"]},duration,delay);
    if(id==="vinyl"){
      move(node.querySelector(".turn"),{rotate:["0","310deg"]},duration,delay,1,"linear");
      move(node.querySelector(".note"),{translate:["0 8px","5px -6px"],opacity:[0,1,1,0]},780,delay+190);
    }
    if(id==="flutter"){
      move(node,{scale:[1,1.14,1]},330,delay+180,2);
      move(node.querySelector(".echo"),{translate:["-3px 5px","3px -6px"],opacity:[0,1,1,0]},860,delay+260);
    }
    if(id==="clutch"){
      move(node.querySelector(".press"),{scale:[1,.6,1]},208,delay+230,3);
      move(node.querySelector(".zip"),{opacity:[0,1,0]},208,delay+230,3);
      move(node,{rotate:["0","-9deg","5deg","0"]},480,delay+170);
    }
    if(id==="whiteFlag"){
      // The flag goes up just as she drops her shoulders.
      move(touch,[
        {transform:"none"},{transform:"translateY(1.85%) rotate(1.35deg)",offset:.26},
        {transform:"translateY(1.45%) rotate(.98deg)",offset:.52},
        {transform:"translateY(-.25%)",offset:.83},{transform:"none"}
      ],720,delay);
      move(node,{rotate:["0","-12deg","10deg","-4deg","5deg","0"]},820,delay+90);
      move(node.querySelector(".cloth"),{scale:["1",".81 1","1 .94",".92 1","1"],rotate:["0","8deg","-4deg","4deg","0"]},830,delay+150);
    }
    if(id==="finMedal"){
      move(node.querySelector(".coin"),{translate:["0 -10px","0 4px","0 -2px","0"]},460,delay);
      move(node.querySelector(".glint"),{scale:[.1,1.25,.1],rotate:["-30deg","12deg","35deg"],opacity:[0,1,0]},520,delay+305);
    }
    if(id==="nest"){
      move(node.querySelector(".quilt"),{translate:["0 4px","0 -4px","0 -3px","0"]},1230,delay);
      move(node.querySelector(".wish"),{translate:["-4px 8px","0","4px -8px"],opacity:[0,1,1,0]},910,delay+265);
    }
    if(id==="keepsake"){
      move(node.querySelector(".print"),{translate:["-8px 14px","0 -5px","0"],rotate:["-14deg","5deg","0"]},510,delay);
      move(node.querySelector(".develop"),{opacity:[0,0,1]},580,delay);
      move(node.querySelector(".glint"),{opacity:[0,1,0],scale:[.1,1.24,.1],rotate:["-26deg","16deg","35deg"]},465,delay+340);
    }
    if(id==="paperVoyage"){
      move(node.querySelector(".hull"),{translate:["-7px 2px","-4px -4px","0 1px","6px -3px"],rotate:["-3deg","6deg","-4deg","4deg"]},duration,delay);
      move(node.querySelector(".spray"),{translate:["0 10px","-2px -5px","-5px -2px"],opacity:[0,1,0]},650,delay+220);
    }
    if(id==="finParfait"){
      move(node.querySelector(".flan"),{scale:["1",".92 1.11","1.14 .84",".94 1.07","1.04 .96","1"]},830,delay+40);
      move(node.querySelector(".cherry"),{rotate:["0","-27deg","16deg","-8deg","0"]},745,delay+128);
      move(node.querySelector(".jiggle"),{scale:[.85,1.19],opacity:[0,1,0]},260,delay+152,2);
    }
    if(id==="teamBells"){
      for(const side of [-1,1]){
        const angles=[0,19,-3,11,0,5,0].map(a=>a*side+"deg");
        move(node.querySelector(side<0?".bellA":".bellB"),{rotate:angles},950,delay+45);
      }
      move(node.querySelector(".ring"),{scale:[.74,1.16],opacity:[0,1,0]},300,delay+258,2);
    }
    if(id==="windStep"){
      move(node.querySelector(".rush"),{translate:["7px 0","-6px 0"],opacity:[0,1,0]},265,delay+118,3);
      move(node.querySelector(".shoe"),{translate:["-8px 3px","0 -5px","6px 1px","0"],rotate:["0","-9deg","4deg","0"]},715,delay+51);
      move(node.querySelector(".wing"),{rotate:["0","17deg","0"]},300,delay+40,3);
    }
    if(id==="puzzlePair"){
      move(node.querySelector(".slider"),{translate:["19px -14px","15px -6px","0","3px 0","0"],rotate:["21deg","3deg","0","0","0"]},715,delay+58);
      move(node.querySelector(".fixed"),{translate:["0","-4px 0","0"]},270,delay+353);
      move(node.querySelector(".lock"),{opacity:[0,1,0],scale:[0,1.32,.12],rotate:["-25deg","15deg","32deg"]},550,delay+403);
    }
    if(id==="lastHeart"){
      move(node.querySelector(".pulse"),{scale:[1,1.16,.94,1.1,1,1]},587,delay+70,2);
      move(node.querySelector(".thump"),{opacity:[0,1,0,0],scale:[.83,1.03,1.16,1.16]},587,delay+70,2);
    }
  }
  // Whole poses from collection/extra, in sheet order. Stay on the speaking
  // portrait if the sheet is still loading or another outfit is active.
  const endings=[
    /露馅|心虚|我猜错|被你发现|被逮住|被你逮|穿帮/,
    /记下来|记下了|记一笔|记住这句|记在本子|写进小本/,
    realization,
    /保密|嘘|不剧透|别剧透|先不说|别告诉我答案|我自己推/,
    /歇会|歇一|休息|喝茶|喝口|好累|困了|收工|今天到这/,
    /偷笑|没绷住|笑死|憋笑|害羞|嘿嘿|逗你的/
  ];
  function gesturePose(i,spoken=false,still){
    const sheet=still?.sheet||actorSheet("extra");
    if(i<0||document.hidden||reduced.matches||portrait.dataset.skin!==(still?.skin||"base")||
       !sheet.image)return;
    const key=still?still.name+"-"+i:String(i);
    if(portrait.dataset.gesture!==key){
      handoffCel(portrait.dataset.gesture?frame:portrait);
      registerCel(frame,portrait.dataset.skin,still?.name,i);
      takes.delete(frame);
      if(still)paintCel(frame,sheet,i);
      else loadTake(frame,"extra",i);
      portrait.dataset.gesture=key;
      move(frame,{translate:[i===2?"0 1.3%":"0 -.5%","0 0"]},210);
    }
    if(still){
      if(still.name==="chat"){
        seenChat(i);
        // The first listening cel belongs to this wait. Hand it straight to
        // the voice, or retire it when the long-wait animation takes over.
        if(!still.hold)later(1590,hideGesture);
        return;
      }
      if(still.name==="comic"){
        // Clear the old hold behind the new cel. Otherwise the previous
        // speaking face flashes back between the hand pose and listening.
        acting.cancel(true);
        choose(still.reprise,"comic:"+i,()=>{
          recentComic.unshift({i,at:performance.now()});
          recentComic.length=Math.min(2,recentComic.length);
        });
        if(!still.hold)later([1120,1280,1370,1330,1290,1160][i],hideGesture);
        return;
      }
      later(still.name==="cozy"?(still.i===3?2440:1620):1360,hideGesture);
      return;
    }
    // During speech, the next syllable ends this pose on the voice clock.
    if(spoken)return;
    if(i!==4)later([640,940,760,910,0,530][i],()=>{
      if(portrait.dataset.gesture===String(i))tryBlink(frame);
    });
    later(i===4||portrait.dataset.pose==="关心"?2850:1830,hideGesture);
  }
  const lastAction=new Float64Array(performanceScore.slots).fill(-Infinity);
  // Pick one cut-in from the same atlas as the art book. Never guess a model URL.
  const items=[
    [/薯片|点心|饼干|肚子|饿了/,"desk",6],
    [/咖啡|喝茶|奶茶|热牛奶/,"desk",5],
    [/抱抱|抱一下|抱枕/,"desk",4],
    [/掌机|手柄|手搓/,"desk",7],
    [/卡带|换卡/,"desk",8],
    [/信封|情书|写封信/,"desk",11],
    [/闹钟|几点了/,"treats",0],
    [/耳机|耳麦/,"treats",1],
    [/下雨|雨伞|带伞/,"treats",2],
    [/许愿|星星/,"treats",3],
    [/鲷鱼烧|鲷烧/,"treats",4],
    [/零花钱|钱包/,"treats",5],
    [/发夹|头饰/,"treats",6],
    [/盖章|认证/,"treats",7],
    [/汽水|苏打|冰淇淋/,"treats",8],
    [/没绷住|笑死我/,"moods",2],
    [/冤枉|不服气/,"moods",0],
    [/一脸懵|看傻|惊呆/,"moods",4],
    [/眼睛亮|太帅了/,"moods",7]
  ];
  const token=document.createElement("i");
  token.id="charm";token.setAttribute("aria-hidden","true");touch.append(token);
  function charm([,atlas,i],duration){
    if(atlas==="moods"&&portrait.dataset.skin!=="base")return;
    token.hidden=false;
    token.dataset.atlas=atlas;
    const cols=atlas==="desk"?4:3;
    token.style.backgroundImage="url(collection/"+atlas+".webp)";
    token.style.backgroundSize=cols*100+"% 300%";
    token.style.backgroundPosition=i%cols*100/(cols-1)+"% "+Math.floor(i/cols)*50+"%";
    pop("charm",0,duration);
    if(atlas==="treats"&&i===7){
      // Press the seal once, after the name is spoken.
      move(token,{translate:["0 -8%","0 6%","0 -1%","0"],rotate:["-9deg","6deg","2deg","0"]},420,285);
    }
  }
  // Keep context for one exchange. Prevent a thrown-away remark, a denial
  // or another player's action from turning into a physical gag.
  const no=/不要|不用|别再|不准|别给|并没|没猜错|没记|没笑|不累|不想休息|别笑|别偷笑|[没不别]有?害羞/;
  function ending(line,query,mood){
    const last=line.split(/但是|不过|其实|后来|结果/).at(-1);
    const tired=/歇会|歇一|休息|喝口|好累|困了|收工|今天到这/;
    if(/嘘|保密|不剧透|先不说/.test(last))return 3;
    if(mood==="关心")return !no.test(last)&&tired.test(last+" "+query)?4:-1;
    for(const phrase of last.split(/[。！？…，,!?；;]+/u).reverse()){
      if(no.test(phrase))continue;
      const i=endings.findIndex(test=>test.test(phrase));
      if(i!==-1)return i;
    }
    if(/别剧透|别告诉我答案|我自己推/.test(query))return 3;
    return !no.test(query)&&tired.test(query)?4:-1;
  }
  // A happy voice is not a win. Keep question marks and conditional clauses
  // until both the confetti and the controller pose have checked the result.
  function confirmedWin(line){
    const sentence=line.match(/[^。！？!?]+[。！？!?]*/gu)?.at(-1)||"";
    if(roundResult(sentence)!=="开心")return;
    const win=victory.exec(sentence);
    if(win)win.index+=line.lastIndexOf(sentence);
    return win;
  }
  // These sheets contain complete stills, with no blink or mouth layers. Decide
  // what to decode during speech but wait for the actual end before showing it.
  const closers={
    play:[
      /捏.{0,2}汗|紧张|手心.{0,3}汗|屏住.{0,2}呼吸|吓我一跳|就剩.{0,3}血|最后一滴血/,
      victory,
      /我瞅瞅|我看看|仔细看|眯着眼|有点可疑|不对劲|看清了/,
      /噗|笑出声|偷笑|偷乐|笑死|憋笑|嘿嘿|没绷住|忍不住笑|嘴角.{0,3}压|逗笑/,
      /你管这叫|说好只|不是说好|无语|离谱|我服了|又来这套|这也行/,
      /打得漂亮|厉害|牛啊|真行|高手|这操作|有点东西|太强|真棒|好帅/
    ],
    cozy:[
      /戴.{0,2}耳机|我听着|我在听|听你说|你接着说|听听歌|这首歌|这段音乐|唱片/,
      /哈欠|犯困|睁不开|打个?盹|睡一会|睡会儿|我困|困了/,
      /[倒捧喝递].{0,3}茶|热茶|暖暖手|热可可|热牛奶|热饮|歇一?会|歇一歇|暖一暖|喝口水|喝口热的/,
      /抱抱|抱一个|抱一下|靠过来|靠一会|我陪你|我在这儿|缓一缓|慢慢来/,
      /爆米花|看戏|吃瓜|接着看|坐前排|往下看|坐好看|等着看|看看后面/,
      /晚安|拜拜|挥挥?手|再见|明天见|明儿见|下次见|回头见|睡个好觉/
    ]
  };
  const wardrobes={
    base:{play:"play",cozy:"cozy",comic:"comic",chat:"chat"},echo:{play:"echo-play",comic:"echo-comic",chat:"echo-chat"},
    sakura:{cozy:"sakura-cozy",comic:"sakura-comic",chat:"sakura-chat"},fox:{comic:"fox-comic",chat:"fox-chat"}
  };
  const sheets=new Map();
  function outfitStill(name,i){
    const skin=portrait.dataset.skin,atlas=wardrobes[skin]?.[name];
    if(!atlas||reduced.matches)return;
    let sheet=sheets.get(atlas);
    if(!sheet){
      // Keep at most two 1536x1024 sheets (12 MiB decoded).
      if(sheets.size===2)sheets.delete(sheets.keys().next().value);
      sheet=loadCelSheet("collection/"+atlas+".webp");
      sheets.set(atlas,sheet);
      sheet.ready.then(image=>{
        if(!image&&sheets.get(atlas)===sheet)sheets.delete(atlas);
      });
    }
    return {skin,name,i,sheet};
  }
  // The same expression can have a second drawing. Record only a drawing
  // that actually made it on screen. Never retain the words or speaker.
  const lastChat=new Float64Array(6).fill(-Infinity);
  let spokenCel=-1;
  function seenChat(i){lastChat[i]=performance.now()}
  function listeningCel(i,delay,allowed,hold=false){
    const still=outfitStill("chat",i);
    if(!still)return;
    later(delay,()=>{
      if(!allowed()||take||portrait.dataset.gesture)return;
      // Entering the mic is an explicit handoff. Idle business must not
      // consume the ear gesture intended for the player's first words.
      if(beatName!=="listen"&&performance.now()-lastChat[i]<8400)return;
      gesturePose(i,false,{...still,hold});
    });
  }
  // A hand or gaze can change within the same mood. Use a real phrase
  // boundary, leaving any explicit acting beats and short replies alone.
  function converse(events,turns,score,line,at,aside,reprise){
    const {head,final,cut,mid,quiet}=score;
    const own=unquoted(line);
    if(mid||quiet||spokenLength(own)<5)return;
    const end=at(line.length),start=at(0);
    // A long first pause may leave half a story to tell. Keep looking for
    // a later phrase that the drawing can carry through to the last word.
    // A speaking cel holds to the end. Wait until the last quote is over.
    const split=cut?undefined:clauseStarts(own).filter(i=>own.slice(i)===line.slice(i)).map(at)
      .find(t=>t-start>=620&&end-t>=650&&end-t<=2950);
    if(!split&&own!==line)return;
    const pose=split?final:head;
    // An unprompted observation can underline its second phrase. Don't ask
    // for the player's attention with a listening pose during a short aside.
    if(aside&&(!split&&!cut||pose==="倾听"||pose==="关心"))return;
    // Upright listening is a setup. Save the cupped ear for a real
    // handoff, rather than holding it all the way to the punchline.
    if(pose==="倾听"&&cut&&final==="吐槽")return;
    const joking=score.action===10||score.action===17;
    const idx=({倾听:0,思考:1,讲解:2,关心:4,开心:5,吐槽:joking?5:1})[pose];
    if(idx==null||pose==="吐槽"&&[14,16].includes(score.action))return;
    const t=split??start,span=(turns[0]??end)-t;
    if(span<640||span>2950)return;
    // A long clause followed by a new question can outlast the normal
    // hand-pose cooldown. Give the most recent spoken drawing another beat.
    const rest=spokenCel===idx?12000:7200;
    if(!split&&!choose(reprise,"lead",()=>performance.now()-lastChat[idx]>=rest))return;
    const still=outfitStill("chat",idx);
    if(!still)return;
    if(split)turns.push(split);
    events.push([t,()=>{
      // A measured cadence can move a late phrase past the cooldown.
      if(!choose(reprise,"hand",()=>performance.now()-lastChat[idx]>=rest))return;
      if((!take.live||take.voiced)&&portrait.dataset.pose===pose&&conversationPose(still)){
        choose(reprise,"spoken",()=>{seenChat(idx);spokenCel=idx});
      }
    }]);
  }
  // One full pose after the punchline. Keep the speaking face visible until
  // the last PCM sample, even when the cel itself covers the mouth.
  const recentComic=[];
  function comicStill(line,score,action,flag){
    const {final,voice,level,restrained}=score;
    if(restrained||voice!==final||!["吐槽","开心"].includes(final)||line!==unquoted(line)||
       /别笑|别闹|没开玩笑|不许笑|不是笑你|不剧透|保密/.test(line))return;
    const now=performance.now();
    if(now-recentComic[0]?.at<7500)return;
    // These are compatible alternatives for a *generic* shoulder cue.
    // Never turn a glance into a confession or a player's mistake into applause.
    const own=/(?:我|咱这).{0,4}(?:猜错|嘴快|说早|出糗|丢脸|这张嘴|露馅|穿帮|心虚)/.test(line);
    let choices;
    if(flag)choices=[3];
    else if(action>=12){
      if(action===15&&(!/我|认栽|认输|认了|算输/.test(line)||/[？?]|要是|如果|没认|不认|别认|他认|她认|你认/.test(line)))return;
      choices=[action-12];
    }else if(final==="吐槽"&&action){
      if(own)choices=[2,4];
      else if(level===2&&line.length<=8)return;
      else if(action===10)choices=level===3||/[！!]$/.test(line)?[5,0]:[0,1];
      else if(action===9)choices=/[？?]|还得|偏偏|反倒|结果|居然/.test(line)?[4,1]:[1,0];
      else choices=/[？?]$/.test(line)?[1,4]:/还得|反而|偏偏/.test(line)?[4,0]:[0,1];
    }else return;
    const i=choices.find(n=>!recentComic.some((shown,j)=>
      shown.i===n&&now-shown.at<(j===0?150000:96000)));
    if(i!==undefined)return outfitStill("comic",i);
  }
  function prepareStill(line,mood){
    const skin=portrait.dataset.skin, atlases=wardrobes[skin];
    if(reduced.matches||!atlases||(skin==="base"&&ending(line,question,mood)!==-1))return;
    if(mood==="关心"&&quietCompany(question)&&!/别|不要|不想|不能|不陪/.test(line))return outfitStill("cozy",3);
    const last=line.split(/但是|不过|其实|后来|结果/).at(-1);
    const parts=last.split(/[。！？…，,!?；;]+/u).reverse();
    for(const text of parts){
      if(!text||no.test(text)||/别|不要|不想|没有|没能|没过|没赢|没打过|不是我|不困/.test(text))continue;
      for(const name of Object.keys(atlases)){
        if(!closers[name]||name==="play"&&mood==="关心")continue;
        const i=closers[name].findIndex(rule=>rule.test(text));
        if(i<0||i===1&&name==="play"&&(mood!=="开心"||!confirmedWin(line)))continue;
        if(mood==="关心"&&(i===0||i===4))continue;
        return outfitStill(name,i);
      }
    }
  }
  // A full cel can cover a short interjection. Leave the moving mouth visible
  // for the following clause, and for longer descriptions of the same action.
  function interjection(line,mood,at){
    const i=ending(line,"",mood);
    if(![2,3,5].includes(i))return;
    const parts=[...line.matchAll(/[^。！？…，,!?；;\s]+/gu)];
    for(const [j,part] of parts.entries()){
      const phrase=part[0], match=(i===3?/^嘘+$/:endings[i]).exec(phrase);
      if(!match||no.test(phrase)||phrase.length>match[0].length+2)continue;
      const word=part.index+stress(match);
      const start=Math.max(0,at(word)-(i===3?0:95));
      const end=parts[j+1]?at(parts[j+1].index)-130:Infinity;
      if(end-start>=300)return {i,start,end};
    }
  }
  function detail(line,mood,tool,cut){
    const tail=line.slice(cut);
    const cue=(id,m)=>({id,at:cut+(m?.index??0)});
    if(!tool&&!outcome(line)&&!/要是|假如|如果|不算|没能|没[过赢]|[?？]/.test(line)){
      const close=/险胜|丝血(?:反杀|过关|活下|赢)|(?:残血|一滴血).{0,7}(?:过了|过关|活下|赢了|反杀)|差一点就(?:没了|死了|输了)/.exec(line);
      if(close)return {id:"lastHeart",at:close.index};
    }
    const personal=!tool&&mood!=="讲解"&&!/如果|要是|假如|[?？]|(?:别|不用|不想|不让|不要|不肯|不是).{0,4}(?:陪|颁|收回|认栽|举白旗)/.test(line);
    if(mood==="关心"){
      const comfort=personal&&/我陪你|我在这儿|抱一抱|陪你缓|我也得泄气|委屈你了|辛苦你了|(?:^|[，,。])陪着[呢啊。！]*$/.exec(tail);
      if(comfort)return cue("nest",comfort);
      const rest=/歇|今天到这|收工|热的|困|下次|休息|喝口/.exec(tail);
      if(rest)return cue("tea",rest);
      // A sad turn in the story calls for sympathy, even if the player
      // herself is fine. Keep the comfort gesture for a personal exchange.
      const sad=/心疼|太惨了|太难受了|好可怜|真替.{1,6}难过/.exec(tail);
      return sad&&personal&&!/不|别|哪有|才没|「|“/.test(tail)?cue("shade",sad):null;
    }
    if(tool==="web_guide")return null;
    if(!tool){
      const change=sceneChange(question,line);
      if(change)return change;
    }
    if(mood==="开心"&&!outcome(line)&&!/[?？]|如果|假如|要是|[别不没]|[「“]/.test(line)){
      const launch=/(?:终于|总算|咱们|一起|现在)(?:可以|要|能)?(?:出发|上路|启程|开船|起航)/.exec(tail);
      if(launch)return cue("windStep",launch);
    }
    if(personal){
      const retreat=(mood==="吐槽"&&concession(line)&&concession(tail))||
        /我收回|我认栽|我举白旗|算我说早|当我没说|这锅我背|我改口/.exec(tail);
      if(retreat&&line===unquoted(line))return cue("whiteFlag",retreat);
      const invited=/(?:颁|发|授|给).{0,6}奖/.test(question)&&
        !/(?:别|先不|不许|不想|不要|如果|要是|为什么|谁|据说|怎么).{0,9}奖/.test(question);
      const prize=/颁给你|给你颁|奖归你|奖颁给|我封你为|颁个.{0,8}奖/.exec(tail)
        ||invited&&/(?:奖名|奖项|这个奖|这奖)(?:就)?(?:叫|是)|(?:得奖的|获奖者)是/.exec(tail);
      if(prize&&!/没颁|不颁|没拿到|没得奖|取消|收回|系统/.test(line))return cue("finMedal",prize);
    }
    const rubber=/橡皮|铅笔|擦掉|擦什么/.exec(line);
    if(rubber)return {id:"rubber",at:rubber.index};
    const save=/存档|读档/.exec(tail);
    if(save&&!/没存|别存|没读|别读/.test(tail))return cue("saveDisk",save);
    const topic=exploration(tail);
    if(topic&&mood!=="吐槽")return {...cue(topic.id,topic.word),direction:topic.direction};
    const note=/这页|签个名|写进|记下|小本子|记住这句|记一笔/.exec(tail);
    if(note&&!/没记|别记/.test(tail))return cue("memo",note);
    const ticket=/门票|车票|船票|票根|电影票|张票|游乐园的票/.exec(tail);
    if(ticket&&!/没.{0,3}票|退票|买不到|没买|没弄到/.test(tail))return cue("tickets",ticket);
    const record=/唱片|黑胶|留声机/.exec(tail);
    if(record)return cue("vinyl",record);
    const blush=/心动|怦怦|心跳|脸红|害羞|告白|表白/.exec(tail);
    if(blush&&!/不喜欢|[不没别].{0,2}(?:心动|表白|脸红|害羞|告白)|失恋|拒绝/.test(tail))return cue("flutter",blush);
    const dodge=/残血|一滴血|躲开|闪避|连招|这操作|捏.{0,3}手柄/.exec(tail);
    if(dodge&&!/摔|坏了|飘移|漂移|没躲/.test(tail))return cue("clutch",dodge);
    if(!tool){
      // The two sides have just met. Stay neutral about who will win.
      const sentence=line.match(/[^。！？!?]+[。！？!?]*/gu)?.at(-1)||"";
      const clash=/对峙|交火|包围了|围住了|扑过来|迎面撞上|冲过来|杀过来|夹击/.exec(sentence);
      if(clash&&/怪物|只怪|敌|兵|对手|首领|军|魔王|对面|两边|两队|boss/i.test(sentence)&&
         !/如果|应该|也许|假如|要是|没|不会|不再|[?？「“」”]|结束|打完|已经赢/.test(sentence))
        return {id:"clutch",at:line.lastIndexOf(sentence)+clash.index};
      const fork=/(?:选|去|走|救|带|留下|往)[^，。？！]{1,8}还是[^，。？！]{1,8}[？?]/u.exec(line);
      if(fork&&mood==="思考"&&!/不是|别选|没得选|已经|都行|选择了|还是[没不]|[「“]/.test(line))
        return {id:"fork",at:fork.index+fork[0].indexOf("还是")};
      const solved=/拼上了|拼起来了|对上了|串起来了|解开了|连起来了|拼齐了|接上了/.exec(tail);
      if(solved&&/机关|谜|拼图|线索|图案|碎片|两句|暗号|密码|时间线|提示/.test(question+line)&&
          !/没|不一定|弄错|未必|也许|如果|要是|好像|[?？]/.test(line))return cue("puzzlePair",solved);
      const dessert=/布丁|双份焦糖|焦糖奶冻|果冻|甜品|焦糖杯/.exec(tail);
      if(dessert&&!/(?:没|不要|不想|别吃|讨厌|过敏).{0,5}(?:布丁|焦糖|甜品|果冻)|吃坏了/.test(line))return cue("finParfait",dessert);
      const sprint=/冲刺|撒腿|跑得|追上|甩开|快跑|加速|一溜烟|跑酷|飞奔/.exec(tail);
      if(sprint&&!/摔|失败|翻车|别跑|没(?:能)?追上|追不上|跑不动|不要|[别没不].{0,3}(?:冲刺|加速|甩开)/.test(line))return cue("windStep",sprint);
      // Ring when we seal a promise, not when recalling or proposing one.
      const pact=/(?:一言为定|拉[勾钩]|说好[了啦]|成交|就这么定了)[啊呀啦哦]?(?=$|[，,。！!])/.exec(tail);
      if(pact&&personal&&/(?:^|[，,。！!])(?:咱们|咱俩|我们|那就?|好[呀啊]?)?$/.test(tail.slice(0,pact.index))&&
         !/[没不别「“"]|作废|取消|反悔(?!的是)|算了/.test(line)&&
         !/记得|上次|上回|之前|来着|当时|当初|刚才|昨天|说过/.test(question+line))return cue("teamBells",pact);
    }
    for(const item of items){
      const match=item[0].exec(tail);
      if(match&&!/^[号牌队团]/.test(tail.slice(match.index+match[0].length))){
        if(item[1]==="moods"&&portrait.dataset.skin!=="base")
          return cue(item[2]===4?"question":item[2]===7?"cheeks":"bead",match);
        return {...cue("charm",match),item};
      }
    }
    if(mood==="吐槽"&&/露馅|猜错|看错|心虚|穿帮|捂|我才没|逮|装作|橡皮/.test(tail)&&!/没猜错/.test(tail))
      return cue("bead",/露馅|猜错|看错|心虚|穿帮|捂|我才没|逮|装作/.exec(tail));
    if(mood==="吐槽"){
      const dizzy=/眼(?:都|要|快)?花|看晕|看得.{0,5}晕|眼睛.{0,4}打结|晕头转向|头都大了|密集恐惧/.exec(line);
      if(dizzy&&!/没|不晕|不花|如果|[「“]/.test(line))return {id:"tangle",at:dizzy.index};
      const comparison=punchline(line);
      if(comparison)return {id:"glimmer",at:comparison.index};
      const exasperated=/离谱|我服了|无语|又来这套|你管这叫|这也行/.exec(tail);
      if(exasperated)return cue("tangle",exasperated);
      if(banter(question,line)||/嘿嘿|你猜|才不信|还装|装傻|就差|嘴硬/.test(tail))return cue("glimmer");
    }
    const win=mood==="开心"&&confirmedWin(line);
    if(win)return {id:"shower",at:win.index};
    // Cheer her partner on before the result. Never throw victory confetti.
    const cheer=mood==="开心"&&/(?:^|[，。！,!])(?:加油|冲呀|冲啊|稳住|漂亮啊)/.exec(tail);
    const applause=mood==="开心"&&personal&&/(?:给你|为你)(?:鼓(?:个|一下)?掌|喝彩|打气)/.exec(tail);
    if(applause&&!outcome(line)&&!/[不没未别「“]|取消/.test(line))return cue("fan",applause);
    if(cheer&&!outcome(line)&&!/[?？]|如果|假如|别喊|别冲|不想/.test(line))return cue("fan",cheer);
    if(mood==="思考"&&/[?？]/.test(tail))return cue("question");
    if(mood==="讲解"&&/想通|原来|发现|明白|懂了/.test(tail))return cue("eureka",/想通|原来|发现|明白|懂了/.exec(tail));
    if(/夸|喜欢|可爱|好看/.test(tail)&&!/[不没别].{0,2}(夸|喜欢|可爱|好看)/.test(tail))return cue("cheeks");
    return null;
  }
  function accent(effect,duration,reprise){
    // Keep gallery replays exact. In conversation, let the facial expression
    // carry a repeated joke, even with another effect in between.
    if(window.Pocket&&effect.id!=="nest"&&effect.id!=="tea"){
      const key=effect.item?effect.item.slice(1).join("-"):effect.id;
      const now=performance.now();
      if(!choose(reprise,"accent:"+key,()=>{
        if(waitAccent===key||glanceAccent===key&&now-glanced<4800)return false;
        if(recentAccents.some(a=>a.key===key&&now-a.at<45000))return false;
        if(recentAccents.length===2)recentAccents.shift();
        recentAccents.push({key,at:now});
        return true;
      }))return;
    }
    if(effect.item)return charm(effect.item,duration);
    pop(effect.id,0,duration,effect.direction);
  }
  function plan(m){
    return m.score||performanceScore.plan(m,m.auto?"":question,!m.auto&&lingering,reduced.matches);
  }
  // Only memoize the direction of this line. A new play always schedules
  // fresh events against its own audio and resolves the current costume.
  function choose(reprise,key,decide){
    if(!reprise)return decide();
    if(!reprise.has(key))reprise.set(key,decide());
    return reprise.get(key);
  }
  function repriseStill(reprise,key,decide){
    if(!reprise)return decide();
    const ref=choose(reprise,key,()=>{
      const s=decide();
      return s&&[s.name,s.i];
    });
    const still=ref&&outfitStill(...ref);
    return still&&{...still,reprise};
  }
  // Turn toward the upper screen under a blink. The original full cels carry
  // the eyelashes in every outfit. No independent eye patches or idle polling.
  function lookUp(){
    later(55,()=>tryBlink(portrait));
    move(touch,[
      {transform:"none",easing:"ease-out"},
      {transform:"translateY(.88%) rotate(-.55deg)",offset:.10,easing:"ease-in-out"},
      {transform:"translateY(-.6%) rotate(2.35deg)",offset:.25,easing:"ease-out"},
      {transform:"translateY(-.46%) rotate(1.94deg)",offset:.68,easing:"ease-in-out"},
      {transform:"none"}
    ],1260,0,1,"linear");
  }
  // Give a busy screen priority over idle business. One timer, no idle frame loop.
  function available(reaction=false){
    const words=el("words");
    if(document.hidden||take||!["idle","rest","miss","draft","swap"].includes(beatName)||
       document.querySelector("dialog[open]")||document.activeElement===words)return false;
    // Recheck the editor's parked-draft policy at the moment a reaction lands.
    // Reduced motion still allows a quiet change of expression.
    if(reaction&&window.whaleSampleMode)return window.whaleSampleMode()===2;
    return !reduced.matches&&!words?.value;
  }
  function stillOrPose(still,face){
    if(still?.sheet.image&&still.skin===portrait.dataset.skin)gesturePose(still.i,false,still);
    else {acting.start("",face);acting.finish()}
  }
  function daydream(watching){
    if(!available()||!["idle","rest"].includes(beatName))return;
    tryBlink(portrait);
    touch.dataset.dream=watching?"peek":"nap";
    later(2150,()=>delete touch.dataset.dream);
    move(touch,{transform:["none","translate(-1%,.45%) rotate(-1.55deg)","none"]},2150);
  }
  function standby(first=true){
    if(reduced.matches||document.hidden)return;
    later((first?6400:8100)+Math.random()*(first?2850:4300),()=>{
      if(available()&&!motions.size&&!portrait.hasAttribute("data-gesture")){
        const watch=el("watch");
        const watching=watch?.dataset.video==="playing"||watch?.getAttribute("aria-pressed")==="true";
        const n=idleIndex++%4;
        if(n===1){
          // A quiet moment to settle in. Decode only the current outfit.
          const still=outfitStill("cozy",watching?4:0)||outfitStill("play",2);
          later(390,()=>{
            if(!available())return;
            if(still)stillOrPose(still,"思考");
            else if(portrait.dataset.skin==="base")gesturePose(1);
            else {acting.start("","思考");acting.finish()}
          });
        }else if(n===0){
          daydream(watching);
          if(watching)listeningCel(1,350,available);
        }else if(n===2)listeningCel(watching?0:1,220,available);
        else{
          tryBlink(portrait);
          move(touch,{transform:["none","translate(.95%,.7%) rotate(1.8deg)","none"]},2150);
        }
      }
      standby(false);
    });
  }
  function watch(on){
    if(!on){recentAccents.length=0;lastAction.fill(-Infinity);recentComic.length=0;lastChat.fill(-Infinity);spokenCel=-1}
    careUntil=0;
    glanced=-Infinity;glanceKind="";
    if(on)glance("start");
    else if(["idle","rest","miss","draft","swap"].includes(beatName)){
      cancel();acting.cancel(true);standby();
    }
  }
  function leaveNotice(){
    if(!noticing)return;
    cancel();acting.cancel(true);standby();
    glanced=-Infinity;glanceKind="";
  }
  // Silent reactions and post-voice hand poses share the same owner and
  // cancellation queue as speech. Never start a second audio clock for them.
  function mime(steps,level,reprise){
    const skin=portrait.dataset.skin;
    const drawings=steps.map(s=>s.cue>=12&&level>1?outfitStill("comic",s.cue-12):null);
    actingOut=noticing=true;
    function next(i){
      if(document.hidden||document.querySelector("dialog[open]")||skin!==portrait.dataset.skin)
        return leaveNotice();
      hideGesture();
      if(i===steps.length){
        actingOut=noticing=false;
        acting.cancel(true);standby();return;
      }
      const {pose,cue,duration}=steps[i],still=drawings[i];
      const now=performance.now(),rested=choose(reprise,"tail:"+i,()=>now-lastAction[cue]>=18000);
      if(rested&&still?.sheet.image)gesturePose(still.i,false,{...still,hold:true,reprise});
      else acting.start("",pose);
      const id=rested?cue:0;
      const {transform}=performanceScore.motion(pose,id,level);
      const a=move(touch,{transform},duration);
      if(id&&a)markMotion(a,id,now,reprise,"tail:"+i);
      later(duration+(portrait.dataset.gesture?290:65),()=>next(i+1));
    }
    next(0);
  }
  function react(routine,intensity=2,auto=false){
    const steps=performanceScore.routine(routine);
    if(!steps||take||actingOut||document.hidden||document.querySelector("dialog[open]")||
       !["idle","rest","draft","miss","swap"].includes(beatName)||auto&&!available(true))return false;
    cancel();
    if(reduced.matches){
      acting.start("",steps.at(-1).pose);acting.finish();
    }else mime(steps,intensity);
    return true;
  }
  // The native side sends a small cue after rechecking the current frame.
  function glance(kind="read"){
    if(actingOut)return;
    if(!available(kind!=="start")||!el("watch")?.hasAttribute("data-video")&&el("watch")?.getAttribute("aria-pressed")!=="true")return;
    const now=performance.now(),important=kind!=="read"&&kind!=="start";
    if(now-glanced<((important||glanceKind==="start")&&kind!==glanceKind?1700:18000))return;
    if(kind==="notice"&&(careUntil>now||portrait.hasAttribute("data-gesture")))return;
    if(!important&&(motions.size||portrait.hasAttribute("data-gesture")||portrait.dataset.pose!=="倾听"))return;
    cancel();standby();
    glanced=now;glanceKind=kind;glanceAccent=null;
    if(kind==="start"){lookUp();return}
    if(kind==="notice"){
      noticing=true;
      later(2600,()=>{noticing=false});
      // Look towards the upper screen now. Let the actual reply decide
      // whether the moment was funny, surprising, or best left alone.
      if(reduced.matches){acting.start("","思考");acting.finish();return}
      lookUp();
      listeningCel(1,180,()=>available(true));
      return;
    }
    if(kind==="read"){
      // Let the first real excerpt visibly register after the initial look up.
      if(!reduced.matches&&portrait.dataset.skin==="base")gesturePose(1);
      else {acting.start("","思考");acting.finish()}
      move(touch,{transform:["none","translate(-.8%,.62%) rotate(-1.45deg)","rotate(.3deg)","none"]},1160);
      return;
    }
    const cue=emotions.includes(kind)?[kind,performanceScore.accent(kind)]:({
      ask:["思考","question"],choice:["思考","fork"],tense:["关心","clutch",0],
      win:["开心","shower",1],lost:["关心","shade"],find:["讲解","eureka",2],surprise:["惊讶","startle"]
    })[kind];
    if(!cue)return;
    const [face,prop,pose]=cue;
    const still=pose===undefined?null:outfitStill("play",pose);
    move(touch,{translate:["0","0 -.85%","0"]},510);
    later(155,()=>{
      if(!available(true))return;
      stillOrPose(still,face);
      if(face==="惊讶")move(touch,{transform:performanceScore.motion(face).transform},560);
      // One reaction can span a silent glance and the next spoken aside.
      // Count the prop only after it actually had time to appear.
      careUntil=kind==="lost"?performance.now()+4800:0;
      if(!reduced.matches&&!recentAccents.some(a=>a.key===prop&&performance.now()-a.at<4800)){
        pop(prop,40,1380);
        later(180,()=>{glanceAccent=prop});
      }
    });
  }
  // A locked chest is still only a temptation. Don't invent a prize, a
  // successful shortcut, or a route when a player is asking for no hints.
  function exploration(text){
    if(/别剧透|不剧透|别提示|别告诉|不想听|别说|别指路/.test(text))return;
    const chest=/宝箱|箱子|开箱|箱盖|宝藏/.exec(text);
    if(chest&&!/空箱|箱子?怪|没.{0,3}(?:宝箱|箱子|宝藏)|别开|不开|别碰|没东西|是空的/.test(text))
      return {id:"treasure",word:chest};
    const path=/岔路|小路|近路|捷径|绕路|迷路|怎么走|往哪|往[左右东西南北]|[左右][拐转]|地图|指南针/.exec(text);
    if(path&&!/没有.{0,2}(?:路|地图)|别走|别拐|别往/.test(text))
      return {id:"compass",word:path,direction:/往左|左[拐转]/.test(text)?-1:1};
  }
  // Replay just the leaf of the open book. Adjacent sources share a turn.
  let pageAt=-Infinity;
  function turnPage(){
    if(beatName!=="guide"||touch.dataset.focus!=="read"||reduced.matches||document.hidden||
       performance.now()-pageAt<5000||document.querySelector("dialog[open]")||el("words")?.value)return;
    // A real source takes the balloon back from a passing thought.
    delete touch.dataset.dream;
    const leaf=thought.querySelector(".pages path:last-child").getAnimations().find(a=>a.animationName==="leaf");
    if(leaf?.playState!=="finished")return;
    pageAt=performance.now();
    leaf.play();
  }
  function waitForReply(name,m){
    const guide=name==="guide";
    const read=/^(?:帮我|给我)?[念读](?:一下|一遍|读|念)?(?:上[一]?句|这句|这段|这行)(?:台词|对白)?[吧啊。？?！!]*$/.test(question);
    const query=question;
    const quoted=!!m.question&&query!==m.question;
    const recap=/(?:回顾|复盘|从头|捋一捋|梳理|总结).{0,10}(?:这[一]?局|整局|剧情|故事|对话|全程)|(?:这[一]?局|整局|剧情|故事|全程).{0,10}(?:回顾|复盘|梳理|总结|捋)/.test(query);
    const recall=quoted||recap||/记得|还记|上次|上回|刚才|之前|来着|上一句|前面/.test(query);
    const correction=/不对|说错|我是说|我说的是|纠正|改成/.test(query);
    const face=lingering?"关心":listeningFace(query);
    const caring=face==="关心", happy=face==="开心";
    if((happy||caring)&&portrait.dataset.pose!==face)acting.start("",face);
    const topic=exploration(query);
    const player=unquoted(query).trim();
    const contact=/^(?:小鲸[，,\s]*)?(?:小鲸|在吗|在不在|听得见吗|听见了吗|能听到吗|你好|早安|晚安|嗨|哈喽)[呀啊呢嘛～~，。！？,!?.…]*$|(?:应|回|答应)我?(?:一声|一下|一句)(?:就|嘛|吧|呀)/.test(player);
    const chat=!guide&&!read&&!spaceRequested(player)&&!boundary(player);
    const play=chat&&!caring&&!happy&&!correction&&!quoted;
    const sharing=play&&laughingAlong(player);
    const handoff=play&&!recall&&invites(player);
    const surprise=play&&!recall&&!sharing&&!handoff&&caughtOffGuard(player);
    const pointing=play&&!recall&&/(?:你瞧|你看|我还以为|那边|旁边|后头|对面|边上|这小|那位|快看|仔细看)/.test(player);
    const tease=play&&!recall&&
      (face==="吐槽"||ribbing.test(query)||/你(?:是?不是|怎么|又|还|在|偷偷|想|想要|也|可|敢){0,4}(?:憋笑|偷笑|憋得住|笑我|嘴硬)/.test(player));
    const watching=el("watch")?.getAttribute("aria-pressed")==="true"&&
      /屏幕|上屏|画面|看[一看下到见]|写的|这[里儿边张]|哪[里儿个]|什么[字意思]|谁|干嘛/.test(question);
    // A question mark can be a conversational handoff. After a visible
    // thinking pose, listen to it unless there's something to work out.
    const last=Math.max(...lastChat), recent=performance.now()-last<60000;
    const pondering=!contact&&(topic||watching||face==="思考"&&
      (!recent||last!==lastChat[1]||asksForFact.test(player)||/怎么(?!样)|如何|猜|推理|算算/.test(player)));
    const active=()=>touch.getAttribute("aria-busy")==="true"&&!document.hidden&&!reduced.matches;
    function blinkTogether(){
      // The chat drawings have no eyelid strip. Blink on the visible
      // portrait, never on a hidden face behind the drawing.
      if(!portrait.dataset.gesture)tryBlink(portrait);
      // Use the middle of the portrait's blink. Switch ink cels
      // together so the open eyes and the lash strokes never overlap.
      if(!touch.dataset.dream||touch.dataset.dream==="joy")return;
      move(thought.querySelector(".miniEyes"),{opacity:[0,0]},94,55);
      move(thought.querySelector(".miniLids"),{opacity:[1,1]},94,55);
    }
    // A short turn gets just the acknowledgement. Keep a feeling that
    // already has its own face through a longer wait.
    if(guide&&m.resume){
      touch.dataset.focus="read";
    }else if(guide||(correction&&!caring&&!happy)){
      touch.dataset.focus="search";
      pop(guide?(m.tool==="web_guide"?"lensProp":"memo"):"rubber",0,1120);
      later(1170,()=>{if(active())touch.dataset.focus=guide?"read":"recall"});
    }else if(caring||happy){
      touch.dataset.focus="care";
      touch.dataset.dream=caring?"hug":"joy";
    }else if(sharing){
      touch.dataset.dream="joy";
    }else if(surprise){
      touch.dataset.dream="wow";
      acting.start("","惊讶");
    }else if(quoted||recap){
      touch.dataset.focus="search";
      const key=recap?"paperVoyage":"keepsake";
      pop(key,0,1200);
      // A fast reply cancels this timer before a pop was really visible.
      later(180,()=>{waitAccent=key});
      later(1230,()=>{if(active())touch.dataset.focus=recap?"read":"recall"});
    }else if(read)touch.dataset.focus=recall?"rewind":"read";
    else if(recall)touch.dataset.focus="recall";
    else if(topic)touch.dataset.focus=topic.id;
    else if(watching){
      touch.dataset.focus="search";
      pop("finder",0,1020);
      later(1080,()=>{if(active()){delete touch.dataset.focus;touch.dataset.dream="peek"}});
    }else if(handoff)touch.dataset.dream="note";
    else if(pointing)touch.dataset.dream="peek";
    else if(!contact&&(pondering||!recent))touch.dataset.dream="think";
    const study=guide||read||correction||recall;
    const reflect=!caring&&!happy&&!contact&&!surprise&&!sharing&&!tease&&!handoff&&
      (guide||chat&&!pointing);
    if(!study&&!caring&&!happy&&watching)lookUp();
    else if(surprise)move(touch,{transform:performanceScore.motion("惊讶").transform},560);
    else if(happy)move(touch,{translate:["0","0 -1.45%","0 .2%","0"]},580);
    else if(caring||study)move(touch,{transform:["none","translateY(1.1%) rotate(1.1deg)","none"]},860);
    else if(pondering)move(touch,{rotate:["0","-1.9deg","-1.2deg","0"]},1010);
    else move(touch,{translate:["0","0 1.06%","0 -.19%","0"]},570);
    if(chat&&!surprise){
      // A neutral follow-up can hold a thought instead of cupping her ear again.
      const recentEar=recent&&last===lastChat[0]&&!/(?:别|不用|不要|不必)/.test(player);
      // During a continuous anecdote a quiet nod can be enough.
      const listening=performance.now()-last>13500||recentEar||/[?？]|你|小鲸/.test(player);
      const i=caring?4:happy?5:sharing?3:correction||recall?1:contact?0:tease?3:handoff?2:
        pondering||recentEar?1:listening?0:-1;
      // Cover the base pose before the study timer fires at 410 ms.
      // On a cold atlas the base pose is the only one that will be seen.
      if(i>=0)listeningCel(i,330,active,true);
    }
    if(guide&&reflect&&!m.resume)listeningCel(1,480,active,true);
    // Keep listening through a conversational pause. A question, search
    // or screen inspection has a reason to change the underlying face.
    if(!caring&&!happy&&!contact&&!surprise)later(study?410:710,()=>{
      if(!active())return;
      if(study)acting.start("",reflect?"思考":"讲解");
      else if((tease||sharing)&&chat)acting.start("","吐槽");
      else if(pondering)acting.start("","思考");
    });
    if(reflect){
      // A hand on her chin is a whole cel. Once she has considered the
      // question, uncover the pencil pose so its generated eyelids can move.
      const turn=study||pondering||watching?2210:3120;
      later(turn,()=>{
        if(!active())return;
        if(portrait.dataset.pose!=="思考")acting.start("","思考");
        if(portrait.dataset.gesture?.startsWith("chat-"))hideGesture();
        const cue=performanceScore.motion("思考",watching?11:2);
        move(touch,{transform:cue.transform},cue.duration*1.38);
        // Let the new eyelid strip settle and leave room for an opening
        // glance. The shared blink clock continues to cover a quick reply.
        later(Math.max(460,3280-turn),()=>{if(active())blinkTogether()});
      });
    }
    later(2250,()=>{
      if(!active())return;
      if(!reflect)blinkTogether();
      touch.dataset.slow="";
      if(guide)pageAt=performance.now();
      // Give the cloud back to the little swimmer on a long, ordinary wait.
      // Recall, comfort, search and screen-reading keep their own drawing.
      if(touch.dataset.dream==="think"||(!touch.dataset.dream&&!touch.dataset.focus)){
        delete touch.dataset.dream;
        touch.dataset.focus="drift";
      }
    });
    later(4760,()=>{
      if(!active())return;
      if(reflect){
        if(watching)lookUp();
        else{
          if(!touch.dataset.focus||touch.dataset.focus==="drift")touch.dataset.dream=study?"note":"peek";
          move(touch,{transform:["none","translate(.36%,.88%) rotate(1.36deg)","none"]},1530);
        }
        return;
      }
      if(portrait.dataset.gesture?.startsWith("chat-")){
        hideGesture();
        blinkTogether();
      }else if(chat&&!contact)listeningCel(caring?4:study?1:2,0,active);
      const lean=caring?"translate(.35%,.9%) rotate(.8deg)":study?"rotate(-1.55deg)":"rotate(1.65deg)";
      move(touch,{transform:["none",lean,"none"]},1790);
    });
    later(7900,()=>{
      if(!active())return;
      if(touch.dataset.focus==="drift"){
        delete touch.dataset.focus;
        touch.dataset.dream="think";
      }
      blinkTogether();
      // The opening hand pose needs its full rest. Look back at the
      // player after checking the screen, or rest the chin once more.
      if(reflect)listeningCel(watching?0:1,1250,active);
      if(watching&&!caring&&!happy&&!study&&!reflect)lookUp();
      else move(touch,{translate:["0","0 .89%","0"]},1560);
    });
    // The ordinary idle blink is suspended while the thought cloud is up.
    // Keep a single cancellable timer alive during a longer pause.
    let breaths=0;
    later(12800,function breathe(){
      if(!active())return;
      const words=el("words");
      if(!document.querySelector("dialog[open]")&&!words?.value&&document.activeElement!==words){
        // Reuse the idle pencil and glance. A quiet look is not a page
        // turn, and a new line cancels both the drawing and its return.
        const previous=touch.dataset.dream;
        if((study&&!previous||previous==="think")&&breaths%3===0&&(!guide||performance.now()-pageAt>5000)){
          const dream=breaths%6===0&&study?"note":"peek";
          touch.dataset.dream=dream;
          move(thought,{scale:[.85,1],opacity:[.3,1]},210);
          later(2150,()=>{
            if(touch.dataset.dream!==dream)return;
            if(previous)touch.dataset.dream=previous;
            else delete touch.dataset.dream;
            move(thought,{scale:[.9,1],opacity:[.4,1]},190);
          });
        }
        blinkTogether();
        if(breaths%2)move(touch,{transform:["none","translateY(.55%) rotate(-.78deg)","none"]},1680);
        breaths++;
      }
      later(4900+Math.random()*2700,breathe);
    });
  }
  function attend(name,m){
    const now=performance.now();
    if(name==="idle"&&m.quiet){
      // Acknowledge a request for silence without opening a speaking turn.
      // Leave enough time for the listening face to settle before the dip.
      move(touch,[
        {transform:"none"},
        {transform:"translateY(-.32%) rotate(.35deg)",offset:.22},
        {transform:"translateY(1.85%) rotate(-1.75deg)",offset:.53},
        {transform:"translateY(-.12%) rotate(.13deg)",offset:.86},
        {transform:"none"}
      ],860,0,1,"ease-in-out");
      later(365,()=>tryBlink(portrait));
    }else if(name==="idle"&&["speak","wait","guide"].includes(beatName)&&now-entered>320){
      interrupted=now;
      move(touch,{transform:["none","translateY(.9%) rotate(-1.6deg)","rotate(.42deg)","none"]},365);
    }
    if(name==="mic")move(touch,{rotate:["0","-1.5deg","0"]},440);
    if(name==="listen"){
      prefix=el("words")?.value.length||0;
      listeningCel(0,270,()=>beatName==="listen"&&portrait.dataset.pose==="倾听");
      listeningCel(1,2750,()=>beatName==="listen"&&!firstWord&&heardMood==="倾听");
      const quick=now-interrupted<850;
      const mark=el("listenMark");
      move(mark,{opacity:[0,1,1,0]},1140);
      [...mark.children].reverse().forEach((arc,i)=>{
        const start=.058*i;
        move(arc,[{opacity:0},{opacity:0,offset:start},{opacity:1,offset:start+.2},
                  {opacity:1,offset:.62+start},{opacity:0}],1140);
      });
      move(touch,[
        {transform:"none"},
        {transform:"translate(-.55%,.64%) rotate(-2.45deg)",offset:quick ? .13 : .23},
        {transform:"translate(-.42%,.44%) rotate(-1.9deg)",offset:.61},
        {transform:"none"}
      ],quick?1020:1420);
      later(3100,()=>{
        if(firstWord){acting.start("","思考");pop("question",0,1000)}
        else move(touch,{rotate:["0","1.5deg","0"]},1380);
      });
    }
    if(name==="wait"||name==="guide")waitForReply(name,m);
    if(name==="check"){
      move(touch,{translate:["0","0 .96%","0"]},580);
      pop("memo",100,1180);
    }
    if(name==="draft"||name==="swap"){
      const swap=name==="swap";
      pop(swap?"rubber":m.uncertain?"question":"checked",40,1100);
      move(touch,{rotate:swap?["0","1.8deg","-1.2deg","0"]:["0","-1.8deg","0"]},590);
      if(m.uncertain&&!swap)later(1180,()=>{acting.start("","思考");acting.finish()});
    }
    if(name==="miss"){
      pop("bead",60,1270);
      move(touch,{translate:["0","0 1.58%","0"]},940);
    }
    if(name==="speak"&&m.live){
      if(m.reading)acting.start("","讲解");
      later(290,()=>{if(!take)move(touch,{translate:["0","0 .67%","0"]},610)});
    }
    beatName=name;entered=now;
    if(["idle","rest","miss","draft","swap"].includes(name))standby();
  }
  function beat(name,m={}){
    if(name==="idle"||name==="wait"||m.auto)waitAccent=null;
    firstWord=name==="listen";heardMood="";
    let pose=-1;
    // A silent native buffer can still deliver an end callback. Do not
    // introduce a final expression or victory pose after an unheard line.
    if(name==="rest"&&(m.interrupted||take?.live&&!take.voiced&&take.quiet!=null)){
      cancel();acting.cancel(true);clearHandoff();
      beatName=name;entered=performance.now();standby();
      return;
    }
    const landing=name==="rest"&&take, still=landing?.still;
    // Give a sigh after a defeat one more beat of company. A new topic, an
    // interruption or an automatic line must not renew this short hold.
    if(name==="rest"||m.auto)
      careUntil=landing?.final==="关心"&&!lingering&&listeningFace(question)==="关心"?performance.now()+4800:0;
    if(name==="rest"&&!landing?.sequence&&still?.name!=="comic"&&landing?.level>1&&!landing.startled&&m.line&&!m.reading&&!m.used&&!m.via&&!reduced.matches&&portrait.dataset.skin==="base"){
      pose=choose(landing.reprise,"ending",()=>ending(m.line,question,landing.final||portrait.dataset.pose));
      if(take?.cue?.i===pose&&Number.isFinite(take.cue.end))pose=-1;
    }
    // Carry the wait drawing through native synthesis. Dropping it when
    // text arrives exposes a stale thinking face before the first sound.
    const hold=name==="speak"&&m.live&&!m.reading&&portrait.dataset.gesture?.startsWith("chat-");
    cancel(hold||pose!==-1&&portrait.dataset.gesture===String(pose));
    if(name==="idle"||m.interrupted)clearHandoff();
    if(name==="wait"||name==="guide"){
      endThought();
      touch.setAttribute("aria-busy","true");
    }
    if(name==="idle"||name==="wait"||m.auto){question="";lingering=false}
    if(name==="wait"&&m.question){
      question=playerAside(m.question);
      lingering=performance.now()<careUntil&&/^(?:唉+|哎+|呜+|嗯+|好吧|唔+)[…。]*$/.test(question);
      careUntil=0;
    }
    if(reduced.matches||document.hidden){beatName=name;entered=performance.now();return}
    if(landing?.sequence){
      beatName=name;entered=performance.now();
      if(landing.tail.length)mime(landing.tail,landing.level,landing.reprise);
      else {acting.start("",landing.final);acting.finish();standby()}
      return;
    }
    attend(name,m);
    if(pose!==-1)gesturePose(pose);
    else if(still)gesturePose(still.i,false,still);
    if(landing&&!portrait.hasAttribute("data-gesture"))settle(landing,m);
    if(landing&&portrait.dataset.variant)acting.finish(740);
  }
  function settle({final,live},{line,reading}){
    // A brisk voice can finish before the estimated last clause. Land on the
    // final expression, never replay skipped props after the voice ends.
    if(live&&portrait.dataset.pose!==final){
      acting.start("",final);acting.finish();
    }
    // Hold the look for the last syllable. A question hands the floor back;
    // a joke hangs a moment longer, then the shoulders relax.
    if(!reading&&/[?？][”」』]?$/u.test(line)&&!["关心","吐槽"].includes(final)){
      // Finish the thought, leave one blink of silence, then turn to listen.
      // A new utterance cancels both the eyelids and the pending head turn.
      acting.finish(735);
      later(385,()=>tryBlink(portrait));
      move(touch,[
        {transform:"none"},{transform:"none",offset:.25},
        {transform:"translate(-.6%,.68%) rotate(-2.18deg)",offset:.47},
        {transform:"translate(-.45%,.51%) rotate(-1.7deg)",offset:.77},
        {transform:"none"}
      ],1710,0,1,"linear");
    }else if(final==="吐槽"){
      move(touch,{rotate:["0","0","1.86deg","1.52deg","0"]},1440);
      later(920,()=>tryBlink(portrait));
    }else if(final==="关心"){
      move(touch,{transform:["none","translate(.45%,1%) rotate(1.32deg)","rotate(.87deg)","none"]},1820);
      later(580,()=>tryBlink(portrait));
    }else if(final!=="开心"){
      move(touch,{translate:["0","0 .65%","0"]},720);
      later(385,()=>tryBlink(portrait));
    }
  }
  function pickup(){
    // A small intake at the next phrase, once per line. Leave major turns to
    // the pose and props instead of adding a second emphasis on top of them.
    if(!take?.pickup||portrait.hasAttribute("data-gesture"))return;
    take.pickup=false;
    move(touch,{translate:["0","0 -.44%","0 .48%","0"]},440);
  }
  function blinkWindows(events,track,marks=[]){
    const windows=[];
    // Only a measured pause with more speech ahead. Leave time to finish
    // opening both eyes before a new pose or accent takes the stage.
    for(const gap of track.matchAll(/[123](0{5,})(?=[123])/g)){
      const start=(gap.index+1)*80+(gap[1].length*80-blinkDuration)/2;
      const end=start+blinkDuration;
      if(events.some(([t])=>t>start-350&&t<end+60))continue;
      if(marks.some(([,t])=>t>start-120&&t<end+70))continue;
      windows.push({from:(gap.index+1)*80,at:start});
    }
    return windows;
  }
  // Speech cues sleep while PCM is quiet. Only arm an eyelid timer on a
  // matching sound edge, never on an estimated pause or a decoder stall.
  function breath(){
    const current=take;
    if(!current?.voiced||current.quiet==null||!current.blinks?.length)return;
    const {quiet,start}=current;
    const rest=current.blinks.find(b=>Math.abs(quiet-start-b.from)<=145);
    if(!rest)return;
    const due=start+rest.at;
    const delay=due-performance.now();
    if(delay< -40||delay>500||due-quiet<52)return;
    later(delay,()=>{
      if(take!==current||take.quiet!==quiet||take.start!==start||audio.paused||
          performance.now()-due>45||portrait.hasAttribute("data-gesture"))return;
      tryBlink(portrait);
    });
  }
  // The native callback is edge-triggered by AudioTrack, not a sequence of
  // phonemes. Bridge one ~42ms quiet sample before sealing the lips. A real
  // pause is measured here even when the estimated text clock has run out.
  function mouth(value){
    if(!take||audio.paused||document.hidden||reduced.matches)return;
    const shape=String(value), now=performance.now();
    if(!/^[0-3]$/.test(shape))return;
    clearTimeout(take.release);
    if(shape==="0"){
      if(take.quiet==null){take.quiet=now;breath()}
      if(take.voiced){
        portrait.dataset.mouth="1";
        take.release=setTimeout(closeMouth,52);
      }
      return;
    }
    const wake=take.waitVoice||take.quiet!=null;
    const gap=now-(take.quiet??now),elapsed=now-take.start;
    take.quiet=null;
    if(take.waitVoice){
      // The first PCM buffer can start with silence. Anchor the first look
      // and all following gestures to the audible attack, even on a stream.
      take.waitVoice=false;
      take.start=now-take.onset;
    }else{
      // Align only a plausible clause boundary, not every dip between syllables.
      if(take.estimated&&gap>=128){
        // A pause closer to an earlier clause need not change the face.
        const t=take.turns[take.nextTurn];
        if(t!==undefined&&elapsed>=take.earliest[take.nextTurn]){
          take.start=now-t;
          take.nextTurn++;
        }
      }else if(take.live&&gap>=128&&gap<=920){
        const t=take.turns.find(t=>t-145>take.played&&t>=elapsed-350&&t<=elapsed+Math.min(530,t*.4));
        if(t!==undefined)take.start=now-t;
      }
      if(take.pickup&&gap>=150&&gap<=850&&elapsed>=take.pickup)pickup();
    }
    take.voiced=true;
    if(wake)tick();
    if(portrait.dataset.mouth!==shape)portrait.dataset.mouth=shape;
  }
  // A repeated nod can become a lean or a second look. A shrug can't
  // become a celebration. Keep each cue's real cooldown, including shared
  // moves already used in another mood.
  const measured={思考:[2,9,11],讲解:[3,8,11],关心:[5,8]};
  function markMotion(a,id,now,reprise,key){
    a.id="cue-"+id;
    choose(reprise,"shown:"+key,()=>{lastAction[0]=lastAction[id]=now});
  }
  function inflect(events,pose,t,span,id,level,closing,key,gestureOnly=false){
    if(span<290)return;
    events.push([t,()=>{
      if(portrait.hasAttribute("data-gesture"))return;
      const now=performance.now();
      if((take.live&&!take.voiced)||portrait.dataset.pose!==pose)id=0;
      else id=choose(take.reprise,key,()=>{
        if(!take.sequence&&now-lastAction[0]<2400)return 0;
        if(id&&now-lastAction[id]<18000)
          return take.sequence?0:measured[pose]?.find(n=>now-lastAction[n]>=18000)||0;
        return id;
      });
      if(gestureOnly&&!id)return;
      const {duration,transform}=performanceScore.motion(pose,id,level);
      const a=move(touch,{transform},Math.min(duration,span));
      if(id&&a){
        // Only a motion the player actually saw consumes its cooldown.
        markMotion(a,id,now,take.reprise,key);
        // A skipped or interrupted punchline never earns a closing drawing.
        if(closing)take.still=closing;
      }
    }]);
  }
  // Give one long held expression a second, smaller movement. Use the
  // breath furthest from the directed turns, never a new alignment point.
  const supporting={倾听:[1,8],思考:[2,9],讲解:[8,3],吐槽:[9,4],关心:[8,5],开心:[6,10],惊讶:[9,11]};
  function phraseMotion(events,parts,line,at,action,estimated){
    const end=at(line.length);
    const rest=1700;
    if(!estimated&&end-parts[0].t<2*rest)return;
    const own=unquoted(line);
    let room=estimated?1:rest,beat;
    for(const offset of clauseStarts(own)){
      if(!/^\s*[\p{L}\p{Nd}]/u.test(line.slice(offset)))continue;
      const t=at(offset),i=parts.findLastIndex(p=>p.t<=t);
      const span=Math.min(t-parts[i].t,(parts[i+1]?.t??end)-t);
      if(span>=room){room=span;beat={t,offset,pose:parts[i].pose}}
    }
    if(!beat)return;
    const {t,offset,pose}=beat;
    events.push([t,()=>{
      // Late PCM calibration may bring the next face much closer. Yield
      // to the main motion and skip a missed breath rather than catch up.
      const mark=take.at(offset);
      if(take.live&&!take.voiced||portrait.dataset.pose!==pose||portrait.dataset.gesture||
          bodyMotion?.playState==="running"||take.played>mark+180)return;
      if(mark-take.onset<rest||take.at(line.length)-mark<rest||
          take.cut&&take.turns.some(t=>Math.abs(mark-t)<rest)||take.turn&&Math.abs(mark-take.turn[1])<rest)return;
      const id=supporting[pose].find(n=>n!==action);
      const {duration,transform}=performanceScore.motion(pose,id,1);
      if((take.events[take.next]?.[0]??take.at(line.length))-take.played<duration+100)return;
      const a=move(touch,{transform},duration);
      if(a)a.id="phrase-"+id;
    }]);
  }
  // The silent reader generates two clock samples per character. Shape each
  // breath group separately; never substitute this rhythm for measured PCM.
  function silentShapes(track){
    const rhythm="122113321122";
    return track.replace(/1+/g,run=>run.length<=2?"21".slice(0,run.length):
      rhythm.repeat(Math.ceil(run.length/rhythm.length)).slice(0,run.length-1)+"1");
  }
  // Keep the tone when a favourite motion is cooling down. Repetition is
  // measured on performed cues, never on requests or interrupted setups.
  function playfulMotion(id,now){
    if(now-lastAction[0]<2400)return 0;
    // Automatic remarks can be tens of seconds apart. Avoid repeating a
    // signature on successive jokes even after the short cooldown elapsed.
    const options=[4,9,10],last=lastAction[id];
    if(now-last>=18000&&(now-last>=150000||[...options,12].some(n=>lastAction[n]>last)))return id;
    const rested=options.filter(n=>n!==id&&now-lastAction[n]>=18000);
    return rested.sort((a,b)=>lastAction[a]-lastAction[b])[0]||0;
  }
  function play(m){
    const {line,used,live=false,reading,reprise}=m;
    const track=m.track||Array.from(line,c=>/[。？！…]/.test(c)?"000":/[，、]/.test(c)?"00":"11").join("");
    const score=plan(m);
    const {head,final,level,cut,lead,sequence}=score;
    const at=speechTimes({...m,track});
    const shapes=live?"":audio.native&&m.live===false?silentShapes(track):mouthShapes(track);
    const {parts,tail}=sequence?performanceScore.choreograph(sequence,line,at):
      {parts:performanceScore.phrases(score,at)};
    if(level>1&&tail?.some(s=>s.cue>=12))outfitStill("comic",0);
    const onset=parts[0].t, turns=parts.slice(1).map(p=>p.t);
    const surprise=parts.find(p=>p.pose==="惊讶"), startled=!!surprise;
    const canAct=!sequence&&level>1&&!reading&&!used&&!m.via;
    const name=canAct&&!m.auto&&final!=="关心"&&choose(reprise,"name",()=>sharedName(question,line));
    if(name?.id==="glimmer")name.at=cut;
    const specific=canAct&&!startled&&(name||detail(line,final,used,cut));
    let action=canAct&&specific?.id!=="whiteFlag"?score.action:0;
    const playful=action&&score.voice==="吐槽"&&final==="吐槽"&&!score.restrained&&!score.hinted;
    if(playful&&!m.agent&&action<=12)action=choose(reprise,"playful",()=>playfulMotion(action,performance.now()+at(cut)));
    // One mark on the punchline. Leave a short aside to the face alone.
    const comic=playful&&action&&cut&&({
      4:"glimmer",9:"doubleTake",10:"snicker",12:"snicker",13:"glimmer",14:"bead",16:"doubleTake"
    })[action];
    const effect=specific||(comic?{id:comic,at:cut}:
      canAct&&!startled&&level===3&&{id:performanceScore.accent(final),at:cut});
    // A short middle beat may have collapsed. Keep the moving mouth visible
    // instead of replaying that word as an independent full-frame gesture.
    const cue=canAct&&!score.hinted&&!score.mid&&!action&&!startled&&portrait.dataset.skin==="base"?interjection(line,final,at):null;
    const events=[],waitVoice=live&&audio.native,faceLead=score.hinted?0:85;
    if(startled&&canAct)events.push([surprise.t,()=>accent({id:"startle"},undefined,reprise)]);
    if(portrait.dataset.gesture?.startsWith("chat-"))events.push([0,hideGesture]);
    if(waitVoice&&portrait.dataset.pose!==head)events.push([0,()=>acting.start(line,head)]);
    for(const [i,{pose,t}] of parts.entries()){
      const last=i===parts.length-1;
      if(i&&pose!==parts[i-1].pose)
        events.push([Math.max(0,t-faceLead),()=>acting.start(line,pose)]);
      if(reading||effect?.id==="whiteFlag"||cue&&!last)continue;
      const span=last?Math.max(340,at(line.length)-t):parts[i+1].t-t-110;
      const id=!sequence&&(lead?i===0:last)?action:parts[i].cue||0;
      const closing=!sequence&&i&&last&&id>=12&&repriseStill(reprise,"last:"+i,()=>comicStill(line,{...score,voice:pose},id,false));
      inflect(events,pose,t,span,id,level,closing,"phrase:"+i);
    }
    if(canAct&&score.gestures&&effect?.id!=="whiteFlag"){
      for(const {at:offset,pose,cue:id} of score.gestures){
        const t=at(offset),end=parts.find(p=>p.t>=t)?.t??at(line.length);
        const closing=id>=12&&offset>cut&&repriseStill(reprise,"close:"+offset,()=>comicStill(line,{...score,voice:pose},id,false));
        inflect(events,pose,t,end-t-110,id,level,closing,"gesture:"+offset,true);
      }
    }
    if(canAct&&!cue&&!startled&&!reduced.matches)
      converse(events,turns,score,line,at,m.auto,reprise);
    if(cue){
      events.push([cue.start,()=>gesturePose(cue.i,true)]);
      if(Number.isFinite(cue.end))events.push([cue.end,hideGesture]);
    }
    function accentAt(prop){
      if(prop.item)new Image().src="collection/"+prop.item[1]+".webp";
      // The decal fades in over the first 16%. Cross half opacity on the word.
      const duration=prop.item?1600:prop.id==="tea"?1960:1320;
      const start=Math.max(0,at(prop.at)-duration*.08-16);
      events.push([start,()=>accent(prop,duration,reprise)]);
    }
    // One visual accent per line. A cut-in gets the stage to itself, even
    // when a slow WebView catches up with multiple cues on the same tick.
    if(effect&&(!cue||at(effect.at)>cue.end+250))accentAt(effect);
    if(canAct&&!cue&&!score.gestures&&(action||cut)&&!score.restrained&&effect?.id!=="whiteFlag")
      phraseMotion(events,parts,line,at,action,live&&m.estimated);
    const after=canAct&&!action&&!startled&&!cut&&!cue&&!effect&&/.{2}[，,。！？…!?；;]+.{2}/u.test(line)
      ?(final==="倾听"?460:880):0;
    const blinks=live&&m.estimated?[]:blinkWindows(events,track,m.marks);
    if(!live){
      if(after){
        for(const gap of track.matchAll(/[123](0{2,10})(?=[123])/g)){
          const t=(gap.index+gap[0].length)*80;
          if(t>=after){events.push([t,pickup]);break}
        }
      }
      for(const {at:t} of blinks)events.push([t,()=>{
        const elapsed=()=>audio.currentTime*1000-t;
        if(elapsed()<50&&!portrait.hasAttribute("data-gesture"))tryBlink(portrait,elapsed);
      }]);
    }
    events.sort((a,b)=>a[0]-b[0]);
    const still=canAct&&!startled&&repriseStill(reprise,"still",()=>
      !cue&&comicStill(line,score,score.hinted?0:action,specific?.id==="whiteFlag")||prepareStill(line,final)
    );
    const estimated=live&&m.estimated;
    const boundaries=estimated?clauseStarts(line).map(at):[];
    const earliest=turns.map(t=>(t+Math.max(0,...boundaries.filter(b=>b<t)))/2);
    take={level,at,events,shapes,next:0,cue,still,live,turns,final,startled,reprise,pickup:after,start:performance.now(),played:-1,waitVoice,onset,
      sequence,tail,estimated,earliest,blinks,nextTurn:0,track,cut,faceLead};
    if(waitVoice&&!/[123]/.test(track))take.quiet=take.start;
    if(reduced.matches)return;
    resetLids();
    if(!waitVoice&&portrait.dataset.pose!==head)acting.start(line,head);
    tick();
  }
  // Only wake up at the next mouth shape or cue. Resample the audio clock
  // on wake so a delayed timer, buffer stall or rate change cannot accumulate drift.
  let take=null,alarm;
  // Replace a streaming estimate once the full PCM is available. Preserve the
  // active mouth and already played events. Move future cues with their word.
  function align(line,track,position){
    if(!take?.live||audio.paused||position>=track.length*80||!/[123]/.test(track))return false;
    take.track=track;
    take.estimated=false;
    take.start=performance.now()-position;
    retime(line);
    return true;
  }
  function markTurn(line,cut,ms){
    if(!take?.live||audio.paused||take.turn||cut!==take.cut||!take.turns.length||
       ms<=performance.now()-take.start||ms>=35000||!take.estimated&&ms>=take.track.length*80)return;
    // Never replay a face that started before its word. Remove only the
    // final turn from mouth-edge guesses, preserving an earlier beat.
    if(take.played>=take.turns.at(-1)-take.faceLead)return;
    take.turn=[cut,ms];
    take.turns.pop();
    retime(line);
  }
  function retime(line){
    const {track,turn}=take;
    const at=speechTimes({line,track,turn}), before=take.at;
    function remap(ms){
      let i=0;
      while(i<line.length&&before(i)<ms)i++;
      if(!i)return ms?at(0):0;
      const width=before(i)-before(i-1);
      return width?at(i)-(before(i)-ms)*(at(i)-at(i-1))/width:at(i);
    }
    for(let i=take.next;i<take.events.length;i++)take.events[i][0]=remap(take.events[i][0]);
    take.turns=take.turns.map(remap);
    take.at=at;
    take.onset=at(0);
    take.blinks=take.estimated?[]:blinkWindows(take.events,track,turn?[turn]:[]);
    breath();
    tick();
  }
  function tick(){
    clearTimeout(alarm);
    // An explicit silent sample outvotes the estimated text clock. The next
    // voiced edge wakes the director, including after a long decoder pause.
    if(!take||audio.paused||document.hidden||reduced.matches||take.quiet!=null)return;
    const {events,shapes,live}=take, now=live?performance.now()-take.start:audio.currentTime*1000;
    if(take.waitVoice){
      // Don't strand the actor if a platform drops its initial mouth event.
      const grace=take.onset+250-now;
      if(grace>0){alarm=setTimeout(tick,Math.max(12,grace));return}
      take.waitVoice=false;
    }
    // While synthesis is still streaming, leave room for the next breath
    // before revealing a turn. Continuous speech has a bounded fallback.
    const turn=take.estimated&&!take.sequence?take.turns[take.nextTurn]:undefined;
    if(turn!==undefined&&now>=turn-180){
      const remaining=turn+Math.min(800,turn*.7)-now;
      if(remaining>0){alarm=setTimeout(tick,Math.max(12,remaining));return}
      take.nextTurn++;
    }
    take.played=now;
    while(take.next<events.length&&events[take.next][0]<=now+4)events[take.next++][1]();
    let next=events[take.next]?.[0]??Infinity;
    if(shapes){
      let j=Math.floor(now/80);
      const shape=shapes[j]||"0";
      if(portrait.dataset.mouth!==shape)portrait.dataset.mouth=shape;
      while(shapes[j]===shape)j++;
      if(j<shapes.length||shape!=="0")next=Math.min(next,j*80);
    }
    if(Number.isFinite(next))alarm=setTimeout(tick,Math.max(12,(next-now)/audio.playbackRate));
  }
  function freeze(){
    clearTimeout(alarm);
    if(!take)return;
    clearTimeout(take.release);
    closeMouth();resetLids();
    for(const a of motions)a.pause();
  }
  function resume(){
    if(!take||audio.paused||document.hidden)return;
    for(const a of motions){
      a.playbackRate=audio.playbackRate;
      if(a.playState==="paused")a.play();
    }
    tick();
  }
  for(const name of ["pause","waiting"])audio.addEventListener(name,freeze);
  for(const name of ["playing","ratechange"])audio.addEventListener(name,resume);
  reduced.addEventListener("change",()=>{
    if(actingOut)acting.cancel(true);
    cancel();
    if(available())standby();
  });
  document.addEventListener("visibilitychange",()=>{
    if(document.hidden){if(take)freeze();else if(actingOut)leaveNotice();else cancel()}
    else if(take)resume();else if(available())standby();
  });
  return {beat,play,plan,react,glance,leaveNotice,watch,mouth,align,markTurn,daydream,turnPage,get speaking(){return !!take},timeFor:offset=>take?take.at(offset)/1000:null};
})();

function direct(beat,m={}){
  if(beat==="react")beat="wait"; // Older preview pages send the question separately.
  el("stage").dataset.beat=beat;
  el("stage").toggleAttribute("data-question",(beat==="wait"||beat==="guide")&&!m.resume);
  if(beat==="idle")window.reader?.cite();
  switch(beat){
    case "idle": stop(true); break;
    case "mic":
    case "listen": endThought();acting.start("","倾听");break;
    case "check": endThought();acting.start("","思考");break;
    case "draft":
    case "swap":
    case "miss": endThought();acting.start("",beat==="miss"?"关心":"讲解");acting.finish();break;
    case "ready":
      endThought();acting.start(m.text,stageAct.plan(m).head);break;
    case "speak":
      stop();
      // Keep the punchline for the first sound. The caption remains immediate.
      note(m.line,m.live&&!reduced.matches?portrait.dataset.pose:stageAct.plan(m).head);
      break;
    case "rest": finishLine();break;
  }
  window.stageAct?.beat(beat,m);
}
