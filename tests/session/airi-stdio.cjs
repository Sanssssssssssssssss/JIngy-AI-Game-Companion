global.window=global
global.Pocket={projected:(id,data)=>console.log(JSON.stringify([id,data]))}
require('../../android/airi/airi.js')
require('node:readline').createInterface({input:process.stdin}).on('line',line=>{
  const [method,...args]=JSON.parse(line)
  JIngySession[method](...args)
})
