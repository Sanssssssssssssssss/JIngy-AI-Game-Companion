// Use the same script as the stage, without a DOM, speech service or timers.
const assert=require('node:assert/strict')
const {test}=require('node:test')
const fs=require('node:fs')
const path=require('node:path')
const vm=require('node:vm')
const context=vm.createContext({})
vm.runInContext(fs.readFileSync(path.join(__dirname,'../duo/direction.js'),'utf8'),context)
const {delivery,expression,listeningFace,outcome}=context
const score=vm.runInContext(fs.readFileSync(path.join(__dirname,'../duo/score.js'),'utf8')+';performanceScore',context)
const schema=require('../docs/performance.schema.json')
const labels=schema.$defs.mood.enum
const cases=require('./direction/scenes.json')

test('a routine hands off to full poses only after the last voiced frame',()=>{
  const repertory=require('../duo/routines.js')
  const isolated=vm.createContext({})
  for(const file of ['direction','score'])
    vm.runInContext(fs.readFileSync(path.join(__dirname,'../duo/'+file+'.js'),'utf8'),isolated)
  const timeline=fs.readFileSync(path.join(__dirname,'../duo/perform.js'),'utf8').split('window.stageAct=')[0]
  vm.runInContext(timeline,isolated)
  const director=vm.runInContext('performanceScore',isolated)
  for(const [name,steps] of Object.entries(repertory)){
    const line='等等，刚才卡了一下……手滑了吗？'
    const request={agent:true,mood:'关心',line,routine:{name,steps},cue:5}
    const plan=director.plan(request)
    assert.equal(plan.voice,request.mood)
    assert(!director.plan(request,'',false,true).sequence)
    for(const track of ['0030','112201220011111100020','1'.repeat(104)]){
      const at=isolated.speechTimes({line,track})
      const {parts,tail}=director.choreograph(plan.sequence,line,at)
      assert.deepEqual([...parts,...tail].map(p=>p.cue),steps,name)
      assert.equal(parts[0].t,at(0))
      assert(parts.every((p,i)=>p.t<at(line.length)&&(!i||p.t-parts[i-1].t>=480)),name)
      if(steps.at(-1)>=12)assert.equal(tail.at(-1).cue,steps.at(-1))
    }
  }
})

test('报喜时连声喊能接上，转述、否定和经过的时间不能当通关',()=>{
  for(const line of ['过了过了！','我过了 过了！','过了，过了！'])assert.equal(listeningFace(line),'开心',line)
  for(const line of ['过了过了？','没过了这道门','过了过了，但又翻车了','过了两分钟','字幕写着「过了过了」'])
    assert.notEqual(listeningFace(line),'开心',line)
})

test('等待时，借来的台词不会让小鲸替玩家庆祝或难过',()=>{
  for(const source of ['热评说','弹幕说','解说员喊，','我听见队友说','她在旁边说：','广播里播报','上一届冠军说'])
    for(const event of ['我们赢了','已经过关了','我们输了','我们做到了']){
      const text=source+event
      assert.equal(listeningFace(text),'倾听',text)
    }
  for(const text of ['我们赢了，这是他说的。','我们赢了，是谁说的？','字幕里写着「通关了」','我看见她打赢了！'])
    assert.equal(listeningFace(text),'倾听',text)
})

test('等待时，推测和反问留出回答空间，最新更正可以撤回刚才的报喜',()=>{
  for(const event of ['赢了','通关了','成功了','输了']){
    for(const text of ['我们快'+event,'我估计这局我们'+event,'我们应该已经'+event,'我猜，我们'+event,
      '难道是我们'+event,'谁说我们'+event+'？','我们'+event+'，结果还没公布。']){
      assert.equal(listeningFace(text),'思考',text)
    }
  }
  for(const text of ['我们不是没赢','这次并非没有过关','没输不等于赢了','没有赢不代表我们输了','我以为咱们赢了。','我们赢了，刚才没看清。'])
    assert.equal(listeningFace(text),'思考',text)
  for(const text of ['本来以为过关了，但其实没过。','大家都说我们赢了，实际是对面赢了。','不是我们赢了而是对面赢了'])
    assert.equal(listeningFace(text),'关心',text)
})

