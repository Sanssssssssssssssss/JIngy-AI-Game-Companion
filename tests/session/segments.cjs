// Run against the generated Android WebView assets, with only Pocket mocked.
const fs = require('node:fs'), path = require('node:path')
const assert = require('node:assert/strict')
const { chromium } = require(process.env.PW || 'playwright')
const base = 'https://appassets.androidplatform.net/assets/'
const folder = path.resolve(process.argv[2] || 'build/session/assets')
const viewport = [{width:480,height:360},{width:640,height:480},{width:640,height:396}]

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
  })
  await p.goto(base+'pocket.html')
  const click=s=>p.locator(s).first().click()
  const words=p.locator('#words')
  const game=async n=>{await click('#game');await p.locator('#gameList button').filter({hasText:n}).click()}
  const resume=async()=>{await click('#game');await click('#recordList .primary:visible')}
  await words.fill('第一段的草稿')
  await click('#game')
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
  assert.deepEqual(errors,[])
  console.log('PASS '+size.width+'x'+size.height+' preview, active draft, stale receipt, game isolation, notebook, deletion, new title')
  await p.close()
}
;(async()=>{
 const b=await chromium.launch()
 try{for(const size of viewport)await check(b,size)}
 finally{await b.close()}
})().catch(e=>{console.error(e);process.exitCode=1})
