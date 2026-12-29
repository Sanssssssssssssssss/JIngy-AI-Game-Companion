// Run the assembled Android page against synthetic, deliberately delayed bridge callbacks.
const assert=require('node:assert/strict')
const fs=require('node:fs'),path=require('node:path')
const {pageFor,chromium}=require('../performance.cjs')
const out=path.resolve(process.env.DIALOGUE_UI_OUT||'build/dialogue-ui')
fs.mkdirSync(out,{recursive:true})

const stops=[
  ['旧邮局','木头信箱','绿漆','邮差'],['水塔','玻璃瓶','雨滴','修表匠'],
  ['杂货铺','铁皮糖盒','方糖','老板娘'],['南堤','折叠椅','白沙','渔夫'],
  ['车站','行李箱','车票','站长'],['公园','红书包','彩纸','小男孩'],
  ['旧书店','手抄本','墨点','老先生'],['旅馆','茶壶','花瓣','厨师'],
  ['电影院','放映机','雪花','放映员'],['风车巷','纸灯笼','星星','画家'],
  ['白塔桥','小木船','贝壳','船夫'],['码头','旧雨衣','鱼鳞','水手']
]
const story=stops.flatMap(([place,thing,trace,person])=>[
  ['下一站呢？','沿着水渠走，拐过去就是'+place+'。'],
  ['这里有什么眼熟的？','墙根那个'+thing+'，之前见过吧。'],
  ['我去瞧一眼。','快看，上面沾着'+trace+'。'],
  ['',person+'刚说不着急，已经看了三回表了。'],
  ['你猜是谁落下的？','我押'+person+'，他一直盯着那个角落。'],
  ['读一下这行。',person+'：等雨小一点，咱们再走。',true],
  ['这话你信吗？','他连伞都没带，大概真得等等。'],
  ['要不要把伞给他？','咱俩挤一挤，借他一把吧。'],
  ['怎么又转回来了？','刚才跟着猫走，绕了'+place+'一圈。'],
  ['那猫呢？','跑去隔壁蹭晚饭啦。']
])
story[78]=['念这段船上的留言。','Until the last ferry leaves, keep the lantern lit.\nNorthPierNightFerryReservationAndPassengerServices — 信封背面还有一排手写的小字。',true]
story.push(
  ['雨停了，听见船笛了吗？','船尾那盏灯也亮了。'],
  ['票还在吗？','在夹层里，差点和那张明信片一起寄出去。'],
  ['上次咱们在哪儿遇见阿栀的？','在白塔桥。她说自己的船只能在雨天开。'],
  ['她刚才写了好长一段，帮我念念。','阿栀：小时候我总觉得，船一离岸，整条街就会跟着水流漂走。后来才知道，原来是站在船上的人先走了。',true],
  ['读一下最后这句。','阿栀：船开以后，别回头看站台。',true],
  ['','说好不回头，她倒是挥得最起劲。'],
  ['她还在等吗？','你看，橘色的伞还没收。'],
  ['那咱们呢？','咱们也挥挥手，万一她看得见呢。']
)
const turns=story.map(([question,answer,reading],i)=>({id:3*i+2,question,answer,reading:!!reading,
  time:1700000000000+i*28000,mood:question?'倾听':'吐槽'}))