test('亲口确认的好消息和邀请仍能接上开心或惊讶的演出',()=>{
  for(const text of ['没想到我们居然赢了！','我们这么快赢了！','我和她终于打赢了！',
    '听我说，我们赢了！','他以为我们输了，但我们赢了！','我猜错了，其实是我们赢了。',
    '字幕说还没过关，后来我们过关了！','我写的程序修好了！','赢了！要不要庆祝一下？',
    '昨天说要打赢，今天我们赢了！','不是对面赢了而是我们赢了！']){
    assert.equal(listeningFace(text),'开心',text)
    for(const [line,mood,cue] of [['太好了！','开心',6],['诶？！居然真的做到了？！','惊讶',7]]){
      const p=score.plan({line,mood,cue,intensity:3},text)
      assert.deepEqual([p.voice,p.action],[mood,cue],text+' → '+line)
    }
  }
  for(const text of ['我们赢了，先不要庆祝。','赢了！我不想庆祝。','要不要先别起哄？']){
    const p=score.plan({line:'好啊！',mood:'开心',cue:6,intensity:3},text)
    assert.deepEqual([p.final,p.action],['关心',0],text)
  }
})

for(const [source,rows] of Object.entries(cases)){
  test(source+' · 同一段对白遇到错误标签时，三档情绪都要稳住',()=>{
    for(const [question,line,wrong,expected] of rows){
      assert.ok(labels.includes(wrong)&&labels.includes(expected)&&wrong!==expected)
      for(const intensity of [1,2,3]){
        for(const mood of labels){
          const cue=labels.indexOf(mood)+1
          const take=score.plan({line,mood,cue,intensity},question)
          assert.equal(take.final,expected,question+' → '+line+' / '+mood)
          if(mood!==expected||intensity===1)assert.equal(take.action,0,question)
        }
      }
    }
  })
}

test('模型的动作编号在三档强度下都符合公开协议',()=>{
  assert.deepEqual([...vm.runInContext('emotions',context)],labels)
  for(const {properties:{mood,cue}} of schema.$defs.pose.oneOf){
    for(const intensity of [1,2,3])for(let id=0;id<=schema.properties.cue.maximum;id++){
      const take=score.plan({line:'接到了。',mood:mood.const,cue:id,intensity},'')
      assert.equal(take.action,intensity>1&&cue.enum.includes(id)?id:0,mood.const+' '+id)
    }
  }
})

const dashPackets=[
  ['外面有🐋——不过你问的是码头吧？',{word:'不过你问'},true],
  ['雾还没散，灯亮了——不过你问的是船吧？',{word:'不过你问'},true],
  ['灯亮了——也许是船。',{at:5},true],
  ['灯亮了——也许是船。',{at:4},false],
  ['灯亮了——也许是船。',{word:'许是'},false],
  ['灯亮了——也许是船。',{word:'可能'},false],
  ['也许没看清——也许是船。',{word:'也许'},false],
  ['她说「灯亮了——也许是船」。',{word:'也许'},false],
  ...['—','–','-','--','———','————'].map(mark=>['灯亮了'+mark+'也许是船。',{word:'也许'},false])
].map(([line,anchor,valid])=>[{line,mood:'讲解',beats:[{...anchor,mood:'思考'}]},valid])

test('一对破折号后按原文换神态，连接号、引文和错误位置不触发',()=>{
  for(const [row,valid] of dashPackets){
    const plan=score.plan(row,'')
    assert.equal(!!plan.hinted,valid,row.line)
    if(valid)assert.equal(plan.cut,row.line.indexOf('——')+2)
  }
})

function contractPackets(){
  const rows=[]
  for(const mood of labels)for(let cue=0;cue<=schema.properties.cue.maximum;cue++)
    rows.push({mood,cue,line:'捡到一张票。',intensity:2,beats:[]})
  const line='这里有🐋，旁边写着「等等，别走」，我看看。'
  const turn={word:'旁边',mood:'倾听'},end={word:'我看看',mood:'思考'}
  for(const beats of [
    [turn,end],[end],[{at:line.indexOf('旁边'),mood:'开心'}],
    [turn,{word:'别走',mood:'关心'}],[turn,{...end,at:line.indexOf(end.word)}],
    [{word:'走',mood:'思考'}],[null],[end,turn],[turn,turn],[end,turn,end]
  ])rows.push({mood:'讲解',cue:11,intensity:3,line,beats})
  for(const word of ['𐐀'.repeat(12),'甲'.repeat(13),'里','Ⅴ','!!'])
    rows.push({mood:'讲解',cue:'3',intensity:true,line:'这里，'+word+'。',beats:[{...turn,word}]})
  rows.push({mood:'讲解',cue:-1,intensity:-1,line:'「引语」，我看看。',beats:[end]})
  return rows
}
test('原文锚点要唯一，忽略引语内部，字数按码点，下标保持 UTF-16',()=>{
  const plans=contractPackets().slice(labels.length*(schema.properties.cue.maximum+1)).map(row=>score.plan(row,''))
  assert.deepEqual(plans.map(p=>!!p.hinted),[true,true,true,false,false,false,false,false,false,false,true,false,false,false,false,false])
  assert.equal(plans[0].mid.at,6)
})

