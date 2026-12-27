// Measure actually visible cues in the Android page. No device, network or game data.
const fs=require('node:fs'),path=require('node:path'),{execFileSync}=require('node:child_process')
const {chromium}=require(process.env.PW || 'playwright')
const {values:args}=require('node:util').parseArgs({options:{
  output:{type:'string'},assets:{type:'string'},turns:{type:'string'},screens:{type:'string'}
}})
const root=path.join(__dirname,'..'),origin='https://appassets.androidplatform.net/assets/'
const app=args.assets?null:execFileSync(process.env.PYTHON||'python',
  ['-B','-c','import assets,sys; sys.stdout.buffer.write(assets.pocket((assets.UI/"index.html").read_text("utf-8"),True).encode("utf-8"))'],
  {cwd:path.join(root,'android')})
const fixtures=[]
function group(kind,rows){
  rows.forEach((row,i)=>fixtures.push({id:kind+'-'+(i+1),kind,...row}))
}
group('wait',[
  {question:'猜猜下一个是什么？',want:'think swimmer',ms:4800},
  {question:'今天手好酸，我好累。',want:'hug 关心',ms:3050},
  {question:'赢了！你看到了没？',want:'joy 开心',ms:3050},
  {question:'我们过关了！小鲸看到没有？',want:'joy 开心'},
  {question:'通关了。你刚才看见了吗？',want:'joy 开心'},
  {question:'帮我读一下这句。',want:'pages'},
  {question:'上回的小名还记得吗？',want:'memory'},
  {question:'看一下上屏。',want:'finder peek',ms:1850},
  {question:'我说的是蓝门，改成蓝门。',want:'rubber memory',ms:1750},
  {question:'我们走哪条小路？',want:'bearings'},
  {question:'刚看见那个宝箱没？',want:'loot'},
  {question:'画面里「等我回来」，是谁说的？',want:'keepsake memory',ms:1750},
  {question:'从头捋一捋这段剧情。',want:'paperVoyage pages',ms:1750}
])
for(const [kind,lines] of Object.entries({
  cheer:['好耶，加油！','冲呀！','稳住，别松手！'],
  guide:['宝箱就在那儿。','往左走。','我记下了，接着看。'],
  reading:['我赢了！','我陪你。','白旗？我认栽。'],
  guard:['我没赢，差一点。','还没通关。','要是赢了呢？'],
  reduce:['啊？！','这场赢了！','我认栽。'],
  cancel:['这次我认输。','我陪你。','啊？！又来？'],
  stream:['我懂了。','嗯，是个好主意。','应该是这样吧。']
})){
  group(kind,lines.map((line,i)=>({line,mood:{cheer:'开心',guard:'开心',guide:'讲解',
    cancel:['吐槽','关心','惊讶'][i],reduce:['惊讶','开心','吐槽'][i],
    stream:['讲解','倾听','思考'][i]}[kind]||'开心',
    want:{cheer:'fan',guide:'lensProp 讲解',reading:'讲解',cancel:['whiteFlag','nest','startle'][i],
      stream:['讲解','倾听','思考'][i]}[kind],reading:kind==='reading',via:kind==='guide',
    ms:kind==='cancel'?625:undefined})))
}
group('timing',[
  {line:'钥匙找着了……门呢？！',mood:'惊讶',want:'startle',reveal:1520},
  {line:'你听这声……又是它？！',mood:'惊讶',want:'startle',reveal:1520},
  {line:'这海风只认左脚是吧，刷鞋就刷鞋。',mood:'吐槽',want:'whiteFlag',reveal:1520}
])
group('glance',Object.entries({ask:'question',choice:'fork',tense:'clutch',win:'shower',
  lost:'shade',find:'eureka',surprise:'startle'}).map(([glance,want])=>({glance,want,ms:1890})))
