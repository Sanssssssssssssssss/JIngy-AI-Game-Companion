// Run against the generated Android WebView assets, with only Pocket mocked.
const fs = require('node:fs'), path = require('node:path')
const assert = require('node:assert/strict')
const { chromium } = require(process.env.PW || 'playwright')
const base = 'https://appassets.androidplatform.net/assets/'
const folder = path.resolve(process.argv[2] || 'build/session/assets')
const viewport = [{width:480,height:360},{width:640,height:480},{width:640,height:396}]

// The Android picker owns the URI. The page only gets a ticket and a proposed title.
async function checkPsp(p,size) {
  const send=(type,pick,text='')=>p.evaluate(m=>whaleReceive(m),{type,pick,text})
  const calls=()=>p.evaluate(()=>window.pspCalls)
  const state=async(title,draft)=>{
    assert.equal(await p.textContent('#title'),title)
    assert.equal(await p.inputValue('#words'),draft)
  }
  const load=async mode=>{
    await p.evaluate(n=>{localStorage.clear();sessionStorage.pspReader=n},mode)
    await p.reload()
    await p.click('#game')
  }
  await load(0)
  assert(await p.locator('#pickPsp').isHidden())
  assert(await p.locator('#pickGame').isVisible())
  await load(size.width===480?1:3)
  const pick=async()=>{
    if(!await p.isVisible('#records')){
      if(await p.isVisible('#sheet'))await p.click('#fold')
      await p.click('#game')
    }
    const before=(await calls()).picks
    await p.click('#pickPsp')
    const ids=(await calls()).picks,id=ids.at(-1)
    assert.equal(ids.length,before.length+1)
    assert(Number.isInteger(id)&&!before.includes(id))
    return id
  }
  const confirm=async(id,title,validate=false)=>{
    await send('pspName',id,'山间赛道')
    assert.equal(await p.inputValue('#gameName'),'山间赛道')
    if(validate){
      for(const blocked of ['一起追番','一起看视频','密码示例']){
        await p.fill('#gameName',blocked)
        await p.click('#rename .primary')
        assert(await p.isVisible('#renameNote'))
        assert.deepEqual((await calls()).plays,[])
      }
    }
    await p.fill('#gameName',title)
    await p.click('#rename .primary')
    await p.evaluate(()=>document.querySelector('#rename').requestSubmit())
    assert.deepEqual((await calls()).plays.at(-1),[id,title])
  }
  assert(await p.locator('#sheet').evaluate(s=>s.scrollWidth<=s.clientWidth+1))
  for(const selector of ['#pickPsp','#pickGame']){
    const box=await p.locator(selector).boundingBox()
    assert(box&&box.x>=0&&box.x+box.width<=size.width+1&&box.height>=36,selector)
  }
  await p.click('#fold')
  const old='秋之回忆',draft='她为什么没上车？',next='群岛拉力赛'
  await p.fill('#words',draft)
  await p.evaluate(()=>whaleReceive({type:'watch',on:true}))
  const cancelled=await pick()
  await send('pspCancel',cancelled)
  await send('pspName',cancelled,'迟到的文件名')
  assert(!await p.isVisible('#rename'))
  await state(old,draft)

  const closed=await pick()
  await send('pspName',closed,'山间赛道')
  await p.click('#fold')
  await p.waitForFunction(id=>pspCalls.cancels.includes(id),closed)
  await send('pspSent',closed,next)
  await state(old,draft)

  const failed=await pick()
  await confirm(failed,next,true)
  await state(old,draft)
  await send('pspError',failed,'没能打开游戏。')
  await state(old,draft)
  assert.equal(await p.getAttribute('#watch','aria-pressed'),'true')
  const opened=await pick()
  await send('pspSent',failed,next)
  await state(old,draft)
  await confirm(opened,next)
  await send('pspError',failed,'迟到的失败')
  await state(old,draft)
  // An existing emulator task can show its menu instead of loading the file.
  await send('pspSent',opened,next)
  await state(old,draft)
  assert.equal(await p.textContent('#pspTitle'),next)
  assert.deepEqual((await calls()).changes,[])
  assert(!await p.isVisible('#gameName'))
  await p.click('#againPsp')
  await send('pspSent',opened,next)
  await state(old,draft)
  await p.click('#acceptPsp')
  await state(next,'')
  assert.equal(await p.getAttribute('#watch','aria-pressed'),'false')

  await p.fill('#words','弯道前要减速吗？')
  const same=await pick()
  await confirm(same,next)
  await send('pspSent',same,next)
  await p.click('#acceptPsp')
  await state(next,'弯道前要减速吗？')
  assert(!await p.isVisible('#sheet'))
  assert.deepEqual((await calls()).changes,[next,next])
  assert.deepEqual((await calls()).plays,[[failed,next],[opened,next],[opened,next],[same,next]])
  const abandoned=await pick()
  await confirm(abandoned,old)
  await send('pspSent',abandoned,old)
  await p.click('#fold')
  await p.waitForFunction(id=>pspCalls.cancels.includes(id),abandoned)
  await state(next,'弯道前要减速吗？')
  assert.deepEqual((await calls()).changes,[next,next])
}

