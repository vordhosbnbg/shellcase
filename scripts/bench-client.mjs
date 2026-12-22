// One synthetic T3 client. Only run from bench-idle.py with its disposable home.
import { createInterface } from 'node:readline'

const [origin, profile] = process.argv.slice(2)
const input = createInterface({ input: process.stdin })[Symbol.asyncIterator]()
const { value: token } = await input.next()
const response = await fetch(origin + '/api/auth/websocket-ticket', {
  method: 'POST', headers: { Authorization: 'Bearer ' + token }, redirect: 'error',
  signal: AbortSignal.timeout(10000)
})
if (!response.ok) throw Error('ticket ' + response.status)
const { ticket } = await response.json()
const ws = new WebSocket(origin.replace('http:', 'ws:') + '/ws?orchestrationProtocol=2&wsTicket=' + encodeURIComponent(ticket))
let id = 0
function call(tag, payload) {
  ws.send(JSON.stringify({ _tag: 'Request', id: String(++id), tag, payload, headers: [] }))
  return String(id)
}
const cwd = process.cwd()
function report() {
  call('server.reportClientActivity', {
    clientId: 'idle-test', clientKind: 'desktop-renderer', visible: true, focused: true,
    recentlyInteracted: false, observedAt: new Date().toISOString(), ttlMs: 45000,
    scopes: [{ type: 'server-config' }, { type: 'provider-status' }, { type: 'vcs-status', cwd }]
  })
}
ws.onopen = () => {
  call('server.getSettings', {})
  call('subscribeServerConfig', {environmentThemes: true})
  call('subscribeVcsBranch', { cwd })
  report()
  setInterval(report, 20000)
}
const waiting = new Set(['1', '2', '3', '4'])
const refreshes = new Set()
ws.onmessage = ({ data }) => {
  const msg = JSON.parse(data)
  if (msg._tag === 'Ping') return ws.send('{"_tag":"Pong"}')
  if (msg._tag === 'Chunk') ws.send(JSON.stringify({ _tag: 'Ack', requestId: msg.requestId }))
  else if (msg._tag !== 'Exit') return
  else if (msg.exit._tag !== 'Success') throw Error('failed request ' + msg.requestId)
  if (msg.requestId === '1') {
    const settings = msg.exit.value
    if (settings.backgroundActivity.profile !== profile) throw Error('wrong profile')
  }
  if (msg.requestId === '3' && msg.values?.[0]?.isRepo !== true) throw Error('no worktree')
  if (refreshes.delete(msg.requestId) && !refreshes.size) console.log('refreshed')
  if (waiting.delete(msg.requestId) && !waiting.size) console.log('ready')
}
ws.onclose = () => process.exit(1)

// Optional separate exercise, only after the last idle window.
for await (const count of input) {
  for (let n = 0; n < Number(count); n++) refreshes.add(call('vcs.refreshBranch', { cwd }))
}
