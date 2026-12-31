// Run the exact bundle shipped in the APK. No provider or game data.
const { test } = require('node:test')
const assert = require('node:assert/strict')
const { once, EventEmitter } = require('node:events')

const events = new EventEmitter()
const packets = new Map()
const context = { model: 'fixture', system: '我是小鲸', scene: '', images: 0, tools: true }
global.window = global
global.Pocket = {
  agentStep(id, seq, json) {
    const step = JSON.parse(json)
    if (step.op === 'model') {
      assert.equal(step.historyPairs, step.packet.messages.filter(m => m.role === 'assistant').length)
      packets.set(id, step.packet.messages)
      global.JIngySession.resume(id, seq, { choices: [{ message: { content: '小鲸回答' } }] })
    } else if (step.op === 'final') {
      events.emit(String(id), packets.get(id).filter(row => row.role !== 'system'))
      packets.delete(id)
    } else throw Error('unexpected step ' + step.op)
  },
}
require('../android/airi/airi.js')
const session = {
  ...global.JIngySession,
  begin(id, rows, input, ambient, limit, scope, closedThrough, timestamp, config = context) {
    return global.JIngySession.begin(id, rows, input, ambient, limit, scope, closedThrough, timestamp, config)
  },
}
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

test('only the latest of 128 overlapping requests can request inference or commit', { timeout: 8000 }, async () => {
  const ids = []
  const send = global.Pocket.agentStep
  global.Pocket.agentStep = (id, seq, json) => {
    if (JSON.parse(json).op === 'model') ids.push(id)
    send(id, seq, json)
  }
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
  } finally { global.Pocket.agentStep = send }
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

test('native foreground and ambient windows preserve all supplied pairs and the captured minute', { timeout: 2000 }, async () => {
  const at = new Date(2025, 3, 1, 7, 59, 59, 999).getTime()
  for (const count of [50, 24, 8, 7, 2]) {
    const ambient = count <= 7
    const id = 800 - count
    const pairs = Array.from({length:count}, (_, i) => [at - 60000, ambient ? '' : '问' + i, '答' + i, ambient ? '看到' + i : ''])
    const request = once(events, String(id))
    const pending = session.begin(id, pairs, '现在', ambient, count + 1, 'game/a', id - 1, at)
    const [messages] = await request
    assert.equal(messages.length, count * 2 + 1)
    assert.match(messages.at(-1).content, /(?:^|\n)\[2025-04-01 07:59\] /)
    for (const [i, pair] of pairs.entries()) {
      assert.ok(messages[i * 2].content.startsWith('[2025-04-01 07:58] '))
      assert.ok(messages[i * 2].content.endsWith(pair[1] || pair[3]))
      assert.equal(messages[i * 2 + 1].content, pair[2])
    }
    session.finish(id, '好。')
    assert.equal(await pending, true)
  }
})

// Reply as a provider and as the native executor. No mock routing or mock
// decision loop: every subsequent request comes from the APK's AIRI bundle.
function driver(t, config = context) {
  const previous = global.Pocket.agentStep
  const wire = new EventEmitter()
  const sent = []
  t.after(() => { global.Pocket.agentStep = previous })
  global.Pocket.agentStep = (id, seq, raw) => {
    const step = { id, seq, ...JSON.parse(raw) }
    sent.push(step)
    wire.emit('step', step)
  }
  async function next(act) {
    const event = once(wire, 'step')
    act()
    return (await event)[0]
  }
  const resume = (s, reply) => next(() => session.resume(s.id, s.seq, reply))
  const model = (s, message, tokens = 70) => resume(s, {
    choices: [{ message: { role: 'assistant', reasoning_content: 'private-sentinel', ...message } }],
    usage: { prompt_tokens: tokens - 20, completion_tokens: 20, total_tokens: tokens },
  })
  async function start(id, ambient = false, rows = history, scope = 'game') {
    let done
    const packet = await next(() => {
      done = session.begin(id, rows, '上次去的地方？', ambient, 51, scope, 0, now, { ...config, scene: '上屏下起了雨。' })
    })
    return { done, packet }
  }
  return { resume, model, start, sent }
}
const call = (id, name, args) => ({ id, type: 'function', function: { name, arguments: JSON.stringify(args) } })

test('AIRI follows native tool calls, shares verified progress, then speaks the final response', { timeout: 3000 }, async t => {
  const { start, resume, model, sent } = driver(t)
  const { done, packet: initial } = await start(1000)
  assert.equal(initial.op, 'model')
  assert.equal(initial.packet.reasoning_effort, 'low')
  // A real multi-branch question needed 6,486 generated tokens just to
  // request its sources. The first step must have room before research starts.
  assert.ok(initial.packet.max_tokens >= 6486)
  assert.ok(initial.packet.messages[0].content.includes('我是小鲸'))
  assert.match(initial.packet.messages.at(-1).content, /\[Context\]\n- system:airi-runtime-prompt: 上屏下起了雨。\n\n\[[^\]]+\] 上次去的地方？$/)
  const find = call('s1', 'search', { query: '纸船镇 西门' })
  const search = await model(initial, { tool_calls: [find] })
  assert.equal(search.name, 'search')
  assert.equal(search.args.query, '纸船镇 西门')
  const second = await resume(search, '桥边人说西门要钥匙，见 https://example.org/key')
  assert.equal(second.packet.reasoning_effort, 'high')
  assert.equal(second.packet.max_tokens, 8192)
  assert.deepEqual(second.packet.messages.at(-3).tool_calls, [find])
  assert.equal(second.packet.messages.at(-2).tool_call_id, 's1')
  assert.equal(second.packet.messages.at(-1).role, 'system')
  assert.doesNotMatch(second.packet.messages.at(-1).content, /example.org|西门/)
  const report = call('s2', 'progress', { line: '西门有锁，我看看钥匙在哪。' })
  const read = call('s3', 'read', { url: 'https://example.org/key', find: '门' })
  const progress = await model(second, { tool_calls: [report, read] })
  assert.equal(progress.name, 'progress')
  const page = await resume(progress, '已显示')
  assert.equal(page.name, 'read')
  session.resume(page.id, progress.seq, 'stale-sentinel')
  const third = await resume(page, '进门要带船票。')
  assert.deepEqual(third.packet.messages.slice(-3, -1).map(m => m.tool_call_id), ['s2', 's3'])
  assert.equal(third.packet.messages.at(-2).content, '进门要带船票。')
  assert.equal(third.packet.messages.filter(m => m.role === 'system').length, 2)
  const visual = { line: '等等，船票就是钥匙！', mood: '惊讶', beats: [{ word: '船票', mood: '开心' }], intensity: 2 }
  const final = await model(third, { content: JSON.stringify({ source: '进门要带船票。', ...visual }) })
  assert.deepEqual(final, { id: 1000, seq: 7, op: 'final', ...visual })
  assert.doesNotMatch(JSON.stringify(sent), /private-sentinel|stale-sentinel/)
  session.finish(1000, final.line)
  assert.equal(await done, true)
})

