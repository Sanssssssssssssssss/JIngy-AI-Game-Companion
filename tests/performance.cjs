// Measure actually visible cues in the Android page. No device, network or game data.
const fs=require('node:fs'),path=require('node:path'),{execFileSync}=require('node:child_process')
const {chromium}=require(process.env.PW || 'playwright')
const {values:args}=require('node:util').parseArgs({options:{
  output:{type:'string'},assets:{type:'string'},turns:{type:'string'},screens:{type:'string'},
  'replay-only':{type:'boolean'},'direction-only':{type:'boolean'}
}})
const root=path.join(__dirname,'..'),origin='https://appassets.androidplatform.net/assets/'
// Keep comparisons with older packaged stages that predate the fourth outfit.
const outfits=['base','sakura','echo']
if(!args.assets||fs.existsSync(path.join(args.assets,'portraits/fox.webp')))outfits.push('fox')
const app=args.assets?null:execFileSync(process.env.PYTHON||'python',
  ['-B','-c','import assets,sys; sys.stdout.buffer.write(assets.pocket((assets.UI/"index.html").read_text("utf-8"),True).encode("utf-8"))'],
  {cwd:path.join(root,'android')})
const fixtures=[]
function group(kind,rows){
  rows.forEach((row,i)=>fixtures.push({id:kind+'-'+(i+1),kind,...row}))
}
group('reaction',[
  {mood:'开心',line:'第一次升级，咱这就给你鼓个掌！',want:'fan',avoid:'shower'},
  {mood:'开心',line:'我为你喝彩！',want:'fan',avoid:'shower'},
  {mood:'开心',line:'我给你打气！',want:'fan',avoid:'shower'},
  {mood:'开心',line:'这下没法给你鼓掌了。',avoid:'fan'},
  {mood:'开心',line:'要是赢了我给你鼓掌！',avoid:'fan'},
  {mood:'开心',line:'他说「我为你喝彩」。',avoid:'fan'},
  {mood:'关心',line:'小猫也没等到主人，太惨了。',want:'shade',avoid:'nest'},
  {mood:'关心',line:'晚了一步，心疼。',want:'shade',avoid:'nest'},
  {mood:'关心',line:'那孩子好可怜。',want:'shade',avoid:'nest'},
  {mood:'关心',line:'别心疼，我扛得住。',avoid:'shade'},
  {mood:'关心',line:'我不心疼。',avoid:'shade'},
  {mood:'关心',line:'你心疼啦？',avoid:'shade'}
])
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
group('streamTiming',[
  ['钥匙找着了……门呢？！','惊讶','startle',8],
  ['你听这声……又是它？！','惊讶','startle',15],
  ['等一下，钥匙找到了。怎么又锁了？','惊讶','startle',12],
  ['先别动，前面有桥。居然能走？','惊讶','startle',11],
  ['我看一眼，窗户开了。又是它？！','惊讶','startle',8],
  ['这海风只认左脚是吧，刷鞋就刷鞋。','吐槽','whiteFlag',11]
].map(([line,mood,want,tail])=>({line,mood,want,reveal:2240,stream:true,
  cue:mood==='惊讶'?7:4,action:mood==='惊讶'?7:0,
  track:'1'.repeat(20)+'0'.repeat(8)+'1'.repeat(tail)})))
group('silentHead',['啊？！又来？','诶？！站起来了！','欸？！真的？'].map(line=>({
  line,mood:'惊讶',auto:true,want:'惊讶 startle',stream:true,quiet:550,cue:7,action:7
})))
// Pair different glances on each page. Repeating the same one is suppressed for 18s.
group('glanceReply',[
  ['win','开心','这局赢了！','shower'],['surprise','惊讶','啊？！又来？！','startle'],
  ['choice','思考','带帽还是带伞？','fork']
].map(([glance,mood,line,prop],i)=>({glance,line,mood,skin:outfits[i],auto:true,want:prop+' '+mood,avoidDuringSpeech:prop})))
group('setback',[
  ['我又输了。','唉。'],['我看见对面赢了！','嗯。'],['这把没打过。','呜呜……']
].map(([question,follow])=>({question,follow,line:'差一点，下一把再来。',mood:'吐槽',
  want:'关心 hug',voiceMood:'关心',avoid:'开心'})))
