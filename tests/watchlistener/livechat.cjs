// Test the Android page in Chromium. Only the native voice callbacks are simulated.
const assert=require('node:assert/strict')
const {pageFor,chromium}=require('../performance.cjs')

function nativeVoice(){
  const calls=window.calls={mode:[],listen:[],sent:[],voice:[],received:[]}
  Object.assign(Pocket,{
    setInterruption(){},
    setLiveChat(on){calls.mode.push(on)},
    liveMic(){calls.listen.push(rid)},
    askSpoken(from,to,game,text,item,generation,later,offset,length){
      calls.sent.push({from,to,text,item,generation,offset,length})
    },
    ask(game,text){calls.sent.push({text})},
    askVideo(game,text){calls.sent.push({text})},
    speak(line){calls.voice.push(line)},
    delivered(id,ticket){calls.received.push(ticket)}
  })
  window.packet=(type,text='',id=rid,extra={})=>whaleReceive({type,text,rid:id,...extra})
  window.signal=(name,id)=>packet('interruption',name,id)
  window.allowAside=()=>{
    calls.ahead=[]
    Pocket.listenAhead=()=>calls.ahead.push(rid)
    window.ahead=(type,text,id=rid)=>packet(type,text,id,{ahead:true})
  }
  window.dictate=(text,id=rid)=>{
    packet('listening','',id)
    packet('partial',text,id)
    packet('recognizing','',id)
    packet('candidate',text,id)
    packet('draft',text,id)
  }
  window.answer=(ticket,line)=>{
    packet('reply','',rid,{line,mood:'倾听',ticket})
    packet('pcm','',rid,{track:'11223300'.repeat(6)})
    packet('mouth','',rid,{shape:'2'})
  }
}

