const path=require('node:path'),fs=require('node:fs'),assert=require('node:assert/strict')
const {pageFor,chromium}=require('../performance.cjs')
const out=path.resolve(process.env.WATCH_TEST_OUT||'build/watch-test')
fs.mkdirSync(out,{recursive:true})
// A source change can stop native recognition without any final packet.
// A seek can leave both recognizers running. Neither may send the old question.
async function dictation(browser){
 const errors=[],p=await pageFor(browser,'base',480,errors)
 const check=opts=>p.evaluate(({event,typed='',partial='',quick=true,opening=false})=>{
   const sent=[]
   Object.assign(window.Pocket,{mic(){},quickMic(){},ask(title,text){sent.push(text)}})
   const media=delta=>whaleReceive({type:'media',state:{group:'一起看视频',name:'纸船入水',playing:true,ms:53000,...delta}})
   media({})
   document.querySelector(quick?'[data-end=quick]':'[data-end=auto]').click()
   fill(typed);mic.click()
   const id=rid
   const packet=(type,text)=>whaleReceive({type,text,rid:id})
   if(opening){packet('paused','permission');packet('resumed')}
   else{
     packet('listening')
     if(partial)packet('partial',partial)
     packet('recognizing')
   }
   if(event==='pause'){media({playing:false});media({playing:true})}
   else if(event==='background'){packet('paused');whaleReceive({type:'resumed'})}
   else if(event==='source'||event==='seek'){
     whaleReceive({type:'mediaChange',seek:event==='seek'})
     media(event==='seek'?{ms:160000}:{name:'列车进站',ms:800})
   }
   const released=!words.readOnly&&!mic.disabled&&!el('extra').disabled&&el('recording').hidden
   const draft=words.value
   if(opening)packet('listening')
   packet('candidate','纸船是谁叠的');packet('draft','纸船是谁叠的')
   const result={released,draft,sent,after:words.value}
   interrupt();fill('')
   return result
 },opts)
 try{
   for(const opts of [
     {event:'source',partial:'纸船是谁叠的'},
     {event:'source',typed:'原先的草稿',opening:true},
     {event:'seek',partial:'纸船是谁叠的'},
     {event:'seek',typed:'我想问',partial:'纸船是谁叠的',quick:false},
     {event:'background',partial:'纸船是谁叠的'}
   ]){
     const draft=[opts.typed,opts.partial].filter(Boolean).join(' ')
     assert.deepEqual(await check(opts),{released:true,draft,sent:[],after:draft},JSON.stringify(opts))
   }
   // Ordinary play/pause and the Android microphone prompt do not change the scene.
   for(const opts of [{event:'pause',partial:'纸船是谁叠的'},{event:'permission',opening:true}])
     assert.deepEqual((await check(opts)).sent,['纸船是谁叠的'])
   assert.deepEqual(errors,[])
 }finally{await p.close()}
}
;(async()=>{
 const browser=await chromium.launch()
 try{
 await dictation(browser)
 for(const width of [480,640,960]){
  const errors=[],p=await pageFor(browser,'base',width,errors)
  p.setDefaultTimeout(3600)
  const shot=async k=>{await p.waitForTimeout(380);return p.screenshot({path:path.join(out,k+width+'.png')})}
  await p.evaluate(()=>{
   whaleReceive({type:'watch',on:false})
   window.calls=[]
   const media=delta=>whaleReceive({type:'media',state:{...film,...delta}})
   Object.assign(window.Pocket,{
    validMovie(s){return /^ep[0-9]+$/.test(s)},
    watch(on){calls.push(['share',on]);whaleReceive({type:'watch',on})},
    videoControl(op,v){
     calls.push([op,v]);media(op==='public'?{publicData:!!v}:op==='shift'?{ms:film.ms+v*1000}:{rate:v})
    },
    alignVideo(...args){calls.push(['align',...args]);media({ms:args[1],publicData:args[2]})},
    joinVideo(...a){calls.push(a);whaleReceive({type:'media',state:{group:'一起追番',name:'回信的那天',playing:true,manual:a[2]>=0,shelf:a[0],ms:a[2],publicData:a[3],pulse:true}})},
    changeGame(n){calls.push(n)},pauseVideoClock(){calls.push('toggle');media({playing:!film.playing})},playerSettings(){calls.push('settings')},
    ask(...args){calls.push(args)}
   })
  })
  const original=await p.textContent('#title')
  await p.click('#extra');await shot('menu')
  await p.click('#watchTogether');await shot('panel')
  await p.click('[data-shelf="series"]')
  await p.fill('#movieTime','02:99');await p.click('#joinFilm')
  assert.equal(await p.evaluate(()=>calls.length),0)
  assert.equal(await p.isVisible('#filmHelp'),true)
  await p.fill('#movieTime','12:45');await p.fill('#movieLink','https://b23.tv/short')
  await p.click('#joinFilm')
  assert.match(await p.textContent('#filmHelp'),/短链/)
  await p.fill('#movieLink','ep1000')
  await p.check('#audience')
  await p.click('#filmInfo')
  assert.equal(await p.isVisible('#approveFilm'),false)
  await p.click('#backFilm')
  await p.click('#syncPlayer')
  assert.equal(await p.evaluate(()=>calls.length),0)
  await p.click('#approveFilm')
  assert.equal(await p.inputValue('#movieLink'),'ep1000')
  assert.deepEqual(await p.evaluate(()=>calls),['settings'])
  await p.press('#movieLink','Enter')
  assert.equal(await p.evaluate(()=>document.activeElement.id),'movieTime')
  await p.press('#movieTime','Enter')
  assert.deepEqual(await p.evaluate(()=>calls.at(-1)),['series','ep1000',765000,true])
  assert.equal(await p.textContent('#title'),'一起追番')
  await p.waitForTimeout(350);await shot('playing')
  await p.click('#watch');await shot('linked');await p.click('#toggleFilm')
  assert.equal(await p.textContent('#toggleFilm'),'继续计时')
  await p.click('[data-shift="-5"]');await p.click('#rateFilm')
  assert.match(await p.textContent('#filmClock'),/12:40/)
  await p.click('[data-shift="5"]')
  await p.uncheck('#audience')
  assert.deepEqual(await p.evaluate(()=>calls.slice(-5)),['toggle',['shift',-5],['rate',125],['shift',5],['public',0]])
  await p.click('#editFilm')
  assert.equal(await p.getAttribute('[data-shelf="series"]','aria-pressed'),'true')
  await p.fill('#movieTime','1：03：20')
  await p.evaluate(()=>whaleReceive({type:'media',state:{...film,name:'长标题'.repeat(30)}}))
  await p.check('#audience');await shot('calibrate')
  await p.click('#joinFilm')
  assert.deepEqual(await p.evaluate(()=>calls.at(-1)),['align','series',3800000,true])
  assert.match(await p.textContent('#filmClock'),/1:03:20/)
  assert.equal(await p.textContent('#rateFilm'),'1.25×')
  await p.click('#shareFilm');await shot('consent')
  await p.click('#backFilm')
  assert.equal(await p.evaluate(()=>calls.some(c=>c[0]==='share')),false)
  await p.click('#shareFilm');await p.click('#approveFilm')
  await p.click('#watch');await p.click('#shareFilm')
  assert.deepEqual(await p.evaluate(()=>calls.slice(-2)),[['share',true],['share',false]])
  await p.click('#editFilm');await p.click('#followFilm')
  assert.deepEqual(await p.evaluate(()=>calls.at(-1)),['series','',-1,true])
  await p.click('#watch')
  assert.equal(await p.isVisible('#filmTransport'),false)
  await p.click('#returnGame')
  assert.equal(await p.textContent('#title'),original)
  assert.equal(await p.evaluate(()=>calls.at(-1)),original)
  await p.evaluate(()=>{whaleReceive({type:'media',state:{group:'一起看视频',name:'做晚饭',playing:true,ms:29000}});ask('她为什么把锅拿走了？')})
  assert.equal((await p.evaluate(()=>calls.at(-1)))[0],'一起看视频')
  await p.evaluate(()=>whaleReceive({type:'reply',line:'她是怕厨房炸了吧。',mood:'吐槽'}))
  await p.evaluate(()=>whaleReceive({type:'mediaChange',seek:true}))
  assert.equal(await p.evaluate(()=>speaking),false)
  assert.equal(await p.textContent('#choice'),'聊两句')
  assert.doesNotMatch(await p.textContent('#talk'),/厨房/)
  await p.evaluate(()=>{ask('她会怎么办？');whaleReceive({type:'reply',line:'她应该会搬走。',mood:'思考'});whaleReceive({type:'end'})})
  assert.match(await p.textContent('#choice'),/再/)
  await p.evaluate(()=>whaleReceive({type:'mediaChange'}))
  assert.doesNotMatch(await p.textContent('#talk'),/搬走/)
  assert.equal(await p.textContent('#choice'),'聊两句')
  await p.evaluate(()=>{ask('他看了谁一眼？'); whaleReceive({type:'mediaChange',seek:true})})
  assert.equal(await p.evaluate(()=>words.value),'他看了谁一眼？')
  await p.evaluate(()=>{ask('换集前的问题'); whaleReceive({type:'mediaChange'})})
  assert.equal(await p.evaluate(()=>waiting),false)
  assert.equal(await p.evaluate(()=>speaking),false)
  assert.deepEqual(errors,[])
  await p.close();console.log('PASS',width)
 }
 }finally{await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1})