test('an observation can use memory and stay silent, then a person can interrupt pending tools', { timeout: 3000 }, async t => {
  const { start, resume, model, sent } = driver(t)
  const observer = await start(1001, true)
  assert.match(observer.packet.packet.messages.at(-1).content, /Notice from 掌机上屏.*\[Context\].*上屏下起了雨。/s)
  assert.doesNotMatch(JSON.stringify(observer.packet.packet.messages), /秘密|只告诉我/)
  const note = await model(observer.packet, { tool_calls: [call('m1', 'remember', { line: '桥上有只猫' })] })
  assert.equal(note.name, 'remember')
  const next = await resume(note, '记住了')
  const silence = await model(next, { content: '{"line":"","mood":"安静","seen":"猫"}' })
  assert.equal(silence.line, '')
  assert.equal(silence.seen, '猫')
  session.finish(silence.id, null)
  assert.equal(await observer.done, false)

  const old = await start(1002, true)
  const memory = await model(old.packet, { tool_calls: [call('m2', 'recall', { query: '猫' }), call('m3', 'observe', {})] })
  const player = await start(1003)
  session.resume(memory.id, memory.seq, '旧局的猫')
  assert.equal(await old.done, false)
  const reply = await model(player.packet, { content: '还在桥上呢。' })
  assert.equal(reply.line, '还在桥上呢。')
  assert.doesNotMatch(JSON.stringify(sent), /旧局的猫/)
  assert.deepEqual(sent.filter(x => x.id === 1002).map(x => x.op), ['model', 'tool'])
  session.finish(reply.id, reply.line)
  assert.equal(await player.done, true)
})

