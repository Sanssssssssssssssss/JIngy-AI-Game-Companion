// The browser plays short, scripted exchanges through the handheld director.
// Its clock advances in 80 ms mouth frames, with no audio or native bridge.
(() => {
  const scenes = [
    ["残血反杀", "我赢了！看血条！", "一滴血反杀！我刚都在找读档键了。", "开心"],
    ["纸上机关", "这两条线索有关系吗？", "对上了，纸条折起来就是钥匙。", "讲解"],
    ["说好了", "过了这关我请你吃甜的。", "一言为定，反悔的是小狗。", "开心"],
    ["双份焦糖", "想好要点什么了吗？", "双份焦糖的，你那勺也归我。", "吐槽", "", 4],
    ["回头看", "后面那辆车追来了！", "快跑！这车怎么还会爬楼梯啊？", "思考"],
    ["歇会儿", "我有点累了。", "我陪你缓缓。手柄搁我这儿。", "关心"],
    ["看上屏", "你看一下屏幕。", "等下，窗户里那双眼睛动了。", "思考", "watch"],
    ["旧照片", "画面里「等我回来」，这是谁说的？", "照片背面那行小字，像是她写的。", "倾听"],
    ["纸船", "从头捋一捋这段剧情。", "咱俩出门找猫，结果猫先到家了。", "吐槽", "", 10],
    ["打个盹", "", "我没睡。就……眨了个长点的眼。", "吐槽", "nap"],
    ["最后一把", "最后一把钥匙，开了啊。", "诶？！箱子里还是钥匙？", "惊讶"],
    ["再回头", "刚才这儿有扇门来着。", "钥匙找着了……门呢？！", "惊讶"],
    ["愿赌服输", "又是左脚。谁押的右脚？", "我。……刷子递我一下。", "吐槽"],
    ["第二只靴子", "说好再钓到左脚，你刷鞋。", "这海风是只认左脚是吧，刷鞋就刷鞋。", "吐槽"],
    ["龙蛋孵化", "你说能养活的龙蛋……孵出了平底锅。", "……那我先练习颠勺。", "惊讶"],
    ["最后一圈", "最后一圈了，给我喊两声！", "冲呀！冲呀！", "开心"],
    ["挪个窝", "小鲸，陪我一会儿吧。", "毯子分你一半，我陪你。", "关心"],
    ["扳手的小名", "咱那把扳手叫什么来着？", "月饼啊，我刚起的，你忘了？", "吐槽", "", 9],
    ["门卫", "门卫是不是睡着了？", "他打个呼噜，把自己吓醒了。", "吐槽", "", 12],
    ["通行证", "怎么连鹅都有通行证？", "它上班啊。你才是闲杂人等。", "吐槽", "", 13],
    ["鹅队长", "谁说喂它一口就安静的？", "……它可能在喊同事来吃。", "吐槽", "", 14],
    ["两袋面包", "赌它只吃一口，赌注呢？", "行，我认栽。明早的面包我买。", "吐槽", "", 15],
    ["绕远路", "这门，是不是有点眼熟？", "绕回来了。鹅都换班了。", "吐槽", "", 16],
    ["打卡", "我也弄了张通行证！", "好耶，明天你跟鹅一块儿上班！", "开心", "", 17],
    ["推门", "队长还在撞啊？", "我隔着屏幕都替他揉了半天肩膀了，门是往外拉的。", "关心", "", 5,
      [{word:"门是",mood:"吐槽",cue:16}]],
    ["双打", "它怎么又叼走一块奖牌？", "等会儿，水里还有一只！给搭档领的呀！", "思考", "", 2,
      [{word:"水里",mood:"惊讶",cue:7},{word:"给搭档",mood:"开心",cue:6}]],
    ["留个座", "先不往下走了，陪我坐会儿？", "嗯。你往那边挪一丁点儿，我尾巴还在外头呢。", "倾听", "", 0,
      [{word:"我尾巴",mood:"开心"}],1]
  ];
  // Rehearsal lines exist only in the web gallery. Both the app and the
  // gallery resolve the name against the same motion catalogue.
  const repertoire=previewOptions.has("acts");
  if(repertoire){
    scenes.length=0;
    scenes.push(
      ["被我逮到","我怎么又踩到你尾巴了？","……你刚才是不是故意的？","吐槽"],
      ["默默扶额","绕了半小时，原来门是拉的。"],
      ["我猜反了","你押的凶手，刚才去报了警。","啊。那我小声一点撤案。","吐槽"],
      ["欲言又止","嘘，他要开口了。"],
      ["努力憋笑","别笑，我还在领奖呢。","嗯。我受过训练。","吐槽"],
      ["会心一笑","还是老地方。"],
      ["终于赢了","所有人都回来了！","等一下，我再数一遍……齐了！","开心"],
      ["陪你缓缓","有点累了，陪我坐一会儿。"],
      ["接住老梗","这只鸟怎么往反方向跑啊？","去接风呗。还穿了双新鞋。","开心"],
      ["虚惊一场","她接住了！","你看，我手还攥着呢。","关心"],
      ["原来如此","把地图翻过来呢？","噢……刚才那条河，是条缝。","讲解"],
      ["等你揭晓","给你看个好东西，先闭眼。"],
      ["凑近确认","看清没，最左边那颗星？"],
      ["再看一眼","树后面那条尾巴，好像动了。"],
      ["假装正经","谁把冰箱里的布丁吃了？","你问的是哪一层？","吐槽"],
      ["笑着摇头","这回我保证就玩五分钟。"],
      ["心虚偷瞄","我的存档名怎么叫大笨蛋？"],
      ["一本正经地损","我这停车技术怎么样？","挺好，两边的树都照顾到了。","吐槽"],
      ["嘴硬一秒","不是说你认路吗？","我认啊。它不认识我了。","吐槽"],
      ["认错探头","再给你一次机会。","这次我跟着你走。行吗？","关心"],
      ["悄悄串供","一会儿她问起来，咱俩就说……","猫干的。嗯，同一只。","吐槽"],
      ["屏住呼吸","最后一跳，先别出声。"],
      ["被吓一跳","背后！","唔啊！你比它还吓人！","惊讶"],
      ["愣住回头","你再看眼刚才那张合影。"],
      ["反应慢半拍","刚刚门口那只是你吧？","嗯……啊？我上电视了？","惊讶"],
      ["差点就成了","好像就差零点一秒。"],
      ["替你得意","他们说这关得组队。","哦，我们两个算组队吗？","开心"],
      ["小声庆祝","室友睡了，小点声。","耶。小写的。","开心"],
      ["越想越开心","通关奖励，分你一半。"],
      ["认真鼓掌","我终于把整首弹完了。"],
      ["有点担心","他从刚才起就没动了。"],
      ["安静点头","别跳过片尾，好不好？"],
      ["靠过来听","有句话我只跟你说。"],
      ["给你打气","再试一次？","嗯。存档点我给你记着。","关心"],
      ["一起琢磨","这棋局我还想自己看看。"],
      ["我想到了","小船怎么过这道闸？","等潮水退了，咱们扛过去！","开心"]
    );
    document.title="小鲸的"+scenes.length+"段小戏";
  }
  document.querySelector("footer").append(el("controls").content);
  const picker=el("examples"), toggle=el("play"), auto=el("auto");
  const startIndex=Number(location.hash.slice(1))-1;
  let index=scenes[startIndex]?startIndex:0, phase="", timer, start=0;
  Object.assign(audio,{native:true,paused:true,playbackRate:1,duration:0});
  Object.defineProperty(audio,"currentTime",{get:()=>Math.min(audio.duration,(performance.now()-start)/1000)});
  audio.pause=()=>{
    audio.paused=true;
    audio.dispatchEvent(new Event("pause"));
  };
  function label(next,button){
    phase=next;
    toggle.textContent=button;
  }
  function setAuto(value){
    auto.setAttribute("aria-pressed",value);
    if(!value&&phase==="rest")clearTimeout(timer);
    if(value&&phase==="rest")show(index+1);
  }
  function finish(interrupted=false){
    clearTimeout(timer);
    audio.pause();
    const [, ,line,mood]=scenes[index];
    direct("rest",{line,mood,interrupted});
    label("rest","重播");
    if(pressed(auto))timer=setTimeout(()=>show(index+1),repertoire?3300:1400);
  }
  function answer(){
    clearTimeout(timer);
    const [name,question,line,mood,,cue,beats,intensity]=scenes[index];
    const routine=repertoire?{name,steps:routines[name]}:null;
    if(routine&&!line){
      direct("idle");
      el("stage").toggleAttribute("data-question",true);
      reader.layout(question);
      stageAct.react(routine);
      label("rest","再看一次");
      if(pressed(auto))timer=setTimeout(()=>show(index+1),4800);
      return;
    }
    const track=Array.from(line,c=>/[。？！…]/.test(c)?"000":/[，、]/.test(c)?"00":"11").join("");
    const message={line,mood,cue,track,live:false,beats,intensity,routine,agent:!!beats||!!routine};
    message.score=stageAct.plan(message);
    direct("speak",message);
    reader.rewind();
    label("speak","停下");
    start=performance.now();
    audio.duration=track.length*.08;
    audio.paused=false;
    stageAct.play(message);
    audio.dispatchEvent(new Event("playing"));
    timer=setTimeout(finish,track.length*80+90);
  }
  function show(n){
    clearTimeout(timer);
    index=(n+scenes.length)%scenes.length;
    const [name,question,, ,mode]=scenes[index];
    el("title").textContent=(index+1)+"/"+scenes.length+"　"+name;
    el("watch").setAttribute("aria-pressed",mode==="watch");
    direct("idle");
    // Each selected rehearsal is a standalone scene.
    stageAct.watch(false);
    if(reduced.matches&&!pressed(auto))return answer();
    if(mode==="nap"){
      reader.layout("……");
      stageAct.daydream(false);
    }else{
      direct("wait",{question});
      reader.layout(question);
    }
    label("question",repertoire?"看反应":"看回答");
    timer=setTimeout(answer,mode==="watch"?3000:mode==="nap"?2150:1880);
  }
  function select(n){
    setAuto(false);
    show(n);
  }
  window.addEventListener("hashchange",()=>{
    const target=Number(location.hash.slice(1))-1;
    if(scenes[target])select(target);
  });
  el("next").onclick=el("touch").onclick=()=>select(index+1);
  el("touch").setAttribute("aria-label","下一幕");
  el("prev").onclick=()=>select(index-1);
  toggle.onclick=el("talk").onclick=()=>{
    setAuto(false);
    if(phase==="question")answer();
    else if(phase==="speak")finish(true);
    else show(index);
  };
  auto.onclick=()=>setAuto(!pressed(auto));
  for(const [n,[name]] of scenes.entries()){
    const button=document.createElement("button");
    button.textContent=String(n+1).padStart(2,"0")+"　"+name;
    button.onclick=()=>{picker.close();select(n)};
    el("choices").append(button);
  }
  el("game").onclick=()=>{
    setAuto(false);
    Array.from(el("choices").children,(b,n)=>b.setAttribute("aria-pressed",n===index));
    picker.showModal();
    el("choices").children[index].focus();
  };
  el("dismiss").onclick=()=>picker.close();
  picker.onclick=e=>{if(e.target===picker)picker.close()};
  el("wardrobe").addEventListener("click",()=>setAuto(false));
  document.addEventListener("keydown",e=>{
    if(e.altKey||e.ctrlKey||e.metaKey||picker.open||closet.open)return;
    if(e.key==="ArrowRight")select(index+1);
    if(e.key==="ArrowLeft")select(index-1);
  });
  document.addEventListener("visibilitychange",()=>{
    if(document.hidden){
      setAuto(false);
      clearTimeout(timer);
      direct("idle");
      stageAct.watch(false);
      reader.layout(scenes[index][2]||scenes[index][1]);
      label("rest","重播");
    }
  });
  // A wardrobe preview always starts the selected scene from its first beat.
  closet.addEventListener("click",e=>{
    if(e.target.closest("#looks button,#rooms button,#filters button"))select(index);
  });
  show(index);
  const panel=previewOptions.get("panel");
  if(["looks","rooms","filters"].includes(panel))openCloset(panel);
})();