async function run(browser,width){
  const errors=[],p=await pageFor(browser,'base',width,errors)
  p.setDefaultTimeout(3000)
  const calls=()=>p.evaluate(()=>calls)
  const observing=async ms=>{
    const state=await p.evaluate(ms=>{
      if(film)whaleReceive({type:'media',state:{...film,ms}})
      return [whaleSampleMode(),whaleDelivery(),film?.ms??null]
    },ms)
    assert.deepEqual(state,[3,'busy',width===640?ms:null],'local sampling without a competing model turn')
  }
  const prefs=async()=>{await p.click('#extra');await p.click('#options')}
  const opening=async mode=>{
    await prefs()
    await p.click('#liveMode')
    assert.equal((await calls()).mode.at(-1),true)
    await p.evaluate(mode=>signal(mode),mode)
    await p.waitForSelector('#liveEnd')
    assert.ok(await p.evaluate(()=>{
      const b=el('liveEnd').getBoundingClientRect()
      return el('liveEnd').contains(document.elementFromPoint(b.x+b.width/2,b.y+b.height/2))
    }),'hang-up must be directly reachable')
  }
  const listening=async n=>{
    await p.waitForFunction(n=>calls.listen.length>=n,n)
    const {listen}=await calls()
    assert.equal(listen.length,n,'duplicate microphone open')
    assert.equal(new Set(listen).size,n,'old microphone id reused')
    return listen.at(-1)
  }
  try{
    await p.evaluate(nativeVoice)
    if(width===640)await p.evaluate(()=>whaleReceive({type:'media',state:{
      duo:true,group:'一起看视频',name:'海边的猫',item:'shore',generation:4,playing:true,ms:53000
    }}))
    // Only a positive route acknowledgement can start automatic capture.
    await prefs()
    assert.equal(await p.getAttribute('#dailyMode','aria-pressed'),'true')
    assert.match(await p.textContent('#interruptNote'),/云端/)
    await p.click('#liveMode')
    assert.deepEqual((await calls()).listen,[])
    await p.evaluate(mode=>signal(mode),width===640?'blocked':'denied')
    assert.equal(await p.isVisible('#liveEnd'),false)
    assert.deepEqual((await calls()).listen,[])
    await p.click('#fold')

    // Silence, two spoken turns, a short acknowledgement, then a barge-in.
    await opening('on')
    const quiet=await listening(1)
    await p.evaluate(()=>{packet('listening');packet('quiet')})
    const first=await listening(2)
    await observing(53850)
    await p.evaluate(()=>packet('liveOnset'))
    await observing(54700)
    await p.evaluate(old=>{
      dictate('过期的草稿',old)
      dictate('那是谁的船')
      packet('draft','重复送达',calls.listen.at(-1))
    },quiet)
    assert.deepEqual((await calls()).sent.map(x=>[x.text,x.from,x.to]),[['那是谁的船',first,first+1]])
    await observing(55550)
    await p.evaluate(()=>answer(31,'我猜是岸边那个人的。'))
    await p.waitForFunction(()=>calls.received.length===1)
    await observing(56400)
    assert.equal((await calls()).listen.length,2,'overlapping recorder during playback')
    await p.evaluate(()=>packet('end'))
    const second=await listening(3)
    await observing(57250)
    await p.evaluate(()=>{
      dictate('他怎么没上船')
      answer(32,'他在等站台上那只小猫。')
      signal('listening')
      packet('mouth','',rid,{shape:'3'})
    })
    assert.ok(await p.evaluate(()=>speaking&&!audio.paused&&portrait.dataset.mouth==='3'))
    await p.evaluate(()=>{
      signal('held')
      signal('resumed')
    })
    assert.equal(await p.evaluate(()=>speaking&&!audio.paused),true)
    assert.equal((await calls()).sent.length,2)
    await p.evaluate(()=>{
      const id=rid
      packet('interruption','held',id,{heardMs:780})
      signal('cut')
      packet('interruptionTurn','猫跑哪儿去了',id)
      packet('interruptionTurn','重复的追问',id)
      signal('done',id)
      packet('end','',id)
    })
    const history=(await calls()).sent
    assert.deepEqual(history.map(x=>x.text),['那是谁的船','他怎么没上船','猫跑哪儿去了'])
    for(const {item,generation} of history)
      assert.deepEqual([item,generation],width===640?['shore',4]:['',-1])
    assert.equal(history[1].from,second)
    assert.ok(history[2].offset>0&&history[2].offset<history[2].length)
    assert.equal(await p.evaluate(()=>waiting),true)
    await p.evaluate(()=>{answer(33,'在红伞后头。');packet('end')})
    const current=await listening(4)
    await p.click('#liveEnd')
    assert.equal((await calls()).mode.at(-1),false)
    await p.evaluate(id=>dictate('挂断以后的字',id),current)
    assert.equal((await calls()).sent.length,3)

    // The speaker route takes turns. No headset permission is inferred.
    if(width===640)await p.evaluate(()=>whaleReceive({type:'media',state:{...film,playing:false}}))
    await opening('speaker')
    await listening(5)
    await p.evaluate(()=>{
      dictate('门口是什么声音')
      answer(34,'听着像风铃。')
      signal('listening')
      signal('held')
      signal('cut')
      packet('interruptionTurn','串进来的话')
    })
    assert.equal((await calls()).sent.length,4)
    assert.ok(await p.evaluate(()=>speaking&&!audio.paused))
    await p.evaluate(()=>packet('end'))
    await listening(6)
    await p.click('#liveEnd')
    await p.waitForTimeout(1100)
    assert.deepEqual((await calls()).sent.map(x=>x.text),['那是谁的船','他怎么没上船','猫跑哪儿去了','门口是什么声音'])
    assert.equal((await calls()).listen.length,6,'automatic capture after hang-up')
    if(width===480){
      await opening('speaker')
      await listening(7)
      await p.evaluate(()=>{
        Pocket.retry=(_game,text)=>calls.sent.push({retry:true,text})
        dictate('雨伞是什么颜色')
        packet('error','CMD_429:1')
      })
      await p.waitForFunction(()=>calls.sent.some(s=>s.retry))
      assert.deepEqual((await calls()).sent.at(-1),{retry:true,text:'雨伞是什么颜色'})
      await p.click('#liveEnd')
    }
    assert.deepEqual(errors,[])
    console.log('PASS live chat',width,'permission, local scene updates, silence, follow-up, resume, cut, speaker and hang-up')
  }finally{await p.close()}
}