async function check(b, size) {
  const p = await b.newPage({viewport:size})
  p.setDefaultTimeout(4000)
  const errors=[]
  p.on('pageerror', e=>errors.push(String(e)))
  await p.route('**/*', r=>{
    const url=r.request().url()
    if (!url.startsWith(base)) return r.abort()
    const file=path.join(folder,url.slice(base.length).split('?')[0])
    return fs.existsSync(file) ? r.fulfill({path:file}) : r.fulfill({status:404})
  })
  await p.addInitScript(()=>{
    const run=(id,active,label,memory={})=>({id,active,label,memory,time:Date.UTC(2026,0,3,8,30)})
    const history={
      秋之回忆:[
        run('a',true,'我准备去车站',{剧情:['悠说在校门等你。'],进度:['我准备去车站'],约定:['末班车队']}),
        run('b',false,'我找到了剧场',{剧情:['约好了去剧场'],打法:['我用后跳躲冲锋']})
      ],
      群岛拉力赛:[run('race',true,'赛季二',{打法:['我用手刹漂移过弯']})],
      '终点之后再出发的故事 · 特别篇':[run('a',true,'收藏车票',{进度:['我找到车票了']})]
    }
    window.Pocket={
      currentVoice:()=>104,currentVolume:()=>55,readerState:()=>3,sessionReady(){},projected(){},
      cancel(){},changeGame(){},notebook(title){window.book=title},
      games:()=>JSON.stringify(Object.keys(history)),
      sessions:game=>JSON.stringify(history[game]||[]),
      backlog:()=>JSON.stringify({more:false,rows:[],before:0}),
      session(title,op,id){
        const runs=history[title]
        if (op==='resume') for(const r of runs) r.active=r.id===id
        if (op==='delete') runs.splice(runs.findIndex(r=>r.id===id),1)
        whaleReceive({type:'session',title:'不相关',op,id,text:'过期回调'})
        window.staleIgnored=document.getElementById('sheet').open
        whaleReceive({type:'session',title,op,id,text:'已更新'})
      }
    }
    if(sessionStorage.pspReader!=null){
      const log=window.pspCalls={picks:[],cancels:[],plays:[],changes:[]}
      Object.assign(Pocket,{
        readerState:()=>Number(sessionStorage.pspReader),
        pickPsp(id){log.picks.push(id)},cancelPsp(id){log.cancels.push(id)},
        playPsp(id,title){log.plays.push([id,title])},changeGame(title){log.changes.push(title)}
      })
    }
  })
  await p.goto(base+'pocket.html')
  const click=s=>p.locator(s).first().click()
  const words=p.locator('#words')
  const game=async n=>{await click('#game');await p.locator('#gameList button').filter({hasText:n}).click()}
  const resume=async()=>{await click('#game');await click('#recordList .primary:visible')}
  await words.fill('第一段的草稿')
  await click('#game')
  assert(await p.locator('#pickPsp').isHidden()) // Older bridges have no picker.
  assert.match(await p.locator('#recordList').innerText(),/末班车队/)
  assert.doesNotMatch(await p.locator('#recordList').innerText(),/手刹|车票/)
  assert(await p.evaluate(()=>document.getElementById('sheet').scrollWidth<=document.getElementById('sheet').clientWidth+1))
  assert(await p.locator('#recordList .summary').evaluateAll(rows=>rows.every(r=>r.offsetWidth>180&&r.scrollHeight<=r.clientHeight+1)))
  if(process.env.SEGMENT_SHOTS)await p.screenshot({animations:'disabled',path:path.join(process.env.SEGMENT_SHOTS,'runs-'+size.width+'x'+size.height+'.png')})
  await click('#recordList .entry:not([data-active]) .summary')
  assert.match(await p.locator('#recordList').innerText(),/后跳/)
  await click('#recordList .primary:visible')
  assert(await p.evaluate(()=>window.staleIgnored))
  assert.equal(await words.inputValue(),'')
  await words.fill('剧场这局')
  await resume()
  assert.equal(await words.inputValue(),'第一段的草稿')
  await game('群岛拉力赛')
  assert.match(await p.locator('#recordList').innerText(),/手刹/)
  assert.doesNotMatch(await p.locator('#recordList').innerText(),/末班车队|剧场/)
  await click('#longJokes')
  assert.equal(await p.evaluate(()=>window.book),'群岛拉力赛')
  await words.fill('该过弯了')
  await game('终点之后')
  await click('#fold')
  assert.equal(await words.inputValue(),'')
  await words.fill('车票在哪')
  await game('秋之回忆')
  await click('#fold')
  assert.equal(await words.inputValue(),'第一段的草稿')
  await resume()
  assert.equal(await words.inputValue(),'剧场这局')
  await click('#game')
  await click('#recordList [data-active] .danger')
  await click('#removeRun')
  assert.equal(await words.inputValue(),'')
  assert.doesNotMatch(await p.evaluate(()=>JSON.stringify(localStorage)),/剧场这局/)
  await click('#game')
  await click('#pickGame')
  await p.fill('#gameName','新的游戏')
  await click('#rename .primary')
  assert.equal(await p.textContent('#title'),'新的游戏')
  assert.equal(await words.inputValue(),'')
  await checkPsp(p,size)
  console.log('PASS '+size.width+'x'+size.height+' PSP picker visibility, cancellation, stale launches, recovery and reopen')

  // Load the real handheld keyboard. A foreground change arrives without a tap
  // on the lower screen, while the last syllables still belong to the old game.
  await p.evaluate(()=>{localStorage.clear();sessionStorage.removeItem('pspReader')})
  await p.addInitScript(()=>{window.LowerTouch={editArea(){}}})
  await p.reload()
  const send=(type,data={})=>p.evaluate(m=>whaleReceive(m),{type,...data})
  const typePinyin=async()=>{
    for(const k of 'nihao')await click('#deck [data-key="'+k+'"]')
    assert.equal(await p.textContent('#pick b'),'nihao')
  }
  await send('watch',{on:true})
  await words.fill('第一局')
  await typePinyin()
  await send('matchedGame',{text:'群岛拉力赛'})
  assert.equal(await words.inputValue(),'')
  assert(await p.locator('#deck').isHidden())
  await words.fill('第二局')
  await typePinyin()
  await click('#deck [data-key="done"]')
  await game('秋之回忆')
  await click('#fold')
  assert.equal(await words.inputValue(),'第一局你好')
  await send('matchedGame',{text:'群岛拉力赛'})
  assert.equal(await words.inputValue(),'第二局你好')

  // On WebView restart the game comes back before BiliDuo. All three
  // scopes should still have their own drafts, with the original expiry.
  const episode=(item,generation,group='一起追番')=>send('media',{state:{
    item,generation,group,name:'风筝巷',duo:true,internal:true,playing:true,ms:15000
  }})
  await episode('rain',1)
  assert.equal(await words.inputValue(),'')
  await words.fill('谁送的伞')
  await send('mediaChange',{seek:false})
  await episode('sun',2)
  assert.equal(await words.inputValue(),'')
  await words.fill('挂在哪棵树')
  const stamp=()=>p.evaluate(()=>JSON.parse(localStorage.getItem('whale.edit')).at)
  const saved=await stamp()
  await p.reload()
  assert.equal(await words.inputValue(),'第二局你好')
  await episode('sun',3)
  assert.equal(await words.inputValue(),'挂在哪棵树')
  assert.equal(await stamp(),saved)
  await episode('sun',4,'一起看视频')
  assert.equal(await words.inputValue(),'')
  await episode('rain',5)
  assert.equal(await words.inputValue(),'谁送的伞')
  await p.evaluate(()=>{
    const d=JSON.parse(localStorage.getItem('whale.edit'))
    d.at=Date.now()-16*60*1000
    localStorage.setItem('whale.edit',JSON.stringify(d))
  })
  await p.reload()
  await episode('rain',6)
  assert.equal(await words.inputValue(),'')
  await episode('sun',7)
  assert.equal(await words.inputValue(),'挂在哪棵树')
  await send('duoEnd')
  assert.equal(await words.inputValue(),'第二局你好')

  // Keep a missed question in its episode across a cold start. It may be
  // retried deliberately but must never be joined to a fresh utterance.
  const missed='天台上有几个人？',next='刚才是谁来了'
  await episode('roof',8)
  await p.evaluate(()=>{Pocket.askVideo=()=>{}})
  await words.fill(missed)
  await click('#ask button[type=submit]')
  await send('error',{text:'回复等太久了，原话留着了。'})
  assert.equal(await words.inputValue(),missed)
  await p.reload()
  await episode('sun',9)
  assert.equal(await words.inputValue(),'挂在哪棵树')
  await episode('roof',10)
  assert.equal(await words.inputValue(),missed)
  await p.evaluate(()=>{Pocket.mic=()=>{};Pocket.askVideo=(...args)=>{window.sent=args}})
  await click('#mic')
  await send('listening')
  await send('partial',{text:next})
  await send('draft',{text:next})
  assert.equal(await words.inputValue(),next)
  await click('#ask button[type=submit]')
  assert.deepEqual(await p.evaluate(()=>window.sent),['一起追番',next,false,'roof',10])
  assert.deepEqual(errors,[])
  console.log('PASS '+size.width+'x'+size.height+' preview, runs, stale receipt, notebook, deletion, title, IME switch, episode drafts, restart and expiry')
  await p.close()
}
;(async()=>{
 const b=await chromium.launch()
 try{for(const size of viewport)await check(b,size)}
 finally{await b.close()}
})().catch(e=>{console.error(e);process.exitCode=1})
