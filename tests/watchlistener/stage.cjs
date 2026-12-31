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
// A loud or changing route can only downgrade this recording to review.
// Exercise the actual quick-send decision with both recognizers agreeing.
async function reviewMic(browser){
 for(const video of [false,true]){
  const errors=[],p=await pageFor(browser,'base',480,errors)
  try{
   await p.evaluate(video=>{
    if(video)whaleReceive({type:'media',state:{internal:true,duo:true,item:'pond',
     group:'一起看视频',name:'水边',playing:true,ms:9000}})
    document.querySelector('[data-end=quick]').click()
    window.sentMic=[]
    Object.assign(Pocket,{quickMic(){},finishMic(){},ask(title,text){sentMic.push(text)}})
   },video)
   for(const phase of ['opening','permission','partial','recognizing','candidate','repeat','typed','interrupted']){
    const result=await p.evaluate(phase=>{
     interrupt();sentMic.length=0
     fill(phase==='typed'?'我想问':'')
     mic.click()
     const id=rid,text='水里那是什么'
     const packet=(type,text='')=>whaleReceive({rid:id,type,text})
     if(phase==='permission'){packet('paused','permission');packet('resumed')}
     const review=at=>{if(at===phase||phase==='repeat')packet('reviewMic')}
     review('opening');review('permission')
     packet('listening');packet('partial',text);review('partial');review('typed')
     packet('recognizing');review('recognizing')
     packet('candidate',text);review('candidate');review('interrupted')
     if(phase==='interrupted')packet('error','收音被打断了')
     packet('draft',text)
     const draft=words.value,automatic=sentMic.length
     const editable=!words.readOnly&&!sendButton.disabled&&!mic.disabled&&el('recording').hidden
     fill('水边那是什么');sendButton.click()
     // A delayed correction must not turn the edited draft into a second post.
     packet('candidate','过期内容');packet('draft','过期内容')
     return {draft,automatic,editable,sent:sentMic.slice()}
    },phase)
    assert.deepEqual(result,{draft:(phase==='typed'?'我想问 ':'')+'水里那是什么',
     automatic:0,editable:true,sent:['水边那是什么']},phase)
   }
   if(video){
    const fragments=await p.evaluate(()=>{
      const tryMic=(before,text,tail,stream=true)=>{
        interrupt();fill(before);sentMic.length=0;mic.click()
        const packet=(type,text='')=>whaleReceive({rid,type,text})
        packet('listening');if(stream)packet('partial',text)
        if(tail)packet('reviewMic','tail')
        packet('recognizing');if(stream)packet('candidate',text);packet('draft',text+'。')
        return [words.value,el('choice').textContent,sentMic.length]
      }
      const one=tryMic('','嗯',false)
      el('action').click()
      const recovered=[words.value,sentMic.length]
      const offline=tryMic('','好像是她',false,false)
      const two=tryMic('前文','原来',true)
      fill('新草稿')
      el('action').click()
      return {one,recovered,offline,two,edited:words.value,sent:sentMic.length}
    })
    assert.deepEqual(fragments,{one:['','用这句',0],recovered:['嗯。',0],
      offline:['','用这句',0],two:['前文','用这句',0],edited:'新草稿',sent:0})
   }
   // Both final recognizers can lose a first syllable that was already on screen.
   // A separately decoded video tail is another reading, never a send signal.
   const dictate=opts=>p.evaluate(({parts,events,final,before=''})=>{
    interrupt();fill(before);sentMic.length=0;mic.click()
    const id=rid,packet=(type,text='')=>whaleReceive({rid:id,type,text})
    packet('listening')
    for(const text of parts)packet('partial',text)
    packet('recognizing')
    for(const [type,text] of events)packet(type,text)
    packet('draft',final)
    const drafts=[words.value]
    if(['去掉它','加回来','换这句'].includes(el('choice').textContent)){
      el('action').click();drafts.push(words.value)
      el('action').click();drafts.push(words.value)
    }
    return {drafts,sent:sentMic.slice()}
   },opts)
   for(const [parts,events,final,chosen,other] of [
    [['别告诉我答案','告诉我答案'],[['candidate','告诉我答案']],'告诉我答案','别告诉我答案','告诉我答案'],
    [['不是他，是他姐姐'],[['candidate','是他是他姐姐']],'是他是他姐姐','不是他，是他姐姐','是他是他姐姐'],
    [['停一下'],[['candidate','别停一下']],'停一下','别停一下','停一下'],
    [['看到出口了'],[['candidate','看到出口了']],'没看到出口了','没看到出口了','看到出口了'],
    [['要停','不要停'],[['candidate','不要停']],'不要停','不要停','要停'],
    [['你听他刚才说什么'],[['separated','他刚才说什么'],['candidate','你听他刚才说什么']],
      '你听他刚才说什么','你听他刚才说什么','他刚才说什么'],
    [['别听你接着讲'],[['separated','听你接着讲'],['candidate','别听你接着讲']],
      '别停，你接着讲。','别停，你接着讲。','别听你接着讲'],
    [['开局别告诉我答案'],[['afterPause','别告诉我答案'],['candidate','开局别告诉我答案']],
      '开局，别告诉我答案','别告诉我答案','开局，别告诉我答案'],
    [['不要剧透'],[['afterPause','剧透'],['candidate','不要剧透']],'不要剧透','不要剧透','剧透'],
    [['我不想听结局','我想听结局'],[['candidate','我想听结局']],'我想听结局','我不想听结局','我想听结局'],
    [['小鲸别剧透','小鲸剧透'],[['candidate','小鲸剧透']],'小鲸剧透','小鲸别剧透','小鲸剧透'],
    [['请不要推开门'],[['candidate','请推开门']],'请推开门','请不要推开门','请推开门'],
    [['我捡到钥匙'],[['candidate','我捡到钥匙']],'我没捡到钥匙','我没捡到钥匙','我捡到钥匙'],
    [['别打岔我在看',...Array.from({length:12},(_,i)=>'打岔我在看'+i)], [['candidate','打岔我在看']],
      '打岔我在看','别打岔我在看','打岔我在看'],
    [['别剧透','剧透'],[['candidate','剧透'],['separated','透']],'剧透','别剧透','剧透'],
    [['告诉我答案'],[['candidate','告诉我答案'],['separated','别告诉我答案']],
      '告诉我答案','别告诉我答案','告诉我答案']
   ])assert.deepEqual(await dictate({parts,events,final}),{drafts:[chosen,other,chosen],sent:[]},chosen)
   const neutral='这一关好像不太好打'
   assert.deepEqual(await dictate({parts:['这一关好像','这一关好像不太',neutral],events:[['candidate',neutral]],final:neutral}),
    {drafts:[''],sent:[neutral]})
   for(const [parts,final] of [
    [['已经攒了3600枚'],'已经攒了36'],
    [['去第15扇门','去第1扇门'],'去第1扇门'],
    [['这招行不行','这招行不'],'这招行不'],
    [['只念这一句'],'念这一句']
   ]){
    const r=await dictate({parts,events:[['candidate',final]],final})
    assert.deepEqual(r.sent,[],parts[0])
    assert.deepEqual(new Set(r.drafts),new Set([parts[0],final]))
    assert.equal(r.drafts[0],r.drafts[2])
   }
   for(const parts of [['我有2','我有24','我有240个'],['我有两百四十个','我有240个']]){
    const final=parts.at(-1)
    assert.deepEqual(await dictate({parts,events:[['candidate',final]],final}),{drafts:[''],sent:[final]})
   }
   // Only an audible interruption can feed the mic. A queued or muted line
   // can't, and new questions still go through when native checks pass.
   const cut=opts=>p.evaluate(({text,voice='started',review=false})=>{
    interrupt();fill('')
    mute.setAttribute('aria-pressed',String(voice==='muted'))
    ask('接着说')
    const old=rid
    whaleReceive({rid:old,type:'reply',line:'沿着小河走，到了岸边往左拐。',mood:'讲解'})
    if(voice==='started')whaleReceive({rid:old,type:'pcm',track:'01121210'})
    const playing=speaking&&!audio.paused
    sentMic.length=0
    mic.click()
    const id=rid,packet=(type,text='')=>whaleReceive({rid:id,type,text})
    packet('listening')
    whaleReceive({rid:old,type:'end'})
    packet('partial',text)
    if(review)packet('reviewMic')
    packet('recognizing');packet('candidate',text);packet('draft',text)
    mute.setAttribute('aria-pressed','false')
    return {playing,stopped:audio.paused,draft:words.value,sent:sentMic.slice()}
   },opts)
   for(const text of ['岸边往左拐','岸边往左怪','岸边往左拐我现在在哪']){
    assert.deepEqual(await cut({text}),{playing:true,stopped:true,draft:text,sent:[]})
   }
   const fresh='那边怎么还有只鸭子'
   assert.deepEqual(await cut({text:fresh}),{playing:true,stopped:true,draft:'',sent:[fresh]})
   assert.deepEqual(await cut({text:fresh,review:true}),{playing:true,stopped:true,draft:fresh,sent:[]})
   for(const voice of ['queued','muted'])assert.deepEqual(await cut({voice,text:'岸边往左拐'}),
    {playing:voice==='muted',stopped:true,draft:'',sent:['岸边往左拐']})
   const normal='我没看清他刚才是从哪条路走过来的'
   const clean={parts:['我没看清',normal],events:[['candidate',normal]],final:normal}
   assert.deepEqual(await dictate({...clean,events:[...clean.events,['separated',normal]]}),
    {drafts:[normal],sent:[]})
   assert.deepEqual(await dictate(clean),{drafts:[''],sent:[normal]})
   for(const stop of ['cancel','error']){
    const sent=await p.evaluate(stop=>{
     interrupt();fill('');sentMic.length=0;mic.click()
     const old=rid,packet=(type,text='',id=rid)=>whaleReceive({rid:id,type,text})
     packet('listening');packet('partial','别告诉我答案');packet('separated','上一句')
     if(stop==='cancel')el('action').click()
     else packet('error','话筒中断了')
     fill('');mic.click();packet('listening')
     packet('separated','别告诉我答案',old)
     packet('partial','告诉我答案');packet('recognizing')
     packet('candidate','告诉我答案');packet('draft','告诉我答案')
     return sentMic.slice()
    },stop)
    assert.deepEqual(sent,['告诉我答案'],stop)
   }
   const next=await p.evaluate(()=>{
    interrupt();fill('');sentMic.length=0
    mic.click()
    const old=rid
    const packet=(type,text='',id=rid)=>whaleReceive({rid:id,type,text})
    packet('listening');mic.click();packet('reviewMic');packet('recognizing');packet('quiet','没听到。')
    const released=!mic.disabled&&!words.readOnly&&!words.value&&!sentMic.length
    mic.click();packet('listening')
    for(const type of ['reviewMic','end','candidate','draft'])packet(type,'上一句',old)
    packet('partial','有只小鸭');packet('recognizing');packet('candidate','有只小鸭');packet('draft','有只小鸭')
    return {released,sent:sentMic.slice()}
   })
   assert.deepEqual(next,{released:true,sent:['有只小鸭']})
   for(const kind of ['direct','manual','swap','edited','restore','prefix','aborted','delayed','seek']){
    const result=await p.evaluate(kind=>{
     interrupt();fill(kind==='prefix'?'先别急':'');const calls=[]
     Object.assign(Pocket,{
      cancel(){},askSpoken(from,to,title,text,item,gen,late,offset,total){calls.push(['voice',from===id,to===rid,text,item,gen,late,offset,total])},
      ask(title,text){calls.push(['ask',text])},askVideo(title,text){calls.push(['ask',text])}
     })
     if(film)film.generation=3
     mic.click()
     const id=rid,packet=(type,text='')=>whaleReceive({rid:id,type,text}),q='他看到了什么'
     packet('listening');packet('partial',q)
     if(kind==='aborted'){interrupt();fill(q);packet('draft',q)}
     else{
      if(kind!=='direct')packet('reviewMic')
      packet('recognizing')
      if(kind==='swap')packet('separated','看到了什么')
      if(kind==='delayed')packet('afterPause','看到了什么')
      packet('candidate',q);packet('draft',q)
      if(kind==='swap')el('action').click()
      if(kind==='edited'||kind==='restore')fill('换个问题')
      if(kind==='restore')fill(q)
      if(kind==='seek'&&film)film.generation=9
     }
     if(kind!=='direct')el('ask').requestSubmit()
     return calls
    },kind)
    const route=['direct','manual','swap','delayed','seek'].includes(kind)
    assert.deepEqual(result,route?
     [['voice',true,true,kind==='swap'||kind==='delayed'?'看到了什么':'他看到了什么',video?'pond':'',video?3:-1,kind==='delayed',-1,0]]:
     [['ask',kind==='prefix'?'先别急 他看到了什么':kind==='edited'?'换个问题':'他看到了什么']],kind)
   }
   assert.deepEqual(errors,[])
   console.log('PASS reviewMic',video?'linked':'game','draft, manual send, quick stop and stale events')
  }finally{await p.close()}
 }
}
// A video cue can land before the model replies, even with screen sharing off.
async function notice(browser,width){
 const errors=[]
 for(const event of ['rest','reply','mic','draft','typing','reduce','paused','pause','seek','pauseVisible','seekVisible']){
  const p=await pageFor(browser,'base',width,errors,{reducedMotion:event==='reduce'?'reduce':'no-preference'})
  p.setDefaultTimeout(2500)
  try{
   const before=await p.evaluate(event=>{
    whaleReceive({type:'watch',on:false});hint('')
    whaleReceive({type:'media',state:{internal:true,duo:true,item:'pond',group:'一起看视频',
     name:'水边',playing:event!=='paused',ms:9000}})
    const caption=el('talk').innerText
    if(event==='draft')fill('桥下的是谁')
    whaleReceive({type:'glance',text:'notice',rid})
    // Interrupt in the same task, before the delayed drawing can appear.
    if(event==='typing'){words.focus();fill('桥下的是谁')}
    if(event==='pause')whaleReceive({type:'media',state:{...film,playing:false}})
    if(event==='seek')whaleReceive({type:'mediaChange',seek:true})
    return caption
   },event)
   if(['rest','reply','mic','pauseVisible','seekVisible'].includes(event)){
    await p.waitForFunction(()=>portrait.dataset.gesture==='chat-1'&&el('gesture').checkVisibility())
   }else await p.waitForTimeout(350)
   assert.deepEqual(await p.evaluate(()=>[el('talk').innerText,portrait.dataset.mouth,speaking,window.spokenMood]),
    [before,'0',false,undefined],event)
   if(event==='rest'){
    await p.screenshot({path:path.join(out,'notice'+width+'.png')})
    await p.waitForFunction(()=>!portrait.dataset.gesture&&portrait.dataset.pose==='倾听')
   }else if(event==='reply'){
    await p.evaluate(()=>{
     whaleReceive({type:'reply',rid,line:'啊？！又来？！',mood:'惊讶'})
     whaleReceive({type:'mouth',rid,shape:'2'})
    })
    await p.waitForFunction(()=>portrait.dataset.pose==='惊讶'&&speaking)
    assert.match(await p.innerText('#talk'),/又来/)
   }else if(event==='mic'){
    await p.click('#mic')
    assert.equal(await p.getAttribute('#stage','data-beat'),'mic')
   }else if(event==='draft'||event==='typing'){
    assert.equal(await p.inputValue('#words'),'桥下的是谁')
   }else if(event==='reduce'){
    assert.equal(await p.getAttribute('#portrait','data-pose'),'思考')
   }else if(event==='pauseVisible'){
    await p.evaluate(()=>whaleReceive({type:'media',state:{...film,playing:false}}))
   }else if(event==='seekVisible'){
    await p.evaluate(()=>whaleReceive({type:'mediaChange',seek:true}))
   }
   assert.equal(await p.isVisible('#gesture'),false,event)
   if(!['reply','mic','typing'].includes(event))
    assert.equal(await p.evaluate(()=>el('touch').getAnimations().length),0,event)
   if(event==='reduce')await p.waitForFunction(()=>portrait.dataset.pose==='倾听')
   assert.deepEqual(errors,[],event)
  }finally{await p.close()}
 }
 console.log('PASS video notice',width,'silent look, reply, mic, typing, pause, seek and reduced motion')
}
async function queuedSpeech(browser,width){
 const errors=[],p=await pageFor(browser,'base',width,errors)
 try{
  await p.evaluate(()=>{
    window.voices=[];window.receipts=[]
    const manual=()=>voices.push('manual')
    Object.assign(Pocket,{speak:manual,speakTurn:manual,speakWatch(...args){voices.push(args.at(-1))},
      delivered(id,ticket,muted){receipts.push([ticket,muted])}})
    window.media=(generation,playing)=>whaleReceive({type:'media',state:{item:'pond',group:'一起追番',
      generation,name:'水边',ms:3000,playing}})
    window.offer=(ticket,watchGeneration=film.generation)=>whaleReceive({rid,type:'reply',ticket,
      watchGeneration,line:'水里有两个月亮。',mood:'惊讶'})
    window.expire=ticket=>whaleReceive({rid,type:'voiceExpired',text:String(ticket)})
    media(1,true);offer(11)
  })
  await p.waitForFunction(()=>receipts.length===1)
  assert.deepEqual(await p.evaluate(()=>{
    expire(11);offer(11)
    media(2,false)
    offer(12,1)
    return [voices,receipts,speaking,last.line,portrait.dataset.mouth]
  }),[[11],[[11,false]],false,'水里有两个月亮。','0'])
  assert.deepEqual(await p.evaluate(()=>{
    el('talk').click()
    expire(11)
    const replay=speaking
    whaleReceive({type:'end',rid})
    ask('哪个是真的？')
    whaleReceive({type:'reply',rid,line:'下面那个是倒影。',mood:'讲解'})
    const answer=speaking
    whaleReceive({type:'end',rid})
    media(3,true);offer(13,1);offer(14);expire(11)
    const queued=speaking
    whaleReceive({type:'pcm',rid,track:'11110011'});expire(14)
    return [voices,replay,answer,queued,speaking]
  }),[[11,'manual','manual',14],true,true,true,true])
  assert.deepEqual(await p.evaluate(()=>{
    const old=rid
    whaleReceive({type:'mediaChange',seek:true})
    const stopped=!speaking&&!last
    media(4,true);offer(15)
    whaleReceive({type:'end',rid:old})
    const kept=speaking
    words.focus()
    const typing=!speaking
    words.blur();offer(16)
    const id=rid
    mic.click()
    whaleReceive({type:'voiceExpired',rid:id,text:'16'})
    return [stopped,kept,typing,capturing,!speaking,voices.slice(-2)]
  }),[true,true,true,true,true,[15,16]])
  await p.evaluate(()=>{interrupt();mute.click();offer(17)})
  await p.waitForFunction(()=>receipts.some(([ticket])=>ticket===17))
  assert.deepEqual(await p.evaluate(()=>[voices.at(-1),receipts.at(-1)]),[16,[17,true]])
  assert.deepEqual(errors,[])
  console.log('PASS video voice',width,'visible caption, expiry, pause, replay, seek, typing, mic, mute')
 }finally{await p.close()}
}
async function duo(browser,width){
 const errors=[],p=await pageFor(browser,'base',width,errors)
 p.setDefaultTimeout(2500)
 try{
  const receive=m=>p.evaluate(m=>whaleReceive(m),m)
  const player=on=>receive({type:'duoPlayer',on})
  const calls=()=>p.evaluate(()=>duoCalls)
  const shot=async name=>{
   await p.waitForTimeout(300)
   await p.screenshot({path:path.join(out,name+width+'.png')})
  }
  const original=await p.evaluate(()=>{
   window.duoCalls=[]
   Object.assign(Pocket,{
    readGame(title){duoCalls.push(['reader',title])},
    joinDuo(group){duoCalls.push(['join',group])},
    watch(on,title){duoCalls.push(['watch',on,title]);whaleReceive({type:'watch',on})},
    changeGame(title){duoCalls.push(['game',title])}
   })
   fill('旧游戏里的草稿')
   return current
  })
  await player(true)
  assert.equal(await p.textContent('#watch'),'停止看屏')
  await p.click('#watch')
  await player(false)
  assert.equal(await p.textContent('#watch'),'看上屏')
  await p.click('#watch')
  assert.deepEqual(await calls(),[['watch',false,original],['reader',original]])
  await player(true)
  assert.equal(await p.textContent('#watch'),'看 B 站')
  await p.click('#watch')
  await shot('duoConfirm')
  assert.equal(await p.getAttribute('[data-shelf=video]','aria-pressed'),'true')
  for(const selector of ['#movieLink','#movieTime','#audience','#syncPlayer','#filmInfo','[data-shelf=auto]'])
   assert.equal(await p.isVisible(selector),false,selector)
  assert.match(await p.textContent('#duoNote'),/云端.*不传音轨/)
  assert.ok(await p.evaluate(()=>el('joinFilm').getBoundingClientRect().bottom<=sheet.getBoundingClientRect().bottom))
  await p.click('[data-shelf=series]')
  await player(false)
  assert.equal(await p.isVisible('#sheet'),false)
  assert.equal((await calls()).length,2)
  await player(true);await p.click('#watch')
  await p.click('[data-shelf=series]')
  await p.click('#joinFilm')
  assert.deepEqual((await calls()).slice(2),[['join','series']])
  assert.equal(await p.isVisible('#sheet'),false)
  const series={duo:true,group:'一起追番',shelf:'series',name:'山路尽头的灯',playing:true,ms:-1}
  await receive({type:'media',state:series})
  await receive({type:'watch',on:true})
  assert.equal(await p.evaluate(()=>words.value),'')
  await p.click('#watch')
  assert.match(await p.textContent('#currentHelp'),/展开.*控件/)
  await receive({type:'media',state:{...series,ms:87500,estimated:true}})
  assert.match(await p.textContent('#filmClock'),/约 1:27/)
  assert.match(await p.textContent('#currentHelp'),/估算/)
  assert.equal(await p.isVisible('#editFilm'),false)
  await shot('duoLive')
  await p.click('#shareFilm')
  assert.deepEqual((await calls()).at(-1),['watch',false,'一起追番'])
  await receive({type:'duoEnd'});await receive({type:'duoEnd'})
  assert.deepEqual((await calls()).slice(4),[['game',original]])
  assert.deepEqual(await p.evaluate(()=>[current,words.value,watching,sheet.open,watch.textContent]),
   [original,'旧游戏里的草稿',false,false,'看上屏'])
  await player(true);await p.click('#watch');await p.click('#joinFilm')
  assert.deepEqual((await calls()).at(-1),['join','video'])
  await receive({type:'media',state:{...series,group:'一起看视频',shelf:'video',ms:4000}})
  await receive({type:'watch',on:true})
  await receive({type:'duoEnd'})
  assert.deepEqual(await p.evaluate(()=>[current,words.value,watching,watch.getAttribute('aria-pressed')]),
   [original,'旧游戏里的草稿',false,'false'])
  await receive({type:'media',state:series})
  await p.evaluate(()=>{selectGame('切换后的游戏');fill('新游戏草稿')})
  const before=await calls()
  await receive({type:'duoEnd'})
  assert.deepEqual(await calls(),before)
  assert.deepEqual(await p.evaluate(()=>[current,words.value]),['切换后的游戏','新游戏草稿'])
  assert.deepEqual(errors,[])
  await p.evaluate(()=>{
   window.linkMask=0
   Object.assign(Pocket,{
    linkOptions(){return linkMask},
    setLink(a,b,c){linkMask=Number(a)+2*Number(b)+4*Number(c)}
   })
  })
  await p.click('#extra');await p.click('#watchTogether')
  assert.equal(await p.isDisabled('#linkImages'),true)
  await p.check('#autoLink');await p.check('#linkImages');await p.check('#linkChat')
  assert.equal(await p.evaluate(()=>linkMask),7)
  await shot('directToggle')
  await p.click('#linkDone')
  const one={...series,group:'一起看视频',item:'west',internal:true,ms:3800}
  await receive({type:'media',state:one})
  await p.evaluate(()=>fill('树下那辆车'))
  await receive({type:'mediaChange',seek:false})
  await receive({type:'media',state:{...one,item:'east'}})
  assert.equal(await p.evaluate(()=>words.value),'')
  await p.evaluate(()=>fill('演示文稿第五页'))
  await receive({type:'media',state:one})
  assert.equal(await p.evaluate(()=>words.value),'树下那辆车')
  await p.click('#watch')
  await p.uncheck('#linkImages')
  assert.equal(await p.evaluate(()=>linkMask),5)
  await receive({type:'media',state:{...one,ms:20000,playing:false,pulse:true}})
  await shot('directPaused')
  assert.match(await p.textContent('#liveClock'),/0:20.*暂停.*有讨论/)
  await p.uncheck('#autoLink')
  assert.equal(await p.isDisabled('#linkChat'),true)
  await receive({type:'duoEnd'})
  assert.deepEqual(await p.evaluate(()=>[current,words.value]),['切换后的游戏','新游戏草稿'])
  assert.deepEqual(errors,[])
  console.log('PASS BiliDuo',width)
 }finally{await p.close()}
}
async function betweenFilms(browser,width){
 const errors=[],p=await pageFor(browser,'base',width,errors,{initialize:page=>page.clock.install()})
 p.setDefaultTimeout(3000)
 const receive=m=>p.evaluate(m=>whaleReceive(m),m)
 const end=()=>receive({type:'duoEnd'})
 const start=(item,generation)=>receive({type:'media',state:{group:'一起看视频',item,generation,
   name:'旧片名',internal:true,duo:true,playing:true,ms:53000,pulse:true,publicData:true}})
 try{
  const original=await p.evaluate(()=>{
   window.linkMask=7
   window.actions=[]
   Object.assign(Pocket,{
    linkOptions:()=>linkMask,
    setLink(on){linkMask=on?7:0},
    changeGame(n){actions.push(['game',n])},
    askVideo(...args){actions.push(['video',...args])},
    ask(...args){actions.push(['chat',...args])},
    mic(){actions.push(['mic'])}
   })
   fill('游戏里的草稿')
   return current
  })
  await start('west',7)
  const old=await p.evaluate(()=>{fill('刚才谁撑的伞');el('ask').requestSubmit();return rid})
  await end()
  await receive({type:'reply',rid:old,ticket:50,line:'过期的回答',mood:'讲解'})
  await receive({type:'reply',watchGeneration:7,ticket:51,line:'过期的弹幕',mood:'讲解'})
  assert.deepEqual(await p.evaluate(()=>[current,words.value,watch.textContent,watching,waiting,speaking,
   !!film?.item,!!film?.name,!!film?.pulse,whaleSampleMode(),mic.disabled,words.readOnly,sendButton.disabled]),
   ['一起看视频','','回游戏',false,false,false,false,false,false,0,false,false,false])
  assert.doesNotMatch(await p.innerText('#stage'),/旧片名|过期的|换这个玩|游戏里的草稿/)
  await p.screenshot({path:path.join(out,'betweenFilms'+width+'.png')})
  await p.clock.fastForward(7000)
  await start('east',8)
  await p.clock.fastForward(5000)
  assert.deepEqual(await p.evaluate(()=>[film?.item,words.value,actions.map(a=>a[0])]),['east','',['video']])
  // A duplicate end cannot postpone the deadline. Automatic expiry must not
  // tell Android to change games and dismiss a player still loading.
  await end()
  await p.clock.fastForward(7000)
  await end()
  assert.equal(await p.textContent('#watch'),'回游戏')
  await p.clock.fastForward(4000)
  assert.deepEqual(await p.evaluate(()=>[current,words.value,actions.length]),[original,'游戏里的草稿',1])
  assert.doesNotMatch(await p.innerText('#stage'),/换这个玩/)
  await start('west',9)
  assert.equal(await p.inputValue('#words'),'刚才谁撑的伞')
  await end()
  await p.fill('#words','陪我聊两句')
  await p.click('#ask button[type=submit]')
  assert.deepEqual(await p.evaluate(()=>actions.at(-1)),['chat',original,'陪我聊两句'])
  await p.evaluate(()=>interrupt())
  await start('west',10)
  await end()
  await p.click('#mic')
  assert.deepEqual(await p.evaluate(()=>[current,capturing,beforeMic,actions.at(-1)]),[original,true,'',['mic']])
  await p.evaluate(()=>cancelCurrent())
  await start('west',11)
  await end()
  await p.click('#watch')
  assert.equal(await p.evaluate(()=>current),original)
  await start('west',12)
  await end()
  await p.click('#extra');await p.click('#watchTogether');await p.click('#classicPlayer')
  assert.equal(await p.isVisible('#filmEditor'),true)
  assert.doesNotMatch(await p.innerText('#sheet'),/旧片名|有弹幕或热评/)
  await p.click('#fold')
  await start('west',13)
  await end()
  await p.click('#extra');await p.click('#watchTogether');await p.uncheck('#autoLink')
  assert.deepEqual(await p.evaluate(()=>[current,film,linkMask]),[original,null,0])
  await p.fill('#words','关掉以后继续聊')
  await p.clock.fastForward(11000)
  assert.equal(await p.inputValue('#words'),'关掉以后继续聊')
  assert.deepEqual(errors,[])
  console.log('PASS between films',width,'expiry, reconnect, stale reply, draft isolation, chat, mic, explicit exit')
 }finally{await p.close()}
}
async function followRetry(p,question){
  await p.clock.pauseAt(new Date(await p.evaluate(()=>Date.now()+2000)))
  await p.evaluate(()=>{
    window.followCalls=[]
    Pocket.askSpoken=(id,to,title,q,item,gen)=>followCalls.push(['voice',q,id+1===to,item,gen])
    Pocket.askVideo=(_game,q,retry)=>followCalls.push(['video',q,retry])
    Pocket.retry=(_game,q)=>followCalls.push(['retry',q])
    Pocket.cancel=()=>followCalls.push(['cancel'])
  })
  for(const kind of ['unplug','off','blur','rearm','seek','generation','native','retrying','regular','private']){
    const id=await p.evaluate(({kind,question})=>{
      interrupt();saveRetry();fill('');sent.length=0
      whaleReceive({type:'media',state:{group:'一起看视频',item:'sea',generation:11,playing:true,ms:8500,name:'纸船'}})
      if(!interruptGranted){el('headsetMode').click();signal('on')}
      el('followMode').click()
      lineStart();signal('held');signal('cut');followCalls.length=0
      whole(kind==='private'?'号码是一三八、零零一三、八〇〇〇':question)
      if(waiting&&kind!=='native')whaleReceive({rid,type:'error',text:'CMD_429:1'})
      return rid
    },{kind,question})
    if(kind==='private'){
      assert.deepEqual(await p.evaluate(()=>[followCalls,words.value]),[[],'号码是一三八、零零一三、八〇〇〇'])
      continue
    }
    await p.clock.fastForward(kind==='retrying'?1081:1079)
    await p.evaluate(kind=>{
      if(kind==='unplug'||kind==='native')signal('wired')
      if(kind==='off'||kind==='rearm'||kind==='retrying')el('headsetMode').click()
      if(kind==='rearm')el('followMode').click()
      if(kind==='blur')window.dispatchEvent(new Event('blur'))
      if(kind==='seek')whaleReceive({type:'mediaChange',seek:true})
      if(kind==='generation')whaleReceive({type:'media',state:{...film,generation:12}})
    },kind)
    await p.clock.fastForward(1200)
    const [calls,draft,pending,newId]=await p.evaluate(()=>[followCalls,words.value,waiting,rid])
    const retried=kind==='regular'||kind==='retrying'
    assert.deepEqual(calls.filter(([kind])=>kind!=='cancel'),
      [['voice',question,true,'sea',11],...(retried?[['video',question,true]]:[])],kind)
    assert.equal(pending,kind==='regular',kind)
    assert.equal(draft,kind==='regular'?'':question,kind)
    assert(newId>id&&calls.some(([kind])=>kind==='cancel'),kind)
  }
  const ticket=await p.evaluate(text=>{
    interrupt();saveRetry();fill('')
    returnFromVideo(true);whaleReceive({type:'watch',on:false})
    el('followMode').click()
    lineStart();signal('held');signal('cut');followCalls.length=0
    whole(text)
    return followCalls
  },question)
  assert.deepEqual(ticket,[['voice',question,true,'',-1]])
}

