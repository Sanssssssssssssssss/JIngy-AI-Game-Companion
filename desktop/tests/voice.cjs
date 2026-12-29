// Run via stage.cjs. Exercise the real adapter, director and voice controls with
// a fake output clock. The page never creates an actual sound device.
const assert=require("node:assert/strict");
function fixture(){
  const calls=window.calls={ask:[],shown:[],voice:[],stop:[],release:[],bad:[],open:0};
  window.nodes=[];
  window.streams={};
  window.AudioContext=class{
    state="running";
    currentTime=1;
    heard=1;
    constructor(){window.ctx=this;calls.open++}
    getOutputTimestamp(){return {contextTime:this.heard}}
    resume(){return Promise.resolve()}
    close(){this.state="closed";return Promise.resolve()}
    createGain(){return window.volume={gain:{},connect(){},disconnect(){this.off=true}}}
    createBuffer(channels,n,rate){
      const samples=new Float32Array(n);
      return {channels,samples,rate,duration:n/rate,getChannelData:()=>samples};
    }
    createBufferSource(){
      return {connect(){},start(t){this.at=t;nodes.push(this)},disconnect(){},stop(){this.off=true}};
    }
  };
  window.fetch=async(url,init)=>{
    const name=url.slice(5), data=JSON.parse(init.body), {id}=data;
    if(init.method!=="POST"||init.headers["X-JIngy"]!==(name==="open"?"claim":"session")||
      init.redirect!=="error"||init.credentials!=="omit"||init.mode!=="same-origin")calls.bad.push(name);
    if(name==="open")return Response.json({session:"session"});
    if(name==="events")return new Promise(()=>{});
    if(name==="start"||name==="select")return Response.json({configured:true,voice:data.title!=="小岛",
      title:data.title||"闲聊",titles:["小岛"],skin:"base",room:"den",history:[]});
    if(name==="ask"){
      calls.ask.push(data.voice);
      if(window.waiting)await new Promise(resolve=>window.answer=resolve);
      return Response.json({id,ticket:"t"+id,line:window.longLine||"第"+id+"颗贝壳捡到了。",mood:"开心"});
    }
    if(name==="shown"){
      calls.shown.push([id,el("caption").textContent]);
      init.signal?.addEventListener("abort",()=>calls.expired=id);
      if(window.holdBody)return new Response(new ReadableStream({start(c){window.body=c}}));
      if(window.holdAck)await new Promise(resolve=>window.ack=resolve);
      if(window.deny)return Response.json({},{status:409});
      if(window.disabledAtReceipt)return Response.json({voice:false});
    }
    if(name==="voice"){
      calls.voice.push(data);
      const disabled=window.workerGone;
      if(window.slow)await new Promise(resolve=>window.release=resolve);
      if(disabled)return Response.json({voice:false},{status:409});
      if(window.transient)return Response.json({},{status:409});
      const body=new ReadableStream({start(c){streams[id]=c}});
      init.signal.addEventListener("abort",()=>calls.aborted=id);
      return new Response(body,{headers:{"X-JIngy-Rate":String(window.hz||23424)}});
    }
    if(name==="stopVoice"){
      if(data.release)calls.release.push(id);
      else calls.stop.push(data);
      // Never finish this request. A new ask, acknowledgement or select
      // still has to arrive at the mock server.
      return new Promise(()=>{});
    }
    if(name==="close")calls.closed=true;
    return Response.json({});
  };
  window.chunk=(id,tail=false)=>{
    const n=Math.round((window.hz||23424)*.08);
    const bytes=new Uint8Array(n*4);
    const view=new DataView(bytes.buffer);
    for(let i=0;i<n;i++)view.setInt16(i*2,i%2?16384:-32768,true);
    for(const part of [bytes.slice(0,1),bytes.slice(1,17),bytes.slice(17)])streams[id].enqueue(part);
    if(tail){streams[id].enqueue(new Uint8Array([1,0,2,0]));streams[id].close()}
  };
}
module.exports=async(p,site,{ask,click,key,snap,size,step,sw})=>{
  await p.addInitScript(fixture);
  await p.goto(site+"/?voice#claim");
  await p.waitForSelector("#mute");
  const events=()=>p.evaluate(()=>calls);
  const send=async id=>{
    await ask("还有几颗？");
    await p.waitForFunction(i=>!!streams[i],id);
  };
  const lips=shape=>p.waitForFunction(s=>portrait.dataset.mouth===s,shape);
  assert.equal(await p.getAttribute("#mute","aria-pressed"),"true");
  await p.evaluate(()=>el("mute").click());
  await ask("先用文字。");await step("speak");
  assert.equal((await events()).open,0);
  assert.deepEqual((await events()).ask,[false]);
  assert.deepEqual((await events()).voice,[]);
  await key("Escape");
  for(const [w,h] of [[390,844],[480,360],[640,480],[1100,695]]){
    await size(w,h);
    assert.ok(await p.evaluate(()=>{
      const rect=el("mute").getBoundingClientRect();
      return rect.width>=32&&rect.right<=innerWidth&&rect.left>=el("wardrobe").getBoundingClientRect().right
        &&document.elementFromPoint(rect.x+8,rect.y+8).closest("button")===el("mute");
    }));
    await snap("speaker"+w);
  }
  await click("mute");
  await p.evaluate(()=>window.holdAck=true);
  await ask("拿到了吗？");await p.waitForFunction(()=>window.ack);
  assert.deepEqual((await events()).ask,[false,true]);
  assert.deepEqual((await events()).shown.at(-1),[2,"第2颗贝壳捡到了。"]);
  assert.deepEqual((await events()).voice,[]);
  await p.evaluate(()=>{window.holdAck=false;ack()});
  await p.waitForFunction(()=>streams[2]);
  assert.deepEqual((await events()).voice,[{id:2,ticket:"t2"}]);
  await p.evaluate(()=>chunk(2));
  await p.waitForFunction(()=>nodes.length===1);
  assert.deepEqual(await p.evaluate(()=>{
    const {rate,channels,samples}=nodes[0].buffer;
    return [rate,channels,samples[0],samples[1],volume.gain.value>0&&volume.gain.value<.7,audio.paused,portrait.dataset.mouth];
  }),[23424,1,-1,.5,true,true,"0"]);
  // Scheduled audio is ahead of what has reached the output. Only advance lips
  // when the audible clock enters the voiced samples, before end of stream.
  await p.evaluate(()=>{ctx.currentTime=1.25;ctx.heard=nodes[0].at+.02});
  await lips("3");
  await p.evaluate(()=>ctx.heard=nodes[0].at+.12);
  await lips("0");
  await p.evaluate(()=>ctx.heard=1.25);
  await p.waitForFunction(()=>audio.paused);
  await p.evaluate(()=>{ctx.currentTime=3;chunk(2,true)});
  await p.waitForFunction(()=>nodes.length===3);
  await p.evaluate(()=>{ctx.heard=nodes[1].at+.03});
  await lips("3");
  assert.ok(await p.evaluate(()=>audio.currentTime<.21&&audio.currentTime>.18&&nodes[2].buffer.samples.length===2));
  await p.evaluate(()=>ctx.heard=ctx.currentTime=4);await step("rest");await lips("0");
  await click("choice");await step("speak");await click("choice");
  assert.equal((await events()).voice.length,1);
  assert.equal((await events()).shown.length,2);

  await p.evaluate(()=>window.deny=true);
  await ask("保存失败");await step("rest");
  await p.evaluate(()=>{window.deny=false;window.holdAck=true;delete window.ack});
  await ask("等确认时停止");await p.waitForFunction(()=>window.ack);
  await key("Escape");
  await p.evaluate(()=>{window.holdAck=false;ack()});
  await p.waitForFunction(()=>!el("game").disabled);
  assert.equal((await events()).voice.length,1);
  await p.evaluate(()=>window.slow=true);
  await ask("慢连接");await p.waitForFunction(()=>window.release);
  await p.evaluate(()=>window.slow=false);
  await send(6);
  assert.deepEqual((await events()).stop,[{id:5}]);
  await p.evaluate(()=>{release();chunk(6)});
  await p.waitForFunction(()=>nodes.length===4);
  await click("mute");await step("rest");
  assert.ok(await p.evaluate(()=>ctx.state==="closed"&&volume.off&&nodes[3].off&&calls.aborted===6));
  assert.deepEqual((await events()).release,[6]);
  await click("mute");
  await send(7);await sw(1);
  await p.waitForSelector("#mute",{state:"hidden"});
  await sw(0);
  assert.equal(await p.getAttribute("#mute","aria-pressed"),"true");
  await click("mute");
  await p.evaluate(()=>window.hz=0x7fffffff);
  await ask("采样率错误");await step("rest");
  await p.evaluate(()=>window.hz=24600);
  await send(9);
  await p.evaluate(()=>{streams[9].enqueue(new Uint8Array([1]));streams[9].close()});
  await step("rest");
  await p.clock.install();
  await send(10);await p.clock.fastForward(10100);await step("rest");
  await send(11);await p.evaluate(()=>chunk(11));
  await p.waitForFunction(()=>nodes.length===5);
  await p.clock.fastForward(5000);await step("rest");
  await send(12);
  await p.evaluate(()=>streams[12].enqueue(new Uint8Array(6*24600*2)));
  await p.waitForFunction(()=>nodes.length>5);
  assert.ok(await p.evaluate(()=>nodes.length<16));
  await p.evaluate(()=>{
    Object.defineProperty(document,"hidden",{configurable:true,value:true});
    document.dispatchEvent(new Event("visibilitychange"));
  });
  await step("rest");
  await p.evaluate(()=>{
    delete document.hidden;
    document.dispatchEvent(new Event("visibilitychange"));
  });
  await p.clock.fastForward(200);
  assert.ok(await p.evaluate(()=>nodes.slice(5).every(node=>node.off)));
  assert.ok(await p.evaluate(()=>ctx.state==="closed"&&calls.release.at(-1)===12));
  assert.equal(await p.getAttribute("#mute","aria-pressed"),"true");
  await click("mute");
  await p.evaluate(()=>window.longLine="贝壳".repeat(46));
  await ask("长回复");await step("speak");
  await p.waitForFunction(()=>!el("game").disabled);
  assert.ok(await p.evaluate(()=>!audio.paused&&el("caption").textContent.length===92));
  await p.evaluate(()=>delete window.longLine);
  await send(14);
  await p.evaluate(()=>dispatchEvent(new PageTransitionEvent("pagehide")));
  const log=await events();
  assert.deepEqual(log.voice.map(v=>v.id),[2,5,6,7,8,9,10,11,12,14]);
  assert.deepEqual(log.stop,[5,6,7,8,9,10,11,12,14].map(id=>({id})));
  assert.ok(log.closed);
  assert.deepEqual(log.bad,[]);
  // Toggle while waiting. A new context cannot speak a previously muted question.
  await p.goto(site+"/?warm#claim");
  await p.evaluate(()=>window.waiting=true);
  await ask("等文字");await p.waitForFunction(()=>window.answer);
  await click("mute");await p.evaluate(()=>answer());
  await p.waitForFunction(()=>calls.shown.length===1);
  await p.evaluate(()=>delete window.answer);
  await ask("打开后再关闭");await p.waitForFunction(()=>window.answer);
  await click("mute");await click("mute");
  await p.evaluate(()=>{window.waiting=false;answer()});
  await p.waitForFunction(()=>calls.shown.length===2);
  await send(3);
  assert.deepEqual((await events()).ask,[false,true,true]);
  assert.deepEqual((await events()).release,[2]);
  assert.deepEqual((await events()).voice,[{id:3,ticket:"t3"}]);
  await p.goto(site+"/?receipt#claim");
  await click("mute");
  // A stalled receipt must release the actual adapter's ordering barrier,
  // even when the fetch mock ignores abort and eventually returns success.
  await p.evaluate(()=>window.holdAck=true);
  await ask("这一句确认很慢");await p.waitForFunction(()=>window.ack);
  await key("Escape");await p.fill("#words","接着问");
  await p.clock.fastForward(5100);
  await p.waitForFunction(()=>!el("game").disabled&&!el("send").disabled);
  assert.ok(await p.evaluate(()=>calls.expired===1&&calls.stop[0].id===1&&!calls.voice.length&&
    el("caption").textContent==="第1颗贝壳捡到了。"&&el("words").value==="接着问"));
  await p.evaluate(()=>window.holdAck=false);
  await send(2);
  await p.evaluate(()=>{ack();chunk(2)});
  await p.waitForFunction(()=>nodes.length===1);
  assert.deepEqual((await events()).voice.map(v=>v.id),[2]);
  await key("Escape");
  await p.evaluate(()=>window.holdBody=true);
  await ask("响应体丢了");await p.waitForFunction(()=>window.body);
  await p.clock.fastForward(5100);await step("rest");
  assert.ok(await p.evaluate(()=>calls.expired===3&&!el("game").disabled&&!el("noticeDesk").hidden));
  await p.evaluate(()=>{window.holdBody=false;body.close();window.transient=true});
  await ask("只这一轮不可用");
  await p.waitForFunction(()=>calls.voice.at(-1)?.id===4);await step("rest");
  assert.equal(await p.getAttribute("#mute","aria-pressed"),"false");
  await p.evaluate(()=>{window.transient=false;window.slow=true;window.workerGone=true});
  await ask("过期的失败");await p.waitForFunction(()=>window.release);
  await p.evaluate(()=>{window.slow=false;window.workerGone=false});
  await send(6);
  await p.evaluate(()=>{release();chunk(6)});
  await p.waitForFunction(()=>nodes.length===2);
  assert.ok(await p.evaluate(()=>!mute.hidden&&ctx.state==="running"&&!nodes[1].off));
  // A worker lost before the headers disables the speaker once. The current
  // line continues on the silent clock without saving or requesting it twice.
  await p.evaluate(()=>window.workerGone=true);
  await ask("语音进程已退出");await p.waitForFunction(()=>mute.hidden);
  assert.ok(await p.evaluate(()=>ctx.state==="closed"&&!audio.paused&&el("caption").textContent==="第7颗贝壳捡到了。"));
  await ask("下一句也可以聊");await p.waitForFunction(()=>calls.shown.length===8);
  assert.deepEqual((await events()).voice.map(v=>v.id),[2,4,5,6,7]);
  assert.deepEqual((await events()).shown.map(v=>v[0]),[1,2,3,4,5,6,7,8]);
  assert.ok(await p.evaluate(()=>el("noticeDesk").hidden&&!audio.paused));
  // A failure after the last headers can only be reported on the next receipt.
  await p.goto(site+"/?disabled#claim");
  await click("mute");await p.evaluate(()=>window.disabledAtReceipt=true);
  await ask("上句之后进程退出了");await p.waitForFunction(()=>mute.hidden);
  assert.ok(await p.evaluate(()=>!audio.paused&&ctx.state==="closed"&&calls.voice.length===0&&calls.shown.length===1));
  console.log("Desktop voice · auth, acknowledgement, PCM stream, output clock, interruptions and timeouts passed.");
};