test('an invalid tool call returns to the model so it can recover without executing it', { timeout: 3000 }, async t => {
  const { start, model, sent } = driver(t)
  const { done, packet } = await start(1004)
  const next = await model(packet, { tool_calls: [call('m4', 'missing_tool', {})] })
  assert.equal(next.op, 'model')
  assert.equal(next.packet.messages.at(-1).role, 'tool')
  assert.equal(next.packet.messages.at(-1).tool_call_id, 'm4')
  assert.match(next.packet.messages.at(-1).content, /unavailable tool/)
  const result = await model(next, { content: '<think>secret</think>桥边。' })
  assert.equal(result.line, '桥边。')
  assert.doesNotMatch(JSON.stringify(sent), /secret/)
  session.finish(result.id, result.line)
  assert.equal(await done, true)
})

test('only the next matching foreground question can inherit a delivered source', { timeout: 4000 }, async t => {
  const { start, model, resume } = driver(t)
  const rows = [[now, '上次去的地方？', '桥边。', '']]
  let id = 1010
  async function source(deliver = true, answer = '桥边。') {
    const { done, packet } = await start(++id)
    const url = 'https://example.org/bridge'
    const read = await model(packet, { tool_calls: [call('r', 'read', { url })] })
    const question = await resume(read, url + '\n地图\n码头在桥北。' + '岸'.repeat(9500) + '超出范围')
    const reply = await model(question, { content: answer })
    session.finish(reply.id, deliver ? reply.line : null)
    assert.equal(await done, deliver)
  }
  async function check(expected, ambient = false, previous = rows, scope = 'game') {
    const { done, packet } = await start(++id, ambient, previous, scope)
    const content = packet.packet.messages.at(-1).content
    assert.equal(content.includes('码头在桥北'), expected)
    if (expected) {
      assert.ok(content.lastIndexOf('码头在桥北') < content.lastIndexOf('上次去的地方？'))
      assert.match(content, /网页正文摘录.*码头在桥北.*摘录未完/s)
    }
    assert.equal(packet.packet.reasoning_effort, ambient ? 'off' : 'low')
    assert.doesNotMatch(content, /超出范围/)
    assert.doesNotMatch(packet.packet.messages[0].content, /码头在桥北/)
    const reply = await model(packet, { content: '好。' })
    session.finish(reply.id, reply.line)
    assert.equal(await done, true)
  }
  await source()
  await check(false, true)
  await check(true)
  await check(false)
  await source(false)
  await check(false)
  await source()
  await check(false, false, rows, 'game/b')
  await source()
  await check(false, false, [[now, '谁啊？', '桥边。', '']])
  await source(true, '入口 | 位置\n东门 | 桥边')
  await check(true, false, [[now, '上次去的地方？', '入口 | 位置 东门 | 桥边', '']])
  await source(true, '入口 | 位置\n东门 | 桥边')
  await check(false, false, [[now, '上次去的地方？', '入口 | 位置 西门 | 桥边', '']])
  await source()
  session.clear()
  await check(false)
})

test('a large skipped page does not consume room for an earlier short receipt', async t => {
  const { start, model, resume } = driver(t)
  const first = await start(1090)
  let next = first.packet
  for (const [name, size] of [['route', 1200], ['archive', 5000], ['destination', 4000]]) {
    const url = 'https://example.org/' + name
    const open = await model(next, { tool_calls: [call(name, 'read', { url })] })
    next = await resume(open, url + '\n' + '图'.repeat(size))
  }
  const answer = await model(next, { content: '走水路。' })
  session.finish(answer.id, answer.line)
  assert.equal(await first.done, true)
  const follow = await start(1091, false, [[now, '上次去的地方？', '走水路。', '']])
  const text = follow.packet.packet.messages.at(-1).content
  assert.match(text, /example.org\/destination.*example.org\/route/s)
  assert.doesNotMatch(text, /example.org\/archive/)
  const final = await model(follow.packet, { content: '到港口换船。' })
  session.finish(final.id, final.line)
  assert.equal(await follow.done, true)
})