function actingPackets(){
  const line='🫧先等等，我看看，原来还活着！'
  const first={word:'我看',mood:'思考',cue:2}
  const last={word:'原来',mood:'开心',cue:17}
  const turn={agent:true,line,mood:'倾听',intensity:2,cue:8}
  return [
    ...[17,8,'17',-1,3.1,null].map(cue=>({...turn,beats:[first,{...last,cue}]})),
    ...[9,2,17,0,'9'].map(cue=>({...turn,beats:[first,{...last,mood:'思考',cue}]})),
    {...turn,beats:[{...first,mood:'倾听',cue:1},last]},
    {...turn,beats:[{...first,at:line.indexOf(first.word)}]},
    {...turn,beats:[{...first,delay:40}]},
    {...turn,line:'她说「别动，我看看」，先等等。',beats:[first]}
  ]
}

test('同一表情可以接动作，换声点只跟表情转折',()=>{
  const [after,same,wrong,empty,string,before]=actingPackets().slice(6,12)
  for(const row of [same,wrong,empty,string])assert.ok(!score.plan(row,'').hinted)
  const follow=score.plan(after,''), lead=score.plan(before,'')
  const first=after.line.indexOf('我看'),last=after.line.indexOf('原来')
  assert.deepEqual([follow.cut,follow.gestures[0].at,follow.gestures[0].cue,follow.cues[0]],[first,last,9,2])
  assert.deepEqual([lead.cut,lead.gestures[0].at,lead.gestures[0].cue,lead.cues[0]],[last,first,1,17])
  const gesture={...before,beats:before.beats.slice(0,1)}
  const plan=score.plan(gesture,'')
  assert.equal(plan.cut,0)
  assert.equal(score.phrases(plan,()=>0).length,1)
  assert.equal(score.voiceCut(plan,gesture.line,109),0)
  assert.equal(score.plan({...gesture,intensity:1},'').gestures,undefined)
})

test('每段只用本段的动作，合并过短的中段后仍落在最后一拍',()=>{
  const [turn,mismatch]=actingPackets()
  const poses=(m,short)=>Array.from(score.phrases(score.plan(m,''),at=>at===0?0:at===m.line.indexOf('我看')?(short?200:2700):5400),p=>[p.pose,p.cue])
  assert.deepEqual(poses(turn,false),[['倾听',undefined],['思考',2],['开心',17]])
  assert.deepEqual(poses(turn,true),[['倾听',undefined],['开心',17]])
  assert.deepEqual(poses(mismatch,true),[['倾听',undefined],['开心',undefined]])
  assert.equal(score.plan({...turn,intensity:1},'').cues,undefined)
})

test('同一批原始 JSON 经 Android 解析或直接在网页演出，决策一致',
  {skip:!process.env.JSON_JAR&&'Set JSON_JAR for the JVM comparison'},()=>{
  const {execFileSync}=require('node:child_process')
  const classes=fs.mkdtempSync(path.join(require('node:os').tmpdir(),'jingy-parse-'))
  const rows=contractPackets().concat(dashPackets.map(([row])=>row),actingPackets())
  try{
    const jar=path.resolve(process.env.JSON_JAR)
    execFileSync('javac',['-encoding','UTF-8','-d',classes,'-cp',jar,
      path.resolve(__dirname,'../android/src/Performance.java'),path.join(__dirname,'direction/Parse.java')])
    const output=JSON.parse(execFileSync('java',['-cp',classes+path.delimiter+jar,'cn.xiaojing.duo.Parse'],
      {input:JSON.stringify(rows),encoding:'utf8'}))
    assert.equal(output.length,rows.length)
    rows.forEach((row,i)=>{
      const transfer=output[i]
      assert.deepEqual(score.plan(row,''),score.plan({...row,...transfer,action:transfer.cue},''),JSON.stringify(row))
      assert.equal(!!transfer.beats.length,!!score.plan(row,'').hinted)
    })
  }finally{fs.rmSync(classes,{recursive:true,force:true})}
})