group('mic',['我好累','过关了','怎么办'].map((partial,i)=>({partial,want:'listenMark heard memo checked '+['关心','开心','思考'][i]})))
group('company',['来陪我一会儿吧。','小鲸，陪陪我。','我想让你陪着我。'].map(question=>({question,want:'hug 关心'})))
group('context',['不用陪我一会儿。','陪我一起打游戏吧。','他说要陪着我。'].map(question=>({question})))
group('memory',[
  {question:'咱那把扳手的小名叫什么来着？',line:'月饼啊，我刚起的，你忘了？'},
  {question:'那个队名还记得吗？',line:'海盐卷，是你起的，你忘啦？'},
  {question:'上次那只猫叫什么？',line:'煤球啊，你给取的，还用问？'}
].map(c=>({...c,want:'glimmer',mood:'倾听',ms:2700})))
group('uncertain',[
  {question:'那把锤子叫什么来着？',line:'我忘了，叫芋圆？'},
  {question:'上次那只猫叫什么？',line:'是你起的吧？'},
  {question:'那个队名还记得吗？',line:'好像是你起的，我想不起来了。'}
].map(c=>({...c,mood:'思考'})))
group('rest',[
  {line:'我听你说，你接着说。',mood:'倾听',skin:'sakura',want:'cozy-0'},
  {line:'我给你留着热可可。',mood:'关心',skin:'base',want:'cozy-2'},
  {line:'我都快憋笑憋死了。',mood:'吐槽',skin:'echo',want:'play-3'}
])
group('prop',[
  ['lastHeart','开心','一滴血反杀！'],['puzzlePair','讲解','两条线索对上了。'],
  ['teamBells','开心','一言为定。'],['finParfait','吐槽','布丁归我。'],
  ['windStep','思考','快跑！'],['nest','关心','我陪你。'],['saveDisk','讲解','存档在这儿。'],
  ['treasure','倾听','宝箱出现了。'],['compass','讲解','往左就是家。'],
  ['flutter','吐槽','脸红了啊。'],['vinyl','倾听','唱片还在转。'],['tickets','开心','车票在我这儿。'],
  ['finMedal','开心','奖颁给你。'],['tangle','吐槽','离谱。'],['glimmer','吐槽','你猜。'],
  ['bead','吐槽','我才没心虚。'],['tea','关心','喝口水。'],['cheeks','倾听','好看。'],['charm','开心','汽水归我。']
].map(([want,mood,line])=>({want,mood,line})))
group('idle',[{skin:'base'},{skin:'sakura',watch:true},{skin:'echo',watch:true}])
group('waiting',[
  {question:'你觉得他会来吗？',ms:9250,want:'think swimmer'},
  {question:'等一下，她会选夏天吗？',ms:9000,want:'think swimmer'},
  {question:'一起听听前奏吧。',ms:9450,want:'think swimmer'}
])
// Match the two sides of each exchange. A coincidental noun or question
// mark alone should not turn into an act. Each pair gets three controls.
function pairs(kind,mood,want,yes,no){
  const rows=[...yes,...no].map(([question,line],i)=>({
    question,line,mood,auto:!question,ms:2000,
    want:i<yes.length?want:'',avoid:i<yes.length?'':want.split(' ').at(-1)
  }))
  group(kind,rows)
}
pairs('nickname','开心','charm',[
  ['外号叫白浪，记下哈。','好，白浪。'],['队名叫海星，帮我记住。','海星队出发！'],['以后叫松果，记好。','记住了，松果。']
],[
  ['不要叫月亮，记下。','好，不叫月亮。'],['队名叫海星，记下。','那就月亮。'],['它叫小鸟吗？','是小鸟。']
])
pairs('recall','开心','glimmer',[
  ['咱的队名还记得吗？','白浪，哪能忘。'],['上回的代号是啥？','松子，记着呢。'],['还记得那个绰号吗？','海星嘛，忘不掉。']
],[
  ['咱的队名还记得吗？','我忘了。'],['上次的代号？','我记得好像是海星。'],['你在想谁？','海星，忘不了。']
])
pairs('stuck','倾听','关心 nest',[
  ['又卡住了，别告诉我答案。','嗯，陪着。'],['我打不过，先不提示。','我陪你。'],['一直卡在这，我自己想。','我在这儿。']
],[
  ['过不去的是他。','要我陪着？'],['又卡住了，怎么打？','你再试试。'],['卡牌怎么用？','先不用它。']
])
pairs('depart','开心','windStep',[
  ['','总算出发啦！'],['','终于能上路了。'],['','咱们起航！']
],[
  ['','要是明天能出发呢？'],['','咱们没出发。'],['','现在出发吗？']
])
pairs('twist','开心','惊讶 startle',[
  ['','居然还有一层？'],['','他竟然答应了！'],['','没想到是个空盒子！']
],[
  ['','他平时居然也挺慢。'],['','如果他竟然答应了呢？'],['','她说“没想到”！']
])
pairs('comparison','吐槽','倾听 吐槽 glimmer',[
  ['','这翅膀比船还宽。'],['','那把刀跟门板似的。'],['','这朵云看着像爆米花。']
],[
  ['','这伤害比上次还高。'],['','现在比刚才多了3点。'],['','这装备跟上件一样。']
])
const replays=args.turns?fs.readFileSync(args.turns,'utf8').trim().split(/\r?\n/).map((raw,i)=>{
  const {line,question,mood,reading,via,track,auto}=JSON.parse(raw)
  if(!line||typeof line!=='string'||line==='安静'||(track&&!/^[0-3]+$/.test(track)))
    throw Error('Expected a spoken turn with optional 80 ms track on line '+(i+1))
  return {id:'replay-'+(i+1),kind:'replay',question,line,mood,reading,via,track,auto}
}):[]