test('the model can request more thought without a search, and a repeated observation stays bounded', async t => {
  const { start, model, resume } = driver(t)
  const { done, packet } = await start(1100)
  const pending = await model(packet, { tool_calls: [call('c', 'consider', {})] })
  assert.equal(pending.name, 'consider')
  const step = await resume(pending, '已开启高推理预算')
  assert.equal(step.packet.reasoning_effort, 'high')
  const scan = await model(step, { tool_calls: [call('o1', 'observe', {}), call('o2', 'observe', {})] })
  const second = await resume(scan, '桥北有座山')
  const last = await resume(second, '桥北有座山')
  assert.equal(last.packet.messages.at(-2).content, '桥北有座山')
  assert.match(last.packet.messages.at(-1).content, /相同/)
  const result = await model(last, { content: '桥北。' })
  session.finish(result.id, result.line)
  assert.equal(await done, true)
})

test('a closing research turn keeps a middle row when the complete answer fits', async t => {
  const { start, model, resume } = driver(t)
  const { done, packet } = await start(1198)
  const read = await model(packet, { tool_calls: [call('a', 'read', { url: 'https://example.org/map' })] }, 81768)
  const table = 'https://example.org/map\n' + '水'.repeat(2300) + '河东门 | 三枚' + '水'.repeat(2300)
  const next = await resume(read, table)
  assert.equal(next.packet.reasoning_effort, 'high')
  assert.equal(next.packet.max_tokens, 8192)
  assert.equal(next.packet.messages.find(m => m.role === 'tool').content, table)
  const result = await model(next, { content: '三枚。' })
  session.finish(result.id, result.line)
  assert.equal(await done, true)
})

test('two unreadable sources stay failed even when the host reports identical errors', async t => {
  const { start, model, resume } = driver(t)
  const { done, packet } = await start(1199)
  const failure = '未能读取该网页，请换一个来源。'
  const read = await model(packet, { tool_calls: ['a', 'b'].map(id => call(id, 'read', { url: 'https://example.org/' + id })) })
  const second = await resume(read, failure)
  const next = await resume(second, failure)
  const observations = next.packet.messages.filter(m => m.role === 'tool')
  assert.deepEqual(observations.map(m => m.content), [failure, failure])
  const result = await model(next, { content: '两页都没打开。' })
  session.finish(result.id, result.line)
  assert.equal(await done, true)
})

test('a long research turn makes room for a final answer without losing tool pairing', async t => {
  const { start, model, resume } = driver(t)
  const { done, packet } = await start(1200)
  const read = await model(packet, { tool_calls: [call('a', 'read', { url: 'https://example.org/a' })] })
  const first = await resume(read, 'https://example.org/a\n项目 | 价格\n' + '例'.repeat(4600) + '边注')
  const latest = await model(first, { tool_calls: [call('b', 'read', { url: 'https://example.org/b' })] }, first.budget.limit - 8036)
  const next = await resume(latest, 'https://example.org/b\n钥匙 | 5')
  const recent = next.packet.messages.filter(m => m.role === 'tool')
  assert.deepEqual(recent.map(m => m.tool_call_id), ['a', 'b'])
  assert.match(recent[0].content, /^https:.*项目.*省略.*边注$/s)
  assert.ok(recent[0].content.length < 1000)
  assert.equal(recent[1].content, 'https://example.org/b\n钥匙 | 5')
  assert.equal(next.packet.messages.at(-1).role, 'system')
  assert.ok(next.packet.tools.some(t => t.function.name === 'read'))
  assert.ok(next.packet.max_tokens > 1000 && next.packet.max_tokens < 8000)
  const result = await model(next, { content: '钥匙五块。' })
  session.finish(result.id, result.line)
  assert.equal(await done, true)
})

test('a search can speak before loading, without forwarding its caption to the search engine', async t => {
  const { start, model, resume } = driver(t)
  const { done, packet } = await start(1201)
  const query = '海上书局 地图'
  const tell = '咱们玩的是掌机版，得对一下楼层。'
  const check = '朋友刚才问这个店开不开。'
  const progress = await model(packet, { tool_calls: [call('a', 'search', { query, tell, check, source: 'EN' })] })
  assert.equal(progress.name, 'progress')
  assert.equal(progress.args.line, tell)
  const search = await resume(progress, '已显示')
  assert.deepEqual(search.args, { query, source: 'EN' })
  assert.equal(search.callId, 'a')
  const next = await resume(search, '入口在二层。')
  assert.equal(next.packet.messages.at(-2).tool_call_id, 'a')
  assert.ok(next.packet.messages.some(m => m.tool_calls?.some(c => JSON.parse(c.function.arguments).check === check)))
  assert.equal(next.budget.limit, 131072)
  assert.ok(next.packet.messages.at(-1).content.includes(`${next.budget.consumed} / ${next.budget.limit}`))
  assert.equal(next.budget.output_limit, next.packet.max_tokens)
  assert.equal(next.packet.budget, undefined)
  const final = await model(next, { content: '上二楼。' })
  session.finish(final.id, final.line)
  assert.equal(await done, true)
})

