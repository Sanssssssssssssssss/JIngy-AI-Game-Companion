// Use the real duo scripts and local art. Intercept every request, including the
// service adapter; display capture is always a synthetic in-page canvas track.
const fs=require("node:fs"),path=require("node:path"),assert=require("node:assert/strict");
const {chromium}=require(process.env.PW||"playwright");
const root=path.resolve(__dirname,"../.."),read=file=>fs.readFileSync(path.join(root,file),"utf8");
const site="http://127.0.0.1:12001",out=process.env.DESKTOP_SHOTS;
const html=read("duo/index.html").split("<!-- WEB PREVIEW -->")[0]+read("desktop/web/stage.inc.html")+"</html>";
function fixture(){
  const calls=window.calls={ask:[],shown:[],cancel:[],select:[],look:[],capture:0,images:0};
  const tracks=window.tracks=[];
  navigator.mediaDevices.getDisplayMedia=opts=>{
    calls.capture++;
    calls.options=opts;
    if(window.rejectPick)return Promise.reject(new DOMException("","NotAllowedError"));
    const surface=document.createElement("canvas");
    surface.width=window.portraitTest?600:1600;surface.height=window.portraitTest?1024:900;
    const ctx=surface.getContext("2d");ctx.fillStyle="#ff7924";ctx.fillRect(0,0,1600,1024);
    const s=surface.captureStream();
    tracks.push(...s.getVideoTracks());
    if(window.deferPick)return new Promise(resolve=>window.completePick=()=>resolve(s));
    return Promise.resolve(s);
  };
  const encode=HTMLCanvasElement.prototype.toDataURL;
  HTMLCanvasElement.prototype.toDataURL=function(type,...a){
    if(type==="image/jpeg")calls.images++;
    return encode.call(this,type,...a);
  };
  let skin="base",room="den";
  const state=title=>({title,titles:["海边大冒险","海湾的第一个夏天".repeat(6)],skin,room,
    configured:!window.unconfigured,history:title==="闲聊"?[]:Array.from({length:17},(_,i)=>({
      question:"第"+(i+1)+"次。我能过这关吗？",answer:"再陪你试一次。"
    }))});
  window.Pocket={sessionReady(){calls.ready=true}};
  window.jingy={
    start:async()=>state("闲聊"),select:async name=>{calls.select.push(name);return state(name)},
    ask(id,question,image){
      calls.ask.push({id,question,image});
      return new Promise((resolve,reject)=>{
        window.reply=(line="太好了！你总算把最后那个贝壳捡回来了。",extra={})=>resolve({id,ticket:id+"ok",line,mood:"开心",intensity:3,cue:1,beats:[],...extra});
        window.fail=()=>reject(Error("没接通，稍后试试。"));
      });
    },
    shown:async(...args)=>{calls.shown.push(args)},
    cancel:async id=>{calls.cancel.push(id)},
    look:async(s,r)=>{skin=s;room=r;calls.look.push([s,r])},
    close(){calls.closed=true}
  };
}
async function check(browser){
  const p=await browser.newPage({viewport:{width:1366,height:768},serviceWorkers:"block"});
  const errors=[];
  let useAdapter=false;
  p.setDefaultTimeout(4000);
  p.on("pageerror",err=>errors.push(err.message));
  p.on("console",m=>{if(m.type()==="error")errors.push(m.text())});
  await p.route("**/*",r=>{
    const {origin,pathname}=new URL(r.request().url());
    if(origin===site){
      if(pathname==="/")return r.fulfill({contentType:"text/html; charset=utf-8",body:html});
      if(!useAdapter&&pathname==="/desktop/api.js")return r.fulfill({contentType:"text/javascript",body:"("+fixture.toString()+")()"});
      if(pathname==="/airi.js")return r.fulfill({path:path.join(root,"android/airi/airi.js")});
      if(/^\/(desktop\/)?[a-z0-9_/-]+\.(css|js|webp)$/.test(pathname))
        return r.fulfill({path:path.join(root,pathname.startsWith("/desktop/")?pathname.replace("/desktop/","desktop/web/"):"duo"+pathname)});
    }
    errors.push("unexpected request");return r.abort();
  });
  const snap=async name=>{if(out){fs.mkdirSync(out,{recursive:true});await p.screenshot({path:path.join(out,name+".png")})}};
  const size=(width,height)=>p.setViewportSize({width,height});
  const click=id=>p.click("#"+id),ask=async s=>{await p.fill("#words",s);await p.press("#words","Enter")};
  await p.goto(site);
  await p.waitForFunction(()=>!el("words").disabled&&portrait.dataset.skin==="base"&&!portrait.hasAttribute("data-loading"));
  assert.ok(await p.evaluate(()=>calls.ready&&!!window.JIngySession));
  assert.equal(await p.isHidden("#mute"),true);
  const events=()=>p.evaluate(()=>window.calls);
  const key=key=>p.keyboard.press(key);
  const sw=async n=>{await click("game");await p.locator("#recent button").nth(n).click()};
  const step=beat=>p.waitForFunction(b=>el("stage").dataset.beat===b,beat);
  const capture=async()=>{
    await click("watch");await click("pickScreen");
    await p.waitForFunction(()=>el("noticeDesk").textContent.startsWith("每次"));
  };
  await snap("desktop");
  await click("touch");
  assert.equal(await p.evaluate(()=>document.activeElement.id),"words");
  await p.fill("#words","这回");
  await key("Shift+Enter");
  await p.evaluate(()=>el("words").dispatchEvent(new KeyboardEvent("keydown",{key:"Enter",isComposing:true})));
  assert.equal(await p.inputValue("#words"),"这回\n");
  assert.equal((await events()).ask.length,0);
  await p.fill("#words","一行\n两行\n三行\n四行");
  await p.waitForFunction(()=>el("talk").getBoundingClientRect().bottom<el("compose").getBoundingClientRect().top);
  await snap("writing");
  await ask("我只剩一滴血，居然打赢了！");
  await step("wait");
  await p.waitForTimeout(400);await snap("waiting");
  assert.deepEqual((await events()).ask,[{id:1,question:"我只剩一滴血，居然打赢了！",image:""}]);
  await p.fill("#words","还想接着聊");
  await p.evaluate(()=>reply("好耶！一滴血都能给你熬成通关纪念品。"));
  await step("speak");await p.waitForTimeout(460);await snap("reveal");
  assert.deepEqual((await events()).shown,[[1,"1ok"]]);
  await key("Escape");await step("rest");
  assert.equal(await p.inputValue("#words"),"还想接着聊");
  await click("choice");await step("speak");
  await click("choice");await step("rest");
  assert.equal((await events()).shown.length,1);
  await click("historyOpen");assert.equal(await p.locator("#logDesk p").count(),2);await key("Escape");
  await p.fill("#words","下一个问题");await click("send");
  const speaker=()=>p.evaluate(()=>getComputedStyle(el("talk"),"::after").content);
  const interim=line=>p.evaluate(line=>dispatchEvent(new CustomEvent("jingy-progress",{detail:{id:2,line}})),line);
  assert.equal(await speaker(),'"你"');
  await interim("我找到那页了。");
  assert.equal(await speaker(),'"小鲸"');
  assert.equal(await p.textContent("#caption"),"我找到那页了。");
  await snap("progress");
  await click("choice");
  await p.evaluate(()=>reply("不应该出现的迟到回复"));
  assert.equal(await p.inputValue("#words"),"下一个问题");
  assert.deepEqual((await events()).cancel,[2]);
  assert.equal((await events()).shown.length,1);
  await ask("再试一下");
  await interim("迟到的进展");
  assert.equal(await speaker(),'"你"');
  assert.equal(await p.textContent("#caption"),"再试一下");
  await p.evaluate(()=>fail());
  await step("idle");
  assert.equal(await p.inputValue("#words"),"再试一下");
  await ask("听到我了吗？");
  await click("historyOpen");await p.evaluate(()=>reply("听到了。"));
  assert.equal((await events()).shown.length,1);
  await key("Escape");await step("speak");await step("rest");
  await click("wardrobe");await snap("wardrobe");
  await p.click("#looks [data-skin=fox]");
  await click("wardrobe");await click("place");await p.click("#rooms [data-room=bay]");
  assert.deepEqual((await events()).look,[["fox","den"],["fox","bay"]]);
  await p.fill("#words","闲聊里的草稿");await click("game");await snap("sessions");
  await p.fill("#nameGame","小岛");await key("Enter");
  assert.equal(await p.inputValue("#words"),"");
  await click("historyOpen");await snap("history");
  await p.evaluate(()=>el("logDesk").scrollTop=0);await click("latest");
  assert.ok(await p.evaluate(()=>el("logDesk").scrollTop+el("logDesk").clientHeight>=el("logDesk").scrollHeight-1));
  await key("Escape");
  await sw(0);assert.equal(await p.inputValue("#words"),"闲聊里的草稿");
  assert.equal((await events()).capture,0);

  await click("watch");await snap("permission");await click("skipShare");
  assert.equal((await events()).capture,0);
  await p.evaluate(()=>window.rejectPick=true);
  await click("watch");await click("pickScreen");
  assert.equal(await p.getAttribute("#watch","aria-pressed"),"false");
  await p.evaluate(()=>window.rejectPick=false);
  for(const portrait of [false,true]){
    await p.evaluate(x=>window.portraitTest=x,portrait);
    await capture();
    const count=(await events()).images;
    await p.fill("#words","现在看看这里");
    await p.evaluate(()=>{el("send").click();el("compose").requestSubmit()});
    assert.equal((await events()).images,count);
    await click("send");
    await step("wait");await snap(portrait?"portrait":"sharing");
    assert.equal((await events()).images,count+1);
    const dims=await p.evaluate(async()=>{
      const b64=calls.ask.at(-1).image,img=new Image();
      img.src="data:image/jpeg;base64,"+b64;await img.decode();
      return [img.width,img.height,atob(b64).startsWith("\xff\xd8")];
    });
    assert.deepEqual(dims,portrait?[422,720,true]:[720,405,true]);
    assert.deepEqual((await events()).options,{video:true,audio:false});
    if(portrait)await p.evaluate(()=>tracks.at(-1).dispatchEvent(new Event("ended")));
    else await click("watch");
    assert.ok(await p.evaluate(()=>tracks.every(t=>t.readyState==="ended")));
    await key("Escape");await ask("还能看见吗？");
    assert.equal((await events()).ask.at(-1).image,"");
    await key("Escape");
  }
  await capture();await ask("换游戏了");await sw(1);
  await p.evaluate(()=>reply("这局不能带到另一局"));
  assert.ok(await p.evaluate(()=>tracks.every(t=>t.readyState==="ended")&&!el("caption").textContent.includes("另一局")));
  assert.equal((await events()).shown.length,2);
  await p.evaluate(()=>window.deferPick=true);
  await click("watch");await click("pickScreen");await sw(0);await p.evaluate(()=>completePick());
  assert.ok(await p.evaluate(()=>tracks.every(t=>t.readyState==="ended")));
  const long="贝壳堆在码头。".repeat(32);
  for(const [w,h] of [[640,480],[480,360],[390,844],[950,580]]){
    await size(w,h);await ask("绕了半天，"+"还是回到了海边。".repeat(20));
    await step("wait");await p.waitForTimeout(180);
    await snap("wait"+w);
    assert.ok(await p.evaluate(()=>{
      const c=el("caption"),a=el("send").getBoundingClientRect();
      return c.scrollHeight>c.clientHeight&&c.scrollWidth<=c.clientWidth+1&&a.right<=innerWidth&&a.bottom<=innerHeight;
    }));
    await p.evaluate(s=>reply(s),long);
    await step("speak");await p.waitForTimeout(370);await snap("reply"+w);
    assert.ok(await p.evaluate(()=>el("caption").scrollWidth<=el("caption").clientWidth+1));
    await p.focus("#caption");await key("ArrowDown");await p.waitForFunction(()=>el("caption").scrollTop>0);
    await click("choice");await step("rest");
    await ask("换一句吧。");await key("Escape");
    assert.ok(await p.evaluate(()=>!stageAct.speaking&&!el("touch").hasAttribute("aria-busy")&&portrait.dataset.mouth==="0"));
  }
  await p.emulateMedia({reducedMotion:"reduce"});
  await ask("慢一点");await p.evaluate(()=>reply("嗯，慢慢来。"));
  await step("rest");assert.ok(await p.evaluate(()=>!stageAct.speaking&&portrait.dataset.mouth==="0"));
  await p.emulateMedia({reducedMotion:"no-preference"});
  const shown=(await events()).shown.length;
  await ask("只点个头就好。");
  await click("historyOpen");
  await p.evaluate(()=>reply("",{silent:true,routine:{name:"安静点头",steps:[8,1]}}));
  await step("wait");
  await key("Escape");
  await p.waitForFunction(()=>el("touch").getAnimations().some(a=>a.id==="cue-8"));
  assert.equal((await events()).shown.length,shown);
  await ask("你刚刚在笑什么？");
  await p.evaluate(()=>reply("等会儿，你刚才是不是故意的？",{routine:{name:"被我逮到",steps:[9,7,12,8]}}));
  await step("speak");
  await key("Escape");
  await step("rest");
  assert.ok(await p.evaluate(()=>!portrait.dataset.gesture&&!el("touch").getAnimations().some(a=>a.id==="cue-12")));
  await p.evaluate(()=>window.deferPick=false);await capture();
  await p.evaluate(()=>dispatchEvent(new PageTransitionEvent("pagehide")));
  assert.ok(await p.evaluate(()=>calls.closed&&tracks.every(t=>t.readyState==="ended")));
  await p.addInitScript(()=>window.unconfigured=true);
  await p.reload();await p.waitForFunction(()=>el("title").textContent==="闲聊");
  await click("choice");
  await p.waitForSelector("#looks [data-skin=fox]");
  assert.ok(await p.isDisabled("#words")&&await p.isDisabled("#watch"));
  useAdapter=true;
  await p.emulateMedia({reducedMotion:"no-preference"});
  await require("./voice.cjs")(p,site,{ask,click,key,snap,size,step,sw});
  assert.deepEqual(errors,[]);
  await p.close();
  console.log("Desktop stage · chat, sessions, scroll, performance, cancellation and synthetic capture passed.");
}
(async()=>{const browser=await chromium.launch({args:["--mute-audio"]});try{await check(browser)}finally{await browser.close()}})().catch(e=>{console.error(e);process.exitCode=1});
