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

let pending: { id: number, settle: (line?: string) => void } | undefined

// A worker hands us a snapshot scoped to exactly one request. A reloaded
// WebView can resume from the native journal without replaying model calls.
async function begin(id: number, pairs: Pair[], input: string, ambient: boolean, limit: number) {
  pending?.settle()
  const key = String(id)
  const received = Promise.withResolvers<string | undefined>()
  const rows = []
  let seq = 0
  let cancelled = false
  let committed = false
  const createId = () => key + '/' + (++seq)
  for (const [time, player, answer, observation] of pairs) {
    if (!answer) continue
    const turnId = createId()
    rows.push({
      id: turnId, role: 'user', content: player || observation, createdAt: time,
      ...(!player && { notice }),
    }, {
      id: createId(), role: 'assistant', content: answer, createdAt: time,
      ...(!player && { proactive: { turnId, source: notice.source } }),
    })
  }
  const runtime = createChatOrchestratorRuntime({
    session: {
      getSessionMessages: () => rows,
      getSessionGeneration: () => id,
      async commitUserMessage(_, message) {
        rows.push(message)
        return { status: 'inserted', messageId: message.id }
      },
      async commitAssistantMessage(_, message) {
        if (!cancelled) {
          rows.push(message)
          committed = true
        }
      },
    },
    context: createContextRegistry(),
    foregroundStream: { patch() {}, reset() {} },
    getActiveSessionId: () => key,
    getActiveProvider: () => 'android',
    getContextWindow: () => limit,
    createId,
    llm: {
      async stream(_, __, conversation, options) {
        if (pending?.id !== id) return
        const messages = conversationToChatMessages(conversation, false)
        bridge.projected(id, JSON.stringify(messages))
        // A network response is not a delivered line. Leave this round open
        // until the stage confirms display or playback, or the player cuts in.
        const text = await received.promise
        if (!text) return
        await options.onStreamEvent({ type: 'text-delta', text })
        await options.onStreamEvent({ type: 'finish' })
      },
    },
  })
  pending = { id, settle(line) {
    pending = undefined
    cancelled = !line
    if (cancelled) runtime.cancelTurn({ sessionId: key, turnId: key })
    received.resolve(line)
  } }
  try {
    await runtime.ingest(input, {
      model: 'android', chatProvider: {}, messageId: key, ...(ambient && { notice, contextScope: {
        id: key,
        assertCurrent() { if (cancelled) throw new Error('cancelled') },
        async record() {},
        selectHistory(messages) {
          return messages.filter(row => row.role === 'assistant'
            ? row.proactive && !row.interrupted
            : row.role === 'user' && row.notice?.source === notice.source)
        },
      } }),
    }, key)
  } catch {
    if (pending?.id === id) bridge.projected(id, '')
  } finally {
    if (pending?.id === id) pending = undefined
  }
  return committed
}

window.JIngySession = {
  begin,
  finish(id: number, line?: string) {
    if (pending?.id === id) pending.settle(line)
  },
}
bridge?.sessionReady?.()
