// Run the exact bundle shipped in the APK. No provider or game data.
const { test } = require('node:test')
const assert = require('node:assert/strict')
const { once, EventEmitter } = require('node:events')

const events = new EventEmitter()
global.window = global
global.Pocket = {
  projected(id, json) { events.emit(String(id), JSON.parse(json)) },
}
require('../android/airi/airi.js')
const session = global.JIngySession
const now = Date.now()
const history = [
  [now, '', '这回我带路，走西门。', '渡口，雾已散'],
  [now, '这是我的秘密。', '只告诉我一个。', ''],
]

async function begin(id, rows, ambient = false, limit = 6) {
  const request = once(events, String(id))
  const done = session.begin(id, rows, ambient ? '上屏' : '刚才说走哪儿？', ambient, limit)
  const [messages] = await request
  return { done, messages }
}

test('screen speech and the companion’s own words survive an intervening exchange', async () => {
  const { done, messages } = await begin(1, history)
  assert.deepEqual(messages.map(m => m.role), ['user', 'assistant', 'user', 'assistant', 'user'])
  assert.match(messages[0].content, /Notice from 掌机上屏, not a message from the owner/)
  assert.ok(messages[0].content.endsWith(history[0][3]))
  assert.equal(messages[1].content, history[0][2])
  assert.ok(messages[2].content.endsWith(history[1][1]))
  session.finish(1, '西门。')
  assert.equal(await done, true)
})

test('ambient scope drops private dialogue and an interrupted line never commits', async () => {
  const first = await begin(2, history, true)
  assert.equal(first.messages.length, 3)
  assert.equal(first.messages[1].content, history[0][2])
  assert.doesNotMatch(JSON.stringify(first.messages), /秘密|只告诉我/)
  const second = await begin(3, history)
  session.finish(2, '这句来迟了。')
  assert.equal(await first.done, false)
  session.finish(3, '嗯。')
  assert.equal(await second.done, true)
})

test('the active window keeps recent complete pairs and an interrupted turn stays out', async () => {
  const many = Array.from({ length: 21 }, (_, i) => [now, '问' + i, '答' + i, ''])
  const { done, messages } = await begin(4, many, false, 13)
  assert.equal(messages.length, 23)
  for (let i = 0; i < 11; i++) {
    assert.ok(messages[i * 2].content.endsWith('问' + (10 + i)))
    assert.equal(messages[i * 2 + 1].content, '答' + (10 + i))
  }
  session.finish(4, null)
  assert.equal(await done, false)
})
