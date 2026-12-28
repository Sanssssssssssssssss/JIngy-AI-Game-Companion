// Optional browser check. Run with Playwright and its Chromium installed.
const assert = require('node:assert/strict')
const path = require('node:path')
const { pathToFileURL } = require('node:url')
const { chromium } = require(process.env.PW || 'playwright')
const stage = pathToFileURL(path.resolve(__dirname, '../duo/index.html')).href
const outfits = ['base','sakura','echo','fox']

async function wardrobe(page) {
  await page.goto(stage+'?panel=looks')
  const looks=page.locator('#looks button')
  assert.deepEqual(await looks.evaluateAll(nodes=>nodes.map(n=>n.dataset.skin)),outfits)
  assert(await looks.evaluateAll(nodes=>nodes.every(n=>{
    const r=n.getBoundingClientRect()
    return r.top===nodes[0].getBoundingClientRect().top&&r.bottom<=innerHeight&&
      r.left>=0&&r.right<=innerWidth&&r.width>=44&&n.scrollWidth<=n.clientWidth
  })))
  await page.getByRole('button',{name:'白狐夜'}).click()
  assert.equal(await page.getAttribute('#portrait','data-skin'),'fox')
  const accessory=()=>page.locator('#littleWhale :is(.frill,.sakuraPin,.earphones,.foxMask):visible')
    .evaluateAll(nodes=>nodes.map(n=>n.getAttribute('class')))
  assert.deepEqual(await accessory(),['foxMask'])
  // A shared scene can temporarily override a choice without saving it.
  await page.goto(stage+'?outfit=echo')
  assert.equal(await page.getAttribute('#portrait','data-skin'),'echo')
  assert.deepEqual(await accessory(),['earphones'])
  await page.goto(stage)
  assert.equal(await page.getAttribute('#portrait','data-skin'),'fox')
  await page.click('#wardrobe')
  assert.deepEqual(await page.locator('#looks [aria-pressed=true]').allTextContents(),['白狐夜'])
  await page.click('#looks [data-skin=base]')
  assert.deepEqual(await accessory(),['frill'])
  await page.goto(new URL('blink.html?outfit=fox#5',stage).href)
  assert.equal(await page.inputValue('#skin'),'fox')
  await page.waitForFunction(()=>takes.get(portrait)?.ready)
}

async function check(page, outfit) {
  await page.goto(stage + '?outfit=' + outfit + '#11')
  assert.equal(await page.getAttribute('#stage', 'data-beat'), 'wait')
  const active = () => page.evaluate(() => [...document.querySelectorAll('#touch .decal')]
    .filter(node => +getComputedStyle(node).opacity > .1).map(node => node.id))
  await page.click('#play')
  await page.waitForFunction(() => +getComputedStyle(el('startle')).opacity > .7 && takes.get(portrait)?.ready)
  assert.deepEqual(await active(), ['startle'])
  assert.equal(await page.getAttribute('#portrait', 'data-skin'), outfit)
  assert.equal(await page.getAttribute('#portrait', 'data-pose'), '惊讶')
  assert.equal(await page.locator('#portrait .doodle').count(), 0)
  assert(await page.evaluate(() => {
    const fx=el('startle').getBoundingClientRect(), face=portrait.getBoundingClientRect()
    return fx.right < face.right && fx.left > face.left + face.width*.62 &&
      fx.top > 0 && fx.bottom < face.top + face.height*.38 &&
      document.documentElement.scrollWidth <= innerWidth
  }))
  await page.click('#next')
  assert.deepEqual(await active(), [])
  // Drive the live path with 80ms samples. The last word follows a real gap.
  await page.click('#play')
  await page.click('#play')
  await page.evaluate(() => {
    const m={line:'钥匙找着了……门呢？！',mood:'惊讶',live:true,track:'0133222322233210000233320000000'}
    direct('idle')
    direct('speak',m)
    audio.paused=false
    stageAct.play(m)
    stageAct.mouth(2)
  })
  await page.waitForTimeout(1130)
  assert.notEqual(await page.getAttribute('#portrait','data-pose'), '惊讶')
  assert.deepEqual(await active(), [])
  await page.waitForFunction(() => +getComputedStyle(el('startle')).opacity > .5, null, {timeout:1200})
  assert.equal(await page.getAttribute('#portrait','data-pose'), '惊讶')
  await page.evaluate(() => direct('idle'))
  assert.deepEqual(await active(), [])
  assert.equal(await page.getAttribute('#portrait','data-mouth'), '0')
  assert.equal(await page.getAttribute('#portrait','data-pose'), '倾听')
  // A wordless glance cannot take over the caption or a player's next turn.
  const before=await page.locator('#talk').innerText()
  await page.evaluate(()=>{
    el('watch').setAttribute('aria-pressed','true')
    stageAct.glance('surprise')
  })
  await page.waitForFunction(()=>+getComputedStyle(el('startle')).opacity>.5)
  assert.equal(await page.locator('#talk').innerText(),before)
  await page.evaluate(()=>direct('mic'))
  assert.deepEqual(await active(),[])
  assert.equal(await page.getAttribute('#portrait','data-pose'),'倾听')
}