test('parallel lookups deliver one caption and retain independent source receipts', async t => {
  const { start, model, resume, sent } = driver(t)
  const { done, packet } = await start(1202)
  const url = 'https://example.org/map'
  const query = '海上书局 开放日期'
  const update = await model(packet, { tool_calls: [
    call('a', 'read', { url, tell: '先上桥。' }),
    call('b', 'search', { query, tell: '东门还没开。' }),
  ] })
  assert.equal(update.name, 'progress')
  assert.equal(update.args.line, '先上桥。 东门还没开。')
  const sources = { read: url + '\n地图', search: 'https://example.org/guide\n周三' }
  let next = await resume(update, '已显示')
  for (let i = 0; i < 2; i++) {
    assert.deepEqual(next.args, next.name === 'read' ? { url } : { query })
    next = await resume(next, sources[next.name])
  }
  const results = next.packet.messages.filter(m => m.role === 'tool')
  assert.deepEqual(Object.fromEntries(results.map(m => [m.tool_call_id, m.content])), { a: sources.read, b: sources.search })
  assert.equal(sent.filter(s => s.name === 'progress').length, 1)
  const final = await model(next, { content: '周三再来。' })
  session.finish(final.id, final.line)
  assert.equal(await done, true)
})

test('a spoken tool preface survives a quiet ending and the model sees what was said', { timeout: 3000 }, async t => {
  const { start, model, resume, sent } = driver(t)
  const { done, packet } = await start(1300)
  const quiet = call('q1', 'quiet', { request: '先别插话' })
  const preface = { line: '行，我在旁边看。', mood: '倾听' }
  const progress = await model(packet, { content: '<think>private-note</think>' + JSON.stringify(preface), tool_calls: [quiet] })
  assert.equal(progress.name, 'progress')
  assert.deepEqual(progress.args, preface)
  const tool = await resume(progress, '已显示')
  assert.equal(tool.name, 'quiet')
  const next = await resume(tool, '暂停主动发言')
  assert.equal(next.packet.messages.at(-2).content, preface.line)
  assert.deepEqual(next.packet.messages.at(-2).tool_calls, [quiet])
  assert.equal(next.packet.messages.at(-1).tool_call_id, 'q1')
  const final = await model(next, { content: '{"line":"","mood":"安静"}' })
  assert.deepEqual(final, { op: 'final', id: 1300, seq: 5, ...preface })
  assert.doesNotMatch(JSON.stringify(sent), /private-/)
  session.finish(final.id, final.line)
  assert.equal(await done, true)
})

test('explicit progress takes precedence, repeated prefaces do not replay, and every tool keeps its result', { timeout: 3000 }, async t => {
  const { start, model, resume, sent } = driver(t)
  const { done, packet } = await start(1301)
  const line = '海鸥起飞！'
  const report = call('p', 'progress', { line })
  const memory = call('m', 'recall', { query: '' })
  const progress = await model(packet, { content: '海鸥起飞，就是这句！', tool_calls: [report, memory] })
  assert.equal(progress.args.line, line)
  const recall = await resume(progress, '已显示')
  assert.equal(recall.name, 'recall')
  const next = await resume(recall, '上次翻车')
  assert.deepEqual(next.packet.messages.slice(-2).map(m => m.tool_call_id), ['p', 'm'])
  const observe = await model(next, { content: line, tool_calls: [call('o', 'observe', {})] })
  assert.equal(observe.name, 'observe')
  const again = await resume(observe, '没看到新动静')
  const follow = await model(again, { tool_calls: [call('p2', 'progress', { line })] })
  assert.equal(follow.packet.messages.at(-1).tool_call_id, 'p2')
  const result = await model(follow, { content: '咱俩给翻车起的名字。' })
  assert.equal(result.line, '咱俩给翻车起的名字。')
  assert.equal(sent.filter(s => s.name === 'progress').length, 1)
  session.finish(result.id, result.line)
  assert.equal(await done, true)
})