for(const [face,lines] of Object.entries({
  开心:['刚才输了，但这局赢了！','昨天输了，不过这局通关了！','我们赢了，对面输了！',
    '我把对面打赢了！','赢了！你看到了吗？','我们赢了，对手没赢。'],
  关心:['上一把赢了，这局没打过。','我看见对面赢了！','差一点就赢了。','我们输了，敌方赢了。'],
  思考:['如果输了怎么办？','赢了吗？','万一翻车了呢？','我输了就学青蛙叫。','我押小猫，输了洗碗。']
})){
  for(const line of lines)test('听和说都辨明结果 · '+line,()=>{
    assert.equal(expression(line),face)
    assert.equal(listeningFace(line),face)
    assert.equal(outcome(line),face==='开心'?'':face)
    assert.equal(delivery(line,'开心').final,face)
    if(face==='开心')assert.equal(delivery('好耶！','开心',line).final,'开心')
  })
}
test('屏幕上的人和玩家分开，不把赌注当作已经输掉',()=>{
  for(const text of ['画面里「输了」，谁说的？','他输了。','过不去的是他。','如果输了怎么办？'])
    assert.equal(delivery('让我看看。','思考',text).final,'思考')
  assert.equal(listeningFace('没过多久，钟响了。'),'倾听')
})

const phrases=[
  ['倾听','我听见了'],['思考','我想想'],['讲解','原来是这样'],
  ['吐槽','嘴还挺硬'],['关心','歇一会儿'],['开心','好耶'],['惊讶','诶']
]
for(const [head,lead] of phrases){
  test(head+'开口的转折，允许说完一句再回到原表情',()=>{
    for(const [next,end] of phrases){
      if(next===head)continue
      const prefix=lead+'，', middle=end+'。'
      const beats=[{at:prefix.length,mood:next}]
      const two=delivery(prefix+middle,head,'',false,{beats})
      assert.equal(two.hinted,true)
      assert.deepEqual([two.head,two.final,two.cut],[head,next,prefix.length])
      beats.push({at:prefix.length+middle.length,mood:head})
      const three=delivery(prefix+middle+lead+'。',head,'',false,{beats})
      assert.deepEqual([three.head,three.mid?.pose,three.mid?.at,three.final,three.cut],
        [head,next,prefix.length,head,prefix.length+middle.length])
    }
  })
  test(head+'不能盖过玩家明确要求安静陪伴',()=>{
    const beats=[{at:3,mood:head==='开心'?'吐槽':'开心'}]
    for(const q of ['我又输了，别笑我。','我现在心情不好。','小鲸，陪我一会儿。']){
      const plan=delivery('在呢，我陪你。',head,q,false,{beats})
      assert.deepEqual([plan.head,plan.final,plan.cut],['关心','关心',0])
    }
  })
}
test('拒绝错位、重复、越界、引文内部和多余的转折，按本地语义完整重算',()=>{
  const line='听见了，🐋说“等等，慢点”，继续吧。'
  const at=line.indexOf('继续'),next={at,mood:'思考'}
  assert.equal(delivery(line,'倾听','',false,{beats:[next]}).cut,at)
  for(const beats of [[null],[{at,mood:'喜悦'}],[{at,mood:'倾听'}],[next,next],
      [next,{at:1,mood:'关心'}],[next,next,next],...[0,at-1,at+1,at+.1,'3',5,line.indexOf('慢点'),line.length].map(i=>[{...next,at:i}])]){
    assert.deepEqual(delivery(line,'倾听','',false,{beats}),delivery(line,'倾听'))
  }
})
test('不把逗号当变脸命令，笑点和转折等到对应的字',()=>{
  for(const [line,mood,head,anchor] of [
    ['钥匙找着了……门呢？！','惊讶','倾听','门呢'],
    ['这翅膀比船还宽。','吐槽','倾听','比船'],
    ['刚才输了，但这局赢了！','开心','关心','但这局'],
    ['等一下，钥匙找到了。怎么又锁了？','惊讶','思考','怎么']
  ]){
    const plan=delivery(line,mood)
    assert.deepEqual([plan.head,plan.final,plan.cut],[head,mood,line.indexOf(anchor)])
  }
  const plan=delivery('你说呢，原来是这样，我们赢了！','开心')
  assert.deepEqual([plan.head,plan.mid?.pose,plan.final],['倾听','讲解','开心'])
  assert.equal(delivery('蓝色，绿色，红色。','讲解').cut,0)
})