group('rival',['甩开对手，我赢了！','我把对面打赢了！','打过了！'].map(question=>({
  question,want:'开心 joy',avoid:'hug'
})))
group('glance',Object.entries({ask:'question',choice:'fork',tense:'clutch',win:'shower',
  lost:'shade',find:'eureka',surprise:'startle'}).map(([glance,want],i)=>({glance,want,skin:outfits[i%outfits.length],ms:1890})))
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
group('pact',[
  {line:'那就一言为定！'}, {line:'好，成交！'}, {line:'拉钩，明天还来。'},
  {line:'等等，赌约里鞠躬的是你，不是我。',mood:'思考'},
  {line:'打个赌，猜下一个是谁。'}, {line:'别拉钩。'},
  {line:'没说好啦。'}, {line:'成交？我可没答应。'}, {line:'说好了也作废。'},
  {line:'上次说好了，今天轮到我。'}, {line:'他说“一言为定”。'},
  {question:'还记得我们当初怎么说的吗？',line:'一言为定。'}
].map((c,i)=>({mood:'开心',...c,...(i<3?{want:'teamBells'}:{avoid:'teamBells'})})))
group('idle',outfits.map(skin=>({skin,watch:skin!=='base'})))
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
pairs('recall','开心','keepsake',[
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
pairs('timeline','倾听','paperVoyage',[
  ['剧情怎么走的？','开头去港口，后来见到渔夫。'],['故事讲到哪了？','起初在山脚，然后进了洞。'],['前面发生什么了？','先是黑夜，接着天亮。']
],[
  ['帮我捋一捋。','刚才在打铁。'],['剧情到哪了？','之前有船，现在好像走了。'],['发生了什么？','刚才看海，现在还一样。']
])
pairs('change','思考','finder',[
  ['和之前比呢？','原先灯还亮着，现在灭了。'],['比刚才多了啥？','刚刚只有一只，转眼成对了。'],['上回哪里不同？','前面是雪地，这会儿满地花。']
],[
  ['刚才哪里不一样？','之前没看清，现在是两朵花。'],['和之前比呢？','原先在这，现在没变。'],['你在想什么？','刚才还想睡，现在醒了。']
])
pairs('clash','倾听','clutch',[
  ['','已经到了？敌人从背后围住了！'],['','两边正隔墙交火。'],['','那只怪又扑过来了。']
],[
  ['','要是敌人扑过来呢？'],['','两边的花长满了。'],['','我和妹妹在门口对峙。']
])
pairs('crossroads','思考','fork',[
  ['','先救猫还是救狗？'],['','走大路还是走小道？'],['','你选冰还是火？']
],[
  ['','他说“去东边还是西边？”'],['','已经选了还是没选？'],['','还是算了吧？']
])
pairs('dizzy','吐槽','tangle',[
  ['','这堆符号看得我眼花。'],['','绕得我晕头转向。'],['','数字挤成一团，看晕了。']
],[
  ['','我没看晕。'],['','要是能早点发现呢？'],['','如果看晕了呢？']
])
// Keep consecutive cues together. The second prop should yield to the face.
for(const [i,[mood,first,next,id]] of [
  ['吐槽','鞋底比脸还宽。','衣领跟车轮一样。','glimmer'],
  ['惊讶','啊？！','居然真有？！','startle'],
  ['思考','选月还是日？','带帽还是带伞？','fork']
].entries()){
  group('cooldown'+i,[{line:first,want:id},{line:next,avoid:id,want:mood},
    {line:'车票归你。',mood:'开心',want:'tickets'},{line:next,avoid:id,want:mood},{line:first,want:id,reset:true}]
    .map(c=>({mood,auto:true,sequence:'group'+i,skin:outfits[i],ms:1570,...c})))
}
group('recapWait',[370,750,1340].map(delay=>({question:'从头梳理这局剧情吧。',line:'先是黑夜，后来天亮。',
  mood:'倾听',delay,ms:1750,want:'paperVoyage',avoidDuringSpeech:'paperVoyage'})))
const directions=[
  ['倾听','嗯，你接着说。','我听着呢。','在呢。'],
  ['思考','让我捋捋。','咦，哪儿去了？','像不像一只猫？'],
  ['讲解','我懂了。','两边是连着的。','原来是道暗门。'],
  ['吐槽','还装呢。','我可什么都没看见。','你再猜。'],
  ['关心','我陪你。','先歇一歇吧。','别急，我在。'],
  ['开心','好耶！','成啦！','打过了！'],
  ['惊讶','啊？！','诶？！你还真接住了！','它居然会飞！']
]
group('directed',directions.flatMap(([mood,...lines],i)=>lines.map((line,j)=>({
  mood,line,cue:i+1,action:i+1,ms:690,auto:j===1
}))))
// Natural-intensity model replies often carry a cue but no expression beats.
// Require visible changes on the punchline in the actual Android renderer.
group('dryHumour',[
  {line:'机器修好了，师傅被它锁门外了。',cue:4,want:'glimmer',skin:'fox'},
  {line:'警卫还挺客气，抓人之前先敲门。',cue:9,want:'doubleTake',skin:'echo'},
  {line:'这趟可省事，连我都给省掉了。',cue:10,want:'snicker',skin:'sakura'},
].map(c=>({...c,mood:'吐槽',action:c.cue,auto:true,ms:2260})))
group('blockedCue',[
  {line:'我听着呢。',mood:'倾听',cue:4},
  {line:'我陪你。',question:'我又输了。',mood:'开心',cue:6,voiceMood:'关心'},
  {line:'行，听你的。',question:'别笑，我认真呢。',mood:'吐槽',cue:4,voiceMood:'关心'},
  {line:'赢了吗？',mood:'开心',cue:6,voiceMood:'思考'},
  {line:'我赢了！',mood:'讲解',reading:true,cue:3,voiceMood:'讲解'},
  ...[0,12,-1,1.5,'1',true,{},[1]].map(cue=>({line:'嗯，你接着说。',mood:'倾听',cue}))
].map(c=>({...c,action:0,ms:630})))
group('actionRun',[
  {cue:1,action:1},{cue:1,action:0},{cue:2,action:0},
  {cue:1,action:0,delay:2000},{cue:2,action:2},{cue:1,action:1,reset:true}
].map(c=>({sequence:'same-run',skin:'base',line:directions[c.cue-1][1],mood:directions[c.cue-1][0],ms:540,...c})))

// One explanation after another. The lean and the double take also
// count as used when the next turn changes mood. Silence and a missing
// cue must not manufacture an action.
group('sharedMoves',[
  {line:'第一排留给小朋友。',cue:3,action:3},
  {line:'接着是窗边的座位。',cue:3,action:8},
  {line:'剩下那张给你留着。',cue:3,action:11},
  {line:'后排好像也有空位。',mood:'思考',cue:11,action:2},
  {line:'我记下啦。',cue:3,action:0},
  {line:'再往后是走廊。',cue:0,action:0,reset:true},
  {line:'红色的是出口。',cue:3,action:3},
  {line:'到门口就行。',cue:3,action:0,delay:0},
].map((c,i)=>({sequence:'shared-moves',skin:'echo',mood:'讲解',ms:570,delay:i?2210:0,...c})))

// Paired takes use the same words, clothes and voice. Judge visible motion,
// not the requested number. Sample every mood equally in the intensity sweep.
const directionStart=fixtures.length
const takesByMood=directions.map(([mood],i)=>({
  mood,line:['我听着呢。','让我捋捋。','我懂了。','还装呢。','我陪你。','好耶！','它居然会飞！'][i],
  cue:i+1,skin:outfits[i%outfits.length],want:mood,ms:980,track:'1111111111111'
}))
group('intensity',takesByMood.flatMap(t=>[1,2,3].map(intensity=>({
  ...t,intensity,action:intensity===1?0:t.cue
}))))
group('variation',[[8,1],[8,3],[8,5],[9,2],[9,4],[9,7],[10,4],[10,6],[11,2],[11,3],[11,7]]
  .map(([cue,base])=>({...takesByMood[base-1],cue,action:cue,intensity:2})))
group('restraint',[
  {mood:'开心',line:'打过了！',cue:8},
  {mood:'倾听',line:'听着呢。',cue:9},
  {mood:'讲解',line:'这是最后一页。',cue:10},
  {mood:'关心',line:'别着急。',cue:11},
  {question:'我又输了，别笑我。',line:'没事，我陪着呢。',mood:'开心',cue:10,want:'关心',avoid:'开心'},
  {question:'我现在心情不好。',line:'嗯，我陪你。',mood:'吐槽',cue:9,want:'关心',avoid:'吐槽'}
].map(c=>({...c,intensity:3,action:0,ms:770})))
// The three spoken bursts and pauses are authored independently of the text
// clock. Anchor the face and the prop to the *audible* word, including when
// the duration is not known until after playback has already started.
const scenes=[
  [['倾听','思考','惊讶'],['你说得没错，','这扇门一直都打不开，','钥匙居然在门背后！'],'startle'],
  [['讲解','倾听','关心'],['这里可以先停下，','后面那段咱们慢慢来，','喝口水吧。'],'tea'],
  [['思考','吐槽','开心'],['怎么又绕回来了，','这船长还在看倒着的地图，','总算出发啦！'],'windStep']
].map(([faces,parts,want],i)=>{
  const track=['11111111111100000111111111111111100001111111111110000',
    '111111111111110000111111111111111111000000111111110000',
    '1111111111111100000111111111111111111111111000011111111110000'][i]
  const beats=faces.slice(1).map((mood,j)=>({mood,at:parts.slice(0,j+1).join('').length}))
  return {faces,beats,mood:faces[0],line:parts.join(''),want,track,quiet:380,intensity:2,ms:track.length*80}
})
group('speechTurns',scenes)
group('streamTurns',scenes.map(c=>({...c,stream:true})))
group('quietTurns',scenes.map(c=>({...c,cue:0,intensity:1,action:0,want:''})))
// The same two gestures have room on a slow take and collide on a fast
// one. The face, lips and caption should land on the word in either case.
const setup='我还在找最后一块拼图，'
const pair={line:setup+'原来在猫爪子底下。',faces:['思考','讲解'],mood:'思考',cue:2,
  beats:[{at:setup.length,mood:'讲解',cue:3}],quiet:320,intensity:2,
  track:'1'.repeat(30)+'00000'+'1'.repeat(16)+'0000'}
const triple={...scenes[2],cue:2,beats:scenes[2].beats.map((beat,i)=>({...beat,cue:[4,6][i]}))}
const worry='我都替他捏了把汗，'
const punch={...pair,line:worry+'原来门是往外推的。',mood:'关心',cue:5,
  faces:['关心','吐槽'],beats:[{at:worry.length,mood:'吐槽',cue:16}]}
group('cueTurns',[
  {...pair,actions:[2,3],skin:'base'},
  {...pair,actions:[2,3],skin:'sakura',stream:true},
  {...pair,actions:[2,0],skin:'echo',track:'1111111111110000111111111111110000'},
  {...pair,actions:[2,0],skin:'fox',beats:[{...pair.beats[0],cue:7}]},
  {...pair,actions:[0,0],skin:'base',intensity:1},
  {...pair,action:0,faces:null,skin:'sakura',reduce:true},
  {...pair,action:0,faces:null,skin:'echo',reading:true,want:'讲解'},
  {...punch,skin:'base',actions:[5,16],landing:'comic-4'},
  {...punch,skin:'fox',stream:true,actions:[5,16],landing:'comic-4'},
  {...punch,skin:'sakura',track:'1111111111110000111111111111110000',actions:[5,0],avoid:'comic-4'},
  // Skipping a middle gesture must not restart the global cooldown.
  {...triple,actions:[2,0,6],skin:'fox'},
  {...triple,actions:[2,4,6],skin:'echo',track:('1'.repeat(30)+'00000').repeat(2)+'1'.repeat(16)+'0000'}
].map(c=>({...c,ms:c.track.length*80})))
const steady={...pair,mood:'吐槽',cue:12,line:'她连出场照都拍好了，轮子还在门口排队。',
  faces:['吐槽','吐槽'],beats:[{at:10,mood:'吐槽',cue:10}]}
group('gestureTurns',[
  {...steady,actions:[12,10],skin:'base'},
  {...steady,actions:[12,10],skin:'fox',stream:true},
  {...steady,actions:[12,0],skin:'echo',track:'1111111111110000111111111111110000'},
  {...steady,actions:[0,0],skin:'sakura',intensity:1},
  {...steady,actions:[12,0],skin:'base',stream:true,ms:1600}
].map(c=>({ms:c.track.length*80,...c})))
group('cutTurns',[
  ...scenes.map((c,i)=>({...c,want:'',ms:[580,1810,4190][i],stream:true})),
  {...pair,skin:'fox',actions:[2,0],ms:1950,stream:true,avoid:'讲解'},
  {...punch,skin:'echo',actions:[5,16],ms:3200,avoid:'comic-4'}
])
group('scrollTurns',[
  ['昨晚看见守卫把铜钥匙塞进了信箱，','可今天他一直挡在门口让我们往后退，','钥匙居然挂在门背后的钩子上！'],
  ['我跟着她念了一遍纸条上写的地址，','你刚才也陪着她在这条街上走了半天，','喝口水吧。'],
  ['好像又回到了刚才路过的那座小渔村，','船长这一整路都拿着张倒过来的地图，','总算出发啦！']
].map((parts,i)=>{
  const track='1'.repeat(28)+'00000'+'1'.repeat(30)+'0000'+'1'.repeat([23,8,10][i])+'0000'
  const beats=scenes[i].beats.map((b,j)=>({...b,at:parts.slice(0,j+1).join('').length}))
  return {...scenes[i],line:parts.join(''),beats,track,ms:track.length*80}
}))
group('readTurns',scenes.map(c=>({...c,faces:null,want:'讲解',reading:true,cue:6,action:0,quiet:0})))
group('stillTurns',scenes.map(c=>({...c,faces:null,want:'',reduce:true,cue:7,action:0,quiet:0})))
// Check the visible costume and the transition back, not just the requested ID.
group('followupWait',[
  {question:'我选了靠窗那张桌子',want:'chat-0'},
  {question:'桌上摆着一盆薄荷',want:'chat-1'},
  {question:'旁边还有本旧杂志。',want:'倾听',avoid:'chat-0'},
  {question:'有一页卷边了。',avoid:'chat-1'},
  {question:'我刚才挑的哪张桌子来着？',want:'chat-1',reset:true},
  // The chin pose is still cooling down. A reason merits thought but
  // a conversational handoff can listen, even with the same punctuation.
  {question:'薄荷为什么不能一直晒着？',want:'思考',avoid:'chat-0'},
  {question:'那你也来坐一会儿吗？',want:'chat-0',avoid:'思考'},
  {question:'小鲸，在不在呀？',want:'倾听',avoid:'think'},
  // A fast reply preempts the waiting gesture. The next question can
  // still use it if it never appeared.
  {question:'可以借我支笔吗？',reset:true,delay:90,avoid:'chat-1'},
  {question:'咱们一人画一半好不好？',want:'chat-1'},
  {question:'我过了过了！',want:'chat-5',reset:true},
  {question:'在吗？',want:'chat-0',reset:true,avoid:'思考'},
  {question:'你是不是又在偷笑啊',want:'chat-3',reset:true},
  {question:'哈哈哈，他是倒着走进来的！',want:'chat-3 joy',reset:true},
  {question:'她说「哈哈哈，绝了」。',avoid:'joy',reset:true},
  {question:'弟弟在隔壁笑喷了。',avoid:'chat-3',reset:true},
  {question:'哈哈，其实我心里有点难过。',want:'chat-4',avoid:'joy',reset:true},
  {question:'你给小面包起个名字呗。',want:'chat-2 miniNote',reset:true},
  {question:'别给它起名字啦。',avoid:'chat-2',reset:true},
  {question:'姐姐说你给它取个名字。',avoid:'miniNote',reset:true},
  {question:'窗外飘过一只风筝。',delay:5380,reset:true,want:'chat-0 blink'},
  {question:'咦，卖票的竟然也在排队。',want:'惊讶 miniWow',reset:true},
  {question:'要是她居然猜对了呢？',avoid:'miniWow',reset:true},
  {question:'“哇，水里有人！”这是字幕。',avoid:'miniWow',reset:true},
  {question:'它叫得那么逗，我刚才还在笑呢，突然心里有点酸。',want:'chat-4 hug',avoid:'joy',reset:true},
  {question:'笑归笑，我这杯柠檬水怎么突然有点酸了。',avoid:'hug',reset:true},
  {question:'刚才提到的渡口叫什么？',hold:'chat-1',delay:2040,quiet:330,reset:true},
  {question:'我想跟你说件事。',hold:'chat-0',delay:2760,quiet:250,reset:true},
  {question:'她怎么知道那封信是假的？',delay:9800,reset:true,waitFor:['chat-1','思考','blink','chat-1']},
  {question:'刚才那个人在干嘛？',delay:5900,reset:true,waitFor:['chat-1','思考','blink']},
  {question:'我有点难过，可以陪我一会儿吗？',delay:5700,reset:true,waitFor:['chat-4','关心'],avoid:'思考'}
].map(c=>({delay:1130,...c,line:'嗯。',mood:'倾听',skin:'fox',sequence:'same-seat',ms:350})))
group('conversation',[
  {line:'我猜是他，窗子好像开了。',mood:'思考',want:'chat-1',skin:'fox'},
  {line:'开头画的是海，后面画的是岛。',mood:'讲解',want:'chat-2',skin:'echo'},
  {line:'这间小屋真漂亮，咱俩也住这儿吧！',mood:'开心',want:'chat-5',skin:'sakura'},
  {line:'别着急，我在这里陪着你。',mood:'关心',want:'chat-4',skin:'base'},
  {line:'我又想了一遍，最开始两条岔路是相通的，旧车站就在坡下。',mood:'思考',want:'chat-1',skin:'sakura',latePhrase:2650},
  {line:'先看最左边的颜色，再沿着水里最亮的那一行倒影找，最后一个是蓝色。',mood:'讲解',want:'chat-2',skin:'fox',latePhrase:3380}
])
// The same long breath can accompany her own words, finish a quote, or
// belong to a line she's reading. A supporting motion must yield to the
// speaker, the next expression and the user's motion setting.
const asideLine='车里的人都把窗户打开了，车站那只猫还在睡。'
const phraseTrack='1'.repeat(25)+'0000'+'1'.repeat(25)
group('phrasing',[
  {line:'他说「下一站我就回家」，我有点舍不得他走。',mood:'关心',cue:5,skin:'base',phraseAt:2320,want:'chat-4'},
  {line:'真会挑，'+asideLine,mood:'吐槽',cue:9,beats:[{at:4,mood:'惊讶'}],skin:'sakura',
    track:'111110000'+phraseTrack,stream:true,align:true,phraseAt:3040,want:'startle'},
  {skin:'echo',auto:true,phraseAt:2320},
  {skin:'fox',line:'「'+asideLine+'」',avoid:'chat-2'},
  {skin:'base',reading:true},
  {skin:'sakura',intensity:1},
  {skin:'echo',reduce:true},
  {skin:'fox',beats:[{at:asideLine.indexOf('车站'),mood:'思考'}],want:'思考'}
].map(c=>({line:asideLine,mood:'讲解',cue:3,track:phraseTrack,ms:3600,...c})))
// An unsolicited remark and a reply share the same second-clause timing.
// A quiet or dry line should never acquire a triumphant wink.
group('aside',[
  {line:'桥底下是星星，桥面才是河。',mood:'讲解',skin:'fox',want:'chat-2'},
  {line:'帽子在这儿，人是不是也没走远？',mood:'思考',skin:'echo',want:'倾听 思考',avoid:'chat-0'},
  {line:'进门要排队，出门还得取号。',mood:'吐槽',skin:'base',want:'chat-1',avoid:'chat-5'},
  {line:'捉迷藏冠军，连领奖都没来。',mood:'吐槽',skin:'sakura',intensity:1},
  {line:'我想再看一眼。',mood:'倾听',skin:'fox',avoid:'chat-0'}
].map(c=>({...c,auto:true})))
// Long introductions allow an earlier blink to cool down. The stream test
// supplies measured cadence after playback starts. An unmeasured stall, a
// short dip and a quiet tail must not be interpreted as a phrase break.
const breathLead='1'.repeat(39)
group('breath',[
  {skin:'base',want:'blink',track:breathLead+'0000000111111'},
  {skin:'fox',want:'blink',track:breathLead+'0000000111111',stream:true,align:true},
  {skin:'sakura',track:breathLead+'0000000111111',stream:true},
  {skin:'echo',track:breathLead+'0001111100000000'}
].map(c=>({...c,reading:true,mood:'讲解',line:'每张卡片的背后都画着一枚月亮，翻过来看看。'})))
group('comic',[
  {line:'队长把自己的通缉令贴歪了。',cue:12,skin:'fox',auto:true},
  {line:'本店不卖水，只出售杯底的冰。',cue:13,skin:'echo'},
  {line:'那个……地图的背面也挺好看的。',cue:14,skin:'sakura'},
  {line:'行吧，我认栽。',cue:15,skin:'base'},
  {line:'排半天的队，领了个排队号码。',cue:16,skin:'fox',auto:true},
  {line:'连裁判也跟着跳起来啦！',cue:17,skin:'echo',mood:'开心'}
].map(c=>({mood:'吐槽',...c,want:'comic-'+(c.cue-12)})))
group('noComic',[
  {line:'我陪你坐一会儿。',question:'我现在想静一静。',cue:17},
  {line:'「我认栽」是他说的。',cue:15},
  {line:'假如我认输呢？',cue:15},
  {line:'又是它啊。',cue:14,intensity:1},
  {line:'全是空盒。',cue:13,reduce:true},
  {line:'他先往前走。',cue:12,reading:true}
].map(c=>({mood:'吐槽',...c})))
group('playingAlong',[
  {question:'能帮他圆个场？',line:'那根线呀，是我留着钓星星的。',mood:'开心',cue:12,want:'开心',avoid:'讲解'},
  {question:'你给这俩发个奖呗。',line:'这奖就叫双人落水奖！',mood:'吐槽',cue:12,want:'finMedal'},
  {question:'先不要给我发奖。',line:'这奖就叫大风奖啊。',mood:'吐槽',avoid:'finMedal'},
  {question:'主持人把奖给谁了？',line:'获奖者是去年的队长。',mood:'讲解',avoid:'finMedal'},
  {question:'这头盔合适吗？',line:'帽檐再压低一点，连路都省得看了。',mood:'吐槽',cue:12,want:'倾听 吐槽',avoid:'chat-0'}
])
group('hush',[{skin:'fox',want:'nod'},{reduce:true,avoid:'nod'},{cut:true}])
if(args['direction-only'])fixtures.splice(0,directionStart)
// Deliberately mismatched directions still exercise the original semantic
// rubric. Report the mismatches for model review, and separately require the
// renderer to follow the given face, voice and compatible cue. Replay each
// with a coherent direction as a control for the original emotional target.
const mislabelled={
  guard:['关心','关心','思考'],blockedCue:[null,'关心','关心','思考'],
  setback:['关心','关心','关心'],stuck:['关心','关心','关心'],twist:['惊讶','惊讶','惊讶'],
  restraint:[null,null,null,null,'关心','关心'],noComic:['关心']
}
for(const c of fixtures.slice()){
  const expected=mislabelled[c.kind]?.[Number(c.id.split('-')[1])-1]
  if(!expected)continue
  fixtures.push({...c,id:c.id+'-control',mood:expected,voiceMood:expected,action:0})
  c.review=expected
}
const sessions=new Map()
// A synthetic watch_bench trace also contains model requests, image data
// and unreleased turns. Only replay captions and silent direction.
function deliveredTurn(row){
  if(!row.delivered)return row
  const {spoken,cue,intensity,beats,routine}=row.delivered
  const show={routine,cue,intensity,beats,question:row.input.question,
    auto:!row.input.question,session:row.id.replace(/-\d+$/,'')}
  if(spoken==='安静'&&routine)return {...show,line:''}
  if(row.outcome!=='spoken')return null
  const split=spoken.indexOf('|')
  if(split<=0)throw Error('Missing spoken mood in watch_bench trace')
  return {...show,line:spoken.slice(split+1),mood:spoken.slice(0,split)}
}
const replays=args.turns?fs.readFileSync(args.turns,'utf8').trim().split(/\r?\n/).filter(Boolean).map((raw,i)=>{
  const turn=deliveredTurn(JSON.parse(raw))
  if(!turn)return null
  const {line,question,mood,reading,via,track,auto,session,cue,beats,intensity,routine}=turn
  if((!line&&!routine)||typeof line!=='string'||line==='安静'||(track&&!/^[0-3]+$/.test(track)))
    throw Error('Expected a spoken turn with optional 80 ms track on line '+(i+1))
  // Keep one playthrough on one page. Never pass game names to the page or log.
  if(session!=null&&!sessions.has(session))sessions.set(session,sessions.size)
  return {id:'replay-'+(i+1),kind:'replay',question,line,mood,reading,via,track,auto,cue,beats,intensity,routine,
    sequence:sessions.get(session)}
}).filter(Boolean):[]
if(args['replay-only']&&!replays.length)throw Error('Supply spoken turns for --replay-only')

// This runs inside the real page. Send only inputs the host would send.
// The short cases stop early, after the expected effect has had time to paint.
async function drive(c){
  interrupt();fill('');mute.setAttribute('aria-pressed','false')
  const packet=(type,payload={})=>whaleReceive({type,rid,...payload})
  const {kind}=c,wait=ms=>new Promise(resolve=>setTimeout(resolve,ms))
  if((c.line||c.routine)&&(c.reset||c.sequence==null||window.sequence!==c.sequence)){
    packet('watch',{on:false});packet('watch',{on:true})
    window.sequence=c.sequence
  }
  const inventory=[...document.querySelectorAll('#touch .decal,#charm')]
  const bubbles=['pages','memory','swimmer','bearings','loot','dots','miniHug','miniJoy','miniPeek','miniAsk','miniNap','miniNote','miniWow']
    .map(id=>[({miniHug:'hug',miniJoy:'joy',miniPeek:'peek',miniAsk:'think',miniNap:'nap'})[id]||id,document.querySelector('#thought .'+id)])
  const seen={},log=[],errors=[],curve=[],semantic=[],spokenFaces=[]
  const rubric=c.review?semantic:errors
  const measure=kind==='intensity'||kind==='variation'
  const bursts=c.faces?[...c.track.matchAll(/[123]+/g)].map(({index,0:s},i)=>({
    from:index*80,to:(index+s.length)*80,face:c.faces[i],offset:i?c.beats[i-1].at:0
  })):[]
  // The caption is laid out immediately. Check the row containing the
  // current word against the scroll viewport, not just textContent.
  function wordVisible(offset){
    const cap=el('caption'),box=cap.getBoundingClientRect()
    if(cap.textContent!==c.line)return false
    for(const row of cap.children){
      if(offset<row.textContent.length){
        const r=row.getBoundingClientRect()
        return r.top>=box.top-2&&r.bottom<=box.bottom+2
      }
      offset-=row.textContent.length
    }
    return false
  }
  const now=()=>Math.round(performance.now()-start)
  const visible=node=>{
    if(!node||+getComputedStyle(node).opacity<.25||!node.checkVisibility({opacityProperty:true,visibilityProperty:true}))return false
    const box=node.getBoundingClientRect()
    return box.width>1&&box.height>1&&box.right>0&&box.bottom>0&&box.left<innerWidth&&box.top<el('talk').getBoundingClientRect().top
  }
  let state='',maxGap=0,last=0,voice,caption,capture,charm,phrase,scrolled=false
  const start=performance.now()
  function sample(){
    const ms=now(),props=inventory.filter(visible).map(n=>n.id)
    const cloud=bubbles.filter(([,n])=>visible(n)).map(([id])=>id)
    const body=visible(el('gesture'))?portrait.dataset.gesture:visible(portrait)?portrait.dataset.pose:''
    if(body?.startsWith('comic-')){
      if(kind==='noComic')rubric.push('untimely gesture')
      if(stage.dataset.beat!=='rest'&&!(c.routine&&!c.line&&stage.dataset.beat==='idle'))errors.push('gesture during speech')
      const atlas=(portrait.dataset.skin==='base'?'':portrait.dataset.skin+'-')+'comic.webp'
      const frame=el('gesture'),sheet=frame.querySelector('canvas')?.dataset.sheet
      if(sheet?sheet!==atlas:!frame.style.backgroundImage.endsWith('/'+atlas+'")'))errors.push('wrong outfit')
    }
    if(kind==='followupWait'&&voice==null&&body==='讲解'&&seen['chat-1']==null)
      errors.push('answer pose flashed before recall')
    if(c.hold&&voice==null&&ms>=650&&body!==c.hold)errors.push('lost listener before onset')
    const mouth=portrait.dataset.mouth
    const cues=[...props,...cloud,body].filter(Boolean)
    const variant=portrait.dataset.variant
    if(variant&&visible(portrait)&&mouth!=='0'){
      if(c.reduce||c.reading||!visible(portrait.querySelector('.lip .vowel')))errors.push('invalid speaking variant')
      if((kind==='conversation'||kind==='aside')&&ms-voice<(c.latePhrase||500))errors.push('changed before intended clause')
      cues.push(variant)
    }
    const motions=el('touch').getAnimations()
    const action=motions.find(a=>a.id.startsWith('cue-'))
    if(action){
      const tail=c.routine&&stage.dataset.beat===(c.line?'rest':'idle')&&mouth==='0'
      if(!tail&&(voice==null||stage.dataset.beat!=='speak'))errors.push('action outside speech')
      if(visible(portrait)&&getComputedStyle(el('touch')).transform!=='none')cues.push(action.id)
    }
    const support=motions.find(a=>a.id.startsWith('phrase-'))
    if(support&&visible(portrait)&&getComputedStyle(el('touch')).transform!=='none'){
      if(voice==null||stage.dataset.beat!=='speak'||action||c.reduce||c.reading||c.intensity===1||
          phrase&&phrase!==support)errors.push('unexpected phrase motion')
      phrase=support
      cues.push(support.id)
    }
    if(props.includes('charm'))charm=el('charm').dataset.atlas+' '+el('charm').style.backgroundPosition
    if(voice!=null&&c.avoidDuringSpeech&&props.includes(c.avoidDuringSpeech))errors.push('duplicated wait cue')
    if(props.length>1)errors.push('stacked '+props.join('+'))
    if(kind==='glance'&&el('caption').textContent!==caption)errors.push('changed caption')
    if(voice!=null&&(c.reading||c.reduce||kind==='reduce')&&(props.length||visible(el('gesture'))))errors.push('unwanted '+[...props,body])
    if(stage.dataset.beat==='speak'){
      // The final face can settle after playback, or be visible before the
      // first vowel. Only credit a visible pose while the line is voiced.
      if(kind==='replay'&&voice!=null&&body&&body===portrait.dataset.pose&&/^[123]$/.test(mouth)&&
          spokenFaces.at(-1)?.mood!==body)spokenFaces.push({ms,mood:body})
      if(c.intensity===1&&(props.length||visible(el('gesture'))||variant))errors.push('loud accent on quiet line')
      if(kind==='readTurns'&&body!=='讲解')errors.push('acted quoted line')
      if(c.faces&&voice==null&&(props.length||action||mouth!=='0'))errors.push('performed before voice')
      if(voice!=null&&measure&&visible(portrait)){
        // Screen displacement of the face centre, normalized to a 480px screen.
        const node=el('touch'),css=getComputedStyle(node),m=new DOMMatrixReadOnly(css.transform)
        const [ox,oy]=css.transformOrigin.split(' ').map(parseFloat)
        const x=node.offsetWidth*.5-ox,y=node.offsetHeight*.32-oy
        const pos=m.transformPoint({x,y})
        curve.push([ms-voice,...[pos.x-x,pos.y-y].map(n=>Math.round(n*4800/innerWidth)/10)])
      }
      if(voice!=null&&bursts.length){
        const t=ms-voice,open=visible(portrait.querySelector('.lip .vowel'))
        if(el('caption').scrollTop>0)scrolled=true
        for(const [i,b] of bursts.entries()){
          if(body===b.face&&(bursts[i-1]?.face!==b.face||t>=b.from))b.acted??=t
          if(t>=b.from&&t<b.to){
            if(open)b.lips??=t
            if(wordVisible(b.offset))b.caption??=t
            if(t>=b.from+230&&t<b.to-150&&body!==b.face)errors.push('lost '+b.face)
          }
        }
        if(!bursts.some(b=>t>=b.from-40&&t<=b.to+145)&&open)errors.push('mouth during pause')
      }
    }
    if(kind==='guard'&&(cues.includes('开心')||props.some(id=>['shower','fan','finMedal'].includes(id))))rubric.push('false win')
    if((kind==='reduce'||c.reduce)&&(mouth!=='0'||cloud.length||el('touch').getAnimations().length))errors.push('motion')
    if(kind==='idle'&&mouth!=='0')errors.push('idle mouth')
    if(kind==='hush'){
      if(speaking||mouth!=='0'||waiting)errors.push('talking after hush')
      const body=new DOMMatrixReadOnly(getComputedStyle(el('touch')).transform)
      if(body.m42>innerWidth*.005)cues.push('nod')
    }
    if((kind==='cancel'||kind==='cutTurns')&&stage.dataset.beat==='idle'&&(mouth!=='0'||props.length||cloud.length))errors.push('stale')
    if(mouth!=='0')cues.push('voiced')
    if(takes.get(portrait)?.step>0){
      if(kind==='breath'&&voice!=null&&(!c.want||ms-voice<39*80||ms-voice>=46*80))errors.push('blink outside breath')
      cues.push('blink')
    }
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
  }else if(kind==='hush'){
    ask('这段你先别说话')
    packet('quietMode',{text:'好，等你叫我。'})
    await observe(c.cut?150:1010)
    if(el('caption').textContent!=='好，等你叫我。'||el('touch').getAttribute('aria-busy')==='true')
      errors.push('did not settle')
    if(c.cut){
      const previous=rid,nods=el('touch').getAnimations()
      ask('我回来了，刚刚放的是什么？')
      packet('quietMode',{rid:previous,text:'过期的留白'})
      await wait(440)
      if(!waiting||el('caption').textContent==='过期的留白'||nods.some(a=>a.playState==='running'))
        errors.push('stale hush')
      interrupt()
    }
  }else if(kind==='mic'){
    mic.click();packet('listening');await observe(460)
    packet('partial',{text:c.partial});await observe(980)
    packet('recognizing');await observe(600)
    packet('draft',{text:c.partial});await observe(530)
  }else if(kind==='glance'){
    caption=el('caption').textContent;packet('glance',{text:c.glance});await observe(c.ms)
  }else{
    if(c.auto)packet('watch',{on:true})
    if(kind==='glanceReply'){
      await wait(1820);packet('glance',{text:c.glance});await observe(650)
    }
    if(!c.auto)ask(c.question||'你觉得呢？')
    if(c.delay)await observe(c.delay)
    // Read only visible cels during the wait. A hidden expression, or the
    // right animation on the subsequent reply, cannot satisfy this check.
    if(c.waitFor){
      let i=0
      for(const [,state] of log)if(state.split(' ').includes(c.waitFor[i]))i++
      if(i!==c.waitFor.length)errors.push('waiting for '+c.waitFor[i])
    }
    if(c.via){packet('agentResearch');await observe(1970)}
    if(c.routine&&!c.line){
      packet('routine',{routine:c.routine,auto:c.auto,intensity:c.intensity})
      await observe(1300*c.routine.steps.length)
      if(speaking||waiting||seen.voiced!=null||portrait.dataset.mouth!=='0')errors.push('silent direction spoke or stalled')
    }
    else if(!c.line)await observe(c.ms||620)
    else{
      if(c.via)packet('agentSource',{via:'example.org'})
      packet('reply',{line:c.line,mood:c.mood,reading:c.reading,cue:c.cue,beats:c.beats,intensity:c.intensity,routine:c.routine})
      if(!speaking)throw Error('reply not accepted '+c.id)
      if(c.voiceMood&&window.spokenMood!==c.voiceMood)rubric.push('voice '+window.spokenMood)
      if(c.review&&window.spokenMood!==c.mood)errors.push('overrode model voice')
      const track=c.track||(c.reveal?'01332223222332100002333222200000':
        Array.from(c.line,v=>/[，。？！…]/.test(v)?'00':'12').join(''))
      packet('pcm',{track:c.stream?'':track})
      if(c.quiet){
        packet('mouth',{shape:'0'});await observe(c.quiet)
        if(seen.startle!=null||seen['惊讶']!=null||seen.voiced!=null)errors.push('acted before onset')
      }
      const frameStart=performance.now()
      voice=now()
      const duration=['replay','rest','timing','streamTiming','reaction','comic','noComic','conversation','aside','breath','playingAlong'].includes(kind)?track.length*80:c.ms||1250
      let prev=-1,aligned=false
      while(performance.now()-frameStart<duration){
        const i=Math.floor((performance.now()-frameStart)/80)
        if((c.align||kind==='streamTiming'||c.stream&&c.faces)&&!aligned&&i>=5){
          packet('cadence',{text:Math.round(performance.now()-frameStart)+'|'+track})
          aligned=true
        }
        const shape=track[i]||'0'
        if(shape!==prev)packet('mouth',{shape})
        prev=shape
        sample();await wait(measure?14:32)
      }
      if(kind==='cancel'||kind==='cutTurns'){
        const old=rid
        interrupt()
        if(kind==='cutTurns')packet('cadence',{rid:old,text:'400|'+track})
        packet('mouth',{rid:old,shape:'3'});packet('end',{rid:old})
        await observe(kind==='cutTurns'?track.length*80-duration+150:780)
        if(kind==='cutTurns'&&(stage.dataset.beat!=='idle'||portrait.dataset.pose!=='倾听'||speaking))errors.push('resumed after cut')
      }else{
        packet('end');await observe(c.routine?1300*(c.routine.steps.length-1):kind==='rest'||kind==='replay'||c.landing?400:100)
        if(c.landing&&seen[c.landing]==null)errors.push('missing final drawing '+c.landing)
        if(stageAct.speaking||portrait.dataset.mouth!=='0')errors.push('failed to close')
        if(kind==='comic'){
          if(c.auto){
            interrupt();await observe(150)
            if(visible(el('gesture')))errors.push('stuck through interruption')
          }else{
            await observe(1340)
            if(visible(el('gesture'))||portrait.dataset.pose!=='倾听')errors.push('old face after gesture')
          }
        }
        if(c.follow){
          ask(c.follow);await observe(860)
          if(portrait.dataset.pose!=='关心')rubric.push('dropped comfort')
          ask('我赢了！');await wait(140)
          if(portrait.dataset.pose!=='开心')errors.push('stuck in comfort')
        }
      }
    }
  }
  if(kind==='context'&&seen.hug!=null)errors.push('false comfort')
  if(kind==='uncertain'&&(seen.glimmer!=null||seen.keepsake!=null))errors.push('false memory')
  if(kind==='waiting'&&!log.some(([ms,v])=>ms>=7500&&v.includes('think')))errors.push('never re-engaged')
  if(c.avoid&&seen[c.avoid]!=null)rubric.push('unexpected '+c.avoid)
  if(kind==='dryHumour'){
    const first=c.cue===9?'思考':'倾听'
    if(seen[first]==null||!(seen['吐槽']>=voice+300)||Math.abs(seen[c.want]-seen['吐槽'])>255)errors.push('lost setup or mistimed joke')
  }
  if(kind==='comparison'&&c.want&&seen['吐槽']-voice<235)errors.push('early punchline')
  if(kind==='stuck'&&c.want&&portrait.dataset.pose!=='关心')rubric.push('short comfort')
  if(capture)await capture
  if(c.want)for(const key of c.want.split(' '))if(seen[key]===undefined)rubric.push('missing '+key)
  if(c.reveal&&Math.abs(seen[c.want]-voice-c.reveal)>230)errors.push('off beat')
  const acted=Object.keys(seen).filter(key=>key.startsWith('cue-'))
  if(c.action!=null&&acted.join(' ')!==(c.action?'cue-'+c.action:''))rubric.push('wrong action '+acted)
  if(c.actions){
    const expected=c.actions.filter(Boolean).map(id=>'cue-'+id)
    if(acted.join(' ')!==expected.join(' '))errors.push('expected '+expected+' got '+acted)
    for(const [i,id] of c.actions.entries()){
      if(id&&Math.abs(seen['cue-'+id]-voice-bursts[i].from)>230)errors.push('mistimed cue-'+id)
    }
  }
  if(c.review){
    if(seen[c.mood]==null)errors.push('overrode model face')
    if(acted.join(' ')!==(c.cue?'cue-'+c.cue:''))errors.push('overrode model motion')
    semantic.push('model '+c.mood+', review for '+c.review)
  }
  if(c.reveal&&c.action&&Math.abs(seen['cue-'+c.action]-voice-c.reveal)>230)errors.push('action off beat')
  if(kind==='phrasing'){
    if(c.phraseAt?(!phrase||Math.abs(seen[phrase.id]-voice-c.phraseAt)>180):phrase)errors.push('lost phrase timing')
    if(c.phraseAt&&seen['cue-'+c.cue]==null)errors.push('lost primary action')
    if(c.want==='chat-4'&&seen[c.want]<voice+c.phraseAt-100)errors.push('acted during quote')
  }
  for(const b of bursts){
    if(b.from+230>=c.ms)continue
    if(b.acted==null||Math.abs(b.acted-b.from)>230)errors.push('mistimed face '+b.face)
    if(b.lips==null||b.lips-b.from>145)errors.push('mistimed lips '+b.face)
    if(b.caption==null||b.caption-b.from>230)errors.push('late caption '+b.face)
  }
  if(bursts.length&&c.want&&Math.abs(seen[c.want]-voice-bursts.at(-1).from)>230)errors.push('mistimed prop')
  if(kind==='scrollTurns'&&!scrolled)errors.push('never advanced subtitle')
  if(c.line&&kind!=='reduce'&&!c.reduce&&seen.voiced===undefined)errors.push('silent mouth')
  if(kind==='idle'&&!(seen[c.watch?'peek':'nap']>=0))errors.push('idle stalled')
  const movement=measure?{curve,peak:Math.max(0,...curve.map(([,x,y])=>Math.hypot(x,y))),
    mood:c.mood,intensity:c.intensity,cue:c.cue}:{}
  return {id:c.id,kind,sequence:c.sequence,charm,skin:portrait.dataset.skin,width:innerWidth,ms:now(),
    spokenFaces:kind==='replay'?spokenFaces:undefined,
    voice,maxGap,seen,log,...movement,bursts:c.faces?bursts:undefined,errors:[...new Set(errors)],
    semanticReview:c.review?[...new Set(semantic)]:undefined}
}

// Compare what moved in the two performances. Renaming an Animation or
// swapping a prop without moving the character cannot pass this comparison.
function compareTakes(results){
  const normal=results.filter(r=>r.kind==='intensity'&&r.intensity===2)
  for(const ref of normal){
    const others=results.filter(r=>r!==ref&&r.mood===ref.mood)
    for(const row of others){
      if(row.kind==='variation'){
        // Use the nearest sample on the other trajectory. Allow one frame
        // of jitter, and require more than a subpixel change of direction.
        const distance=row.curve.map(([t,x,y])=>{
          const near=ref.curve.filter(([ms])=>Math.abs(ms-t)<=45)
          return near.length?Math.min(...near.map(([,u,v])=>Math.hypot(x-u,y-v))):0
        })
        row.difference=Math.max(0,...distance)
        if(row.difference<1)row.errors.push('same visible motion as cue '+ref.cue)
      }else if(row.intensity===1&&row.peak>=ref.peak*.9)row.errors.push('quiet motion not softer')
      else if(row.intensity===3&&row.peak<=ref.peak*1.1)row.errors.push('strong motion not clearer')
    }
  }
}

async function pageFor(browser,skin,width,errors,{initialize,...options}={}){
  const page=await browser.newPage({...options,viewport:{width,height:width*3/4}})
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
      projected(){},sessionReady(){},speak(line,mood){window.spokenMood=mood},cancel(){},ask(){},mic(){},delivered(){}}
  })
  if(initialize)await initialize(page)
  await page.goto(origin+'pocket.html?outfit='+skin)
  if(await page.getAttribute('#portrait','data-skin')!==skin)errors.push('outfit '+skin+' unavailable')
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
    const countOutfits=outfits.length
    const offset=args['replay-only']?0:countOutfits
    const lanes=Array.from({length:offset+(replays.length?countOutfits:0)},()=>[])
    const pages=await Promise.all(lanes.map((_,i)=>pageFor(browser,outfits[i%countOutfits],i%countOutfits===1?640:480,errors)))
    if(args.screens)fs.mkdirSync(args.screens,{recursive:true})
    const inventory=await pages[0].evaluate(()=>[...document.querySelectorAll('#touch .decal,#charm')].map(n=>n.id))
    if(offset)fixtures.forEach((c,i)=>lanes[c.skin?outfits.indexOf(c.skin):i%countOutfits].push(c))
    // Avoid a prior fixture's timers and emotion hold influencing the trace.
    replays.forEach((c,i)=>lanes[offset+(c.sequence??i)%countOutfits].push(c))
    await Promise.all(pages.map(async(page,i)=>{
      if(args.screens)await page.exposeFunction('snapshot',async id=>{await page.screenshot({path:path.join(args.screens,id+'.png')})})
      for(const c of lanes[i]){
        if(args.screens)c.snapshot=({'scrollTurns-1':6180,'scrollTurns-2':6130,'scrollTurns-3':6180,
          'speechTurns-1':3660,'speechTurns-2':4070,'speechTurns-3':4420,
          'streamTurns-1':2150,'streamTurns-2':2400,'streamTurns-3':2600,'quietTurns-1':3680,
          'company-1':385,'wait-1':3200,'wait-3':610,'cheer-1':330,'guide-1':1030,'rest-2':1480,'timing-1':1860,'nickname-1':730,'stuck-1':540,'comparison-1':960,
          'recall-1':780,'timeline-1':1370,'change-3':1470,'clash-2':1050,'crossroads-2':1220,'dizzy-1':1500})[c.id]
        if(c.kind==='reduce'||c.reduce)await motion(page,'reduce')
        const result=await page.evaluate(drive,c)
        if(c.kind==='reduce'||c.reduce)await motion(page,'no-preference')
        results.push(result)
      }
    }))
    results.sort((a,b)=>a.id.localeCompare(b.id,'en',{numeric:true}))
    compareTakes(results)
    for(const result of results)if(result.errors.length)console.error(result.id,result.errors,result.seen)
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
    const previous=new Map(),replayed=results.filter(c=>c.kind==='replay')
    let adjacent=0,repeats=0
    for(const row of replayed){
      if(row.sequence==null)continue
      const prop=row.charm||inventory.find(id=>row.seen[id]!=null)
      if(previous.has(row.sequence)){
        adjacent++
        if(prop&&previous.get(row.sequence)===prop)repeats++
      }
      previous.set(row.sequence,prop)
    }
    const semanticReview=suite.filter(r=>r.semanticReview).map(({id,semanticReview})=>({id,issues:semanticReview}))
    const acting={directed:0,changedFace:0,multipleCues:0,supportingMotion:0,routines:0,silent:0,visibleSteps:0,requestedSteps:0}
    for(const [i,r] of replayed.entries()){
      const turn=replays[i]
      if(turn.id!==r.id)throw Error('Replay out of sequence')
      const poses=new Set([turn.mood,...(turn.beats||[]).map(b=>b.mood)])
      if(poses.size>1){
        acting.directed++
        const spoken=new Set(r.spokenFaces.map(face=>face.mood))
        if([...poses].filter(m=>spoken.has(m)).length>1)acting.changedFace++
      }
      const keys=Object.keys(r.seen)
      if(turn.routine){
        acting.routines++
        if(!turn.line)acting.silent++
        acting.requestedSteps+=turn.routine.steps.length
        acting.visibleSteps+=turn.routine.steps.filter(id=>keys.includes('cue-'+id)).length
      }
      if(keys.filter(k=>k.startsWith('cue-')).length>1)acting.multipleCues++
      if(keys.some(k=>k.startsWith('phrase-')))acting.supportingMotion++
    }
    const report={version:3,chromium:browser.version(),errors,inventory,breakdown,suite:count(suite),semanticReview,
      replay:{...count(replayed),sessions:sessions.size,acting,adjacent,repeats:adjacent?repeats:null},results}
    if(args.output)fs.writeFileSync(args.output,JSON.stringify(report,null,2)+'\n')
    console.log(JSON.stringify(args.output?{...report,results:undefined}:report))
    if(errors.length||results.some(c=>c.errors.length)||Object.values(breakdown).some(g=>g.n<3))process.exitCode=1
  }finally{await browser.close()}
}
module.exports={pageFor,chromium}
if(require.main===module)run().catch(e=>{console.error(e);process.exitCode=1})