test('a hidden thought never becomes a tool preface or carries another turn’s speech', { timeout: 3000 }, async t => {
  const { start, model, resume, sent } = driver(t)
  const { done, packet } = await start(1302, true)
  const note = await model(packet, { content: '<think>private-note', tool_calls: [call('n', 'observe', {})] })
  assert.equal(note.name, 'observe')
  const next = await resume(note, '没动静。')
  const silent = await model(next, { content: 'private-note</think>{"line":""}' })
  assert.equal(silent.line, '')
  assert.doesNotMatch(JSON.stringify(sent), /private-/)
  session.finish(silent.id, null)
  assert.equal(await done, false)
})

test('exhausting the model budget after progress can still commit that caption once', { timeout: 3000 }, async t => {
  const { start, model, resume, sent } = driver(t)
  const { done, packet } = await start(1303)
  const line = '过桥只要一张票。'
  const progress = await model(packet, { tool_calls: [call('p3', 'progress', { line })] }, 65536)
  assert.equal(progress.name, 'progress')
  const final = await resume(progress, '已显示')
  assert.equal(final.line, line)
  assert.deepEqual(sent.map(s => s.op), ['model', 'tool', 'final'])
  session.finish(final.id, final.line)
  assert.equal(await done, true)
})

test('speech followed by a stage envelope is spoken once and preserves new words', { timeout: 3000 }, async t => {
  const { start, model } = driver(t)
  let id = 1500
  for (const [content, expected] of [
    ['嗯，听着呢。\n\n{"line":"嗯，听着呢。","cue":8,"seen":[]}', '嗯，听着呢。'],
    ['你看。\n```json\n{"line":"门开了。","mood":"惊讶"}\n```', '你看。\n门开了。'],
    ['这个符号叫 { }，眼熟吧？', '这个符号叫 { }，眼熟吧？'],
    [JSON.stringify({ line: '喔，居然是你。', beats: [{ word: '居然', mood: '惊讶' }] }, null, 2), '喔，居然是你。'],
  ]) {
    const { done, packet } = await start(++id)
    const final = await model(packet, { content })
    assert.equal(final.line, expected)
    assert.equal(final.seen, undefined)
    session.finish(final.id, final.line)
    assert.equal(await done, true)
  }
})

test('a provider wrapping one performance in an array keeps speech and acting together', async t => {
  const { start, model, sent } = driver(t)
  const scene = { line: '停一下，刚才那是什么？', mood: '思考', cue: 2, intensity: 2,
    beats: [{ word: '刚才', mood: '惊讶' }] }
  const { done, packet } = await start(1510)
  const final = await model(packet, { content: JSON.stringify([scene]) })
  assert.deepEqual(sent.map(s => s.op), ['model', 'final'])
  for (const key of Object.keys(scene)) assert.deepEqual(final[key], scene[key])
  session.finish(final.id, final.line)
  assert.equal(await done, true)
})

test('recover a single caption from malformed model output without reading the stage data aloud', async t => {
  const { start, model } = driver(t)
  let id = 1520
  for (const [content, line, cue] of [
    ["{'line': '还差一趟。', 'mood':'吐槽', 'cue':12}", '还差一趟。', 12],
    ['{“line”:“嗷——海豹来了啊，嗷。”,”mood”:“吐槽”,“cue”:15}', '嗷——海豹来了啊，嗷。', 15],
    ['{"line":"先歇会儿。","cue":5}\n\n{"beats":[]}\n\n{"line":"先歇会儿。","cue":8}', '先歇会儿。', 5],
    ['{"line":"球在门外。","cue":3,"seen":"门"}<\/br>{"line":"另一条","cue":2}', '球在门外。', 3],
    ['{"line":"这行写的 }<br>{。","cue":3}', '这行写的 }<br>{。', 3],
    ['他说的 {“line”:“沿岸”} 是暗号。', '他说的 {“line”:“沿岸”} 是暗号。', undefined],
    ['{今晚早点睡}', '{今晚早点睡}', undefined],
    ['（歪了歪头）\n\n["好，我看你琢磨。"]', '好，我看你琢磨。', undefined],
    ['["我（小鲸）也算一个！"]', '我（小鲸）也算一个！', undefined],
    ['（甲班）\n[下一站]', '（甲班）\n[下一站]', undefined],
    ['{"line":"诶，他俩长这么像？"}\n\nmood 惊讶, cue 7.', '诶，他俩长这么像？', 7],
    ['{"line":"那扇门还开着。","mood":"思考","cue":2}\n\n附注：过场。', '那扇门还开着。', 2],
    [JSON.stringify({ line: '这里写了个 } 呀。', cue: 9, beats: [{ word: '呀', mood: '思考' }] }, null, 2)
      + '\n附注里还有 {"cue":7}。', '这里写了个 } 呀。', 9],
    ['{"line":"示例"}\n是这个写法吗？', '{"line":"示例"}\n是这个写法吗？', undefined],
  ]) {
    const { done, packet } = await start(++id)
    const final = await model(packet, { content })
    assert.equal(final.line, line)
    assert.equal(final.cue, cue)
    session.finish(final.id, final.line)
    assert.equal(await done, true)
  }
})