test('安静请求限制强度和动作，模型恰好猜对情绪也一样',()=>{
  for(const intensity of [1,2,3])for(const [mood,question] of [['倾听','先小声一点。'],['关心','请让我安静一会儿，我有点委屈。']]){
    const plan=score.plan({text:'嗯。',mood,intensity,action:8},question)
    assert.deepEqual([plan.head,plan.level,plan.action],[mood,1,0])
  }
  const warm=score.plan({text:'好呀。',mood:'关心',intensity:3,action:8},'陪陪我吧。')
  assert.deepEqual([warm.level,warm.action],[2,8])
})

test('确认新名字可以做轻微回应，答错、猜测和普通记事不能借机庆祝',()=>{
  const take=(question,line,intensity=3)=>score.plan({line,mood:'开心',cue:6,intensity},question)
  for(const [kind,name] of [['队名','云雀'],['代号','枫叶'],['绰号','散步星']]){
    const q=kind+'叫'+name+'，帮我记住。'
    for(const line of ['嗯，'+name+'。','好，'+name+'。']){
      const p=take(q,line)
      assert.deepEqual([p.voice,p.level,p.action],['倾听',2,0])
      assert.equal(take(q,line,1).level,1)
    }
    for(const line of ['好，小树。','嗯，应该是'+name+'。','好，不叫'+name+'。'])
      assert.equal(take(q,line).level,1)
  }
  assert.equal(take('这次在船上集合，记下。','嗯，船上集合。').level,1)
})

test('卡关时拒绝攻略仍能获得陪伴，拒绝陪伴或要求安静时保留低强度',()=>{
  for(const q of ['一直过不去，先别给提示。','这关过不去，不要告诉我解法。']){
    const plan=(extra,intensity=3)=>score.plan({line:'我陪你。',mood:'倾听',cue:1,intensity},q+extra)
    const p=plan('')
    assert.deepEqual([p.voice,p.level,p.action],['关心',2,0])
    assert.equal(plan('',1).level,1)
    for(const extra of ['安静点。','别陪我。','别笑我。','让我一个人想。']){
      const t=plan(extra)
      assert.deepEqual([t.level,t.action],[1,0],q+extra)
    }
  }
})

test('替换主语、物件、引号和错误标签时，表情跟着说话人和台词走',()=>{
  for(const item of ['风铃','团子🐋','R-01'])for(const mood of ['讲解','思考','倾听','开心','关心','吐槽','惊讶']){
    const question='广播里写着什么？'
    assert.equal(delivery('上面写着「'+item+'」的编号。',mood,question).final,'讲解')
    const line='啊？！'+item+'居然飞起来了！'
    for(const pair of ['「」','“”','‘’','『』','""']){
      const quote=pair[0]+'好难受'+pair[1]
      assert.equal(delivery(line,mood,'刚才有人说了'+quote+'。').final,'惊讶')
    }
    assert.equal(delivery(line,mood,'我好难受。').final,'关心')
  }
})

test('结尾的开心不改变提问后起头的思考，声音按首段走',()=>{
  const text='让我想想，等叶子长出来，我来剪第一朵！'
  const beats=[{mood:'倾听',at:text.indexOf('等')},{mood:'开心',at:text.indexOf('我来')}]
  const plan=score.plan({text,mood:'思考',action:9,beats},'还记得我们说过什么吗？')
  assert.deepEqual([plan.voice,plan.mid?.pose,plan.final,plan.action],['思考','倾听','开心',9])
})

