// Control browser time. The app owns its timers, editor, mouth, stage and delivery receipts.
// Android and the provider are represented by a bridge which records calls and emits events.
const { chromium }=require(process.env.PW||'playwright')
const assert=require('node:assert/strict')
const path=require('node:path'),fs=require('node:fs')
const base='https://appassets.androidplatform.net/assets/'
const folder=path.resolve(process.argv[2]||'build/session/assets')
const viewport={width:480,height:360}

async function exercise(p){
  const errors=[]
  p.on('pageerror',e=>errors.push(e.message))
  await p.route('**/*',r=>{
    const url=r.request().url()
    if(!url.startsWith(base))return r.abort()
    const file=path.join(folder,url.slice(base.length).split('?')[0])
    return fs.existsSync(file)?r.fulfill({path:file}):r.fulfill({status:404})
  })
  await p.clock.install({time:new Date('2026-01-01T00:00:00Z')})
  await p.clock.pauseAt(new Date('2026-01-01T00:00:10Z'))
  await p.addInitScript(()=>{
    localStorage.clear()
    window.calls=[]
    if(location.search==='?lower')window.LowerTouch={editArea(){}}
    const call=method=>(...args)=>calls.push({method,args,time:Date.now()})
    window.Pocket={
      currentVoice:()=>104,currentVolume:()=>55,readerState:()=>3,
      sessions:()=>'[]',games:()=>'["秋之回忆","海风钓场","彩虹赛道","钟楼"]',
      ...Object.fromEntries(['delivered','speakProgress','stopAck','ask','retry','askVideo','cancel','openGuide','speak','mic',
        'changeGame','editor','projected','sessionReady','ambient','cut','readGame'].map(k=>[k,call(k)]))
    }
    window.setTestHidden=hidden=>{
      Object.defineProperty(document,'hidden',{configurable:true,value:hidden})
      document.dispatchEvent(new Event('visibilitychange'))
    }
  })
  const submit=text=>p.evaluate(s=>{
    const w=document.getElementById('words')
    w.value=s; w.dispatchEvent(new Event('input'))
    document.getElementById('ask').requestSubmit()
    return rid
  },text)
  const send=(type,x={})=>p.evaluate(([type,x])=>whaleReceive({rid,type,...x}),[type,x])
  const click=id=>p.evaluate(id=>document.getElementById(id).click(),id)
  const speaker=()=>p.evaluate(()=>getComputedStyle(el('talk'),'::after').content)
  const tick=n=>p.clock.fastForward(n)
  const read=()=>p.evaluate(()=>({
    waiting,capturing,speaking,rid,question:pendingText,retry:failedQuestion,words:words.value,
    line:last?.line,pose:portrait.dataset.pose,mouth:portrait.dataset.mouth,beat:stage.dataset.beat,
    game:current,caption:caption.textContent,paused:audio.paused,
    ack:calls.filter(c=>c.method==='speakProgress'),spoken:calls.filter(c=>c.method==='speak'),
    tickets:calls.filter(c=>c.method==='delivered'),calls
  }))
  const reply=async id=>{
    await send('reply',{rid:id,ticket:88,line:'左脚又钓上来一只。',mood:'吐槽'})
    await tick(32)
    const s=await read()
    assert.equal(s.line,'左脚又钓上来一只。')
    assert.equal(s.waiting,false)
    assert.equal(s.tickets.length,1)
    assert.equal(s.tickets[0].args[1],88)
    return s
  }
  let passed=0,failed=0
  async function test(name,script,lower=false){
    errors.length=0
    try{
      await p.goto(base+'pocket.html'+(lower?'?lower':''))
      await tick(64)
      await script()
      assert.deepEqual(errors,[])
      console.log('PASS',name)
      passed++
    }catch(e){
      console.error('FAIL',name,e.stack.split('\n').slice(0,7).join(' '),errors.join(' '))
      failed++
    }
  }
  for(const ms of [5700,9700,15800])await test('slow-reply-'+ms,async()=>{
    const id=await submit('又上钩了，你猜这次钓到了什么？')
    await tick(5399)
    assert.equal((await read()).ack.length,0)
    await tick(1)
    let s=await read()
    assert.equal(s.ack.length,0)
    assert.equal(s.tickets.length,0)
    assert(await p.isHidden('#notice'),'an ordinary wait should not cover the scene with instructions')
    await tick(ms-5400)
    s=await reply(id)
    assert.equal(s.spoken.length,1)
    assert.equal(s.ack.length,0)
    await send('pcm',{track:'0133222100'})
    await send('mouth',{shape:'2'})
    assert.equal((await read()).paused,false)
    await send('end')
    await tick(18000)
    s=await read()
    assert.equal(s.beat,'rest')
    assert.equal(s.retry,'')
    assert.equal(s.tickets.length,1)
  })
  for(const ms of [100,3100,5399])await test('fast-reply-'+ms,async()=>{
    const id=await submit('我过了！')
    await tick(ms); await reply(id);await send('end');await tick(6000)
    assert.equal((await read()).ack.length,0)
  })
  await test('recap-can-answer-after-an-ordinary-turn-would-expire',async()=>{
    const old=await submit('船到了吗？')
    await send('waitLimit',{text:'16000'})
    await tick(2500)
    const id=await submit('帮我从头到尾复盘整局游戏。')
    await send('waitLimit',{text:'100000'})
    await tick(17000)
    await send('error',{rid:old,text:'旧问题超时'})
    await send('waitLimit',{rid:old,text:'16000'})
    assert.equal((await read()).waiting,true)
    await tick(75000-17000)
    assert.equal((await read()).waiting,true)
    const s=await reply(id)
    assert.equal(s.ack.length,0)
    assert.equal(s.retry,'')
  })
  await test('long-turn-cannot-lend-time-to-next-question',async()=>{
    const old=await submit('从开头复盘整局。')
    await send('waitLimit',{text:'100000'})
    await tick(20000)
    const text='我刚才钓到了啥？'
    const id=await submit(text)
    await send('waitLimit',{rid:old,text:'100000'})
    await send('waitLimit',{rid:null,text:'100000'})
    await send('waitLimit',{text:'999999'})
    await send('waitLimit',{text:'16000'})
    await tick(15000)
    await send('waitLimit',{text:'100000'})
    await tick(2499)
    assert.equal((await read()).waiting,true)
    await tick(1)
    const s=await read()
    assert.equal(s.waiting,false)
    assert.equal(s.words,text)
    assert.notEqual(s.rid,id)
  })
  await test('recap-stops-immediately-on-manual-cut',async()=>{
    const text='帮我回顾整局。'
    const id=await submit(text)
    await send('waitLimit',{text:'100000'})
    await tick(24000)
    await click('talk')
    const stopped=await read()
    assert.equal(stopped.waiting,false)
    assert.equal(stopped.words,text)
    assert(stopped.calls.some(c=>c.method==='cut'&&c.args[0]===id))
    assert.notEqual(stopped.rid,id)
    await send('reply',{rid:id,ticket:68,line:'迟到的复盘'})
    await tick(14000)
    const s=await read()
    assert.equal(s.tickets.length+s.spoken.length,0)
    assert.equal(s.rid,stopped.rid)
  })
  for(const [limit,ms] of [[null,16700],['100000',101500]])await test('disconnected-bridge-'+ms,async()=>{
    const text='梳理一下这局剧情吧。'
    const id=await submit(text)
    if(limit)await send('waitLimit',{text:limit})
    await p.evaluate(()=>{Pocket.cancel=Pocket.speakProgress=()=>{throw new Error('disconnected')}})
    await tick(ms-1)
    assert.equal((await read()).waiting,true)
    await tick(1)
    await send('reply',{rid:id,ticket:68,line:'过期的复盘'})
    await tick(64)
    const s=await read()
    assert.equal(s.waiting,false)
    assert.notEqual(s.rid,id)
    assert.equal(s.words,text)
    assert.equal(s.tickets.length+s.spoken.length,0)
  })
  for(const ms of [16000,17200])await test('timeout-keeps-only-the-current-frame-reader-'+ms,async()=>{
    const id=await submit('这句是谁说的？')
    const cancellations=s=>s.calls.filter(c=>c.method==='cancel').length
    const before=cancellations(await read())
    await send('waitLimit',{text:'16000'})
    await tick(ms)
    await send('error',{rid:id,text:'没等到回复，原话留着了。',collecting:true})
    await tick(800)
    const expired=await read()
    assert.equal(expired.waiting,false)
    assert.equal(expired.words,'这句是谁说的？')
    assert.equal(cancellations(expired),before)
    assert.equal(expired.tickets.length+expired.spoken.length,0)
    const next=await submit('这盏灯亮了吗？')
    assert.notEqual(id,next)
    assert.equal(cancellations(await read()),before+1)
    await send('error',{rid:id,text:'过期',collecting:true})
    assert.equal((await read()).question,'这盏灯亮了吗？')
    await reply(next)
  })
  for(const [what,age] of [['draft',4000],['resubmit',5600],['mic',5100]])await test('interrupt-'+what,async()=>{
    const id=await submit('还能猜中吗？')
    await tick(age)
    if(what==='draft'){
      await p.evaluate(()=>fill('刚刚那条不是鱼'))
      await tick(6000)
      const s=await reply(id)
      assert.equal(s.ack.length,0)
      assert.equal(s.words,'刚刚那条不是鱼')
    }else{
      if(what==='resubmit')await submit('我换个问法')
      else await click('mic')
      await send('reply',{rid:id,ticket:37,line:'上一句过期了。',mood:'开心'})
      await tick(80)
      const s=await read()
      assert.equal(s.tickets.length,0)
      assert.equal(s.spoken.length,0)
      assert.notEqual(s.rid,id)
      if(what==='resubmit'){
        assert.equal(s.question,'我换个问法')
        await reply(s.rid)
      }else{
        assert.equal(s.capturing,true)
        assert.equal(s.retry,'还能猜中吗？')
      }
    }
  })
  for(const [type,x] of [['reply',{line:'过期回复',mood:'惊讶',ticket:11}],['agentResearch',{}],['agentProgress',{line:'过期攻略'}],['agentSource',{via:'old.example'}],['end',{}],['error',{text:'过期错误'}],['suggestGame',{text:'钟楼'}]])await test('stale-'+type,async()=>{
    const id=await submit('旧问题')
    const next=await submit('新问题')
    await send(type,{rid:id,...x})
    await tick(100)
    const s=await read()
    assert.equal(s.question,'新问题')
    assert.equal(s.waiting,true)
    assert.equal(s.ack.length+s.spoken.length+s.tickets.length,0)
    await reply(next)
    assert(await p.isHidden('#origin'))
  })
  await test('guide-shortcut-edits-in-place',async()=>{
    await p.evaluate(()=>fill('灯塔的钥匙在哪里？'))
    await click('extra');await click('guide')
    const s=await read()
    assert.equal(s.words,'帮我查一下攻略，灯塔的钥匙在哪里？')
    assert(!s.calls.some(c=>c.method==='ask'))
    await submit(s.words)
    assert.deepEqual((await read()).calls.filter(c=>c.method==='ask').map(c=>c.args[1]),[s.words])
  })
  for(const ending of ['鲸','🐳'])await test('voice-limit-'+ending,async()=>{
    const id=await submit('可以详细说一下吗？')
    const line='长'.repeat(239)+ending
    await send('reply',{rid:id,ticket:81,line,mood:'讲解'})
    await tick(64)
    const s=await read()
    assert.equal(s.caption,line)
    assert.deepEqual(s.tickets.map(c=>c.args),[[id,81,ending==='🐳',false]])
    if(ending==='鲸'){
      assert.deepEqual(s.spoken.map(c=>c.args[0]),[line])
      return
    }
    assert.equal(s.spoken.length,0)
    assert.equal(s.paused,false)
    await click('talk')
    assert.equal((await read()).speaking,false)
    assert.equal(await p.textContent('#choice'),'再看一遍')
    const next=await submit('那下一步呢？')
    await send('reply',{rid:next,ticket:82,line:'去码头。',mood:'讲解'})
    await tick(64)
    const later=await read()
    assert.deepEqual(later.spoken.map(c=>c.args[0]),['去码头。'])
    assert.deepEqual(later.tickets.map(c=>c.args[1]),[81,82])
  })

  for(const progress of ['playing','done','cancel','unavailable','different'])await test('reuse-progress-'+progress,async()=>{
    const id=await submit('那座桥叫什么？'),line='叫月亮桥。'
    await send('agentProgress',{line,mood:'开心'})
    const done=progress==='done',different=progress==='different',failed=progress==='unavailable'
    await send('ackMouth',{text:done||failed?'0':'2'})
    await send('reply',{rid:id,ticket:63,line:different?'我看清了，叫白鹭桥。':line,mood:'开心',
      progress:done?'done':failed?undefined:'playing'})
    await tick(32)
    const final=await read()
    assert.equal(final.waiting,false)
    assert.equal(final.speaking,!done)
    assert.equal(final.tickets.length,1)
    assert.equal(final.tickets[0].args[1],63)
    assert.equal(final.ack.length,1)
    assert.equal(final.spoken.length,failed||different?1:0)
    if(progress==='playing'){
      assert.equal(final.mouth,'2')
      await send('ackMouth',{text:'3'})
      assert.equal((await read()).mouth,'3')
    }
    if(progress==='cancel')await click('talk')
    if(!done)await send('end',{rid:id})
    await send('ackMouth',{rid:id,text:'2'})
    await tick(100)
    const end=await read()
    assert.equal(end.tickets.length,1)
    assert.equal(end.speaking,false)
    assert.equal(end.mouth,'0')
    if(done){
      await click('talk')
      assert.equal((await read()).spoken.length,1)
    }
  })
  for(const phase of ['before','vowel','breath','tail','done'])await test('progress-direction-'+phase,async()=>{
    const id=await submit('那是什么声音？'),line='我听到了，原来是大鲸鱼。'
    await send('agentProgress',{line,mood:'思考'})
    if(phase!=='before')await send('ackMouth',{text:'2'})
    await tick(160)
    if(['breath','tail','done'].includes(phase)){
      await tick(500)
      await send('ackMouth',{text:'0'})
      await tick(360)
    }
    await send('reply',{rid:id,ticket:64,line,mood:'思考',cue:2,beats:[{at:5,mood:'惊讶'}],
      progress:phase==='done'?'done':'playing'})
    const cue=()=>p.evaluate(()=>el('touch').getAnimations().some(a=>a.id==='cue-2'))
    if(phase==='tail'||phase==='done'){
      assert.equal(await cue(),false)
      if(phase==='tail')await send('end')
    }else{
      if(phase!=='vowel'){
        assert.equal((await read()).mouth,'0')
        assert.equal(await cue(),false)
        await send('ackMouth',{text:'2'})
      }
      assert.equal((await read()).mouth,'2')
      assert.equal((await read()).paused,false)
      if(phase!=='breath'){
        assert.equal(await cue(),true)
        assert.equal((await read()).pose,'思考')
        await tick(660)
        await send('ackMouth',{text:'0'})
        await tick(360)
        await send('ackMouth',{text:'3'})
      }
      assert.equal((await read()).pose,'惊讶')
      await send('end')
    }
    await tick(32)
    const s=await read()
    assert.equal(s.pose,'惊讶')
    assert.equal(s.mouth,'0')
    assert.equal(s.beat,'rest')
    assert.equal(s.tickets.length,1)
    assert.equal(s.ack.length,1)
    assert.equal(s.spoken.length,0)
  })
  await test('short-recall-keeps-current-pose',async()=>{
    const id=await submit('我们给船长起的外号是什么？')
    await send('agentResearch')
    await tick(360)
    assert.notEqual((await read()).beat,'guide')
    await reply(id)
    await tick(1630)
    assert.notEqual((await read()).beat,'guide')
  })
  await test('local-memory-then-web',async()=>{
    await submit('你上回提过这条路吗？')
    await send('agentThinking')
    await tick(1800)
    assert.notEqual((await read()).beat,'guide')
    await send('agentResearch')
    await tick(1800)
    assert.equal((await read()).beat,'guide')
    await send('reply',{line:'那次是从码头走的。',mood:'倾听',ticket:45})
  })
  await test('book-coalesces-sources-and-keeps-question',async()=>{
    const question='门口那盏灯要怎么点？'
    const id=await submit(question)
    await send('agentResearch')
    await tick(1500)
    await tick(2250)
    // The virtual clock drives timers. Finish CSS on its own timeline.
    const leaf=await p.evaluateHandle(()=>document.querySelector('#thought .pages path:last-child').getAnimations()[0])
    await leaf.evaluate(a=>a.finish())
    await send('agentSource',{via:'a.example'})
    assert.equal(await leaf.evaluate(a=>a.playState),'finished')
    await tick(5100)
    await send('agentSource',{via:'b.example'})
    assert.equal(await leaf.evaluate(a=>a.playState),'running')
    await leaf.evaluate(a=>a.finish())
    await send('agentSource',{via:'c.example'})
    assert.equal(await leaf.evaluate(a=>a.playState),'finished')
    const s=await read()
    assert.equal(s.caption,question)
    assert.equal(await speaker(),'"你"')
    assert.equal(s.ack.length+s.tickets.length,0)
    await reply(id)
    assert.equal(await p.textContent('#origin'),'c.example ↗')
    await tick(6100)
    await send('agentSource',{rid:id,via:'late.example'})
    assert.equal(await p.textContent('#origin'),'c.example ↗')
    assert.equal(await p.evaluate(()=>el('touch').dataset.focus),undefined)
    await leaf.dispose()
  })
  await test('a-long-lookup-can-be-interrupted-from-the-edge-of-cancel',async()=>{
    const question='那两个人最后还有机会见一面吗？'
    const id=await submit(question)
    await send('agentResearch')
    await tick(1500)
    await tick(2250)
    await tick(10600)
    const a=await p.locator('#action').boundingBox()
    // Tap near the lower edge of a 44px target. Tapping the text must
    // still be safe when the player is scrolling through the question.
    const text=await p.locator('#caption').boundingBox()
    await p.mouse.click(text.x+text.width-3,text.y+text.height/2)
    assert.equal((await read()).waiting,true)
    await p.mouse.click(a.x+a.width/2,a.y+a.height/2+21)
    await send('reply',{rid:id,ticket:21,line:'旧回答。'})
    await tick(2800)
    const s=await read()
    assert.equal(s.waiting,false)
    assert.equal(s.words,question)
    assert.equal(s.tickets.length+s.spoken.length,0)
    assert.equal(await p.getAttribute('#touch','data-dream'),null)
    assert.equal(await p.getAttribute('#touch','data-focus'),null)
  })
  await test('a-source-takes-over-a-quiet-reading-beat',async()=>{
    const id=await submit('码头上是谁送的灯？')
    await send('agentResearch')
    await tick(1500)
    await tick(2250)
    const leaf=await p.evaluateHandle(()=>document.querySelector('#thought .pages path:last-child').getAnimations()[0])
    await leaf.evaluate(a=>a.finish())
    await tick(10600)
    assert(await p.isVisible('#littleWhale .miniNote'))
    assert(await p.isHidden('#thought .pages'))
    assert.equal((await read()).ack.length,0)
    await send('agentSource',{via:'river.example'})
    assert(await p.isVisible('#thought .pages'))
    assert(await p.isHidden('#littleWhale'))
    assert.equal(await leaf.evaluate(a=>a.playState),'running')
    await leaf.dispose()
    await send('agentProgress',{line:'那是船主送的。'})
    await tick(2200)
    assert.equal((await read()).caption,'那是船主送的。')
    assert(await p.isHidden('#thought'))
    await reply(id)
  })
  await test('progress-finishes-speaking-before-book-resumes',async()=>{
    const id=await submit('那盏灯后来呢？')
    await send('agentResearch')
    await tick(1800)
    await send('agentProgress',{line:'找到了。',mood:'思考'})
    await tick(2260)
    await send('ackMouth',{text:'2'})
    await tick(190)
    const s=await read()
    assert.equal(s.beat,'speak')
    assert.equal(s.mouth,'2')
    await send('ackMouth',{text:'0'})
    await tick(510)
    assert.equal((await read()).beat,'guide')
    assert.equal(await p.evaluate(()=>el('touch').dataset.focus),'read')
    assert.equal(await speaker(),'"小鲸"')
    assert.equal(await p.evaluate(()=>el('lensProp').getAnimations().length),0)
    await reply(id)
  })
  await test('progress-before-search-keeps-its-speaker',async()=>{
    const id=await submit('上次提过的那个地方呢？')
    await send('agentThinking')
    await send('agentProgress',{line:'我记得那盏灯。'})
    await tick(3500)
    assert.equal((await read()).beat,'wait')
    assert.equal(await speaker(),'"小鲸"')
    await send('agentResearch')
    await tick(1620)
    const s=await read()
    assert.equal(s.beat,'guide')
    assert.equal(s.caption,'我记得那盏灯。')
    assert.equal(await speaker(),'"小鲸"')
    assert.equal(s.ack.length,1)
    await reply(id)
  })
  for(const mode of ['answer','cancel','mic','expired','muted','next'])await test('agent-research-'+mode,async()=>{
    const question='查查灯塔钥匙怎么拿？',line='钥匙在岸边，等我对一下地图。'
    if(mode==='muted')await p.evaluate(()=>mute.click())
    const id=await submit(question)
    await tick(4200)
    await send('agentResearch')
    await send('waitLimit',{text:'16000'})
    await tick(18500)
    assert.equal((await read()).beat,'guide')
    await send('agentProgress',{line,mood:'思考'})
    await send('agentProgress',{line,mood:'思考'})
    await send('agentSource',{via:'example.org'})
    const s=await read()
    assert.equal(s.caption,line)
    assert.equal(s.question,question)
    assert.equal(s.waiting,true)
    assert.equal(s.spoken.length+s.tickets.length,0)
    assert.deepEqual(s.ack.map(c=>c.args),mode==='muted'?[]:[[line,'思考',id]])
    if(mode==='answer'||mode==='muted'){
      await reply(id)
      assert.equal(await p.textContent('#origin'),'example.org ↗')
      await click('origin')
      assert((await read()).calls.some(c=>c.method==='openGuide'))
      await send('agentProgress',{line:'过期'})
      await tick(8100)
      assert.equal((await read()).caption,'左脚又钓上来一只。')
      return
    }
    if(mode==='cancel')await click('talk')
    if(mode==='mic')await click('mic')
    if(mode==='next')await submit('我自己找到了')
    if(mode==='expired'){
      await send('agentResearch')
      await tick(181500-4200-18500-1)
      assert((await read()).waiting)
      await tick(1)
    }
    await send('agentProgress',{rid:id,line:'旧的结果'})
    await send('reply',{rid:id,line:'旧的回复',ticket:24})
    const end=await read()
    assert.notEqual(end.rid,id)
    assert.equal(end.tickets.length+end.spoken.length,0)
    assert.equal(end.ack.length,1)
    assert.equal(end.capturing,mode==='mic')
    assert.equal(end.waiting,mode==='next')
    if(mode==='cancel'||mode==='expired')assert.equal(end.words,question)
    if(mode==='next'){await reply(end.rid);assert(await p.isHidden('#origin'))}
  })
  for(const kind of ['muted','hidden','sheet','quiet-request','reading','ambient'])await test('silent-'+kind,async()=>{
    if(kind==='muted')await p.evaluate(()=>mute.click())
    if(kind==='ambient'){
      await send('watch',{on:true})
      await send('thinking')
    }else await submit(kind==='quiet-request'?'先别说话':kind==='reading'?'念一下这句':'这趟好险')
    if(kind==='hidden')await p.evaluate(()=>setTestHidden(true))
    if(kind==='sheet')await click('extra')
    await tick(5800)
    let s=await read()
    assert.equal(s.ack.length,0)
    if(kind==='hidden'){
      assert.equal(s.words,'这趟好险')
      assert.equal(s.waiting,false)
      await p.evaluate(()=>setTestHidden(false))
    }
    if(kind==='muted'){
      s=await reply(s.rid)
      assert.equal(s.spoken.length,0)
      assert.equal(s.tickets[0].args[2],true)
    }
  })
  for(const kind of ['hide-during-ack','hide-before-receipt','hide-in-guide'])await test('visibility-'+kind,async()=>{
    const id=await submit('桥上的人呢？')
    if(kind==='hide-in-guide'){
      await send('agentResearch')
    }else if(kind==='hide-before-receipt')await send('reply',{ticket:45,line:'他回来了。',mood:'惊讶'})
    else{
      await tick(5450)
      await send('agentProgress',{line:'画面里没看见人，我再看一眼。'})
      await send('ackMouth',{text:'2'})
      assert.equal((await read()).ack.length,1)
    }
    await p.evaluate(()=>setTestHidden(true))
    await send('ackMouth',{rid:id,text:'3'})
    await send('reply',{rid:id,ticket:46,line:'迟到的原话',mood:'思考'})
    await tick(22000)
    await p.evaluate(()=>setTestHidden(false))
    await tick(64)
    const s=await read()
    assert.equal(s.tickets.length,0)
    assert.equal(s.waiting||s.speaking,false)
    assert.notEqual(s.line,'迟到的原话')
    if(kind!=='hide-before-receipt')assert.equal(s.words,'桥上的人呢？')
  })
  for(const kind of ['reduced','sheet','closet'])await test('covered-ack-'+kind,async()=>{
    await submit('手里的是钥匙吗？')
    await send('agentProgress',{line:'看起来有个钥匙圈。'})
    await tick(5450)
    if(kind==='reduced')await p.emulateMedia({reducedMotion:'reduce'})
    else if(kind==='sheet')await click('extra')
    else await click('wardrobe')
    await tick(45)
    await send('ackMouth',{text:'3'})
    const s=await read()
    if(kind==='reduced')await p.emulateMedia({reducedMotion:'no-preference'})
    assert.equal(s.mouth,'0')
    assert.equal(s.tickets.length,0)
    assert.equal(s.waiting,true)
  })
  for(const [kind,name] of [['waiting','海风钓场'],['open','彩虹赛道'],['idle','钟楼']])await test('switch-'+kind,async()=>{
    if(kind==='waiting')await submit('之前这局呢？')
    if(kind==='open')await click('game')
    await send('suggestGame',{text:name})
    const s=await read()
    assert.equal(s.game,'秋之回忆')
    if(kind==='waiting')assert.equal(s.words,'之前这局呢？')
    if(kind!=='open')await click('game')
    assert.equal(await p.textContent('#gameList button:first-child'),'上屏 · '+name)
    await p.evaluate(()=>document.querySelector('#gameList button').click())
    await tick(5700)
    const next=await read()
    assert.equal(next.game,name)
    assert.equal(next.words,'')
    assert.equal(next.ack.length,0)
    assert.equal(next.calls.filter(c=>c.method==='changeGame').length,1)
  })
  for(const action of ['cancel','timeout','draft'])await test('recovery-'+action,async()=>{
    const id=await submit('刚刚那局算谁赢？')
    if(action==='cancel')await click('talk')
    if(action==='draft')await p.evaluate(()=>fill('第二句，尚未发出'))
    await tick(17001)
    await send('reply',{rid:id,line:'迟到了',mood:'开心',ticket:6})
    await tick(64)
    const s=await read()
    assert.equal(s.waiting,false)
    assert.equal(s.words,action==='draft'?'第二句，尚未发出':'刚刚那局算谁赢？')
    assert.equal(s.tickets.length+s.spoken.length,0)
    if(action==='draft')assert.equal(s.retry,'刚刚那局算谁赢？')
  })
  for(const lower of [true,false])await test('timeout-during-'+(lower?'pinyin':'system-ime'),async()=>{
    const old='门口是谁？',next='你好'
    const id=await submit(old)
    await p.evaluate(lower=>{
      words.focus()
      if(lower){
        for(const key of 'nihao')document.querySelector('#deck [data-key="'+key+'"]').click()
      }else words.dispatchEvent(new CompositionEvent('compositionstart',{bubbles:true}))
    },lower)
    await tick(9700)
    await send('error',{rid:id,text:'回复等太久了，原话留着了。'})
    const state=await read()
    assert.equal(state.words,'')
    assert.equal(state.retry,old)
    assert.equal(state.ack.length,0)
    assert(await p.evaluate(()=>document.activeElement===words))
    if(lower){
      assert.equal(await p.textContent('#pick b'),'nihao')
      await p.evaluate(()=>document.querySelector('#pick [data-key="@0"]').click())
    }else{
      await p.keyboard.insertText(next)
      await p.evaluate(()=>words.dispatchEvent(new CompositionEvent('compositionend',{bubbles:true})))
    }
    assert.equal((await read()).words,next)
    for(const draft of [old,next]){
      await click('extra')
      assert(await p.isVisible('#tryAgain'))
      await click('tryAgain')
      assert.equal((await read()).words,draft)
    }
    await p.evaluate(()=>sendButton.click())
    const calls=(await read()).calls.filter(c=>['ask','retry'].includes(c.method))
    assert.deepEqual(calls.map(c=>c.args[1]),[old,next])
  },lower)
  for(const seconds of [1,2,3])await test('retry-refused-'+seconds,async()=>{
    const original='那个门怎么开？'
    const prior=await submit(original)
    await send('error',{text:'CMD_429:'+seconds})
    await tick(seconds*1000+79)
    assert.equal((await read()).calls.filter(c=>c.method==='retry').length,0)
    await tick(1)
    const s=await read()
    assert.notEqual(s.rid,prior)
    assert.deepEqual(s.calls.filter(c=>c.method==='retry').map(c=>c.args),[[s.game,original]])
    await send('error',{text:'CMD_429:1'})
    await tick(8000)
    assert.equal((await read()).words,original)
    assert.equal((await read()).calls.filter(c=>c.method==='retry').length,1)
  })
  const film={group:'一起追番',name:'纸伞巷',item:'rain',generation:7,playing:true,ms:15000}
  const questions=state=>state.calls.filter(c=>['ask','retry','askVideo'].includes(c.method))
  await test('service-429-shows-recovery-time-and-keeps-draft',async()=>{
    const original='船什么时候到？',notice='这句先留着，预计 07:00 能接着聊。'
    const id=await submit(original)
    await send('error',{rid:id,text:notice})
    const s=await read()
    assert.equal(s.waiting,false)
    assert(await p.isVisible('#caption'))
    assert.equal(s.caption,notice)
    assert.doesNotMatch(await p.innerText('body'),/没听清/)
    assert.equal(s.words,original)
    await p.clock.runFor(7200)
    await p.focus('#words')
    await p.keyboard.press('End')
    await p.keyboard.insertText('我在码头。')
    const edited=await read()
    assert.equal(edited.words,original+'我在码头。')
    assert.deepEqual(questions(edited).map(c=>c.method),['ask'])
  })
  await test('video-player-can-still-hear-an-answer-after-the-old-timeout',async()=>{
    await send('media',{state:film})
    const id=await submit('她刚才把什么贴上去了？')
    await send('waitLimit',{text:'16000'})
    await tick(14698)
    assert.equal((await read()).waiting,true)
    await reply(id)
  })
  await test('video-watchdog-retires-late-answer',async()=>{
    await send('media',{state:film})
    const text='那条热评说了什么？',id=await submit(text)
    await send('waitLimit',{text:'16000'})
    await tick(17499)
    assert.equal((await read()).waiting,true)
    await tick(1)
    assert.equal((await read()).words,text)
    await tick(5000)
    await send('reply',{rid:id,ticket:91,line:'迟到的回答。',mood:'开心'})
    const s=await read()
    assert(!s.waiting&&!s.speaking)
    assert.equal(s.tickets.length+questions(s).length,1)
    assert.equal(s.words,text)
  })
  const delivery=()=>p.evaluate(()=>[whaleSampleMode(),whaleDelivery()])
  const timedOut=async(text,video=false,reason='回复等太久了，原话留着了。')=>{
    if(video)await send('media',{state:film})
    else await send('watch',{on:true})
    const id=await submit(text)
    await tick(9700)
    await send('error',{rid:id,text:reason})
    return id
  }
  for(const video of [false,true])await test('idle-after-timeout-'+(video?'video':'game'),async()=>{
    const text='门口是谁？'
    await timedOut(text,video)
    const original=await read()
    await tick(29999)
    assert.deepEqual(await delivery(),[1,'busy'])
    await tick(1)
    assert.deepEqual(await delivery(),[2,'react'])
    await send('glance',{text:'surprise'})
    await send('reply',{ticket:98,line:'不该播放。',mood:'开心'})
    await tick(1000)
    const s=await read()
    assert.equal(s.words,text)
    assert.equal(s.caption,original.caption)
    assert.equal(s.spoken.length+s.tickets.length,0)
    assert.equal(questions(s).length,1)
    await p.evaluate(()=>selectCompany('local'))
    assert.deepEqual(await delivery(),[3,'busy'])
  })
  for(const kind of ['private','focus','edited','cooldown'])await test('protect-failed-draft-'+kind,async()=>{
    await timedOut(kind==='private'?'说说我的密码':'上屏写什么？',false,kind==='cooldown'?'CMD_429:60':undefined)
    if(kind==='focus')await p.evaluate(()=>words.focus())
    if(kind==='edited')await p.evaluate(()=>fill('我要再问'))
    await tick(31000)
    assert.deepEqual(await delivery(),[1,'busy'])
    assert.equal(questions(await read()).length,1)
  })
  for(const action of ['fresh','cancel','quiet','edited'])await test('voice-after-timeout-'+action,async()=>{
    const old='谁拿着那把伞？',next='门口是谁呀',prefix='我想知道'
    const id=await timedOut(old,true)
    await p.evaluate(()=>preference('endMic','quick'))
    if(action==='edited')await p.evaluate(s=>fill(s),prefix)
    await click('mic')
    await send('listening')
    await send('reply',{rid:id,ticket:88,line:'迟到的回答。',mood:'开心'})
    if(action==='quiet')await send('quiet',{text:'这次没听清。'})
    else {
      await send('partial',{text:next})
      if(action==='cancel')await click('talk')
      else {await send('candidate',{text:next});await send('draft',{text:next})}
    }
    const s=await read()
    assert.equal(questions(s).length,1)
    assert.equal(s.tickets.length,0)
    if(action==='cancel'||action==='quiet'){assert.equal(s.words,old);return}
    const expected=action==='edited'?prefix+' '+next:next
    assert.equal(s.words,expected)
    assert.equal(s.retry,old)
    await p.evaluate(()=>sendButton.click())
    assert.deepEqual(questions(await read()).at(-1).args,[film.group,expected,false,film.item,7])
  })
  await test('video-retry-keeps-original-scene',async()=>{
    await send('media',{state:film})
    const line='刚才谁递的那把伞？'
    await submit(line)
    await send('error',{text:'CMD_429:1'})
    await send('media',{state:{...film,generation:8,playing:false}})
    await tick(1081)
    const calls=questions(await read())
    assert.deepEqual(calls.map(c=>c.method),['askVideo','askVideo'])
    assert.deepEqual(calls.map(c=>c.args),[false,true].map(retry=>[film.group,line,retry,film.item,7]))
    // Native already changed episodes while the WebView still displays A.
    await send('pageChanged',{text:'换了一段。'})
    assert.equal((await read()).words,line)
    await send('media',{state:{...film,item:'sun',generation:9}})
    assert.equal((await read()).words,'')
    await send('media',{state:{...film,generation:10}})
    assert.equal((await read()).words,line)
    await p.evaluate(()=>sendButton.click())
    assert.deepEqual(questions(await read()).at(-1).args,[film.group,line,false,film.item,10])
  })
  await test('video-switch-cancels-delayed-retry',async()=>{
    await send('media',{state:film})
    await submit('门外是谁？')
    await send('error',{text:'CMD_429:1'})
    await tick(1079)
    await send('mediaChange',{seek:false})
    await send('media',{state:{...film,item:'sun',generation:9}})
    await tick(5000)
    const s=await read()
    assert.equal(questions(s).length,1)
    assert.equal(s.waiting,false)
    assert.equal(s.words,'')
  })
  await test('video-seek-during-send-press',async()=>{
    await send('media',{state:film})
    await p.evaluate(()=>{
      fill('这一幕是在船上吗？')
      sendButton.dispatchEvent(new PointerEvent('pointerdown',{isPrimary:true,button:0,bubbles:true}))
    })
    await send('mediaChange',{seek:true})
    await send('media',{state:{...film,generation:9,ms:2000}})
    await p.evaluate(()=>sendButton.dispatchEvent(new MouseEvent('click',{bubbles:true,cancelable:true,detail:1})))
    const s=await read()
    assert.equal(questions(s).length,0)
    assert.equal(s.words,'这一幕是在船上吗？')
  })
  for(const [mode,request,refusal] of [
      ['quota','这是谁啊','CMD_429:4'],['timeout','看这一下','回复等太久了，原话留着了。'],
      ['connection','看这一下','网络没连上，原话留着了。'],['late','我过了吗','CMD_429:3'],
      ['private','账号是什么','CMD_429:2'],['note','帮我记一下','CMD_429:1'],
      ['cancel','我猜这局能赢','CMD_429:2'],['draft','等等我','CMD_429:2'],
      ['sheet','看这个桶','CMD_429:2']])await test('retry-suppressed-'+mode,async()=>{
    await submit(request)
    if(mode==='late')await tick(4800)
    await send('error',{text:refusal})
    if(mode==='cancel')await click('talk')
    if(mode==='draft')await p.evaluate(()=>fill('手头这句还在写'))
    if(mode==='sheet')await click('extra')
    await tick(7200)
    const s=await read()
    assert.equal(s.calls.filter(c=>c.method==='retry').length,0)
    assert.equal(s.waiting,false)
    assert.equal(s.words,mode==='draft'?'手头这句还在写':request)
    if(mode==='draft')assert.equal(s.retry,request)
    assert.equal(s.tickets.length+s.spoken.length,0)
  })
  for(const close of ['tail','mute','reply'])await test('ack-mouth-'+close,async()=>{
    const id=await submit('这局你看懂没？')
    await send('agentProgress',{line:'那盏灯有点奇怪。'})
    await tick(5400)
    await send('ackMouth',{text:'3'})
    await tick(40)
    assert.equal((await read()).mouth,'3','ack mouth stays closed')
    if(close==='mute')await p.evaluate(()=>mute.click())
    else if(close==='tail')await send('ackMouth',{text:'0'})
    else await reply(id)
    await tick(110)
    const s=await read()
    assert.equal(s.mouth,'0')
    if(close==='mute'){
      assert(s.calls.some(c=>c.method==='stopAck'&&c.args[0]===id))
      assert.equal(s.waiting,true)
    }
    if(close!=='reply')assert.equal(s.tickets.length,0)
  })
  await test('voice-turn-live-aside',async()=>{
    // Use the actor's own beats on a spontaneous turn too.
    await send('watch',{on:true})
    await tick(2100)
    await p.evaluate(()=>{Pocket.speakTurn=(...args)=>calls.push({method:'speakTurn',args})})
    const line='说好只玩一局。你把日历都翻篇了。'
    await send('reply',{line,mood:'倾听',cue:1,intensity:2,beats:[{at:line.indexOf('你'),mood:'吐槽'}]})
    const s=await read()
    assert.deepEqual(s.calls.filter(c=>c.method==='speakTurn').map(c=>c.args),
      [[line,'倾听',s.rid,2,line.indexOf('你'),'吐槽']])
    assert.equal(s.spoken.length,0)
  })
  for(const variant of ['beat','plain','guard','read','natural','later','other','mixed'])await test('voice-turn-'+variant,async()=>{
    await p.evaluate(()=>{
      Pocket.speakTurn=(...args)=>calls.push({method:'speakTurn',args})
    })
    const id=await submit(variant==='guard'?'今天好难受，你先别逗我。':'接着呢？')
    if(['later','other','mixed'].includes(variant))
      await p.evaluate(tone=>{Pocket.currentVoice=()=>tone},variant==='other'?105:109)
    const line=variant==='mixed'?'我看见B12了，先等等，什么东西飞过去了？！':
      ['natural','later','other'].includes(variant)?'我看见门了，先等等，什么东西飞过去了？！':
      variant==='plain'?'门外面有一座山。':'我看见门了，什么东西飞过去了？！'
    const at=line.indexOf('什么')
    await send('reply',{rid:id,line,mood:'讲解',intensity:variant==='plain'?2:3,
      reading:variant==='read',beats:variant==='plain'?[]:[{at,mood:'惊讶'}]})
    const calls=(await read()).calls.filter(c=>['speak','speakTurn'].includes(c.method))
    assert.equal(calls.length,1)
    const {method,args}=calls[0]
    assert.equal(args[0],line)
    assert.equal(args[2],id)
    if(['beat','natural','later','guard'].includes(variant))assert.deepEqual(args,[line,'讲解',id,3,at,'惊讶'])
    if(variant==='plain'||variant==='read')assert.equal(method,'speak')
    if(['other','mixed'].includes(variant))assert.deepEqual(args,[line,'讲解',id,3,0,''])
    await send('pcm',{track:'111100011111'})
    await send('mouth',{shape:'2'})
    await click('talk')
    await tick(1500)
    const after=await read()
    assert(!after.speaking)
    assert.equal(after.calls.filter(c=>['speak','speakTurn'].includes(c.method)).length,1)
  })
  for(const size of [viewport,{width:640,height:480}]){
    await p.setViewportSize(size)
    for(const playing of [true,false])await test('video-idle-'+playing+'-'+size.width,async()=>{
      // The player clock runs even without permission to share the screen.
      await send('media',{state:{...film,playing}})
      await tick(12300) // first idle beat is scheduled between 8.6 and 12.2 seconds
      assert.equal(await p.getAttribute('#touch','data-dream'),playing?'peek':'nap')
    })
    for(const kind of ['reduced','parked','resumed']){
      const reduced=kind==='reduced'
      // Load with the requested preference. A late media change cancels active cues.
      if(reduced)await p.emulateMedia({reducedMotion:'reduce'})
      await test('react-video-'+kind+'-'+size.width,async()=>{
        await send('media',{state:film})
        await p.evaluate(()=>selectCompany('react'))
        const edit=text=>p.evaluate(value=>{
          words.value=value;words.dispatchEvent(new Event('input'))
        },text)
        if(!reduced){
          await edit('伞是谁的来着')
          assert.equal(await p.evaluate(()=>whaleDelivery()),'busy')
          await tick(31000)
        }
        assert.equal(await p.evaluate(()=>whaleDelivery()),'react')
        const before=await read()
        await send('glance',{text:'关心'})
        if(kind==='resumed')await edit('伞是谁的来着？')
        await tick(200)
        const after=await read()
        assert.equal(after.pose,kind==='resumed'?before.pose:'关心')
        assert.equal(after.words,kind==='resumed'?'伞是谁的来着？':before.words)
        assert.equal(after.caption,before.caption)
        assert.equal(after.spoken.length+after.tickets.length,0)
        assert.equal(await p.evaluate(()=>el('nest').getAnimations().length>0),kind==='parked')
        await tick(3000)
        assert.equal((await read()).pose,'倾听')
      })
      if(reduced)await p.emulateMedia({reducedMotion:'no-preference'})
    }
    for(const [cue,prop] of [['win','shower'],['lost','shade'],['surprise','startle']]){
      await test('react-'+cue+'-'+size.width,async()=>{
        await send('watch',{on:true})
        await p.evaluate(()=>selectCompany('react'))
        await tick(2100)
        assert.equal(await p.evaluate(()=>whaleDelivery()),'react')
        const before=await read()
        await send('glance',{text:cue})
        await tick(200)
        assert(await p.evaluate(id=>document.getElementById(id).getAnimations().length>0,prop))
        // A reply queued before the player chose expressions must stay silent.
        await send('reply',{line:'赢啦！',mood:'开心',ticket:89})
        await tick(64)
        const after=await read()
        assert.equal(after.caption,before.caption)
        assert.equal(after.line,before.line)
        assert.equal(after.spoken.length+after.tickets.length,0)
      })
    }
  }
  await p.setViewportSize(viewport)
  await test('react-player-priority',async()=>{
    const mode=()=>p.evaluate(()=>whaleDelivery())
    assert.equal(await mode(),'busy')
    await send('watch',{on:true})
    assert.equal(await mode(),'talk')
    await p.evaluate(()=>selectCompany('local'))
    assert.equal(await mode(),'busy')
    await p.evaluate(()=>selectCompany('react'))
    await tick(2100)
    await p.evaluate(()=>{words.value='等等';words.dispatchEvent(new Event('input'))})
    assert.equal(await mode(),'busy')
    await send('glance',{text:'lost'})
    await tick(200)
    assert.equal(await p.evaluate(()=>document.getElementById('shade').getAnimations().length),0)
    const id=await submit('现在我该怎么走？')
    assert.equal(await mode(),'busy')
    await reply(id)
    await send('watch',{on:false})
    assert.equal(await mode(),'busy')
  })
  console.log('manual wait check',JSON.stringify({passed,failed,clock:'virtual',network:'mock'}))
  if(failed)process.exitCode=1
}

;(async()=>{
 const b=await chromium.launch()
 try{await exercise(await b.newPage({viewport}))}
 finally{await b.close()}
})().catch(e=>{console.error(e);process.exitCode=1})
