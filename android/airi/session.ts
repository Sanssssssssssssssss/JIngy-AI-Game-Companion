// AIRI's conversation runtime runs inside the local WebView. Android owns the
// durable playthrough, model transport, screenshots and the delivery receipt.
import { createChatOrchestratorRuntime } from 'airi/runtime/chat-orchestrator-runtime'
import { createContextRegistry } from 'airi/runtime/context-registry'
import { conversationToChatMessages } from 'airi/messages/chat-completions'

type Pair = [time: number, player: string, answer: string, observation: string]
const notice = { source: '掌机上屏' }
const bridge = window.Pocket

// Promise.withResolvers is used by AIRI's queue and is missing on older WebViews.
if (!Promise.withResolvers) {
  Promise.withResolvers = function () {
    let resolve, reject
    const promise = new Promise((yes, no) => { resolve = yes; reject = no })
    return { promise, resolve, reject }
  }
}

type Row = import('airi/types/chat').ChatHistoryItem
class Round {
  rows: Row[] = []
  answer = Promise.withResolvers<string | undefined>()
  settled = Promise.withResolvers<void>()
  delivered = false
  committed = false
  sequence = 0
  constructor(readonly id: number, readonly scope: string, readonly ambient: boolean, readonly limit: number,
              readonly timestamp: number) {}
  next() { return this.id + '/' + (++this.sequence) }
}

// One orchestrator per WebView. A save owns a FIFO, a native request owns its
// generation and rows. Nothing from the previous game is used to seed a turn.
let active: Round | undefined
let pending: Round | undefined
let newest = 0
const current = (scope: string) => active?.scope === scope ? active : undefined
const runtime = createChatOrchestratorRuntime({
  session: {
    getSessionMessages: scope => current(scope)?.rows ?? [],
    getSessionGeneration: scope => current(scope)?.id ?? -1,
    async commitUserMessage(scope, message) {
      const turn = current(scope)
      if (!turn || message.id !== String(turn.id)) throw new Error('stale player')
      turn.rows.push(message)
      return { status: 'inserted', messageId: message.id }
    },
    async commitAssistantMessage(scope, message) {
      const turn = current(scope)
      if (turn?.delivered && !message.interrupted && message.id.startsWith(turn.id + '/'))
        turn.committed = true
    },
  },
  context: createContextRegistry(),
  foregroundStream: { patch() {}, reset() {} },
  getActiveSessionId: () => active?.scope ?? '',
  getActiveProvider: () => 'android',
  getContextWindow: scope => current(scope)?.limit,
  now: () => active?.timestamp ?? Date.now(),
  createId: () => active!.next(),
  llm: {
    async stream(_, __, conversation, options) {
      const turn = active
      if (!turn || options?.requestCorrelation?.turnId !== String(turn.id)) return
      bridge.projected(turn.id, JSON.stringify(conversationToChatMessages(conversation, false)))
      // Delivery, not receipt from the API, commits a line.
      const text = await turn.answer.promise
      if (!text || active !== turn) return
      await options.onStreamEvent({ type: 'text-delta', text })
      await options.onStreamEvent({ type: 'finish' })
    },
  },
})

function finish(id: number, line?: string) {
  // UI cancellation can overtake a begin still queued on the main thread.
  if (id > newest) newest = id
  const turn = pending
  if (!turn || turn.id !== id) return
  pending = undefined
  if (active !== turn) return
  turn.delivered = !!line
  if (!line) {
    active = undefined
    runtime.cancelPendingSends(turn.scope)
  }
  turn.answer.resolve(line)
}

async function begin(id: number, pairs: Pair[], input: string, ambient: boolean, limit: number, scope = 'local',
                     closedThrough = 0, timestamp = Date.now()) {
  if (id <= newest) return false
  newest = id
  // Native can retire a request while the WebView is paused. An observer
  // without that confirmation still cannot preempt the player's live turn.
  if (pending && pending.id <= closedThrough && closedThrough < id) finish(pending.id)
  if (pending && ambient && !pending.ambient) return false
  if (pending) finish(pending.id)
  const turn = pending = new Round(id, scope, ambient, limit, timestamp)
  // A displayed line is already authoritative. Let its local receipt flush
  // before starting the next generation, even when both arrive in one JS tick.
  if (active?.delivered) await active.settled.promise
  if (pending !== turn) return false
  active = turn
  try {
    // AIRI skips its normal history cut for scoped notices. Keep the same
    // two-observation bound here even if a caller supplied a full timeline.
    const history = ambient ? pairs.filter(([, player, answer]) => !player && answer).slice(-2) : pairs
    for (const [time, player, answer, observation] of history) {
      if (!answer) continue
      const turnId = turn.next()
      turn.rows.push({
        id: turnId, role: 'user', content: player || observation, createdAt: time,
        ...(!player && { notice }),
      }, {
        id: turn.next(), role: 'assistant', content: answer, createdAt: time,
        ...(!player && { proactive: { turnId, source: notice.source } }),
      })
    }
    await runtime.ingest(input, {
      model: 'android', chatProvider: {}, messageId: String(id), ...(ambient && { notice, contextScope: {
        id: String(id),
        assertCurrent() { if (active !== turn) throw new Error('cancelled') },
        async record() {},
        selectHistory(messages) {
          return messages.filter(row => row.role === 'assistant'
            ? row.proactive && !row.interrupted
            : row.role === 'user' && row.notice?.source === notice.source)
        },
      } }),
    }, scope)
  } catch {
    if (pending === turn) bridge.projected(id, '')
  } finally {
    if (pending === turn) pending = undefined
    if (active === turn) {
      active = undefined
      // AIRI also releases its history cursor on a session reset. The native
      // journal supplies the next window, so retain no text between requests.
      runtime.cancelPendingSends(scope)
    }
    turn.settled.resolve()
  }
  return turn.committed
}

window.JIngySession = { begin, finish }
bridge?.sessionReady?.()