test('stage history quotes only delivered speech and keeps tool results separate', { timeout: 3000 }, async t => {
  const config = { ...context, stage: '字幕与动作', model: 'deepseek/deepseek-v4.1-flash' }
  const { start, model, resume } = driver(t, config)
  const prior = '她写的是 "等我"。\n还有个 {"cue":4}。'
  const { done, packet } = await start(1540, false, [[now, '纸上写什么？', prior, '', '惊讶']])
  const [user, answer] = packet.packet.messages.filter(m => m.role !== 'system')
  assert.ok(user.content.endsWith('纸上写什么？'))
  assert.deepEqual(JSON.parse(answer.content), { line: prior, mood: '惊讶' })
  assert.equal(packet.packet.reasoning_effort, 'low')
  const search = await model(packet, { tool_calls: [call('pass', 'search', { query: '西门' })] })
  const next = await resume(search, '西门要钥匙。')
  assert.equal(next.packet.reasoning_effort, 'high')
  assert.equal(next.packet.messages.at(-2).content, '西门要钥匙。')
  assert.equal(next.packet.messages.at(-2).tool_call_id, 'pass')
  const final = await model(next, { content: '{"line":"带钥匙。","cue":3}' })
  assert.equal(final.line, '带钥匙。')
  assert.equal(final.cue, 3)
  session.finish(final.id, final.line)
  assert(await done)
})

test('game and watch context precede the player even on the first turn', async t => {
  const config = { ...context, watching: true }
  const { start, model } = driver(t, config)
  for (const [id, ambient, scope] of [[1551, false, 'film'], [1552, true, 'film'], [1553, false, 'game']]) {
    config.watching = scope === 'film'
    config.images = 1
    const { packet, done } = await start(id, ambient, [], scope)
    assert.equal(packet.packet.reasoning_effort, ambient ? 'off' : 'low')
    const last = packet.packet.messages.at(-1)
    assert.equal(last.role, 'user')
    const text = last.content
    assert.equal(text.split('上屏下起了雨。').length, 2)
    assert.equal(text.split('上次去的地方？').length, 2)
    assert.equal(text.includes('Notice from'), ambient)
    assert.ok(text.indexOf('上屏下起了雨。') < text.indexOf('上次去的地方？'))
    const final = await model(packet, { content: '{"line":"在码头。"}' })
    session.finish(final.id, final.line)
    assert(await done)
  }
})

test('a watch question keeps its own media clock across a cut without adding a title to speech', async t => {
  const config = { ...context, watching: true }
  const { start, model } = driver(t, config)
  const rows = [
    [now, '是谁在唱歌？', '是船长。', 'AbcdefGHijkl·01:03.019 ·临时标题'],
    [now, '这次呢？', '换人了。', 'AbcdefGHijkl·? ·临时标题'],
  ]
  for (const [id, scope] of [[1580, 'film'], [1581, 'game']]) {
    config.watching = scope === 'film'
    const { packet, done } = await start(id, false, rows, scope)
    const text = packet.packet.messages.filter(m => m.role === 'user').map(m => m.content)
    assert.ok(text[0].endsWith('是谁在唱歌？'))
    assert.equal(text[0].includes('【播放进度 01:03.019】'), config.watching)
    assert.doesNotMatch(text[1], /播放进度/)
    assert.doesNotMatch(text.join(''), /临时标题|AbcdefGHijkl/)
    const final = await model(packet, { content: '刚才是船长。' })
    session.finish(final.id, final.line)
    assert(await done)
  }
})

