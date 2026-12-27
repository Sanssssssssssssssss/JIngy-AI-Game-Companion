const path=require('node:path'),fs=require('node:fs'),assert=require('node:assert/strict')
const {pageFor,chromium}=require('../performance.cjs')
const out=path.resolve(process.env.WATCH_TEST_OUT||'build/watch-test')
fs.mkdirSync(out,{recursive:true})
;(async()=>{
 const browser=await chromium.launch()
 try{
 for(const width of [480,640,960]){
  const errors=[],p=await pageFor(browser,'base',width,errors)
  p.setDefaultTimeout(3600)
  const shot=async k=>{await p.waitForTimeout(380);return p.screenshot({path:path.join(out,k+width+'.png')})}
  await p.evaluate(()=>{
   whaleReceive({type:'watch',on:false})
   window.calls=[]
   Object.assign(window.Pocket,{
    joinVideo(...a){calls.push(a);whaleReceive({type:'media',state:{group:'一起追番',name:'回信的那天',playing:true,manual:true,ms:a[2],publicData:a[3],pulse:true}})},
    changeGame(n){calls.push(n)},pauseVideoClock(){calls.push('toggle')},playerSettings(){calls.push('settings')},
    ask(...args){calls.push(args)}
   })
  })
  const original=await p.textContent('#title')
  await p.click('#extra');await shot('menu')
  await p.click('#watchTogether');await shot('panel')
  await p.click('[data-shelf="series"]')
  await p.fill('#movieTime','02:99');await p.click('#joinFilm')
  assert.equal(await p.evaluate(()=>calls.length),0)
  await p.fill('#movieTime','12:45');await p.fill('#movieLink','ep1000')
  await p.check('#audience')
  await p.click('#joinFilm')
  assert.deepEqual(await p.evaluate(()=>calls[0]),['series','ep1000',765000,true])
  assert.equal(await p.textContent('#title'),'一起追番')
  await p.waitForTimeout(350);await shot('playing')
  await p.click('#watch');await shot('linked');await p.click('#toggleFilm')
  await p.click('#returnGame')
  assert.equal(await p.textContent('#title'),original)
  assert.deepEqual(await p.evaluate(()=>calls.slice(-2)),['toggle',original])
  await p.evaluate(()=>{whaleReceive({type:'media',state:{group:'一起看视频',name:'做晚饭',playing:true,ms:29000}});ask('她为什么把锅拿走了？')})
  assert.equal((await p.evaluate(()=>calls.at(-1)))[0],'一起看视频')
  await p.evaluate(()=>whaleReceive({type:'reply',line:'她是怕厨房炸了吧。',mood:'吐槽'}))
  await p.evaluate(()=>whaleReceive({type:'mediaChange',seek:true}))
  assert.equal(await p.evaluate(()=>speaking),false)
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