const pause=p=>p.evaluate(()=>new Promise(done=>requestAnimationFrame(()=>requestAnimationFrame(()=>done()))))
const lastQuestion=turns.at(-1)
async function setup(p){
  await p.addInitScript(()=>{
    window.mock={run:'ferry-A',queue:[],quoted:[],asked:[],animations:[]}
    document.addEventListener('animationstart',e=>{
      if(e.target.closest('#sheet'))mock.animations.push(e.animationName)
    })
    document.addEventListener('scroll',e=>{
      if(e.target.id==='logScroll')mock.lastScroll=performance.now()
    },true)
    document.addEventListener('touchstart',e=>{
      if(e.target.closest('#logRows button'))mock.touchAfterScroll=performance.now()-mock.lastScroll
    },{passive:true})
    Object.assign(Pocket,{
      sessions:()=>JSON.stringify([{active:true,id:mock.run}]),
      dialoguePage(game,run,before,ticket){mock.queue.push({game,run,before,ticket})},
      quoteLine(...args){mock.quoted.push(args)},ask(...args){mock.asked.push(args)},
      readPage(...args){mock.read=args},
      backlog:()=>'{}',diagnostics:()=>'{"ready":true,"recent":[],"saved":[]}',diagnose(){},
      guide(){},notebook(){},voice(){},volume(){},ambient(){},watch(){},linkOptions:()=>3,
      editor(){},changeGame(){},games:()=>'[]'
    })
  })
}
async function exercise(browser,width){
  const errors=[],p=await pageFor(browser,'base',width,errors,{initialize:setup,hasTouch:true,deviceScaleFactor:2})
  p.setDefaultTimeout(3400)
  const cdp=await p.context().newCDPSession(p)
  const status={width,errors,anchors:[],images:[]}
  const el=selector=>p.locator(selector)
  const send=m=>p.evaluate(m=>whaleReceive(m),m)
  const screenshot=async name=>{
    await p.waitForTimeout(250)
    const filename=name+'-'+width+'.png'
    const png=await p.screenshot({path:path.join(out,filename),scale:'device'})
    assert.equal(png.readUInt32BE(16),2*width)
    status.images.push(filename)
  }
  const next=async()=>{
    await p.waitForFunction(()=>mock.queue.length)
    return p.evaluate(()=>mock.queue.shift())
  }
  const menu=async name=>{
    await el('#extra').click()
    if(!name)return
    await screenshot(name)
    status[name]=await p.evaluate(()=>{
      const s=el('sheet'),r=s.getBoundingClientRect()
      const items=[...s.querySelectorAll('.bar button,#more :is(button,a,input,label,output)')].filter(b=>b.getClientRects().length)
      const report={sizes:{},overflow:[],wrapped:[],small:[],offscreen:[],scroll:s.scrollHeight-s.clientHeight}
      for(const b of items){
        const {width,height,top,left,right,bottom}=b.getBoundingClientRect()
        const key=b.id||b.htmlFor+'Label'
        report.sizes[key]=[Math.round(width),Math.round(height)]
        if(b.matches('button,a')&&Math.min(width,height)<43.9)report.small.push(key)
        if(top<r.top-1||bottom>r.bottom+1||left<r.left-1||right>r.right+1)report.offscreen.push(key)
        if(b.scrollWidth>b.clientWidth+1||b.scrollHeight>b.clientHeight+1)report.overflow.push(key)
        for(const n of b.childNodes)if(n.nodeType===3&&n.textContent.trim()){
          const range=document.createRange()
          range.selectNode(n)
          if(range.getClientRects().length>1)report.wrapped.push(key)
        }
      }
      return report
    })
  }
  const open=async name=>{
    await menu(name)
    await el('#openLog').click()
    return next()
  }
  const close=async()=>{
    await el('#fold').click()
    await el('#sheet').waitFor({state:'hidden'})
    await pause(p)
  }
  const reply=async(request,overrides={})=>{
    const pool=turns.filter(t=>!request.before||t.id<request.before),rows=pool.slice(-50),more=pool.length>50
    await send({type:'dialoguePage',...request,page:{rows,more,before:more?rows[0].id:0},...overrides})
    await pause(p)
  }
  const drag=async(dx,dy,history=false,fast=false)=>{
    const point=(x,y)=>({x:Math.round(x),y:Math.round(y),id:1})
    const x=width*.48,y=width*(history ? .34 : .18)
    if(!history)assert.equal(await p.evaluate(({x,y})=>document.elementFromPoint(x,y)?.id,{x,y}),'touch')
    for(let i=0;i<=7;i++){
      await cdp.send('Input.dispatchTouchEvent',{type:i?'touchMove':'touchStart',touchPoints:[point(x+dx*i/7,y+dy*i/7)]})
      if(history&&!fast)await p.waitForTimeout(20)
    }
    if(history&&!fast)await p.waitForTimeout(150)
    await cdp.send('Input.dispatchTouchEvent',{type:'touchEnd',touchPoints:[]})
    if(!fast)await pause(p)
  }
  const titleDrag=async distance=>{
    const box=await el('#sTitle').boundingBox()
    const contact=dy=>[{x:box.x+box.width/2,y:box.y+box.height-2-dy,id:1}]
    await cdp.send('Input.dispatchTouchEvent',{type:'touchStart',touchPoints:contact(0)})
    for(const dy of [distance/2,distance])
      await cdp.send('Input.dispatchTouchEvent',{type:'touchMove',touchPoints:contact(dy)})
    await cdp.send('Input.dispatchTouchEvent',{type:'touchEnd',touchPoints:[]})
  }
  const bottom=()=>p.waitForFunction(()=>{
    const v=el('logScroll')
    return Math.abs(v.scrollHeight-v.clientHeight-v.scrollTop)<=1
  })
  const count=()=>el('#logRows article').count()
  const measure=()=>p.evaluate(()=>{
    const view=el('logScroll'),rect=view.getBoundingClientRect()
    const lines=[...view.querySelectorAll('#logRows button')]
    const controls=[...document.querySelectorAll('#sheet .bar button,#logbook button')].filter(b=>b.getClientRects().length)
    const boxes=controls.map(b=>b.getBoundingClientRect())
    return {size:[innerWidth,innerHeight],bottom:Math.abs(view.scrollHeight-view.scrollTop-view.clientHeight),
      widthOverflow:view.scrollWidth-view.clientWidth,shortest:Math.min(...boxes.map(b=>b.height)),
      narrowest:Math.min(...boxes.map(b=>b.width)),buttons:controls.length,
      small:controls.filter(b=>Math.min(b.getBoundingClientRect().width,b.getBoundingClientRect().height)<43.9).map(b=>b.id||b.className),
      overflow:lines.filter(b=>b.scrollWidth>b.clientWidth+1||b.scrollHeight>b.clientHeight+1||
        b.getBoundingClientRect().right>rect.right+1||b.getBoundingClientRect().left<rect.left-1).length,
      wraps:lines.filter(b=>b.querySelector('span').offsetHeight>parseFloat(getComputedStyle(b).lineHeight)*1.5).length}
  })
  try{
    await p.evaluate(()=>document.fonts.ready)
    const first=await open('menu')
    assert.equal(first.before,0)
    await reply(first)
    await screenshot('latest')
    status.animations=await p.evaluate(()=>mock.animations.splice(0))
    assert.equal(await count(),50)
    assert.equal(await el('#logRows article:last-child span').last().textContent(),lastQuestion.answer)
    assert.equal(await el('#logRows article:nth-last-child(3) button').count(),1)
    assert.equal(await el('#logRows article:nth-last-child(3) b').textContent(),'小鲸')
    assert.equal(await el('#logRows .onscreen b').last().textContent(),'朗读')
    status.latest=await measure()
    assert.deepEqual(status.latest.size,[width,width*3/4])
    assert.ok(status.latest.bottom<=1,JSON.stringify(status.latest))
    await drag(0,100,true)
    status.touchDistance=(await measure()).bottom
    assert.ok(status.touchDistance>30&&await el('#sheet').isVisible())
    // A tap immediately after two fast swipes should only stop the list.
    for(let i=0;i<2;i++)await drag(0,width*.24,true,true)
    await p.touchscreen.tap(Math.round(width*.49),Math.round(width*.43))
    await pause(p)
    status.stopTap=await p.evaluate(()=>mock.touchAfterScroll)
    assert.ok(status.stopTap>=0&&status.stopTap<90,'touch interval '+status.stopTap)
    assert.ok((await measure()).bottom>status.touchDistance+width*.2)
    assert.equal(await el('#words').inputValue(),'')
    assert.ok(await el('#sheet').isVisible()&&await el('#attachQuote').isHidden())
    for(const [loaded,total] of [[50,100],[100,128]]){
      // Trigger the real scroll listener. Keep the visible anchor while a response is delayed.
      await p.evaluate(()=>el('logScroll').scrollTop=13)
      const req=await next()
      assert.equal(req.before,turns.at(-loaded).id)
      await p.evaluate(()=>el('logScroll').scrollTop=18)
      await pause(p)
      assert.equal(await p.evaluate(()=>mock.queue.length),0)
      const anchor=el('#logRows article').first()
      const oldTop=(await anchor.boundingBox()).y
      await reply(req)
      assert.equal(await count(),total)
      const diff=Math.abs((await el('#logRows article').nth(total-loaded).boundingBox()).y-oldTop)
      status.anchors.push(diff)
      assert.ok(diff<=1.1,'prepended dialogue moved '+diff+'px')
    }
    const history=await el('#logRows article').evaluateAll(items=>items.map(a=>[...a.querySelectorAll('span')].map(s=>s.textContent)))
    assert.deepEqual(history,turns.map(t=>[t.question,t.answer].filter(Boolean)))
    assert.ok(await el('#earlier').isHidden())
    status.history=await measure()
    assert.equal(status.history.overflow,0)
    assert.equal(status.history.widthOverflow,0)
    assert.ok(status.history.wraps>1,JSON.stringify(status.history))
    await el('#latestLine').click()
    status.returnDistance=await el('#logScroll').evaluate(v=>(v.scrollHeight-v.scrollTop-v.clientHeight)/v.clientHeight)
    assert.ok(status.returnDistance<=1)
    await bottom()
    // The title alone can dismiss the log. A short drag springs back in place.
    await titleDrag(11)
    await p.waitForTimeout(210)
    assert.ok(await el('#sheet').isVisible())
    await bottom()
    await titleDrag(28)
    await el('#sheet').waitFor({state:'hidden',timeout:1600})
    await drag(84,12)
    assert.ok(await el('#sheet').isHidden())
    await drag(0,24)
    assert.ok(await el('#sheet').isHidden())
    const draft='你觉得她会回来吗？'
    await p.evaluate(text=>fill(text),draft)
    await drag(0,86)
    await reply(await next())
    await p.waitForTimeout(260)
    // The confirmation bar must not hide the line the player is about to quote.
    await el('#logRows article:last-child button').last().tap()
    await el('#attachQuote').waitFor()
    await screenshot('quote')
    assert.equal(await el('#logRows [aria-pressed=true] span').textContent(),lastQuestion.answer)
    status.quoteClip=await el('#logRows [aria-pressed=true]').evaluate(b=>{
      if(getComputedStyle(b).backgroundColor==='rgba(0, 0, 0, 0)')return Infinity
      const line=b.getBoundingClientRect(),view=el('logScroll').getBoundingClientRect()
      return Math.max(0,line.bottom-view.bottom,view.top-line.top)
    })
    assert.ok(status.quoteClip<=1,'quote obscured by '+status.quoteClip+'px')
    const read=el('#logRows .onscreen').last()
    await read.click()
    await el('#attachQuote').waitFor()
    assert.equal(await el('#logRows [aria-pressed=true] span').textContent(),turns.at(-4).answer)
    status.quote=await measure()
    assert.equal(await el('#words').inputValue(),draft)
    await el('#attachQuote').click()
    const lead='画面里「'+turns.at(-4).answer+'」，'
    assert.equal(await el('#words').inputValue(),lead+draft)
    assert.equal(await p.evaluate(()=>pendingQuote.id),turns.at(-4).id)
    await el('#ask button[type=submit]').click()
    assert.deepEqual(await p.evaluate(()=>mock.quoted.at(-1)),[first.game,first.run,turns.at(-4).id,lead])
    assert.deepEqual((await p.evaluate(()=>mock.asked.at(-1))).slice(0,2),[first.game,lead+draft])
    await p.evaluate(()=>{interrupt();fill('')})
    // Respect a system setting changed while the application is active.
    await p.emulateMedia({reducedMotion:'reduce'})
    await p.evaluate(()=>mock.animations.length=0)
    await reply(await open())
    await drag(0,100,true)
    await el('#latestLine').tap()
    status.reduced=await p.evaluate(()=>{
      const v=el('logScroll')
      return {animations:mock.animations.slice(),bottom:v.scrollHeight-v.clientHeight-v.scrollTop}
    })
    assert.deepEqual(status.reduced.animations,[])
    assert.ok(Math.abs(status.reduced.bottom)<=1)
    await close()
    await p.emulateMedia({reducedMotion:'no-preference'})
    // A closed/reopened sheet, the wrong run, and an obsolete ticket cannot publish.
    const old=await open()
    await close()
    const fresh=await open()
    assert.notEqual(fresh.ticket,old.ticket)
    await reply(old)
    await reply(fresh,{run:'not-current'})
    await reply(fresh,{game:'远郊摆渡'})
    assert.equal(await count(),0)
    await p.evaluate(()=>mock.run='ferry-B')
    await reply(fresh)
    const switched=await next()
    assert.equal(switched.run,'ferry-B')
    assert.equal(await count(),0)
    await reply(switched,{page:{error:true}})
    await el('#earlier').click()
    await reply(await next())
    assert.equal(await count(),50)
    await close()
    await p.evaluate(()=>saveRetry('如果赶不上最后一班船，阿栀会去哪儿？'))
    await menu('retry')
    await close()
    await p.evaluate(()=>saveRetry())
    for(const [button,question,previous] of [['readNow','念一下这句',false],['readPrevious','念一下上一句',true]]){
      await menu()
      await el('#'+button).click()
      assert.deepEqual(await p.evaluate(()=>mock.read),[first.game,question,previous])
      await p.evaluate(()=>interrupt())
    }
    for(const seek of [false,true]){
      await send({type:'media',state:{group:'一起看视频',name:'一封退信',playing:true,ms:89000}})
      const stale=await open(seek?undefined:'video')
      await send({type:'mediaChange',seek})
      await reply(stale)
      assert.ok(await el('#sheet').isHidden())
      assert.equal(await count(),0)
    }
    assert.deepEqual(errors,[])
    for(const sample of [status.menu,status.retry,status.video]){
      for(const key of ['openLog','historyBtn','notebook','guide','openVoice','watchTogether','options'])assert.ok(sample.sizes[key],key)
      for(const key of ['overflow','wrapped','offscreen','small'])assert.deepEqual(sample[key],[],key)
    }
    assert.ok(status.menu.sizes.readNow&&status.menu.sizes.screenOptions&&status.retry.sizes.tryAgain)
    assert.ok(!status.video.sizes.readNow&&!status.video.sizes.screenOptions)
    for(const sample of [status.latest,status.history,status.quote])assert.deepEqual(sample.small,[])
    status.passed=true
  }catch(e){
    status.failure=e.stack
    await screenshot('failed')
    console.error(width,e.message.slice(0,420))
  }finally{await p.close()}
  return status
}
;(async()=>{
  const browser=await chromium.launch()
  try{
    const results=[]
    for(const width of [480,640,960]){
      const result=await exercise(browser,width)
      results.push(result)
      fs.writeFileSync(path.join(out,'checks.json'),JSON.stringify({chromium:browser.version(),results},null,2))
      console.log(result.passed?'PASS':'FAIL',width,result.anchors,result.history)
    }
    if(results.some(r=>!r.passed))process.exitCode=1
  }finally{await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1})