// This runs inside the real page. Send only inputs the host would send.
// The short cases stop early, after the expected effect has had time to paint.
async function drive(c){
  interrupt();fill('');mute.setAttribute('aria-pressed','false')
  const packet=(type,payload={})=>whaleReceive({type,rid,...payload})
  const {kind}=c,wait=ms=>new Promise(resolve=>setTimeout(resolve,ms))
  const inventory=[...document.querySelectorAll('#touch .decal,#charm')]
  const bubbles=['pages','memory','swimmer','bearings','loot','dots','miniHug','miniJoy','miniPeek','miniAsk','miniNap']
    .map(id=>[({miniHug:'hug',miniJoy:'joy',miniPeek:'peek',miniAsk:'think',miniNap:'nap'})[id]||id,document.querySelector('#thought .'+id)])
  const seen={},log=[],errors=[]
  const now=()=>Math.round(performance.now()-start)
  const visible=node=>{
    if(!node||+getComputedStyle(node).opacity<.25||!node.checkVisibility({opacityProperty:true,visibilityProperty:true}))return false
    const box=node.getBoundingClientRect()
    return box.width>1&&box.height>1&&box.right>0&&box.bottom>0&&box.left<innerWidth&&box.top<el('talk').getBoundingClientRect().top
  }
  let state='',maxGap=0,last=0,voice,caption,capture
  const start=performance.now()
  function sample(){
    const ms=now(),props=inventory.filter(visible).map(n=>n.id)
    const cloud=bubbles.filter(([,n])=>visible(n)).map(([id])=>id)
    const body=visible(el('gesture'))?portrait.dataset.gesture:visible(portrait)?portrait.dataset.pose:''
    const mouth=portrait.dataset.mouth
    const cues=[...props,...cloud,body].filter(Boolean)
    if(props.length>1)errors.push('stacked '+props.join('+'))
    if(kind==='glance'&&el('caption').textContent!==caption)errors.push('changed caption')
    if(voice!=null&&['reading','guide','reduce'].includes(kind)&&(props.length||visible(el('gesture'))))errors.push('unwanted '+[...props,body])
    if(kind==='guard'&&(cues.includes('开心')||props.some(id=>['shower','fan','finMedal'].includes(id))))errors.push('false win')
    if(kind==='reduce'&&(mouth!=='0'||cloud.length||el('touch').getAnimations().length))errors.push('motion')
    if(kind==='idle'&&mouth!=='0')errors.push('idle mouth')
    if(kind==='cancel'&&stage.dataset.beat==='idle'&&(mouth!=='0'||props.length||cloud.length))errors.push('stale')
    if(mouth!=='0')cues.push('voiced')
    if(takes.get(portrait)?.step>0)cues.push('blink')
    for(const key of cues)seen[key]??=ms
    if(c.snapshot&&ms>=c.snapshot){c.snapshot=0;capture=window.snapshot(c.id)}
    const next=[stage.dataset.beat,...cues].join(' ')
    if(next!==state){state=next;log.push([ms,next])}
    maxGap=Math.max(maxGap,ms-last);last=ms
  }
  async function observe(ms,step=44){
    const end=now()+ms
    while(now()<end){sample();await wait(Math.max(1,Math.min(step,end-now())))}
    sample()
  }
  if(kind==='idle'){
    packet('watch',{on:!!c.watch})
    for(let n=0;n<270&&!seen.nap&&!seen.peek;n++)await observe(100,100)
  }else if(kind==='mic'){
    mic.click();packet('listening');await observe(460)
    packet('partial',{text:c.partial});await observe(980)
    packet('recognizing');await observe(600)
    packet('draft',{text:c.partial});await observe(530)
  }else if(kind==='glance'){
    caption=el('caption').textContent;packet('glance',{text:c.glance});await observe(c.ms)
  }else{
    if(c.auto)packet('watch',{on:true})
    if(!c.auto)ask(c.question||'你觉得呢？')
    if(c.via){packet('guideSearch');await observe(550)}
    if(!c.line)await observe(c.ms||620)
    else{
      if(c.via)packet('guideReply',{line:c.line,found:true,via:'example.org'})
      else packet('reply',{line:c.line,mood:c.mood,reading:c.reading})
      if(!speaking)throw Error('reply not accepted '+c.id)
      const track=c.track||(c.reveal?'01332223222332100002333222200000':
        Array.from(c.line,v=>/[，。？！…]/.test(v)?'00':'12').join(''))
      packet('pcm',{track})
      const frameStart=performance.now()
      voice=now()
      const duration=kind==='replay'||kind==='rest'||kind==='timing'?track.length*80:c.ms||1250
      let prev=-1
      while(performance.now()-frameStart<duration){
        const i=Math.floor((performance.now()-frameStart)/80)
        const shape=track[i]||'0'
        if(shape!==prev)packet('mouth',{shape})
        prev=shape
        sample();await wait(32)
      }
      if(kind==='cancel'){
        const old=rid
        interrupt();packet('mouth',{rid:old,shape:'3'});packet('end',{rid:old})
        await observe(780)
      }else{
        packet('end');await observe(kind==='rest'||kind==='replay'?400:100)
        if(stageAct.speaking||portrait.dataset.mouth!=='0')errors.push('failed to close')
      }
    }
  }
  if(kind==='context'&&seen.hug!=null)errors.push('false comfort')
  if(kind==='uncertain'&&seen.glimmer!=null)errors.push('false memory')
  if(kind==='waiting'&&!log.some(([ms,v])=>ms>=7500&&v.includes('think')))errors.push('never re-engaged')
  if(c.avoid&&seen[c.avoid]!=null)errors.push('unexpected '+c.avoid)
  if(kind==='comparison'&&c.want&&seen['吐槽']-voice<235)errors.push('early punchline')
  if(kind==='stuck'&&c.want&&portrait.dataset.pose!=='关心')errors.push('short comfort')
  if(capture)await capture
  if(c.want)for(const key of c.want.split(' '))if(seen[key]===undefined)errors.push('missing '+key)
  if(c.reveal&&Math.abs(seen[c.want]-voice-c.reveal)>230)errors.push('off beat')
  if(c.line&&kind!=='reduce'&&seen.voiced===undefined)errors.push('silent mouth')
  if(kind==='idle'&&!(seen[c.watch?'peek':'nap']>=0))errors.push('idle stalled')
  return {id:c.id,kind,skin:portrait.dataset.skin,width:innerWidth,ms:now(),voice,maxGap,seen,log,errors:[...new Set(errors)]}
}

