// The exact WebView bundle, with stdio in place of Android JavascriptInterface.
global.window = global
global.Pocket = {
  sessionReady: () => console.log('ready'),
  agentStep(id, seq, json) {
    // Only the first system message changes in a guide prompt comparison.
    if (process.env.JINGY_TEST_SYSTEM) {
      const step = JSON.parse(json)
      if (step.op === 'model') {
        step.packet.messages.find(m => m.role === 'system').content = process.env.JINGY_TEST_SYSTEM
        json = JSON.stringify(step)
      }
    }
    console.log(JSON.stringify([id, seq, json]))
  },
}
require('../../android/airi/airi.js')
require('node:readline').createInterface({ input: process.stdin }).on('line', line => {
  const [method, args] = JSON.parse(line)
  JIngySession[method](...args)
})