// Race the initial answer against extra speech. Silence must still let
// the first reply through, and a valid addition replaces it exactly once.
async function whileWaiting(browser){
  const errors=[],p=await pageFor(browser,'fox',640,errors)
  p.setDefaultTimeout(3500)
  try{
    await p.evaluate(nativeVoice)
    await p.evaluate(()=>{
      allowAside()
      openSheet('prefs','偏好设置')
      el('liveMode').click()
      signal('on')
    })
    await p.waitForFunction(()=>calls.listen.length)
    await p.evaluate(()=>dictate('那条船去哪儿'))
    await p.waitForFunction(()=>calls.ahead.length)
    const added=await p.evaluate(()=>{
      const id=rid,text='那只蓝色的'
      ahead('listening')
      ahead('liveOnset')
      ahead('partial',text)
      packet('reply','',id,{ticket:41,line:'被补充内容取代的回答',mood:'开心'})
      ahead('recognizing')
      ahead('candidate',text)
      ahead('draft',text)
      ahead('draft',text,id)
      packet('reply','',id,{ticket:42,line:'过期了',mood:'开心'})
      return calls
    })
    assert.deepEqual(added.voice,[])
    assert.deepEqual(added.received,[])
    assert.equal(added.sent.length,2)
    assert.equal(added.sent[1].from,added.sent[0].to)
    assert.match(added.sent[1].text,/那条船去哪儿[\s\S]*那只蓝色的/)
    await p.waitForFunction(()=>calls.ahead.length===2)
    await p.evaluate(()=>{
      ahead('listening')
      ahead('liveOnset')
      packet('reply','',rid,{ticket:43,line:'蓝船在往灯塔开。',mood:'倾听'})
      ahead('quiet')
    })
    await p.waitForFunction(()=>calls.received.length)
    const done=await p.evaluate(()=>calls)
    assert.deepEqual(done.voice,['蓝船在往灯塔开。'])
    assert.deepEqual(done.received,[43])
    assert.equal(done.sent.length,2)
    await p.evaluate(()=>packet('end'))
    await p.waitForFunction(()=>calls.listen.length===2)
    // A subtitle may already be visible while TTS is preparing its first
    // samples. The player yields on voice onset, before ASR has a result.
    await p.evaluate(()=>dictate('刚才谁在招手'))
    const pending=await p.evaluate(()=>{
      ahead('listening')
      packet('reply','',rid,{ticket:44,line:'像是岸边的人。',mood:'倾听'})
      ahead('liveOnset')
      packet('end')
      return rid
    })
    await p.waitForTimeout(240) // Longer than the wired route's rearm delay.
    await p.evaluate(id=>{
      const text='我说桥上那位'
      ahead('partial',text,id)
      ahead('recognizing','',id)
      ahead('candidate',text,id)
      ahead('draft',text,id)
      packet('pcm','',id,{track:'11223300'})
      packet('end','',id)
    },pending)
    assert.deepEqual(await p.evaluate(()=>[calls.listen.length,calls.sent.length,calls.sent.at(-1).from,
      calls.sent.at(-1).text,waiting,speaking]),[2,4,pending,'刚才谁在招手，我说桥上那位',true,false])
    await p.evaluate(()=>{
      ahead('listening')
      answer(45,'桥上是船长。')
      ahead('liveOnset')
      ahead('candidate','过期的补充')
      ahead('draft','过期的补充')
      packet('end')
    })
    await p.waitForFunction(()=>calls.listen.length===3)
    // A subtitle echo during a correction must only produce a reviewable draft.
    await p.evaluate(()=>dictate('桥上是什么呀'))
    await p.waitForFunction(()=>calls.ahead.length===5)
    await p.evaluate(()=>{
      const text='上屏里的人说的话'
      ahead('listening')
      ahead('liveOnset')
      ahead('partial',text)
      packet('reviewMic')
      ahead('candidate',text)
      ahead('draft',text)
    })
    assert.deepEqual(await p.evaluate(()=>[calls.sent.length,words.value]),[5,'上屏里的人说的话'])
    assert.deepEqual(errors,[])
    console.log('PASS live correction before reply and before PCM, silent onset, duplicate packets and echo review')
  }finally{await p.close()}
}

