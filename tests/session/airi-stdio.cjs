// The exact WebView bundle, with stdio in place of Android JavascriptInterface.
global.window = global
global.Pocket = {
  sessionReady: () => console.log('ready'),
  agentStep: (id, seq, json) => console.log(JSON.stringify([id, seq, json])),
}
require('../../android/airi/airi.js')
require('node:readline').createInterface({ input: process.stdin }).on('line', line => {
  const [method, args] = JSON.parse(line)
  JIngySession[method](...args)
})