test('当场站队和自告奋勇能接动作，回忆上次的选择和报数要收住',()=>{
  const happy=(q,line,extra)=>score.plan({line,mood:'开心',cue:10,intensity:2,...extra},q)
  for(const [q,line] of [
    ['你站哪边？','我站扫帚，它是唯一会飞的。'],
    ['你押谁先跑出迷宫？','我押蜗牛，毕竟它是本地的。'],
    ['你猜谁会来敲门？','我猜是那串钥匙。'],
    ['你看，你猜它俩分头走还是一起？','我猜它俩一块儿走。'],
    ['轮到咱们了，谁先试？','我先试，给你探探风。']
  ]){
    const p=happy(q,line)
    assert.deepEqual([p.voice,p.action],['开心',10],q)
    assert.equal(happy(q,line,{reading:true}).action,0)
    assert.equal(happy('我现在很难受。'+q,line).final,'关心')
  }
  for(const [q,line] of [
    ['还记得你上次押谁吗？','我押的是蜗牛。'],
    ['谁先来的？','我先来的，他还在路上。'],
    ['你站在哪一层？','我站在通往天台的楼梯口。'],
    ['你选哪张票，报价多少？','我选的是三十元的。'],
    ['你猜这车多少钱？','我猜一百二十块。'],
    ['字幕里你选谁那句原话是什么？','我选的是小鹿。']
  ])assert.equal(happy(q,line).action,0,q)
})

test('同一局没赢也没输能接梗，两轮成绩或明确失利仍先照顾玩家',()=>{
  const tease=(q,line)=>score.plan({line,mood:'吐槽',cue:4,intensity:2},q)
  for(const result of ['既没赢也没输。','这回没有输，倒也没有赢。','没赢。但也没输！','没输。也没赢，两个铃铛同时响了。']){
    assert.notEqual(listeningFace(result),'关心',result)
    assert.equal(tease(result,'这下连奖杯都要从中间锯开。').action,4,result)
    assert.equal(tease('你看这局。',result).action,4,result)
    assert.equal(tease(result+'我有点难过。','让我来。').final,'关心')
  }
  for(const loss of ['上回没输，这回没赢。','没赢，还是没赢。','开始没输也没赢，后来我输了。','没输也没赢。加时翻车了。']){
    assert.equal(listeningFace(loss),'关心',loss)
    assert.equal(tease(loss,'这也叫技术？').action,0,loss)
  }
})

test('先惊讶地复述刚见到的动作，再猜原因，不能把猜测、引文和求证当目击',()=>{
  const react=(q,line)=>score.plan({line,mood:'惊讶',cue:7,intensity:2},q)
  for(const [actor,event,guess] of [
    ['船长','倒着划船','他可能在躲灯塔。'],
    ['猫','自己按门铃','多半是忘带钥匙了。'],
    ['园丁','给石头浇水','大概是舍不得那盆花。']
  ]){
    const line=event+'？'+guess
    const p=react(actor+event+'了。',line)
    assert.deepEqual([p.head,p.final,p.cut,p.voice,p.action],['惊讶','思考',line.indexOf(guess),'惊讶',7])
    for(const q of [actor+event+'了吗？','我猜'+actor+event+'了。','热评说'+actor+event+'了。','字幕写着「'+event+'」。',actor+'走远了。'])
      assert.equal(react(q,line).action,0,q)
    assert.equal(react(actor+event+'了，我很难受。',line).final,'关心')
  }
  assert.equal(react('车票涨到八十元。','八十元？可能把回程算进去了。').action,0)
})

test('自己猜输、朋友失利和描述笑点有不同的落点',()=>{
  const tease=(q,line)=>score.plan({line,mood:'吐槽',cue:4,intensity:2},q)
  const guess=tease('昨晚你押哪个来着？','好吧，我认输，明明是我押输了。')
  assert.equal(guess.final,'吐槽')
  assert.ok(guess.cut>0)
  assert.equal(tease('我输了，你猜对了。','我认输，我赌输了。').final,'关心')
  assert.equal(tease('哈哈哈它在干什么呀','它先把自己的轮子拧掉了！').final,'讲解')
  assert.equal(tease('它把零件藏起来了哈哈哈','它先把自己锁在外面了。').final,'吐槽')
  assert.equal(tease('哈哈哈，下一步怎么用？','你先把第二个开关按下。').final,'讲解')
})