// Old ASR packets must not submit a question after context or focus was
// lost. Give each revocation its own session, including the pending timer.
async function revoke(browser,width,kind){
  const errors=[],p=await pageFor(browser,'base',width,errors,{initialize:page=>page.clock.install()})
  p.setDefaultTimeout(3000)
  try{
    await p.evaluate(nativeVoice)
    await p.evaluate(kind=>{
      if(kind.startsWith('ahead'))allowAside()
      whaleReceive({type:'media',state:{duo:true,group:'一起看视频',name:'海边的猫',item:'shore',generation:4,playing:true,ms:53000}})
      openSheet('prefs','偏好设置')
      el('liveMode').click()
      signal('on')
    },kind)
    await p.waitForFunction(()=>calls.listen.length)
    await p.evaluate(()=>packet('listening'))
    if(kind.startsWith('ahead')){
      await p.evaluate(()=>dictate('那条船去哪儿'))
      await p.waitForFunction(()=>calls.ahead.length)
      if(kind==='ahead-routine'||kind==='ahead-quietMode'){
        // Even without TTS, the next recorder must own its own review flag.
        await p.evaluate(type=>{
          ahead('listening')
          packet(type,'',rid,{auto:false,routine:{name:'被我逮到',steps:[9,7,12,8]},intensity:2})
        },kind.slice(6))
        await p.waitForFunction(()=>calls.listen.length===2)
        await p.evaluate(()=>{
          const text='这是上屏的声音'
          packet('listening')
          packet('liveOnset')
          packet('partial',text)
          packet('recognizing')
          packet('reviewMic')
          packet('candidate',text)
          packet('draft',text)
        })
        assert.deepEqual(await p.evaluate(()=>[calls.sent.map(s=>s.text),words.value,calls.voice]),
          [['那条船去哪儿'],'这是上屏的声音',[]],kind)
        assert.deepEqual(errors,[])
        return
      }
      await p.evaluate(kind=>{
        ahead('listening')
        ahead('liveOnset')
        ahead('partial',kind==='ahead-refusal'?'这句先别发':'那条蓝船')
      },kind)
      if(kind==='ahead-end')await p.click('#liveEnd')
      await p.evaluate(kind=>{
        const id=calls.ahead[0]
        const text=kind==='ahead-refusal'?'这句先别发':'那条蓝船'
        if(kind==='ahead-review')ahead('reviewMic','',id)
        ahead('candidate',text,id)
        ahead('draft',text,id)
        if(kind==='ahead-end')packet('reply','',id,{ticket:44,line:'已挂断',mood:'倾听'})
      },kind)
      await p.clock.fastForward(2000)
      assert.deepEqual(await p.evaluate(()=>[
        calls.sent.map(s=>s.text),calls.listen.length,calls.ahead.length,calls.voice,liveEnd.hidden
      ]),[['那条船去哪儿'],1,1,[],true],kind)
      if(kind!=='ahead-end')assert.equal(await p.inputValue('#words'),kind==='ahead-refusal'?'这句先别发':'那条蓝船')
      assert.deepEqual(errors,[])
      return
    }
    if(kind==='typing'){
      await p.click('#words')
      await p.fill('#words','我在打字')
    }
    await p.evaluate(kind=>{
      const id=calls.listen[0],text='这一幕怎么回事'
      if(kind==='game')packet('matchedGame','新游戏')
      else if(kind==='item')whaleReceive({type:'media',state:{...film,item:'pier'}})
      else if(kind==='silence'){
        packet('quiet')
        el('liveEnd').click()
      }else if(kind!=='typing'){
        packet('liveOnset')
        packet('partial',text)
        if(kind==='touch'){
          for(const e of ['pointerdown','pointerup'])document.dispatchEvent(new PointerEvent(e))
        }
        if(kind==='blur')window.dispatchEvent(new Event('blur'))
        if(kind==='background')packet('paused')
        if(kind==='unplug')signal('wired')
        if(kind==='seek')whaleReceive({type:'mediaChange',seek:true})
        if(kind==='switch')whaleReceive({type:'mediaChange'})
        if(kind==='generation')whaleReceive({type:'media',state:{...film,generation:5}})
      }
      packet('candidate',text,id)
      packet('draft',text,id)
      if(kind!=='touch')packet('quiet','',id)
      signal('on',id)
    },kind)
    await p.clock.fastForward(2000)
    assert.deepEqual(await p.evaluate(()=>[
      calls.listen.length,calls.sent,capturing,words.readOnly,el('liveEnd').hidden
    ]),[1,[],false,false,true],kind)
    if(kind==='typing')assert.equal(await p.inputValue('#words'),'我在打字')
    assert.deepEqual(errors,[])
  }finally{await p.close()}
}

;(async()=>{
  const browser=await chromium.launch({args:['--mute-audio']})
  try{
    for(const w of [480,640])await run(browser,w)
    for(const kind of ['silence','typing','touch','blur','background','unplug','seek','switch','generation','item','game',
                        'ahead-refusal','ahead-review','ahead-end','ahead-routine','ahead-quietMode'])
      await revoke(browser,480,kind)
    console.log('PASS silence, typing, tap, blur, background, unplug, seek, film and game switches, declined and stale corrections, review after silent turns')
    await whileWaiting(browser)
  }
  finally{await browser.close()}
})().catch(error=>{console.error(error);process.exitCode=1})