async function run() {
  const browser = await chromium.launch()
  try {
    const errors=[]
    for(const width of [480,640]){
      const page=await browser.newPage({viewport:{width,height:width*3/4}})
      page.on('pageerror',error=>errors.push(error.message))
      page.setDefaultTimeout(4000)
      await wardrobe(page)
      for(const outfit of outfits)await check(page,outfit)
      const poses=await page.evaluate(()=>[
        delivery('我陪你。','惊讶','我好累'),delivery('过了吗？','开心'),
        stageAct.plan({line:'啊？！',mood:'惊讶',reading:true}),
        stageAct.plan({line:'啊？！',mood:'惊讶',via:'guide'})
      ].map(p=>p.final))
      assert.deepEqual(poses,['关心','思考','讲解','讲解'])
      await page.goto(stage+'?outfit=base&room=bay#14')
      await page.click('#play')
      assert.equal(await page.getAttribute('#portrait','data-pose'),'思考')
      assert.deepEqual(await page.evaluate(()=>el('whiteFlag').getAnimations().length),0)
      await page.waitForFunction(()=>+getComputedStyle(el('whiteFlag')).opacity>.45)
      assert.equal(await page.getAttribute('#portrait','data-pose'),'吐槽')
      await page.click('#next')
      assert.equal(await page.evaluate(()=>el('whiteFlag').getAnimations({subtree:true}).length),0)
      assert(await page.evaluate(()=>!concession('要是我认栽呢？')&&!concession('我不认输。')))
      // Check actual gallery links, including same-document navigation.
      for(const [n,id,focus] of [[16,'fan'],[17,'nest','care'],[18,'glimmer','recall']]){
        await page.goto(stage+'#'+n)
        await page.waitForFunction(n=>el('title').textContent.startsWith(n+'/'),n)
        if(focus)assert.equal(await page.getAttribute('#touch','data-focus'),focus)
        await page.click('#play')
        await page.waitForFunction(id=>+getComputedStyle(el(id)).opacity>.45,id)
        assert.equal(await page.evaluate(()=>+getComputedStyle(el('shower')).opacity),0)
        if(n===17){
          await page.waitForFunction(()=>el('stage').dataset.beat==='rest')
        }
        await page.click('#next')
        assert.equal(await page.evaluate(id=>el(id).getAnimations({subtree:true}).length,id),0)
      }
      // Real gallery questions can veto the suggested mood. Check the
      // visible final drawing, including removal on the next scene.
      await page.goto(stage+'?outfit=fox#19')
      for(let i=0;i<6;i++){
        await page.click('#play')
        await page.waitForFunction(id=>portrait.dataset.gesture===id&&
          el('gesture').checkVisibility({visibilityProperty:true})&&portrait.dataset.mouth==='0','comic-'+i)
        await page.click('#next')
        assert.equal(await page.getAttribute('#portrait','data-gesture'),null)
      }
      await page.emulateMedia({reducedMotion:'reduce'})
      await page.goto(stage+'#11')
      assert.equal(await page.getAttribute('#portrait','data-pose'),'惊讶')
      assert.equal(await page.evaluate(()=>el('startle').getAnimations({subtree:true}).length),0)
      await page.close()
      console.log('Pass',width,outfits.length,'outfits, wardrobe, reveal, interruption, rest and reduced motion')
    }
    assert.deepEqual(errors,[])
  } finally {
    await browser.close()
  }
}
run().catch(e=>{console.error(e);process.exitCode=1})
