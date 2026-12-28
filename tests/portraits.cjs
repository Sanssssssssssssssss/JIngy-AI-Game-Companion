// A valid mouth position alone does not prove that a face was visible.
const assert = require('node:assert/strict')
const {chromium,pageFor}=require('./performance.cjs')

async function verify(page,skin){
  await page.waitForFunction(()=>takes.get(portrait)?.ready)
  const count=await page.evaluate(skin=>{
    let count=0
    // A cut to a smile used to briefly show just the mouth, before a CSS
    // request completed. Read the actual opaque ink before yielding a frame.
    for(const tag of ['讲解','开心','倾听','吐槽','开心','关心','思考','倾听']){
      showPose(skin,tag)
      const canvas=portrait.querySelector('canvas')
      if(!canvas||!canvas.checkVisibility({visibilityProperty:true}))throw Error(skin+' '+tag+' missing drawing')
      const ink=canvas.getContext('2d').getImageData(195,122,100,120).data
      let opaque=0
      for(let i=3;i<ink.length;i+=4)if(ink[i]>192)opaque++
      if(opaque<9000)throw Error(skin+' '+tag+' missing face')
      count++
    }
    return count
  },skin)
  assert.equal(count,8)
}

async function lateImage(page){
  let release,started
  const delayed=new Promise(r=>release=r)
  const requested=new Promise(r=>started=r)
  await page.route('**/portraits/fox.webp',async route=>{
    started()
    await delayed
    await route.fallback()
  })
  const position=await page.evaluate(()=>{
    const before=portrait.style.transform
    showPose('fox','讲解')
    return before
  })
  try{
    await requested
    assert.equal(await page.evaluate(()=>portrait.style.transform),position)
    const prev=await page.evaluate(()=>{
      const current=portrait.querySelector('canvas')
      window.pending=takes.get(portrait).loaded
      const old=current.dataset.sheet
      const hidden=!portrait.querySelector('.lip').checkVisibility({visibilityProperty:true})
      showPose('base','惊讶')
      return {old,hidden}
    })
    assert.deepEqual(prev,{old:'base.webp',hidden:true})
  }finally{release()}
  await page.evaluate(async()=>{await window.pending;await takes.get(portrait).loaded})
  assert.equal(await page.locator('#portrait canvas').getAttribute('data-sheet'),'extra.webp')
  await page.unroute('**/portraits/fox.webp')
  let tries=0
  await page.route('**/portraits/echo.webp',route=>++tries===1?route.abort():route.fallback())
  await page.evaluate(async()=>{
    showPose('echo','开心')
    portrait.dataset.mouth='3'
  })
  await page.waitForFunction(()=>portrait.querySelector('canvas')?.dataset.sheet==='echo.webp'
      &&getComputedStyle(portrait.querySelector('.lip')).display!=='none',null,{timeout:4000})
  assert.equal(tries,2)
}

async function run(){
  const browser=await chromium.launch({headless:true}),errors=[]
  try{
    for(const skin of ['base','fox','sakura','echo']){
      const page=await pageFor(browser,skin,640,errors)
      await verify(page,skin)
      if(skin==='base')await lateImage(page)
      await page.close()
    }
    assert.deepEqual(errors,[])
    console.log('PASS 32 immediate cuts, a late outfit change and a failed first request')
  }finally{await browser.close()}
}
run().catch(error=>{console.error(error);process.exitCode=1})
