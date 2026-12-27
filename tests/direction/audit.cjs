// Run every emotion against a frozen scenario file, without a page or a model.
// Results identify the row and input labels only. Never echo private dialogue.
const fs=require('node:fs')
const path=require('node:path')
const vm=require('node:vm')
const crypto=require('node:crypto')
const assert=require('node:assert/strict')
const source=fs.readFileSync(process.argv[2]||path.join(__dirname,'scenes.json'))
const ctx=vm.createContext({})
const fingerprint=input=>crypto.createHash('sha256').update(input).digest('hex')
const director=['direction','score'].map(name=>
  fs.readFileSync(path.join(__dirname,'../../duo',name+'.js'),'utf8')).join('\n')
vm.runInContext(director,ctx)
const plan=vm.runInContext('performanceScore.plan',ctx)
const moods=vm.runInContext('emotions',ctx)
const report={fixture:fingerprint(source),director:fingerprint(director),groups:[],misses:[]}
const metric=()=>({attempts:0,passed:0})
function record(target,passed){
  target.attempts++
  if(passed)target.passed++
}
for(const [group,rows] of Object.entries(JSON.parse(source))){
  assert.ok(Array.isArray(rows)&&rows.length,'Expected named groups of scenarios')
  const totals={group,scenarios:rows.length,text:metric(),correct:metric(),wrong:metric(),wrongActions:0}
  report.groups.push(totals)
  rows.forEach((row,i)=>{
    assert.ok(Array.isArray(row)&&row.length===4&&row.every(v=>typeof v==='string'&&v.trim()),'Invalid row '+(i+1))
    const [question,line,challenge,expected]=row
    assert.ok(moods.includes(expected)&&moods.includes(challenge)&&expected!==challenge,'Invalid mood at row '+(i+1))
    record(totals.text,plan({line},question).final===expected)
    for(const [index,mood] of moods.entries())for(const intensity of [1,2,3]){
      const {final,action,voice}=plan({line,mood,cue:index+1,intensity},question)
      const wrongAction=action>0&&(mood!==expected||intensity===1)
      if(wrongAction)totals.wrongActions++
      const passed=final===expected&&!wrongAction
      record(mood===expected?totals.correct:totals.wrong,passed)
      if(!passed)report.misses.push({group,row:i+1,mood,intensity,expected,final,voice,action})
    }
  })
}
assert.ok(report.groups.length,'No scenarios')
console.log(JSON.stringify(report,null,2))
