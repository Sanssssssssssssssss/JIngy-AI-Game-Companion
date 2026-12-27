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
const input=JSON.parse(source)
const groups=Array.isArray(input)?Object.fromEntries(moods.map(mood=>[mood,input.filter(r=>r.mood===mood)])):input
if(Array.isArray(input))assert.equal(input.length,Object.values(groups).flat().length,'Unrecognized primary mood')
for(const [group,rows] of Object.entries(groups)){
  assert.ok(Array.isArray(rows)&&rows.length,'Expected named groups of scenarios')
  const totals={group,scenarios:rows.length,text:metric(),correct:metric(),wrong:metric(),wrongActions:0,voice:metric(),normal:{allowed:metric(),wrong:metric(),loudMismatch:0}}
  report.groups.push(totals)
  rows.forEach((row,i)=>{
    const legacy=Array.isArray(row)
    const {question,line,mood:expected,acceptable:allowed}=legacy?
      {question:row[0],line:row[1],mood:row[3],acceptable:[row[3]]}:row
    assert.ok(typeof question==='string'&&typeof line==='string'&&line.trim()&&
      Array.isArray(allowed)&&allowed.includes(expected)&&allowed.every(m=>moods.includes(m)),'Invalid row '+(i+1))
    if(legacy)assert.ok(row.length===4&&question.trim()&&moods.includes(row[2])&&row[2]!==expected)
    record(totals.text,allowed.includes(plan({line},question).final))
    for(const [index,mood] of moods.entries())for(const intensity of [1,2,3]){
      const {final,action,voice}=plan({line,mood,cue:index+1,intensity},question)
      const valid=allowed.includes(mood)
      const wrongAction=action>0&&(!valid||intensity===1)
      if(intensity===2){
        record(valid?totals.normal.allowed:totals.normal.wrong,allowed.includes(final))
        if(action&&!allowed.includes(voice)&&['开心','吐槽','惊讶'].includes(voice))totals.normal.loudMismatch++
      }
      if(valid)record(totals.voice,allowed.includes(voice))
      if(wrongAction)totals.wrongActions++
      const passed=allowed.includes(final)&&!wrongAction
      record(valid?totals.correct:totals.wrong,passed)
      if(!passed)report.misses.push({group,row:row.id||i+1,mood,intensity,expected,allowed,final,voice,action})
    }
  })
}
assert.ok(report.groups.length,'No scenarios')
console.log(JSON.stringify(report,null,2))