test('the gap since a delivered exchange survives a cut, but stays private', async t => {
  const { start, model } = driver(t, { ...context, stage: '话和表情' })
  const rows = [
    [now - 3200, '你还攥着我的手呢。', '还没落地啊！', '', '惊讶', 7, 3],
    [now - 1500, '', '呼……', '成功落地'],
    [now - 900, '你还好吧？', '', ''],
  ]
  const first = await start(1591, false, rows)
  const history = first.packet.packet.messages
  assert.match(history.at(-1).content, /距上次和朋友接话 3 秒/)
  assert.equal(JSON.parse(history[2].content).mood, '惊讶')
  const cut = await model(first.packet, { content: '{"line":"没说完的话"}' })
  session.finish(cut.id)
  assert.equal(await first.done, false)
  const later = [[now - 31 * 86400000, ...rows[0].slice(1)]]
  for (const [id, ambient, pairs, scope] of [[1592, false, later, 'game'], [1593, true, rows, 'game'], [1594, false, [], 'film']]) {
    const { packet, done } = await start(id, ambient, pairs, scope)
    const wire = JSON.stringify(packet.packet.messages)
    assert.doesNotMatch(wire, /没说完的话|你还好吧/)
    if (id === 1592) assert.match(wire, /距上次和朋友接话 31 天/)
    else assert.doesNotMatch(wire, /距上次和朋友接话|攥着/)
    session.finish(packet.id)
    assert.equal(await done, false)
  }
})

test('long restored pairs leave room for a reply and a later tool receipt', { timeout: 3500 }, async t => {
  const {start,model,resume}=driver(t,{...context,images:1})
  const rows=Array.from({length:50},(_,i)=>[now,'第'+i+'问','答'+i+'。'+'鲸'.repeat(1400),''])
  const {packet,done}=await start(1600,false,rows)
  assert.equal(packet.op,'model')
  assert.equal(packet.packet.max_tokens,8192)
  const wire=packet.packet.messages
  const count=packet.historyPairs
  assert.ok(count>0&&count<rows.length)
  assert.match(wire.at(-1).content,/上次去的地方？$/)
  assert.match(wire.at(-1).content,/上屏下起了雨/)
  assert.equal(wire[0].role,'system')
  for(let i=0;i<count;i++){
    const row=rows[rows.length-count+i]
    assert.ok(wire[2*i+1].content.endsWith(row[1]))
    assert.equal(wire[2*i+2].content,row[2])
  }
  const request=await model(packet,{tool_calls:[call('lookup','recall',{query:'渡口'})]},44000)
  const second=await resume(request,'渡口的船叫白瓷号。')
  assert.equal(second.op,'model')
  assert.equal(second.packet.max_tokens,8192)
  assert.ok(second.historyPairs>0&&second.historyPairs<count)
  assert.match(second.packet.messages.at(-3).content,/上次去的地方？$/)
  assert.equal(second.packet.messages.at(-2).tool_calls[0].id,'lookup')
  assert.equal(second.packet.messages.at(-1).tool_call_id,'lookup')
  assert.match(second.packet.messages.at(-1).content,/白瓷号/)
  const final=await model(second,{content:'在渡口。'})
  session.finish(final.id,final.line)
  assert(await done)
})

test('a routine can stand alone, without accepting model-supplied animation steps', async t => {
  const {start,model}=driver(t,{...context,stage:'演出'})
  let id=1620
  for(const [choice,line,expected] of [
    ['默默扶额','',[11,16]],
    ['被我逮到','我看见了。',[9,7,12,8]],
    ['闲庭信步','照常念完。'],
    ['__proto__',''],
    [{name:'被我逮到',steps:[2,40]},'别念指令。'],
  ]){
    const {packet,done}=await start(++id,!line,[])
    const system=packet.packet.messages[0].content
    assert.match(system,/被我逮到/)
    const result=await model(packet,{content:JSON.stringify({line,routine:choice})})
    assert.equal(result.line,line)
    assert.deepEqual(result.routine,expected?{name:choice,steps:expected}:undefined)
    session.finish(id,line||undefined)
    await done
  }
})
