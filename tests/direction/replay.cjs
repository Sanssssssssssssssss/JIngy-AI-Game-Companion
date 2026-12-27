// Replay speech without model beats. The browser measures the face the player
// actually sees, including any replacement gesture that covers the portrait.
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict')
const {execFileSync}=require('node:child_process')
const folder=process.argv[2]
if(!folder)throw Error('Usage: node tests/direction/replay.cjs OUTPUT_DIRECTORY')
fs.mkdirSync(folder,{recursive:true})
const turns=path.resolve(folder,'auto.jsonl'),output=path.resolve(folder,'auto.json')
const cases=[
  ['我再想想，原来是蓝钥匙，太好了！','思考 讲解 开心',[8,12,6],{mood:'开心',cue:6}],
  ['看见纸灯了，也许是布做的，居然真的飞起来了？！','倾听 思考 惊讶',[10,12,16],{mood:'惊讶',cue:7}],
  ['原来是木船，这也叫礼物？别着急。','讲解 吐槽 关心',[10,10,6],{mood:'关心',cue:5}],
  // A short middle phrase collapses. A full gesture must not reintroduce it.
  ['我猜你还在等结果，原来如此，也许是我想多了。','思考',[14,4,14],{mood:'思考'},2],
  ['我再想想，原来是布片，好耶！','倾听',[8,10,4],{mood:'开心',cue:6,question:'我现在想安静一下。'}],
  ['我再想想，原来是脚印，居然有两排？！','讲解',[8,10,12],{mood:'惊讶',cue:7,reading:true}]
]
const replay=cases.map(([line,,frames,model,pause=4])=>{
  const track=frames.map(n=>'2'.repeat(n)).join('0'.repeat(pause))+'0000'
  return {question:'说说看。',line,track,intensity:2,...model}
})
fs.writeFileSync(turns,replay.map(r=>JSON.stringify(r)).join('\n')+'\n')
execFileSync(process.execPath,[path.resolve(__dirname,'../performance.cjs'),
  '--replay-only','--turns',turns,'--output',output],{stdio:['ignore','ignore','inherit']})
const {results}=JSON.parse(fs.readFileSync(output,'utf8'))
assert.equal(results.length,cases.length)
for(const [i,{id,voice,log,seen,width,skin}] of results.entries()){
  const input=replay[i],expected=cases[i][1].split(' '),faces=[],first=[],open=[]
  const starts=[...input.track.matchAll(/2+/g)].map(m=>m.index*80)
  let voiced=false
  for(const [ms,state] of log)if(ms>=voice&&state.startsWith('speak ')){
    const tokens=state.split(' ')
    assert.ok(!tokens.some(t=>/^\d+$/.test(t)),id+' gesture covered the moving mouth')
    const face=state.match(/倾听|思考|讲解|吐槽|关心|开心|惊讶/)?.[0]
    if(face&&face!==faces.at(-1)){faces.push(face);first.push(ms-voice)}
    if(!voiced&&tokens.includes('voiced'))open.push(ms-voice)
    voiced=tokens.includes('voiced')
  }
  assert.deepEqual(faces,expected,id)
  assert.ok(first.every((t,k)=>Math.abs(t-starts[k])<=230),id+' late face')
  assert.equal(open.length,starts.length,id+' missing mouth movement')
  assert.ok(open.every((t,k)=>Math.abs(t-starts[k])<=145),id+' late mouth')
  const cues=Object.keys(seen).filter(k=>k.startsWith('cue-'))
  assert.deepEqual(cues,expected.length===1?[]:['cue-'+input.cue],id)
  if(cues.length)assert.ok(Math.abs(seen[cues[0]]-voice-starts.at(-1))<=230,id+' late action')
  console.log(id,width,skin,faces.join('→'),'poses',first,'onsets',starts,'mouth',open)
}
