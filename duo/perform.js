// A line has at most two turns of its own. Read the voice clock, never the
// duration of the network request. Character offsets match DOM string offsets.
function speechTimes({line,track="",marks=[]}){
  const first=track.search(/[123]/), voiced=[];
  for(let i=0;i<track.length;i++)if(+track[i])voiced.push(i*80);
  const start=first<0?0:first*80, end=(voiced.at(-1)??0)+80;
  const points=[[0,start]];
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
    const spoken=s=>s.replace(/[，。？！…、,!?；\s]/gu,"").length;
    const count=spoken(line)||1;
    for(const cut of line.matchAll(/[，。？！…、,!?；]+/gu)){
      const i=cut.index+cut[0].length;
      if(i===line.length)continue;
      const estimate=Math.min(voiced.length-1,Math.round(spoken(line.slice(0,i))/count*voiced.length));
      const reach=Math.max(2,Math.round(.12*voiced.length));
      let best=estimate;
      for(let d=0;d<=reach;d++){
        const near=[estimate+d,estimate-d].find(j=>voiced[j]-voiced[j-1]>=240);
        if(near!==undefined){best=near;break}
      }
      if(voiced[best]>points.at(-1)[1])points.push([i,voiced[best]]);
    }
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
// Mood tags are suggestions. A conditional or a narrowly missed win should
// not show a victory face, even briefly, while the words still say otherwise.
const victory=/赢了|赢啦|打过了|过关了|通关(?:了|啦|成功|[！!。]|$)|拿下了|反杀了|(?:终于|这关)过了|过啦/;
function setback(text){
  if(/如果|假如|要是|万一|下次|哈哈|笑死|[「“？?]|[呢吗吧][。！!]*$/.test(text))return false;
  return /(?:对面|对手|敌方|敌人|对方)(?:这(?:局|把)|又|居然|竟然|还是|刚才)?(?:赢[了啦]|获胜|反杀了)|(?:^|[，。！,!])(?:我|咱们?|我们)?(?:这(?:局|把))?(?:又|还是|刚才)?(?:输了|输啦|翻车了|又死了|没打过)(?:[啊呀…，。！,!]|$)/.test(text);
}
function outcome(text){
  if(/^(?:那|如果|要是|万一)?你(?:要是|万一|真)?输了(?:呢|咋办|怎么办|赔什么|又怎么说)/.test(text))return "思考";
  if(setback(text))return "关心";
  if(/翻车|失败|输了|打不过|没过(?!多久|一会)/.test(text))return "关心";
  if(!/赢|通关|过关|打过|过了|拿下|反杀|通过|成功|过啦|过不去|过不了/.test(text))return "";
  if(/要是|如果|假如|万一|等到|等我|能不能|怎么|[吗？?]|[么吧][。！!]?$|不一定|下次|还早|说不定|或许/.test(text))return "思考";
  return /[没未](?:有|能|算|真|打|打得|成功|法)?(?:赢|通关|过|打过|拿下|反杀|通过|成功)|不算|不是|不能|不可能|不了|过不去|差一?[步点]|以为|才怪|算不上|还没/.test(text)?"关心":"";
}
function phrasePose(text){
  const guarded=outcome(text);
  if(guarded)return guarded;
  if(/^(?:咦|等等|等会|我猜|我想想|我看看|奇怪|不对劲|不会吧|真的假的|说不定|也许|大概|估计|搞不好|八成|应该是|多半|像是)/.test(text))return "思考";
  if(/^(?:原来|怪不得|难怪|所以|我懂了|我明白了|你看这|(?:先|手动|可以|你再)?(?:翻一|找一|试一|搜一|点开|打开|按住|选中))/.test(text))return "讲解";
  if(/^(?:好吧|说好|我才没|我没笑|你管这|又来这套|才不信|噗|嘿嘿|瞧你|你猜|我可没)|就差.{0,9}(?:写|说)|还装|装傻|这谁顶得住/.test(text))return "吐槽";
  return expression(text);
}
// A dry answer to the player's joke can be shorter than the setup. Require
// both sides of the exchange before giving an ordinary "像啊" a knowing look.
function banter(query,line){
  if(/你(?:要是|万一|真)?输了|敢不敢赌|打个赌/.test(query))
    return /谁输谁赢|还不一定|走着瞧|谁怕谁|我才不会输/.test(line);
  return /约会|约[他她]|暗恋|告白|表白|喜欢[他她]|吃醋|心虚|嘴硬|装傻|偷笑/.test(query)
    &&/^(?:那还用[说问]|这还用[说问]|那不就是|可不|对呀|对啊|像[啊呀是]|是啊|八成|多半|我看[像是]|明摆着|有点像)/.test(line)
    &&!/不是|不一定|不像|不敢|别闹|说不准|没看清/.test(line);
}
// Let a player asking for quiet company keep the floor. A character on the
// game screen being tired, or a player saying they are not tired, is different.
function quietCompany(text){
  if(/^(?:小鲸[，,]?\s*)?(?:能不能|能|可以|来|就|请|你|我想你|我想让你)?(?:陪陪我|陪着我|陪我一会儿?)(?:吧|嘛|吗|呀|好不好)?[，。？?！!…]*$/.test(text))return true;
  // Stuck but still solving it herself. Don't turn this into a guide cue.
  if(/^(?:我|这关)?(?:又|还|老是|一直)?(?:卡(?:在|住|这|那|了)|过不去|打不过)/.test(text)
     &&/(?:别|不用|不要|先不).{0,5}(?:提示|攻略|剧透|答案|告诉我)|我自己(?:试|推|想)/.test(text))return true;
  return /(?:陪陪?我|陪着我|咱俩|咱们)(?:安静地?)?(?:坐|待|呆|缓|靠|歇)(?:一?会|着|一下)|(?:^|[，。！？,!? ]|我)(?:今天|现在|玩得|打得)?(?:有一?点|挺|好|真的?)累(?:了|[啊呀，。！？,!? ]|$)/.test(text)
    &&!/别陪|不用陪|不想.{0,3}陪|不累|不想歇|缓过来了/.test(text);
}
function listeningFace(text){
  // "赢了！你看到了吗？" celebrates an event. "赢了吗？" asks about it.
  if(/^(?:我|我们|咱们)?(?:赢了|过关了|通关了|打过了|反杀了)[！!。]+(?:你|小鲸)?(?:刚才)?看(?:见|到)(?:了)?(?:吗|没|没有)[？?]*$/.test(text))return "开心";
  return quietCompany(text)?"关心":outcome(text)||expression(text,"",true);
}
// A quoted line is evidence, not the player's present mood or a command.
function playerAside(text){
  return text.replace(/^(?:画面里|你说|我说)[「“].{1,180}[」”][，,]/,"");
}
// Recognition is about the exchange, not the model mentioning a name. Keep
// no new memory here. The agent already owns recall across turns and games.
function sharedName(query,line){
  // A playful tag question can follow a confident answer. The answer still
  // has to name who coined it, without guessing or admitting a memory gap.
  const answer=line.replace(/[，。！,!]\s*(?:你忘(?:了|啦)|还用问)[？?]$/u,"");
  if(!query||/[?？]|记错|记不|忘了|不记得|想不起来|不知道|没记|没听|不叫|不对|别叫|才不|可能|好像|大概|不确定|应该是/.test(answer))return;
  const naming=query.replace(/[，,。]\s*(?:帮我)?记[住下好着][哦哈啊呀吧啦。！!]*$/u,"");
  const give=/(?:就叫|叫作|改叫|[取起改]名(?:叫|为)?|(?:队名|绰号|外号|代号)(?:是|叫)|(?:咱俩|我们|咱们|以后)叫)[「“『]?([\p{Script=Han}A-Za-z0-9]{2,9}?)[」”』]?(?:吧|啦|哦|了)?[。！!]*$/u.exec(naming);
  if(give&&!/不叫|不要|别叫|不许|叫什么|叫啥/.test(query)){
    const at=line.indexOf(give[1]);
    if(at>=0)return {at,item:[null,"treats",7]};
  }
  if(/(?:刚才|上回|上次|还记得|之前).{0,16}(?:叫什么|叫啥|队名|绰号|外号|代号)|(?:叫[它他她]?(?:什么|啥)|名字|队名|绰号|外号|代号).{0,5}(?:来着|还记得)/.test(query)
     &&/你.{0,5}(?:起|取|叫|说|定)的|我(?:刚|之前|给它)?(?:起|取)的|记得[啊呀，,]|当然记得|记着呢|忘不了|忘不掉|哪能忘|刚.{0,3}问过/.test(answer))
    return {id:answer!==line||/问过/.test(answer)?"glimmer":"keepsake",at:0};
}
// Look for the moment she gives in, not a hypothetical or someone else's loss.
function concession(line){
  if(/如果|要是|假如|[？?]|(?:别|不|没).{0,4}(?:认栽|认输|举白旗|押错)/.test(line))return null;
  return /我认栽|我认输|我举白旗|我押错了|算我输|愿赌服输|认栽认栽|([一-鿿]{1,4})就\1(?:[嘛呗啦啊]?[。！…!]|$)/.exec(line);
}
// A playful comparison carries its own pause. Let the setup breathe before
// changing expression. Never act out comparisons of scores, stats or items.
function punchline(line){
  if(/[0-9%％]|属性|伤害|装备|等级|数值|如果|假如|要是|[「“]|(?:刚才|上回|之前|原来|昨天).{0,4}(?:一样|似的)/.test(line))return;
  return /比[^，。！？]{1,10}(?:还|都|多了)|(?:跟|像)[^，。！？]{2,11}(?:似的|一样)|(?:得|看着|长得)(?:好)?像.{2,8}[，。]/u.exec(line);
}
// The question alone is enough for a waiting pose. A narrated change needs
// two time anchors in the reply. Hold the accent until the second event.
function sceneChange(query,line){
  if(!query||/[「“？?]|不知道|说不准|没看清|记不清|好像|应该|没(?:什么|有)?变|没动|一样|如果|可能/.test(line))return;
  const recap=/剧情|故事|过程|发生(?:过|了)?什|这一路|回顾|复盘|捋一捋/.test(query);
  const compare=/(?:刚才|之前|前面|上回|刚刚).{0,9}(?:不同|不一样|变化|变了|区别|比)|(?:变化|区别|变了|比).{0,8}(?:上回|之前|前面|刚才|刚刚)/.test(query);
  if(!recap&&!compare)return;
  const first=/(?:开头|起初|一开始|开局|最早|刚才|刚刚|刚看|先是|先|之前|原先|前面|上回).{2,35}?[，。,…！!]/u.exec(line);
  if(!first)return;
  const from=first.index+first[0].length;
  const next=/(?:现在|这会儿?|如今|转眼|接着|后来|然后|结果|再后来|随后).{2}/u.exec(line.slice(from));
  if(next)return {id:recap?"paperVoyage":"finder",at:from+next.index};
}
function delivery(line,tag,question="",lingering=false){
  const hurt=/烦死|我好烦|真烦|崩溃|玩不下去|心态崩|又死了|不想打了|累死|好累|我真?(?:好|挺|有一?点)?(?:难受|想哭)|心里堵|心情不好|别开玩笑|别笑[我了，。！,!]|别起哄/;
  const upset=(lingering||hurt.test(question)||quietCompany(question)||setback(question))&&!/[但却].{0,5}(过了|赢了|通关)/.test(question);
  const tail=line.match(/[^。！？!?]+[。！？!?]*/gu)?.at(-1)||line;
  const mood=expression(line,tag);
  const risk=outcome(tail)||(!victory.test(tail)&&outcome(line))||(outcome(question)==="关心"?"关心":"");
  const last=phrasePose(tail.split(/[，,]/u).at(-1));
  const inferred=last==="倾听"?phrasePose(tail):last;
  const joking=risk!=="关心"&&(banter(question,line)||sharedName(question,line)?.id==="glimmer")&&["倾听","思考","吐槽","开心"].includes(mood);
  const amazed=mood==="开心"&&/(?:居然|竟然|没想到).+[？！!?]/.test(line)&&!/如果|假如|[「“]/.test(line);
  const target=joking?"吐槽":amazed?"惊讶":mood==="倾听"?inferred:mood;
  const final=upset?"关心":(target==="开心"||target==="惊讶")&&risk?risk:target;
  const simple={head:final,final,cut:0};
  if(upset||risk||reduced.matches)return simple;
  if(final==="惊讶"){
    // A reaction on the first syllable can soften. A delayed reveal waits for
    // the second breath. Neither branch needs a second sticker or cut-in.
    // A recap may have several ordinary clauses before the first reversal.
    // Avoid reacting to the first comma in "等一下，… 。怎么…？".
    const reveal=/[。…；，,]+(?=(?:怎么|居然|竟然|没想到|又是|难道)[^，。！？!?]{1,18}[！？!?])/u.exec(line);
    const pause=reveal&&reveal.index>=3&&!/[？！!?「“]/.test(line.slice(0,reveal.index))
      ?reveal:/[？！。…!?；，,]+/u.exec(line);
    if(!pause)return simple;
    const cut=pause.index+pause[0].length, rest=line.slice(cut).trim();
    if(pause.index===0||rest.length<2)return simple;
    const lead=line.slice(0,cut);
    if(pause.index>=3&&!/[？！!?]/.test(lead)&&/…|[？!！]|居然|竟然|怎么|又是/.test(pause[0]+rest))
      return {head:phrasePose(lead),final,cut};
    const next=phrasePose(rest);
    return next==="惊讶"?simple:{head:final,final:next,cut};
  }
  if(final==="吐槽"){
    const give=concession(line);
    if(give?.index>=3&&/[，。…！!,]$/.test(line.slice(0,give.index)))
      return {head:"思考",final,cut:give.index};
    const comparison=punchline(line);
    if(comparison?.index>=3)return {head:"倾听",final,cut:comparison.index};
  }
  if(line.length<6)return simple;
  if(final==="讲解"){
    const insight=realization.exec(line);
    if(insight&&expression(line.slice(0,insight.index))==="思考")
      return {head:"思考",final,cut:stress(insight)};
  }
  // The face should not give away a punchline while the voice is still being made.
  const clauses=[...line.matchAll(/[？！。…!?；，,]+/gu)];
  const from=clauses.length?clauses[0].index+clauses[0][0].length:0;
  for(const match of clauses.reverse()){
    const cut=match.index+match[0].length;
    const a=line.slice(0,cut), b=line.slice(cut);
    if(a.length<3||b.length<3)continue;
    const comma=/^[，,]$/.test(match[0]);
    const head=phrasePose(a);
    if(comma&&!joking&&last==="倾听"&&head!=="思考"&&!/^(可|但|原来|等等|结果|居然|啊|你竟|不过|没想到)/.test(b))continue;
    // A distinct discovery between two reactions can carry a third pose.
    // Ordinary lists and neutral bridge clauses don't change the picture.
    if(from>=3&&match.index-from>=3&&!risk){
      const start=phrasePose(line.slice(0,from)), middle=phrasePose(line.slice(from,cut));
      if(middle!==start&&middle!==final&&/思考|讲解|吐槽/.test(middle))
        return {head:start,mid:{at:from,pose:middle},final,cut};
    }
    if(head===final)continue;
    if(comma||head!=="倾听"||/开心|吐槽|关心/.test(final)||/^(原来|等等|可|但|结果|却)/.test(b))
      return {head,final,cut};
  }
  return simple;
}
// In “我懂了” or “我想到了”, the verb carries the change of thought.
function stress(match){
  return match.index+Number(match[0].startsWith("我"));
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
  const extra=new Image();
  extra.alt="";
  extra.fetchPriority="low";
  extra.src="collection/extra.webp";
  const frame=document.createElement("span");
  frame.id="gesture";
  touch.append(frame);
  let question="",firstWord=false,beatName="",entered=0,interrupted=-Infinity,glanced=-Infinity;
  let partialTimer,heardMood="",idleIndex=0,glanceKind="",prefix=0;
  // A short visual cooldown, never a copy of the dialogue. Only a cue that
  // reached its syllable counts. Interrupting the setup doesn't consume it.
  const recentAccents=[];
  let waitAccent,glanceAccent,careUntil=0,lingering=false;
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
        acting.start("",face);
        move(touch,{rotate:["0","-1.15deg","0"]},760);
      }
    },face==="开心"?650:face==="思考"?490:310);
  },true);
  function hideGesture(){
    takes.delete(frame);
    delete portrait.dataset.gesture;
  }
  function cancel(hold=false){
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
    const sheet=still?.image||extra;
    if(i<0||document.hidden||reduced.matches||portrait.dataset.skin!==(still?.skin||"base")||
       !sheet.complete||!sheet.naturalWidth)return;
    const key=still?still.name+"-"+i:String(i);
    if(portrait.dataset.gesture!==key){
      frame.replaceChildren();
      frame.style.backgroundImage='url("'+sheet.src+'")';
      frame.style.backgroundSize="300% 200%";
      frame.style.backgroundPosition=i%3*50+"% "+Math.floor(i/3)*100+"%";
      if(!still)loadTake(frame,"extra",i);
      portrait.dataset.gesture=key;
      move(frame,{translate:[i===2?"0 1.3%":"0 -.5%","0 0"]},210);
    }
    if(still){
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
  const gesture={
    倾听:["none","translateY(.86%) rotate(-.7deg)","translateY(-.22%)","none"],
    惊讶:["none","translate(-1%,-1.2%) rotate(-2.1deg)","translate(.38%,.51%) rotate(.85deg)","translateY(-.18%)","none"],
    开心:["none","translateY(-.61%) rotate(-1deg)","translateY(.42%)","none"],
    关心:["none","translateY(1.4%) rotate(1deg)","none"],
    思考:["none","rotate(-1.65deg)","rotate(-1.4deg)","none"],
    吐槽:["none","translateX(-.8%) rotate(-1.5deg)","translateX(.35%) rotate(.6deg)","none"],
    讲解:["none","translateX(.9%) rotate(1deg)","none"]
  };
  // Stable wire IDs, independent of portrait or atlas order. The provider can
  // request one inflection. It cannot schedule a timer, asset or pose change.
  const actions=[
    null,
    ["倾听",560,"translateY(-.35%)","translateY(1.65%)","translateY(.3%)"],
    ["思考",940,"rotate(-2.7deg)","rotate(-3.1deg)","rotate(-2.2deg)"],
    ["讲解",690,"translate(1%,.5%) rotate(1.5deg)","translate(.75%,-1.15%) rotate(.7deg)","translate(.5%,.35%)"],
    ["吐槽",840,"translate(-1.15%,.8%) rotate(-2.5deg)","translate(-1.2%,-.08%) rotate(-2.6deg)",
      "translate(-1%,.84%) rotate(-2.3deg)","translate(-.66%,.1%) rotate(-1.72deg)"],
    ["关心",1200,"translate(.56%,1.1%) scale(1.016)","translate(.75%,1.46%) scale(1.023)","translate(.52%,1%) scale(1.015)"],
    ["开心",680,"translateY(.58%)","translateY(-1.68%) rotate(-1deg)","translateY(.64%)","translateY(-.25%)"],
    ["惊讶",650,"translate(-.25%,-.85%) rotate(-1.65deg)","translate(-.25%,-.85%) rotate(-1.65deg)",
      "translate(-.25%,-.85%) rotate(-1.65deg)","translateY(.34%)"]
  ];
  const lastAction=new Float64Array(actions.length).fill(-Infinity);
  function requestAction({action:id,mood,line},pose){
    if(!Number.isInteger(id)||!actions[id]||actions[id][0]!==pose||mood!==pose)return 0;
    if((id===4||id===6||id===7)&&(outcome(line)==="关心"||outcome(question)==="关心"||
       /别笑|别闹|别起哄|别庆祝|别开玩笑|心情不好/.test(question)))return 0;
    const now=performance.now();
    return now-lastAction[0]>=2400&&now-lastAction[id]>=18000?id:0;
  }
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
    if(outcome(sentence)||/没|未/.test(sentence))return;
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
  const wardrobes={base:{play:"play",cozy:"cozy"},echo:{play:"echo-play"},sakura:{cozy:"sakura-cozy"}};
  const sheets=new Map();
  function outfitStill(name,i){
    const skin=portrait.dataset.skin,atlas=wardrobes[skin]?.[name];
    if(!atlas||reduced.matches)return;
    if(!sheets.has(atlas)){
      const image=new Image();
      image.fetchPriority="low";
      image.src="collection/"+atlas+".webp";
      // Keep at most two 1536x1024 sheets (12 MiB decoded).
      if(sheets.size===2)sheets.delete(sheets.keys().next().value);
      sheets.set(atlas,image);
      image.decode().catch(()=>{if(sheets.get(atlas)===image)sheets.delete(atlas)});
    }
    return {skin,name,i,image:sheets.get(atlas)};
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
        if(name==="play"&&mood==="关心")continue;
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
      if(retreat)return cue("whiteFlag",retreat);
      const prize=/颁给你|给你颁|奖归你|奖颁给|我封你为|颁个.{0,8}奖/.exec(tail);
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
         !/[没不别「“"]|作废|取消|反悔|算了/.test(line)&&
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
  function accent(effect,duration){
    // Keep gallery replays exact. In conversation, let the facial expression
    // carry a repeated joke, even with another effect in between.
    if(window.Pocket&&effect.id!=="nest"&&effect.id!=="tea"){
      const key=effect.item?effect.item.slice(1).join("-"):effect.id;
      const now=performance.now();
      if(waitAccent===key||glanceAccent===key&&now-glanced<4800)return;
      if(recentAccents.some(a=>a.key===key&&now-a.at<45000))return;
      if(recentAccents.length===2)recentAccents.shift();
      recentAccents.push({key,at:now});
    }
    if(effect.item)return charm(effect.item,duration);
    pop(effect.id,0,duration,effect.direction);
  }
  function plan(m){
    if(m.reading||m.used||m.via)return {head:"讲解",final:"讲解",cut:0};
    const direct=!m.cue&&!m.auto;
    return delivery(m.text??m.line,m.expression||m.mood,direct?question:"",direct&&lingering);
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
  function available(){
    const words=el("words");
    return !document.hidden&&!reduced.matches&&!take&&["idle","rest","miss","draft","swap"].includes(beatName)
      &&!document.querySelector("dialog[open]")&&!words?.value&&document.activeElement!==words;
  }
  function stillOrPose(still,face){
    if(still?.image.naturalWidth&&still.skin===portrait.dataset.skin)gesturePose(still.i,false,still);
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
    later((first?8600:14500)+Math.random()*(first?3600:10500),()=>{
      if(available()&&!motions.size&&!portrait.hasAttribute("data-gesture")){
        const watching=el("watch")?.getAttribute("aria-pressed")==="true";
        const n=idleIndex++%3;
        if(n===1){
          // A quiet moment to settle in. Decode only the current outfit.
          const still=outfitStill("cozy",watching?4:0)||outfitStill("play",2);
          later(390,()=>{
            if(!available())return;
            if(still)stillOrPose(still,"思考");
            else if(portrait.dataset.skin==="base")gesturePose(1);
            else {acting.start("","思考");acting.finish()}
          });
        }else if(n===0)daydream(watching);
        else{
          tryBlink(portrait);
          move(touch,{transform:["none","translate(.95%,.7%) rotate(1.8deg)","none"]},2150);
        }
      }
      standby(false);
    });
  }
  function watch(on){
    if(!on){recentAccents.length=0;lastAction.fill(-Infinity)}
    careUntil=0;
    glanced=-Infinity;glanceKind="";
    if(on)glance("start");
    else if(["idle","rest","miss","draft","swap"].includes(beatName)){
      cancel();acting.cancel(true);standby();
    }
  }
  // The native side sends a small cue after rechecking the current frame.
  function glance(kind="read"){
    if(!available()||el("watch")?.getAttribute("aria-pressed")!=="true")return;
    const now=performance.now(),important=kind!=="read"&&kind!=="start";
    if(now-glanced<((important||glanceKind==="start")&&kind!==glanceKind?1700:18000))return;
    if(!important&&(motions.size||portrait.hasAttribute("data-gesture")||portrait.dataset.pose!=="倾听"))return;
    cancel();standby();
    glanced=now;glanceKind=kind;glanceAccent=null;
    if(kind==="start"){lookUp();return}
    if(kind==="read"){
      // Let the first real excerpt visibly register after the initial look up.
      if(portrait.dataset.skin==="base"&&extra.naturalWidth)gesturePose(1);
      else {acting.start("","思考");acting.finish()}
      move(touch,{transform:["none","translate(-.8%,.62%) rotate(-1.45deg)","rotate(.3deg)","none"]},1160);
      return;
    }
    const cue=({
      ask:["思考","question"],choice:["思考","fork"],tense:["关心","clutch",0],
      win:["开心","shower",1],lost:["关心","shade"],find:["讲解","eureka",2],surprise:["惊讶","startle"]
    })[kind];
    if(!cue)return;
    const [face,prop,pose]=cue;
    const still=pose===undefined?null:outfitStill("play",pose);
    move(touch,{translate:["0","0 -.85%","0"]},510);
    later(155,()=>{
      if(!available())return;
      stillOrPose(still,face);
      if(face==="惊讶")move(touch,{transform:gesture[face]},560);
      // One reaction can span a silent glance and the next spoken aside.
      // Count the prop only after it actually had time to appear.
      careUntil=kind==="lost"?performance.now()+4800:0;
      if(!recentAccents.some(a=>a.key===prop&&performance.now()-a.at<4800)){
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
  function waitForReply(name,m){
    const guide=name==="guide";
    const read=/^(?:帮我|给我)?[念读](?:一下|一遍|读|念)?(?:上[一]?句|这句|这段|这行)(?:台词|对白)?[吧啊。？?！!]*$/.test(question);
    const query=question;
    const quoted=name==="react"&&query!==m.question;
    const recap=/(?:回顾|复盘|从头|捋一捋|梳理|总结).{0,10}(?:这[一]?局|整局|剧情|故事|对话|全程)|(?:这[一]?局|整局|剧情|故事|全程).{0,10}(?:回顾|复盘|梳理|总结|捋)/.test(query);
    const recall=quoted||recap||/记得|还记|上次|上回|刚才|之前|来着|上一句|前面/.test(query);
    const correction=/不对|说错|我是说|我说的是|纠正|改成/.test(query);
    const face=lingering?"关心":listeningFace(query);
    const caring=face==="关心", happy=face==="开心";
    if((happy||caring)&&portrait.dataset.pose!==face)acting.start("",face);
    const topic=exploration(query);
    const watching=el("watch")?.getAttribute("aria-pressed")==="true"&&
      /屏幕|上屏|画面|看[一看下到见]|写的|这[里儿边张]|哪[里儿个]|什么[字意思]|谁|干嘛/.test(question);
    const active=()=>touch.getAttribute("aria-busy")==="true"&&!document.hidden&&!reduced.matches;
    function blinkTogether(){
      tryBlink(portrait);
      // Use the middle of the portrait's blink. Switch ink cels
      // together so the open eyes and the lash strokes never overlap.
      if(!touch.dataset.dream||touch.dataset.dream==="joy")return;
      move(thought.querySelector(".miniEyes"),{opacity:[0,0]},94,55);
      move(thought.querySelector(".miniLids"),{opacity:[1,1]},94,55);
    }
    // One anchor for the whole wait. A short turn gets the nod immediately.
    // If a reply takes longer, express the thought without changing portraits.
    if(guide||(correction&&!caring&&!happy)){
      touch.dataset.focus="search";
      pop(guide?(m.tool==="web_guide"?"lensProp":"memo"):"rubber",0,1120);
      later(1170,()=>{if(active())touch.dataset.focus=guide?"read":"recall"});
    }else if(caring||happy){
      touch.dataset.focus="care";
      touch.dataset.dream=caring?"hug":"joy";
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
    }else touch.dataset.dream="think";
    const study=guide||read||correction||recall;
    if(!study&&!caring&&!happy&&watching)lookUp();
    else if(happy)move(touch,{translate:["0","0 -1.45%","0 .2%","0"]},580);
    else if(caring||study)move(touch,{transform:["none","translateY(1.1%) rotate(1.1deg)","none"]},860);
    else if(face==="思考"||topic)move(touch,{rotate:["0","-1.9deg","-1.2deg","0"]},1010);
    else move(touch,{translate:["0","0 1.06%","0 -.19%","0"]},570);
    if(!caring&&!happy)later(study?410:710,()=>{
      if(active())acting.start("",study?"讲解":"思考");
    });
    later(2250,()=>{
      if(!active())return;
      blinkTogether();
      touch.dataset.slow="";
      // Give the cloud back to the little swimmer on a long, ordinary wait.
      // Recall, comfort, search and screen-reading keep their own drawing.
      if(touch.dataset.dream==="think"){
        delete touch.dataset.dream;
        touch.dataset.focus="drift";
      }
    });
    later(4760,()=>{
      if(!active())return;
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
      if(watching&&!caring&&!happy&&!study)lookUp();
      else move(touch,{translate:["0","0 .89%","0"]},1560);
    });
    later(12800,()=>{if(active())blinkTogether()});
  }
  function attend(name,m){
    const now=performance.now();
    if(name==="idle"&&["speak","wait","guide","react"].includes(beatName)&&now-entered>320){
      interrupted=now;
      move(touch,{transform:["none","translateY(.9%) rotate(-1.6deg)","rotate(.42deg)","none"]},365);
    }
    if(name==="mic")move(touch,{rotate:["0","-1.5deg","0"]},440);
    if(name==="listen"){
      prefix=el("words")?.value.length||0;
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
    if(name==="wait"||name==="react"||name==="guide")waitForReply(name,m);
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
    if(name==="idle"||name==="wait"||name==="react"||m.auto)waitAccent=null;
    firstWord=name==="listen";heardMood="";
    let pose=-1;
    const landing=name==="rest"&&take, still=landing?.still;
    // Give a sigh after a defeat one more beat of company. A new topic, an
    // interruption or an automatic line must not renew this short hold.
    if(name==="rest"||m.auto)
      careUntil=landing?.final==="关心"&&!lingering&&listeningFace(question)==="关心"?performance.now()+4800:0;
    if(name==="rest"&&!landing?.startled&&m.line&&!m.reading&&!m.cue&&!m.used&&!m.via&&!reduced.matches&&portrait.dataset.skin==="base"){
      pose=ending(m.line,question,landing?.final||portrait.dataset.pose);
      if(take?.cue?.i===pose&&Number.isFinite(take.cue.end))pose=-1;
    }
    cancel(pose!==-1&&portrait.dataset.gesture===String(pose));
    if(name==="wait"||name==="react"||name==="guide"){
      // Clear the viewer's fallback think() timer before it can replace a
      // comforting expression. Only the active turn owns the thought cloud.
      endThought();
      touch.setAttribute("aria-busy","true");
    }
    if(name==="idle"||name==="wait"||m.cue||m.auto){question="";lingering=false}
    if(name==="react"){
      question=playerAside(m.question);
      lingering=performance.now()<careUntil&&/^(?:唉+|哎+|呜+|嗯+|好吧|唔+)[…。]*$/.test(question);
      careUntil=0;
    }
    if(reduced.matches||document.hidden){beatName=name;entered=performance.now();return}
    attend(name,m);
    if(pose!==-1)gesturePose(pose);
    else if(still)gesturePose(still.i,false,still);
    if(landing&&!portrait.hasAttribute("data-gesture"))settle(landing,m);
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
  function pauseBlinks(events,track,marks=[]){
    // Ignore leading/trailing silence, short stops and imminent pose changes.
    for(const gap of track.matchAll(/[123](0{5,})(?=[123])/g)){
      const start=(gap.index+1)*80+(gap[1].length*80-blinkDuration)/2;
      const end=start+blinkDuration;
      if(events.some(([t])=>t>start-350&&t<end+60))continue;
      if(marks.some(([,t])=>t>start-120&&t<end+70))continue;
      events.push([start,()=>{
        const elapsed=()=>audio.currentTime*1000-start;
        if(elapsed()<50&&!portrait.hasAttribute("data-gesture"))tryBlink(portrait,elapsed);
      }]);
    }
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
      if(take.quiet==null)take.quiet=now;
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
      if(take.live&&gap>=128&&gap<=920){
        const t=take.turns.find(t=>t-145>take.played&&t>=elapsed-350&&t<=elapsed+Math.min(530,t*.4));
        if(t!==undefined)take.start=now-t;
      }
      if(take.pickup&&gap>=150&&gap<=850&&elapsed>=take.pickup)pickup();
    }
    take.voiced=true;
    if(wake)tick();
    if(portrait.dataset.mouth!==shape)portrait.dataset.mouth=shape;
  }
  function inflect(events,pose,t,span,id=0){
    const length=pose==="开心"?540:pose==="关心"?1050:pose==="倾听"?480:680;
    if(span>=320)events.push([t,()=>{
      if(portrait.hasAttribute("data-gesture"))return;
      if(!id||take.live&&!take.voiced||portrait.dataset.pose!==pose){
        move(touch,{transform:gesture[pose]},Math.min(length,span));
        return;
      }
      const [,duration,...frames]=actions[id];
      const a=move(touch,{transform:["none",...frames,"none"]},Math.min(duration,span));
      if(a){
        a.id="cue-"+id;
        // A cancelled setup never consumes the cooldown. Slot zero tracks
        // all actions, while the seven individual clocks stay bounded.
        lastAction[0]=lastAction[id]=performance.now();
      }
    }]);
  }
  // The silent reader generates two clock samples per character. Shape each
  // breath group separately; never substitute this rhythm for measured PCM.
  function silentShapes(track){
    const rhythm="122113321122";
    return track.replace(/1+/g,run=>run.length<=2?"21".slice(0,run.length):
      rhythm.repeat(Math.ceil(run.length/rhythm.length)).slice(0,run.length-1)+"1");
  }
  function play(m){
    const {line,used,live=false,reading}=m;
    const track=m.track||Array.from(line,c=>/[。？！…]/.test(c)?"000":/[，、]/.test(c)?"00":"11").join("");
    const {head,final,cut,mid}=plan(m);
    const at=speechTimes({...m,track});
    const shapes=live?"":audio.native&&m.live===false?silentShapes(track):mouthShapes(track);
    const onset=at(0), startled=head==="惊讶"||final==="惊讶";
    const turn=cut?Math.max(at(cut),onset+(head==="惊讶"?490:0)):onset;
    const canAct=!reading&&!m.cue&&!used&&!m.via;
    const name=canAct&&!m.auto&&final!=="关心"&&sharedName(question,line);
    if(name?.id==="glimmer")name.at=cut;
    const effect=reading||m.via||startled?null:name||detail(line,final,used,cut);
    const lead=cut&&head==="惊讶";
    const action=canAct&&effect?.id!=="whiteFlag"&&requestAction(m,lead?head:final);
    const cue=canAct&&!action&&!startled&&portrait.dataset.skin==="base"?interjection(line,final,at):null;
    const events=[],turns=[],waitVoice=live&&audio.native;
    if(startled&&canAct)events.push([head==="惊讶"?onset:turn,()=>accent({id:"startle"})]);
    if(waitVoice&&portrait.dataset.pose!==head)events.push([0,()=>acting.start(line,head)]);
    if(cut){
      const t=mid&&at(mid.at);
      if(mid&&!cue&&t-onset>=540&&turn-t>=680){
        turns.push(t);
        events.push([t-80,()=>acting.start(line,mid.pose)]);
        inflect(events,mid.pose,t,turn-t-135);
      }
      turns.push(turn);
      if(head!==final||turns.length>1)events.push([Math.max(0,turn-95),()=>acting.start(line,final)]);
      if(!cue)inflect(events,head,onset,turns[0]-165,lead?action:0);
    }
    if(!reading&&effect?.id!=="whiteFlag")inflect(events,final,turn,Math.max(340,at(line.length)-turn),lead?0:action);
    if(cue){
      events.push([cue.start,()=>gesturePose(cue.i,true)]);
      if(Number.isFinite(cue.end))events.push([cue.end,hideGesture]);
    }
    function accentAt(prop){
      if(prop.item)new Image().src="collection/"+prop.item[1]+".webp";
      // The decal fades in over the first 16%. Cross half opacity on the word.
      const duration=prop.item?1600:prop.id==="tea"?1960:1320;
      const start=Math.max(0,at(prop.at)-duration*.08-16);
      events.push([start,()=>accent(prop,duration)]);
    }
    // One visual accent per line. A cut-in gets the stage to itself, even
    // when a slow WebView catches up with multiple cues on the same tick.
    if(effect&&(!cue||at(effect.at)>cue.end+250))accentAt(effect);
    const after=!action&&!startled&&!cut&&!cue&&!effect&&/.{2}[，,。！？…!?；;]+.{2}/u.test(line)
      ?(final==="倾听"?460:880):0;
    if(!live){
      if(after){
        for(const gap of track.matchAll(/[123](0{2,10})(?=[123])/g)){
          const t=(gap.index+gap[0].length)*80;
          if(t>=after){events.push([t,pickup]);break}
        }
      }
      pauseBlinks(events,track,m.marks);
    }
    events.sort((a,b)=>a[0]-b[0]);
    const still=canAct&&!startled&&prepareStill(line,final);
    take={at,events,shapes,next:0,cue,still,live,turns,final,startled,pickup:after,start:performance.now(),played:-1,waitVoice,onset};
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
    if(!take?.live||audio.paused||position>=track.length*80||!track.includes("1"))return false;
    const at=speechTimes({line,track}), before=take.at;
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
    take.start=performance.now()-position;
    tick();
    return true;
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
    cancel();
    if(available())standby();
  });
  document.addEventListener("visibilitychange",()=>{
    if(document.hidden){if(take)freeze();else cancel()}
    else if(take)resume();else if(available())standby();
  });
  return {beat,play,plan,glance,watch,mouth,align,daydream,get speaking(){return !!take},timeFor:offset=>take?take.at(offset)/1000:null};
})();

function direct(beat,m={}){
  el("stage").dataset.beat=beat;
  if(beat==="idle")window.reader?.cite();
  switch(beat){
    case "idle": stop(true); break;
    case "mic":
    case "listen": endThought();acting.start("","倾听");break;
    case "check": endThought();acting.start("","思考");break;
    case "draft":
    case "swap":
    case "miss": endThought();acting.start("",beat==="miss"?"关心":"讲解");acting.finish();break;
    case "wait": think(480,170000);break;
    case "react": {
      const text=playerAside(m.question);
      const face=listeningFace(text);
      if(face==="关心"||face==="开心"){
        endThought();acting.start(text,face,true);
        think(1500,170000);
      }
      break;
    }
    case "guide": think(0,170000);if(el("here"))el("here").textContent=m.tool==="web_guide"?"对一下攻略…":"翻一下笔记…";break;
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