test('同一物件的揣测、反问、庆祝和转述，换标签也保留本意',()=>{
  for(const item of ['脚印','红伞','🐋挂件'])for(const mood of labels){
    for(const [question,line,expected] of [
      ['他怎么把'+item+'藏起来了？','也许他还不想被发现。','思考'],
      ['你说这是谁的'+item+'？','我想想，多半是店长的吧？','思考'],
      ['你看这个'+item+'合适吗？','这也叫合适？明明都塞不进箱子。','吐槽'],
      ['帮我找找'+item+'。','太棒了，终于找到了！','开心'],
      ['纸上写了什么？','写的是「太棒了，找到'+item+'了！」。','讲解']
    ]){
      const p=score.plan({line,mood,cue:labels.indexOf(mood)+1,intensity:3},question)
      assert.equal(p.final,expected,line+' / '+mood)
      if(mood!==expected)assert.equal(p.action,0,line+' / '+mood)
    }
  }
})

test('省略分拍时，从不同分句里找到转折，保留字幕偏移',()=>{
  for(const item of ['小船','T-7','🐋气球'])for(const sep of ['，','……','。 ']){
    for(const [prefix,body,tail,poses] of [
      ['我再想想','原来是'+item,'太好了！',['思考','讲解','开心']],
      ['看见'+item+'了','可能是纸做的','居然真的浮起来了？！',['倾听','思考','惊讶']],
      ['字条上写「啊？！'+item+'」','我算算','原来还要两天。',['倾听','思考','讲解']],
      ['原来是'+item,'这也叫礼物？','别着急。',['讲解','吐槽','关心']],
      ['别担心','我看看'+item,'你接着说。',['关心','思考','倾听']]
    ]){
      const line=[prefix,body,tail].join(sep)
      const p=score.plan({line,mood:poses[2],cue:labels.indexOf(poses[2])+1},'')
      assert.deepEqual([p.head,p.mid?.pose,p.final],poses,line)
      assert.deepEqual([p.mid?.at,p.cut],[line.indexOf(body),line.indexOf(tail)],line)
      assert.equal(p.voice,p.final)
      const still=score.plan({line,mood:poses[2]},'',false,true)
      assert.equal(still.cut,0)
      assert.equal(still.action,0)
    }
  }
})

test('三段话的中间一拍不够长就跳过，避免重复同一个动作',()=>{
  const plan=score.plan({line:'接着吧，我想想，接着说。',mood:'倾听',beats:[
    {word:'我想想',mood:'思考'},{word:'接着说',mood:'倾听'}
  ]},'')
  for(const [t1,t2,poses] of [[820,1340,'倾听思考倾听'],[810,1400,'倾听'],[820,1339,'倾听']]){
    const times=new Map([[0,340],[plan.mid.at,t1],[plan.cut,t2]])
    const events=score.phrases(plan,i=>times.get(i))
    assert.equal(events.map(e=>e.pose).join(''),poses)
    assert.deepEqual([...events].map(e=>e.t),poses==='倾听'?[340]:[340,t1,t2])
  }
})
test('推测有不同语境，玩笑、人称动机和数字不会混在一起',()=>{
  const plan=(line,mood,question='')=>score.plan({line,mood,cue:labels.indexOf(mood)+1},question)
  const joke=plan('可能台灯也要放寒假。','吐槽','怎么又不亮了？')
  assert.deepEqual([joke.final,joke.action],['吐槽',4])
  assert.equal(plan('他可能怕打扰同伴。','吐槽','他怎么不开灯？').final,'思考')
  assert.equal(plan('电池还剩八成。','讲解','电量还剩多少？').final,'讲解')
  assert.equal(plan('大概还有两层吧？','惊讶','你猜要多久？').final,'思考')
  assert.equal(plan('你说，我在听。','吐槽','别替我难过，我想说说刚才的事。').final,'倾听')
  assert.equal(plan('这里写的是「成功」，门还没开。','开心','牌子写了什么？').final,'讲解')
  assert.equal(plan('我也很开心，真的怕来不及。','思考').final,'开心')
  assert.equal(plan('太好了，连风向都变了！','吐槽').final,'开心')
  assert.equal(plan('他才不开心呢。','开心','你说他怎么了？').final,'讲解')
  assert.equal(plan('先休息。','开心','这家伙吓得我不敢动。').final,'关心')
  assert.equal(plan('别急，我在呢。','关心').action,5)
})

