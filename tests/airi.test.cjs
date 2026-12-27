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

async function begin(id, rows, ambient = false, limit = 6, scope = 'local') {
  const request = once(events, String(id))
  const done = session.begin(id, rows, ambient ? '上屏' : '刚才说走哪儿？', ambient, limit, scope)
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
  assert.ok(first.messages[0].content.endsWith(history[0][3]))
  assert.ok(first.messages[2].content.endsWith('上屏\n[Speak about this notice only if it fits now, or stay quiet.]'))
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

test('a background notice cannot replace a player, a new save cancels the old generation', async () => {
  const foreground = await begin(5, history, false, 6, 'game/a')
  assert.equal(await session.begin(6, history, '上屏', true, 3, 'game/a'), false)
  session.finish(6, '迟来的旁观')
  session.finish(5, '好。')
  const next = await begin(7, [], false, 6, 'game/a')
  assert.equal(await foreground.done, true)
  const other = await begin(8, [], false, 6, 'game/b')
  session.finish(7, '上一局的话')
  assert.equal(await session.begin(7, history, '旧问题', false, 6, 'game/a'), false)
  assert.equal(await next.done, false)
  assert.equal(other.messages.length, 1)
  session.finish(8, '行。')
  assert.equal(await other.done, true)
})

test('only the latest of 128 overlapping requests can project or commit', { timeout: 8000 }, async () => {
  const ids = []
  const projected = global.Pocket.projected
  global.Pocket.projected = (id, json) => { ids.push(id); projected(id, json) }
  try {
    const event = once(events, '137')
    const attempts = Array.from({ length: 128 }, (_, n) =>
      session.begin(n + 10, history, '第' + n + '轮', false, 6, 'game/' + (n % 3)))
    const [messages] = await event
    assert.ok(messages.at(-1).content.endsWith('第127轮'))
    session.finish(136, '过期回执')
    session.finish(137, '到了。')
    assert.deepEqual((await Promise.all(attempts)).filter(Boolean), [true])
    assert.deepEqual(ids, [137])
  } finally { global.Pocket.projected = projected }
})

test('rotating games and saves never reuses another scope’s history', { timeout: 15000 }, async () => {
  for (let i = 0; i < 360; i++) {
    const id = 200 + i
    const scope = ['game/a', 'game/b', 'other/a'][i % 3]
    const rows = [[now, '玩家原话' + i, '小鲸原话' + i, '']]
    const { messages, done } = await begin(id, rows, false, 6, scope)
    assert.equal(messages.length, 3)
    assert.ok(messages[0].content.endsWith(rows[0][1]))
    assert.equal(messages[1].content, rows[0][2])
    const delivered = i % 4 !== 0
    session.finish(id, delivered ? '嗯。' : null)
    assert.equal(await done, delivered)
  }
})

test('late observers from another save cannot preempt a player or overfill the notice window', async () => {
  const player = await begin(600, [], false, 6, 'game/b')
  assert.equal(await session.begin(601, history, '上屏', true, 3, 'game/a'), false)
  session.finish(600, '在听呢。')
  assert.equal(await player.done, true)
  const rows = [1, 2, 3, 4].flatMap(i => [[now, '', '回应' + i, '画面' + i], history[1]])
  const ambient = await begin(602, rows, true, 3, 'game/b')
  assert.equal(ambient.messages.length, 5)
  assert.deepEqual([ambient.messages[1].content, ambient.messages[3].content], ['回应3', '回应4'])
  assert.doesNotMatch(JSON.stringify(ambient.messages), /秘密|画面1|画面2/)
  session.finish(602, '雾散了。')
  assert.equal(await ambient.done, true)
})

test('resume retires a dropped foreground receipt, even when the next turn is an observer', { timeout: 2000 }, async () => {
  const old = await begin(700, history, false, 25, 'game/a')
  // Android paused before finish(700) could reach JS. Only native can tell
  // the observer the player is no longer waiting for this answer.
  const rows = once(events, '701')
  const resumed = session.begin(701, history, '上屏', true, 3, 'game/a', 700)
  const [messages] = await rows
  assert.doesNotMatch(JSON.stringify(messages), /秘密|只告诉我/)
  session.finish(700, '后台的旧回复')
  session.finish(701, '回来了。')
  assert.equal(await old.done, false)
  assert.equal(await resumed, true)
  // A cancellation sent on the main thread can arrive before a queued begin.
  session.finish(702, null)
  assert.equal(await session.begin(702, history, '过期', false, 25, 'game/a', 701), false)
  const next = await begin(703, [], true, 3, 'game/a')
  session.finish(703, '再来。')
  assert.equal(await next.done, true)
})

test('native full windows keep 24, 8 and 2 complete pairs and the captured minute', { timeout: 2000 }, async () => {
  const at = new Date(2025, 3, 1, 7, 59, 59, 999).getTime()
  for (const count of [24, 8, 2]) {
    const ambient = count === 2
    const id = 800 - count
    const pairs = Array.from({length:count}, (_, i) => [at - 60000, ambient ? '' : '问' + i, '答' + i, ambient ? '看到' + i : ''])
    const request = once(events, String(id))
    const pending = session.begin(id, pairs, '现在', ambient, count + 1, 'game/a', id - 1, at)
    const [messages] = await request
    assert.equal(messages.length, count * 2 + 1)
    assert.ok(messages.at(-1).content.startsWith('[2025-04-01 07:59] '))
    for (const [i, pair] of pairs.entries()) {
      assert.ok(messages[i * 2].content.startsWith('[2025-04-01 07:58] '))
      assert.ok(messages[i * 2].content.endsWith(pair[1] || pair[3]))
      assert.equal(messages[i * 2 + 1].content, pair[2])
    }
    session.finish(id, '好。')
    assert.equal(await pending, true)
  }
})