async function pageFor(browser,skin,width,errors){
  const page=await browser.newPage({viewport:{width,height:width*3/4}})
  page.on('pageerror',e=>errors.push(e.message))
  page.on('response',r=>{if(!r.ok())errors.push('asset '+r.status()+' '+r.url())})
  await page.route('**/*',route=>{
    const url=route.request().url()
    if(!url.startsWith(origin))return route.abort()
    const name=url.slice(origin.length).split('?')[0]
    if(!/^[a-z0-9_/-]+\.(?:js|css|html|webp)$/.test(name))return route.fulfill({status:404})
    if(!args.assets){
      if(name==='pocket.html')return route.fulfill({body:app,contentType:'text/html; charset=utf-8'})
      if(name==='airi.js')return route.fulfill({path:path.join(root,'android/airi',name)})
      if(name==='pinyin.js')return route.fulfill({body:['pinyin','compose','keys'].map(file=>
        fs.readFileSync(path.join(root,'android/pinyin',file+'.js'),'utf8')).join('\n'),contentType:'application/javascript'})
    }
    return route.fulfill({path:path.join(args.assets||path.join(root,'duo'),name)})
  })
  await page.addInitScript(()=>{
    window.Pocket={readerState:()=>3,currentVoice:()=>104,currentVolume:()=>55,sessions:()=>'[]',
      projected(){},sessionReady(){},speak(){},cancel(){},ask(){},mic(){},delivered(){}}
  })
  await page.goto(origin+'pocket.html?outfit='+skin)
  await page.evaluate(()=>whaleReceive({type:'watch',on:true}))
  return page
}