// Synthetic headset listener. Its send permission is separate from the editor
// and from the regular mic's quick-send preference.
async function headset(browser,width){
 const errors=[],p=await pageFor(browser,'base',width,errors,{initialize:page=>page.clock.install()})
 const shot=async key=>{await p.waitForTimeout(220);await p.screenshot({path:path.join(out,'headset-'+key+width+'.png')})}
 try{
  await p.click('#extra');await p.click('#options')
  assert.equal(await p.isVisible('#headsetMode'),false) // Older bridge.
  await p.evaluate(()=>{
   window.toggles=[];window.sent=[]
   Object.assign(Pocket,{setInterruption(on){toggles.push(on)},ask(g,text){sent.push(text)},quickMic(){}})
   window.signal=(text,id=rid)=>whaleReceive({rid:id,type:'interruption',text})
   window.heard=(text,id=rid)=>whaleReceive({rid:id,type:'interruptionDraft',text})
   window.whole=(text,id=rid)=>whaleReceive({rid:id,type:'interruptionTurn',text})
   window.lineStart=(base='')=>{
    interrupt();fill(base);play({line:'海风真凉快，我们在岸边歇一会儿吧。',mood:'关心'})
    whaleReceive({type:'pcm',rid,track:'11223300'.repeat(9)})
    whaleReceive({type:'mouth',rid,shape:'3'});signal('listening')
    return rid
   }
   openSheet('prefs','偏好设置')
  })
  assert.equal(await p.getAttribute('#dailyMode','aria-pressed'),'true')
  assert.equal(await p.isVisible('#followMode'),false)
  assert.deepEqual(await p.evaluate(()=>toggles),[])
  assert.equal(await p.evaluate(()=>sheet.scrollHeight<=sheet.clientHeight+1),true)
  await shot('daily')
  for(const [event,why] of [['denied',/说话.*授权麦克风/],['wired',/耳机/]]){
   await p.click('#headsetMode')
   assert.equal(await p.getAttribute('#dailyMode','aria-pressed'),'true')
   await p.evaluate(e=>signal(e),event)
   assert.match(await p.textContent('#network'),why)
  }
  await p.click('[data-end=quick]');await p.click('#headsetMode')
  // A page-wide mode acknowledgement can race a new request.
  await p.evaluate(()=>signal('on',rid-1))
  assert.equal(await p.getAttribute('#headsetMode','aria-pressed'),'true')
  assert.equal(await p.getAttribute('#followMode','aria-pressed'),'false')
  assert.equal(await p.isVisible('#followMode'),true)
  await shot('on')
  await p.click('#fold')
  const original=await p.evaluate(()=>lineStart('等一下'))
  const at=await p.evaluate(()=>{
   signal('held');whaleReceive({type:'mouth',rid,shape:'2'})
   return audio.currentTime
  })
  await shot('held')
  assert.deepEqual(await p.evaluate(()=>[audio.currentTime,audio.paused,portrait.dataset.mouth,speaking]),
   [at,true,'0',true])
  assert.deepEqual(await p.evaluate(at=>{
   signal('resumed');whaleReceive({type:'mouth',rid,shape:'2'})
   return [audio.paused,portrait.dataset.mouth,speaking,audio.currentTime-at<.1]
  },at),[false,'2',true,true])
  assert.deepEqual(await p.evaluate(()=>{
   signal('held');signal('cut')
   whaleReceive({type:'reply',rid,line:'迟到的旁观',mood:'开心'})
   return [rid,speaking,audio.paused,stageAct.speaking,words.value,whaleBusy()]
  }),[original,false,true,false,'等一下',true])
  assert.deepEqual(await p.evaluate(()=>{
   whole('走这边');heard('重复回调');signal('done');heard('迟到的字')
   return [words.value,words.readOnly,mic.disabled,sendButton.disabled,sent]
  }),['等一下 走这边',false,false,false,[]])
  await shot('draft')
  assert.deepEqual(await p.evaluate(()=>{
   const busy=whaleBusy()
   whaleReceive({type:'reply',rid,line:'还在编辑',mood:'开心'})
   const quiet=!speaking
   editAt=performance.now()-31000
   whaleReceive({type:'reply',rid,line:'海鸥飞远了。',mood:'开心'})
   const resumed=speaking&&last.line==='海鸥飞远了。'
   whaleReceive({rid,type:'end'})
   return [busy,quiet,resumed,words.value,sent]
  }),[true,true,true,'等一下 走这边',[]])
  await p.fill('#words','换条路');await p.click('#ask button[type=submit]')
  assert.deepEqual(await p.evaluate(()=>sent.splice(0)),['换条路'])
  assert.deepEqual(await p.evaluate(()=>{
   const previous=lineStart()
   signal('done')
   const tail=speaking&&!audio.paused&&!mic.hasAttribute('data-interruption')
   whaleReceive({rid,type:'end'})
   const ended=!speaking
   lineStart();signal('held',previous);signal('cut',previous);signal('stopped',previous)
   const live=speaking&&!audio.paused
   signal('cut');heard('再讲几句');signal('done')
   return [tail,ended,live,words.value,sent]
  }),[true,true,true,'再讲几句',[]])
  await p.evaluate(()=>{lineStart('原先的草稿');openSheet('prefs','偏好设置')})
  const marker=()=>p.evaluate(()=>getComputedStyle(el('fold'),'::after').content!=='none')
  assert.equal(await marker(),true)
  await shot('panel')
  await p.evaluate(()=>{signal('held');signal('cut');signal('missed');signal('done');heard('过期结果')})
  assert.equal(await marker(),false)
  assert.match(await p.textContent('#network'),/话筒.*再说/)
  await p.click('#fold')
  assert.deepEqual(await p.evaluate(()=>{
   lineStart('原先的草稿');signal('cut');signal('missed');signal('done')
   return [words.value,sent]
  }),['原先的草稿',[]])
  assert.match(await p.innerText('#notice'),/没听清.*再说/)
  await shot('missed')
  assert.deepEqual(await p.evaluate(async()=>{
   hint('');lineStart('原先的草稿');closet.showModal()
   const dot=getComputedStyle(el('close'),'::after').content!=='none'
   signal('cut');signal('missed');signal('done')
   const closed=new Promise(resolve=>closet.addEventListener('close',()=>resolve(),{once:true}))
   closet.close();await closed
   return [dot,!el('notice').hidden,words.value,sent]
  }),[true,true,'原先的草稿',[]])
  // A reply covered by the settings sheet was never seen. An unplug after
  // its first PCM must not claim full delivery when this sheet closes.
  for(const event of ['off','wired','stopped','end']){
   assert.deepEqual(await p.evaluate(async event=>{
    const seen=[]
    Pocket.delivered=(_id,ticket,muted,audible)=>seen.push([ticket,audible])
    ask('听听海浪的声音');sent.length=0
    openSheet('prefs','偏好设置')
    whaleReceive({rid,type:'reply',line:'海浪轻轻地拍着石头。',mood:'倾听',ticket:65})
    whaleReceive({rid,type:'pcm',track:'11100011'})
    signal('listening')
    if(event==='end'){signal('done');whaleReceive({rid,type:'end'})}
    else{
     if(event!=='stopped')signal(event)
     signal('stopped');signal('done');heard('旧句')
    }
    sheet.close()
    await new Promise(done=>requestAnimationFrame(()=>requestAnimationFrame(done)))
    if(event==='wired'||event==='off'){el('headsetMode').click();signal('on')}
    return [speaking,audio.paused,stageAct.speaking,words.value,seen]
   },event),[false,true,false,'原先的草稿',event==='end'?[[65,true]]:[]],event)
  }
  for(const event of ['edited','composing','manual','expired','done','cancel','unplug','off','paused']){
   const result=await p.evaluate(event=>{
    const id=lineStart()
    signal('held')
    if(event==='manual'){mic.click();whaleReceive({rid,type:'listening'});whaleReceive({rid,type:'partial',text:'新的听写'})}
    else if(event==='cancel')cancelCurrent()
    else if(event==='unplug')signal('wired')
    else if(event==='off')el('dailyMode').click()
    else if(event==='paused')whaleReceive({rid,type:'paused'})
    else{
     signal('cut')
     if(event==='edited')fill('正在打字')
     if(event==='composing')words.dispatchEvent(new Event('compositionstart'))
     if(event==='done')signal('done')
    }
    const restored=!speaking||!audio.paused
    heard('过期的插话',event==='expired'?id-1:id)
    signal('done',id)
    if(event==='composing')words.dispatchEvent(new Event('compositionend'))
    const draft=words.value
    if(event==='unplug'||event==='off'){el('headsetMode').click();signal('on')}
    return [draft,capturing,restored,sent]
   },event)
   assert.deepEqual(result,[({edited:'正在打字',manual:'新的听写'})[event]||'',event==='manual',true,[]],event)
  }
  assert.equal(await p.getAttribute('#dailyMode','aria-pressed'),'true')
  assert.deepEqual(await p.evaluate(()=>{
   signal('on');lineStart();signal('cut');heard('旧授权')
   const before=speaking;signal('done');whaleReceive({type:'end',rid})
   return [toggles.at(-1),before,speaking,words.value]
  }),[false,true,false,''])
  await p.evaluate(()=>{
    el('headsetMode').click();signal('on')
    interrupt();fill('');openSheet('prefs','偏好设置')
  })
  await p.click('#followMode')
  await shot('follow')
  assert.match(await p.textContent('#interruptNote'),/自动发到云端/)
  await p.click('#fold')
  const question='那只船要开去哪儿呀'
  // A send consumes the original ticket exactly once. A second late callback
  // and the player's delayed "done" must not finish the new question.
  assert.deepEqual(await p.evaluate(text=>{
    const id=lineStart()
    signal('held');signal('cut');whole(text);whole(text,id);signal('done',id)
    const ret=[sent.splice(0),words.value,waiting,rid===id+1]
    interrupt();return ret
  },question),[[question],'',true,true])
  // The lower touch surface is independent of the game's key focus.
  for(const state of ['panel','detached','no-panel']){
    const sent=await p.evaluate(({text,state})=>{
      el('headsetMode').click()
      document.hasFocus=()=>false
      let visible=state!=='no-panel'
      window.LowerTouch={panelVisible:()=>visible}
      el('followMode').click()
      lineStart();signal('held');signal('cut')
      if(state==='detached')visible=false
      whole(text)
      const result=window.sent.splice(0)
      signal('done');interrupt();fill('')
      delete window.LowerTouch;delete document.hasFocus
      el('headsetMode').click()
      return result
    },{text:question,state})
    assert.deepEqual(sent,state==='panel'?[question]:[],state)
  }
  for(const [kind,text] of [['partial',question],['echo','海风真凉快'],['sensitive','验证码是三二一'],
      ['cancel','别发这句话'],['draft',question],['unheld',question],['blur',question],
      ['touch',question],['unplug',question],['off',question],['lateConsent',question]]){
    const value=await p.evaluate(({kind,text})=>{
      el('followMode').click()
      if(kind==='lateConsent')el('headsetMode').click()
      lineStart(kind==='draft'?'待修改':'')
      if(kind!=='unheld')signal('held')
      signal('cut')
      if(kind==='blur')window.dispatchEvent(new Event('blur'))
      if(kind==='touch')for(const e of ['pointerdown','pointerup'])document.dispatchEvent(new PointerEvent(e))
      if(kind==='unplug')signal('wired')
      if(kind==='off')el('dailyMode').click()
      if(kind==='lateConsent')el('followMode').click()
      if(kind==='partial')heard(text);else whole(text)
      signal('done')
      if(kind==='off'||kind==='unplug'){el('headsetMode').click();signal('on')}
      return [sent.splice(0),words.value,el('followMode').getAttribute('aria-pressed')]
    },{kind,text})
    const revoke=kind==='off'||kind==='unplug'
    assert.deepEqual(value,[[],revoke?'':(kind==='draft'?'待修改 ':'')+text,revoke||kind==='blur'?'false':'true'],kind)
  }
  assert.deepEqual(await p.evaluate(text=>{
    const calls=[]
    Pocket.askSpoken=(id,next,title,q,item,generation,later,offset,total)=>calls.push([id+1===next,next===rid,title,q,item,generation,later,offset,total])
    el('followMode').click();lineStart();signal('held');signal('resumed')
    const heardMs=stageAct.timeFor(4)*1000+1
    voiceStart=performance.now()-heardMs-900 // delayed WebView callback
    whaleReceive({type:'interruption',text:'held',rid,heardMs});signal('cut');whole(text)
    const title=current;interrupt()
    const media=gen=>whaleReceive({type:'media',state:{group:'一起看视频',item:'v1',generation:gen,playing:true,ms:5800,name:'海风'}})
    media(3)
    const reset=el('followMode').getAttribute('aria-pressed')
    el('followMode').click();lineStart();signal('held');signal('resumed');signal('done')
    const stayed=speaking&&!audio.paused&&calls.length===1
    lineStart();signal('held');signal('cut');media(4);whole(text);signal('done')
    const held=words.value
    el('followMode').click();lineStart()
    voiceStart=performance.now()-stageAct.timeFor(10)*1000-1
    signal('held');signal('cut');whole(text)
    interrupt()
    lineStart();signal('held');signal('cut');whaleReceive({type:'mediaChange',seek:true});whole(text)
    return [reset,stayed,held,el('followMode').getAttribute('aria-pressed'),
      calls.map(x=>[...x.slice(0,2),x[2]===title?'game':x[2],...x.slice(3)]),sent]
  },question),['false',true,question,'false',[
    [true,true,'game',question,'',-1,false,4,17],[true,true,'一起看视频',question,'v1',4,false,10,17]],[]])
  assert.deepEqual(errors,[])
  if(width===480)await followRetry(p,question)
  assert.deepEqual(errors,[])
  console.log('PASS headset',width,'consent, hold, resume, cut, review, follow-up, retries, media change, manual mic, editing and stale callbacks')
 }finally{await p.close()}
}
;(async()=>{
 const browser=await chromium.launch()
 try{
 for(const width of [480,640])await headset(browser,width)
 for(const width of [480,640])await queuedSpeech(browser,width)
 for(const width of [480,640])await notice(browser,width)
 await dictation(browser)
 await reviewMic(browser)
 for(const width of [480,640])await duo(browser,width)
 for(const width of [480,640])await betweenFilms(browser,width)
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
