// Exercise the Android page with synthetic playback-head callbacks. No device or server.
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict')
const {execFileSync}=require('node:child_process')
const {chromium}=require(process.env.PW||'playwright')
const root=path.resolve(__dirname,'../..')
const app=execFileSync(process.env.PYTHON||'python',['-B','-c',
  'import assets,sys;sys.stdout.buffer.write(assets.pocket((assets.UI/"index.html").read_text("utf8"),True).encode("utf8"))'],
  {cwd:path.join(root,'android')})
const keys=['pinyin','compose','keys'].map(k=>fs.readFileSync(path.join(root,'android/pinyin',k+'.js'),'utf8')).join('\n')

async function measure({first,gap,calibrate,silent,intro,tail=10,mark,late,dash}){
  interrupt();fill('')
  ask('外面在响什么？')
  const send=(type,fields={})=>whaleReceive({type,rid,...fields})
  const line=(intro?'似乎是雨声，咱们听一听':'看上去是雨声')+(dash?'——':'，')+'居然是爆米花？！'
  const reply=silent||{line,mood:'思考',cue:2,beats:[{at:line.indexOf('居然'),mood:'惊讶'}]}
  send('reply',{...reply,intensity:2})
  if(!speaking)throw Error('rejected test reply')
  const track=silent?'0000000':(intro||'1'.repeat(first))+'0'.repeat(gap)+'1'.repeat(tail)
  send('pcm',{track:calibrate===undefined?track:''})
  const start=performance.now(),now=()=>Math.round(performance.now()-start)
  const second=silent?null:mark??((intro?.length||first)+gap)*80
  const cut=line.indexOf('居然')
  if(dash){
    if(performanceScore.voiceCut(last.score,line,104)!==cut)throw Error('missing paired dash voice cut')
    if(speechTimes({line,track})(cut)!==second)throw Error('wrong dash breath')
  }
  if(mark){
    const before=stageAct.timeFor(cut)
    send('voiceTurn',{rid:rid-1,text:cut+'|577'})
    send('voiceTurn',{text:(cut+1)+'|711'})
    send('voiceTurn',{text:cut+'|7x'})
    send('voiceTurn',{text:cut+'|99999'})
    if(stageAct.timeFor(cut)!==before)throw Error('accepted stale or malformed mark')
    send('voiceTurn',{text:cut+'|'+mark})
    send('voiceTurn',{text:cut+'|730'})
  }
  const seen=new Set()
  let change,previous,aligned=false,expired=false,played=false
  function sample(){
    const pose=portrait.dataset.gesture||portrait.dataset.pose
    seen.add(pose)
    if(speaking&&pose==='惊讶'&&change==null)change=now()
  }
  while(now()<track.length*80){
    const t=now()
    if(calibrate!=null&&!aligned&&t>=calibrate){
      send('cadence',{text:t+'|'+track})
      aligned=true
    }
    const shape=track[Math.floor(t/80)]==='1'?'2':'0'
    if(shape!==previous)send('mouth',{shape})
    if(mark&&stageAct.timeFor(cut)!==mark/1000)throw Error('lost measured turn')
    previous=shape
    sample()
    if(late&&t>240&&(!expired||change!=null&&!played)){
      const before=stageAct.timeFor(cut)
      send('voiceTurn',{text:cut+'|'+(expired?t+290:100)})
      if(stageAct.timeFor(cut)!==before)throw Error('a late mark moved the clock')
      played=expired;expired=true
    }
    await new Promise(r=>setTimeout(r,20))
  }
  send('end')
  if(mark)send('voiceTurn',{text:cut+'|1550'})
  sample()
  await new Promise(r=>setTimeout(r,280))
  sample()
  return {poses:[...seen],closed:portrait.dataset.mouth==='0'&&!speaking,
    lag:silent||change==null?null:change-second}
}

async function run(){
  const browser=await chromium.launch()
  const origin='https://appassets.androidplatform.net/assets/',errors=[]
  const rows=[
    {name:'known',first:22,gap:6,late:true},
    {name:'early',first:22,gap:6,calibrate:390},
    {name:'late',first:22,gap:6,calibrate:1700},
    {name:'edges only',first:22,gap:6,calibrate:null},
    {name:'brisk',first:5,gap:3,calibrate:1170},
    {name:'long pause',first:8,gap:17,calibrate:390},
    {name:'silent cheer',silent:{line:'太棒了，咱们赢了！',mood:'开心',cue:6}},
    {name:'silent surprise',silent:{line:'啊？！怎么又回来了？',mood:'惊讶',cue:7}},
    {name:'silent comfort',silent:{line:'别着急，我在这儿呢。',mood:'关心',cue:5}},
    {name:'first breath has no turn',intro:'111111111100001111111111',gap:5,calibrate:null},
    {name:'paired dash after comma',intro:'111111111100001111111111',gap:5,dash:true},
    // The only visible dip in the coarse envelope belongs to an earlier
    // syllable. A later native turn can arrive before the sentence is ready.
    {name:'measured turn',first:8,gap:2,tail:11,mark:1230},
    {name:'measured during stream',first:10,gap:1,tail:13,mark:1220,calibrate:510},
    {name:'measured before late cadence',first:8,gap:1,tail:14,mark:990,calibrate:1410},
    // No pause, no final track. Only bound the fallback, since there is no observable onset.
    {name:'continuous',first:14,gap:0,tail:16,calibrate:null}
  ]
  try{
    const outfits=['base','echo','sakura','fox']
    await Promise.all(outfits.map(async(skin,lane)=>{
      const page=await browser.newPage({offline:true,viewport:lane?{width:640,height:480}:{width:480,height:360}})
      page.on('pageerror',e=>errors.push(e.message))
      await page.route('**/*',route=>{
        const url=route.request().url()
        if(!url.startsWith(origin))return route.abort()
        const f=url.slice(origin.length).split('?')[0]
        if(f==='pocket.html')return route.fulfill({contentType:'text/html; charset=utf-8',body:app})
        if(f==='pinyin.js')return route.fulfill({contentType:'application/javascript',body:keys})
        if(f==='airi.js')return route.fulfill({path:path.join(root,'android/airi',f)})
        if(!/^[a-z0-9_/-]+\.(css|js|webp)$/.test(f))return route.abort()
        return route.fulfill({path:path.join(root,'duo',f)})
      })
      await page.addInitScript(()=>{window.Pocket={readerState:()=>3,currentVoice:()=>104,currentVolume:()=>55,
        sessions:()=>'[]',projected(){},sessionReady(){},ask(){},speak(){},speakTurn(){},cancel(){}}})
      await page.goto(origin+'pocket.html?outfit='+skin)
      assert.equal(await page.getAttribute('#portrait','data-skin'),skin)
      await page.evaluate(()=>mute.setAttribute('aria-pressed','false'))
      for(let i=lane;i<rows.length;i+=outfits.length){
        const c=rows[i], result=await page.evaluate(measure,c)
        console.log(skin,c.name,result)
        if(!result.closed)errors.push(c.name+' did not close')
        if(c.silent){
          if(result.poses.join()!=='倾听')errors.push(c.name+' acted without an onset')
        }else if(result.lag==null||result.lag< (c.mark?-80:-230)||result.lag>(c.mark?110:c.gap===0?950:230)||!result.poses.includes('思考'))
          errors.push(c.name+' mistimed face')
      }
    }))
  }finally{await browser.close()}
  assert.deepEqual(errors,[])
}
run().catch(e=>{console.error(e);process.exitCode=1})