async function motion(page,reducedMotion){
  await page.emulateMedia({reducedMotion})
  // Wait for the media change event to cancel the old turn before starting another.
  await page.evaluate(()=>new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(()=>resolve()))))
}

async function run(){
  const browser=await chromium.launch(),errors=[],results=[]
  try{
    const outfits=['base','sakura','echo']
    const lanes=Array.from({length:replays.length?6:3},()=>[])
    const pages=await Promise.all(lanes.map((_,i)=>pageFor(browser,outfits[i%3],i%3===1?640:480,errors)))
    if(args.screens)fs.mkdirSync(args.screens,{recursive:true})
    const inventory=await pages[0].evaluate(()=>[...document.querySelectorAll('#touch .decal,#charm')].map(n=>n.id))
    fixtures.forEach((c,i)=>lanes[c.skin?outfits.indexOf(c.skin):i%3].push(c))
    // Avoid a prior fixture's timers and emotion hold influencing the trace.
    replays.forEach((c,i)=>lanes[3+i%3].push(c))
    await Promise.all(pages.map(async(page,i)=>{
      if(args.screens)await page.exposeFunction('snapshot',async id=>{await page.screenshot({path:path.join(args.screens,id+'.png')})})
      for(const c of lanes[i]){
        if(args.screens)c.snapshot=({'company-1':385,'wait-1':3200,'wait-3':610,'cheer-1':330,'guide-1':1030,'rest-2':1480,'timing-1':1860,'nickname-1':730,'stuck-1':540,'comparison-1':960})[c.id]
        if(c.kind==='reduce')await motion(page,'reduce')
        const result=await page.evaluate(drive,c)
        if(c.kind==='reduce')await motion(page,'no-preference')
        if(result.errors.length)console.error(result.id,result.errors,result.seen)
        results.push(result)
      }
    }))
    results.sort((a,b)=>a.id.localeCompare(b.id,'en',{numeric:true}))
    function count(rows){
      const counts={}
      for(const row of rows)for(const key in row.seen)counts[key]=(counts[key]||0)+1
      const missing=inventory.filter(id=>!counts[id])
      return {n:rows.length,failed:rows.filter(c=>c.errors.length).length,
        accented:rows.filter(r=>inventory.some(k=>r.seen[k]!=null)).length,
        effects:inventory.length-missing.length,missing,counts}
    }
    const suite=results.filter(c=>c.kind!=='replay')
    const breakdown=Object.fromEntries([...new Set(suite.map(r=>r.kind))].map(kind=>{
      const {n,failed}=count(suite.filter(r=>r.kind===kind));return [kind,{n,failed}]
    }))
    const report={version:1,chromium:browser.version(),errors,inventory,breakdown,suite:count(suite),
      replay:count(results.filter(c=>c.kind==='replay')),results}
    if(args.output)fs.writeFileSync(args.output,JSON.stringify(report,null,2)+'\n')
    console.log(JSON.stringify(args.output?{...report,results:undefined}:report))
    if(errors.length||results.some(c=>c.errors.length)||Object.values(breakdown).some(g=>g.n<3))process.exitCode=1
  }finally{await browser.close()}
}
run().catch(e=>{console.error(e);process.exitCode=1})