test('时间限定修饰前一件事，后一个结果仍然有效',()=>{
  for(const when of ['前','之前','以前'])for(const deadline of ['出局','团灭','清零']){
    const before='在'+deadline+when
    assert.equal(listeningFace(before+'拿回了道具。'),'倾听')
    assert.equal(listeningFace(before+'获胜了！'),'开心')
    assert.equal(listeningFace(before+'又输了。'),'关心')
    assert.equal(listeningFace('我已经'+deadline+'。'),'关心')
  }
})
test('让人继续说、描述用途和指导操作时，按角色和宾语判断',()=>{
  for(const mood of labels){
    const p=line=>score.plan({line,mood,cue:labels.indexOf(mood)+1,intensity:3},'')
    for(const verb of ['念','看','讲','读'])assert.equal(p('好呀，您继续'+verb+'。').final,'倾听')
    assert.equal(p('你看这个按钮，按下它。').final,'讲解')
    assert.equal(p('我陪你看。').final,'倾听')
    const reason=score.plan({line:'拿来挂衣服的。',mood,cue:labels.indexOf(mood)+1},'这是干嘛的？')
    assert.equal(reason.final,'讲解')
  }
})
test('单标签被纠正后压低强调，保留正确的强度与显式转折',()=>{
  for(const intensity of [1,2,3]){
    const line='我猜是下一层。'
    const wrong=score.plan({line,mood:'开心',cue:6,intensity},'')
    assert.deepEqual([wrong.voice,wrong.level,wrong.action],['思考',Math.min(intensity,2),0])
    const right=score.plan({line,mood:'思考',cue:2,intensity},'')
    assert.deepEqual([right.voice,right.level,right.action],['思考',intensity,intensity===1?0:2])
    const hint=score.plan({line:'找到啦，原来如此。',mood:'开心',cue:6,intensity,
      beats:[{word:'原来',mood:'讲解'}]},'')
    assert.deepEqual([hint.voice,hint.final,hint.level,hint.action],['开心','讲解',intensity,intensity===1?0:6])
  }
})

test('先辨认难过的是谁，原因里的否定不会取消安慰',()=>{
  for(const question of ['我特别委屈，没人听我讲。','我心酸是因为他没赶上。','有点难过他没能看到这一幕。']){
    for(const mood of labels){
      const p=score.plan({line:'我在听呀。',mood,cue:labels.indexOf(mood)+1,intensity:3},question)
      assert.equal(p.final,'关心',question)
      assert.notEqual(p.action,6)
    }
  }
  for(const question of ['其实我没那么委屈。','她心酸是因为我没回去吗？','主角说“我有一点难过”。','你走了我也不会难过。']){
    const p=score.plan({line:'嗯，接着说。',mood:'倾听',cue:1},question)
    assert.notEqual(p.final,'关心',question)
  }
})
test('物理量的差异能保留后半段推断，明确的失利仍要收住',()=>{
  for(const unit of ['秒','米','度']){
    const line='相差两'+unit+'，原来起点不同。'
    const r=score.plan({line,mood:'思考',beats:[{word:'原来',mood:'讲解'}]},'有多大偏差？')
    assert.deepEqual([r.head,r.cut,r.final],['思考',line.indexOf('原来'),'讲解'],unit)
  }
  const p=score.plan({line:'只差一秒，我们还是输了。',mood:'开心',cue:6},'')
  assert.equal(p.final,'关心')
  assert.equal(p.action,0)
})
test('明确要自己解题时，错误的动作不能打扰',()=>{
  for(const q of ['我再想一下，先别给我答案。','我自己推，不用提示了。','这道题不要给我线索。']){
    const p=score.plan({line:'好，你慢慢想。',mood:'开心',cue:6,intensity:3},q)
    assert.equal(p.final,'倾听',q)
    assert.deepEqual([p.level,p.action],[1,0])
  }
})

test('转述和改口归给原来的说话人，新的请求可以接回话头',()=>{
  const plan=(question,line,mood='开心')=>score.plan({mood,line,cue:labels.indexOf(mood)+1},question)
  for(const who of ['孩子','小老板','小猫']){
    const p=plan('故事里说'+who+'很难过，地点在哪？','在北边的院子里。','讲解')
    assert.equal(p.final,'讲解')
  }
  const quiet=plan('我玩的时候先别给我讲解法。','行，我先看看。')
  assert.equal(quiet.quiet,true)
  const resume=plan('不用给我答案，只需告诉我哪个键打开背包。','按下方那个。','讲解')
  assert.equal(resume.final,'讲解')
  const ack=plan('记住，甲板归我打扫。','嗯，甲板归你。','惊讶')
  assert.equal(ack.action,0)
})
