// Keep one actual stage alive across game, episode and lifecycle changes.
// Android is simulated. fastForward fires each expired timer at most once.
const {chromium}=require(process.env.PW||'playwright')
const assert=require('node:assert/strict')
const path=require('node:path')
const {stageHarness,routine}=require('./wait.cjs')

const folder=path.resolve(process.argv[2]||'build/session/assets')
const cycles=Number(process.argv[3]||60)
assert(Number.isSafeInteger(cycles)&&cycles>=2,'expected assets directory, then cycle count >= 2')
const baseline=process.argv.includes('--baseline')
const speech=['speak','speakTurn','speakWatch']

async function exercise(p){
  const {open,errors,submit,send,click,tick,read}=await stageHarness(p,folder)
  const cdp=await p.context().newCDPSession(p)
  await cdp.send('Performance.enable')
  await open()
  p.on('framenavigated',()=>errors.push('page reloaded'))
  const clock=()=>p.evaluate(()=>Date.now())
  const began=await clock()
  const samples=[]
  const sample=async cycle=>{
    // Compare the same settled scene after reclamation, not peak allocations.
    for(let i=0;i<3;i++)await p.requestGC()
    assert.equal(await p.evaluate(()=>!!window.retired.deref()),false,'retained previous episode reply')
    const {metrics}=await cdp.send('Performance.getMetrics')
    const get=name=>metrics.find(m=>m.name===name).value
    samples.push({cycle,documents:get('Documents'),listeners:get('JSEventListeners'),
      nodes:get('Nodes'),heapKiB:Math.round(get('JSHeapUsedSize')/1024)})
  }

  await send('watch',{on:true})
  const delivery=()=>p.evaluate(()=>whaleDelivery())
  const act=auto=>send('routine',{routine,intensity:2,auto})
  const hidden=flag=>p.evaluate(flag=>setTestHidden(flag),flag)
  const finishRoutine=async()=>{
    // Advance through nested hand-off timers before skipping the idle gap.
    for(let i=0;i<4;i++)await tick(1200)
    assert.equal(await p.getAttribute('#portrait','data-gesture'),null)
  }
  for(let cycle=1;cycle<=cycles;cycle++)try{
    const line='刚才那枚硬币呢？第'+cycle+'回。'
    const asYouWatch='口袋里鼓了一块。第'+cycle+'回。'
    const ticket=cycle*10
    const stale={ticket:ticket-1,line:'过期回答',mood:'吐槽'}
    await p.evaluate(()=>{calls.length=0;selectCompany('talk')})

    // Replace a question while thinking. Old speech, tool progress and end events
    // must not consume the replacement question or its acknowledgement.
    const old=await submit('我是不是错过了什么？')
    await tick(6100)
    const id=await submit('等等，他是不是藏了什么？')
    assert.notEqual(id,old)
    assert.equal(await delivery(),'busy')
    await send('reply',{...stale,rid:old})
    await send('agentProgress',{rid:old,line:'旧进度'})
    await send('end',{rid:old})
    if(!baseline)await act(true)
    await tick(500)
    const pending=await read()
    assert(pending.waiting&&pending.rid===id)
    assert.equal(pending.line,undefined)
    await send('reply',{rid:id,ticket,line,mood:'惊讶',cue:7,...baseline?{}:{routine}})
    await tick(50)
    await send('pcm',{track:'0133222100'})
    await send('mouth',{shape:'2'})
    assert.equal((await read()).paused,false)
    await tick(cycle%2?180:725)
    await click('talk')
    await send('mouth',{rid:id,shape:'3'})
    await send('end',{rid:id})
    await tick(3200)
    assert.equal((await read()).paused,true)

    // An observer may react silently. A stale generation, an offscreen reply
    // and a replayed ticket must never generate speech or a second receipt.
    const film={group:'一起追番',name:'纸伞巷',item:'rain'+cycle,generation:cycle,playing:true,ms:15000}
    await send('media',{state:film})
    await p.evaluate(()=>selectCompany('react'))
    await tick(2600)
    assert.equal(await delivery(),'react')
    const before=await read()
    if(baseline)await send('glance',{text:'关心'})
    else await act(true)
    await tick(320)
    const reacted=await read()
    assert.notEqual(reacted.pose,before.pose,'missing silent reaction')
    assert.equal(reacted.caption,before.caption)
    if(!baseline)await finishRoutine()
    else await tick(8000)
    if(!baseline){
      await submit('先别说话，你有发现吗？')
      await act(false)
      await tick(500)
      const quiet=await read()
      assert(!quiet.waiting&&!quiet.speaking&&!quiet.question,'silent answer left a pending request')
      assert.equal(quiet.pose,'思考')
      await finishRoutine()
    }
    await p.evaluate(()=>selectCompany('talk'))
    await hidden(true)
    assert.equal(await delivery(),'busy')
    await send('reply',{...stale,watchGeneration:cycle})
    if(!baseline)await act(true)
    await tick(45000)
    await hidden(false)
    await send('resumed')
    await send('reply',{...stale,watchGeneration:cycle-1})
    await tick(1200)
    assert.equal(await delivery(),'talk')
    const live={ticket:ticket+1,line:asYouWatch,mood:'讲解',watchGeneration:cycle}
    await send('reply',live)
    await tick(60)
    assert.equal((await read()).line,asYouWatch)
    await p.evaluate(()=>{window.retired=new WeakRef(last)})
    if(cycle%2)await send('end')
    else await send('mediaChange',{seek:true})
    await tick(4400)
    assert.equal(await delivery(),'talk')
    await send('reply',live)
    await send('matchedGame',{text:cycle%2?'海风钓场':'钟楼'})
    await tick(18000)
    await tick(began+cycle*180000-(await clock()))

    const s=await read()
    assert.deepEqual(s.calls.filter(c=>speech.includes(c.method)).map(c=>c.args[0]),[line,asYouWatch])
    assert.deepEqual(s.tickets.map(c=>c.args[1]),[ticket,ticket+1])
    assert.equal(s.game,cycle%2?'海风钓场':'钟楼')
    assert.equal(s.ack.length,0)
    assert(!s.waiting&&!s.speaking&&!s.capturing&&!s.line&&!s.words&&s.paused)
    assert(!/旧进度|过期回答|口袋里|硬币/.test(s.caption),'stale caption')
    assert.equal(await delivery(),'talk')
    assert.deepEqual(errors,[])
    if(cycle===1||cycle%10===0||cycle===cycles)await sample(cycle)
  }catch(e){console.error('cycle',cycle,'state',await read());throw e}
  const row={viewport:p.viewportSize(),cycles,virtualMinutes:(await clock()-began)/60000,
    accepted:cycles*2,interrupted:cycles,samples}
  console.log(JSON.stringify(row))
  // Ignore one-time browser initialisation. Compare the same viewport only.
  if(samples.length>=4){
    const start=samples[1],end=samples.at(-1)
    assert(end.documents<=start.documents&&end.listeners<=start.listeners,'documents or listeners accumulating')
    assert(end.nodes<=start.nodes+50,'DOM nodes accumulating')
    assert(end.heapKiB<=start.heapKiB+1024,'retained heap increased by > 1 MiB')
  }
}

;(async()=>{
  const started=Date.now()
  const b=await chromium.launch()
  try{
    for(const viewport of [{width:480,height:360},{width:640,height:480}]){
      const p=await b.newPage({viewport})
      await exercise(p)
      await p.close()
    }
  }finally{await b.close()}
  console.log(JSON.stringify({wallMs:Date.now()-started,clock:'fastForward',bridge:'mock',baseline}))
})().catch(e=>{console.error(e);process.exitCode=1})
