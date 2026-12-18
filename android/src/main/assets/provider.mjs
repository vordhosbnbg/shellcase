// Talk only to Shellcase's local T3. Its provider owns the credentials and the
// Google ACP profile, which is independent of the standalone agy terminal login.
import { execFileSync } from 'node:child_process'
import { readFileSync } from 'node:fs'
import { createInterface } from 'node:readline'

const [action, tool, port] = process.argv.slice(2)
if (!['provider-login', 'provider-check', 'provider-logout'].includes(action) ||
    !['claude', 'antigravity'].includes(tool) || !/^\d+$/.test(port)) process.exit(2)
const login = action === 'provider-login'
const logout = action === 'provider-logout'
const instanceId = { claude: 'claudeAgent', antigravity: 'antigravity' }[tool]
const home = process.env.T3CODE_HOME
const origin = 'http://127.0.0.1:' + port
// T3 can wait up to 90 seconds for Antigravity to finish signing out.
const minutes = login ? 5 : logout ? 2 : 1
const deadline = AbortSignal.timeout(minutes * 60_000)
const pending = new Map()
let socket, flow, sequence = 0

async function connect() {
  const descriptor = await fetch(origin + '/.well-known/t3/environment', { redirect: 'error', signal: deadline })
  if ((await descriptor.json()).environmentId !== readFileSync(home + '/userdata/environment-id', 'utf8').trim())
    throw Error('Wrong T3 environment')
  const token = execFileSync(process.env.SC_DIR + '/t3/t3', [
    'auth', 'session', 'issue', '--base-dir', home, '--label', 'Shellcase provider',
    '--ttl', minutes + 'm', '--scope', 'orchestration:read',
    ...(login || logout ? ['--scope', 'providers:manage'] : []), '--token-only'
  ], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'], timeout: 20000 }).trim()
  const response = await fetch(origin + '/api/auth/websocket-ticket', {
    method: 'POST', headers: { Authorization: 'Bearer ' + token }, redirect: 'error', signal: deadline
  })
  const { ticket } = await response.json()
  if (!ticket) throw Error('Missing ticket')
  socket = new WebSocket(origin.replace('http:', 'ws:') + '/ws?orchestrationProtocol=2&wsTicket=' + encodeURIComponent(ticket))
  socket.onmessage = ({ data }) => {
    const message = JSON.parse(data)
    if (message._tag === 'Ping') return socket.send('{"_tag":"Pong"}')
    const request = pending.get(message.requestId)
    if (!request) return
    if (message._tag === 'Chunk') {
      socket.send(JSON.stringify({ _tag: 'Ack', requestId: message.requestId }))
      for (const state of message.values) request.onState(state)
    } else if (message._tag === 'Exit') {
      pending.delete(message.requestId)
      if (message.exit._tag === 'Success') request.resolve(message.exit.value)
      else request.reject(Error('T3 request failed'))
    }
  }
  await new Promise((resolve, reject) => {
    socket.onopen = resolve
    socket.onerror = reject
    socket.onclose = () => {
      for (const request of pending.values()) request.reject(Error('Disconnected'))
    }
  })
}

function call(tag, payload, onState) {
  const id = String(++sequence)
  return new Promise((resolve, reject) => {
    pending.set(id, { resolve, reject, onState })
    socket.send(JSON.stringify({ _tag: 'Request', id, tag, payload, headers: [] }))
  })
}

async function check() {
  const { providers } = await call('server.refreshProviders', { instanceId, fresh: true })
  const provider = providers.find(p => p.instanceId === instanceId)
  if (!provider?.enabled) console.log('Disabled in T3. Use Sign in to set up this provider.')
  else if (!provider.installed) console.log('T3 could not find this CLI. Restart the server and retry.')
  else if (provider.auth.status === 'authenticated') {
    const count = provider.models.length
    console.log('Signed in · ' + count + (count === 1 ? ' model' : ' models'))
  } else if (provider.auth.status === 'unauthenticated') console.log('Not signed in.')
  else console.log('T3 has not verified this account. Sign in or check Settings → Providers in T3.')
}

async function changeAccount() {
  const { providerInstances } = await call('server.getSettings', {})
  // Create only the missing default instance. Never rewrite a customized account or the full map.
  const saved = providerInstances[instanceId]
  if (saved && saved.driver !== instanceId) throw Error('Unexpected provider')
  if (saved?.enabled === false || saved?.config?.enabled === false) {
    console.log('Enable this provider in T3 → Settings → Providers first.')
    process.exitCode = 1
    return
  }
  if (logout) {
    // Let T3 stop affected sessions and clear the account it actually uses.
    // Never create a provider just to sign it out.
    if (tool === 'antigravity' && !saved) {
      console.log('Antigravity is not configured in T3.')
      return
    }
    const state = await call('provider.auth.logout', { instanceId })
    if (state.instanceId !== instanceId || state.phase !== 'idle') throw Error('Sign-out failed')
    console.log('Signed out.')
    return
  }
  if (tool === 'antigravity' && !saved) {
    await call('server.updateSettings', {
      patch: {}, providerInstanceMutation: { operation: 'create', instanceId, instance: { driver: instanceId, enabled: true } }
    })
  }
  const { flowId } = await call('provider.auth.start', {
    instanceId, ...(tool === 'claude' ? { methodId: 'claudeai' } : {})
  })
  flow = { instanceId, flowId }
  const input = createInterface({ input: process.stdin, terminal: false })
  try {
    await new Promise((resolve, reject) => {
      let prompted = false
      call('provider.auth.subscribe', { instanceId }, state => {
        if (state.flowId !== flowId) return
        if (state.phase === 'succeeded') return resolve()
        if (['failed', 'cancelled'].includes(state.phase)) return reject(Error('Sign-in stopped'))
        if (state.phase !== 'waiting' || prompted || !state.authorizationUrl) return
        prompted = true
        const url = URL.parse(state.authorizationUrl)
        const allowed = tool === 'claude' ? /(^|\.)(claude\.ai|claude\.com|anthropic\.com)$/ : /^accounts\.google\.com$/
        if (!url || url.protocol !== 'https:' || url.username || url.password || !allowed.test(url.hostname)) return reject(Error('Unexpected sign-in URL'))
        const interaction = state.interaction
        if (interaction?.type === 'browser' && !interaction.acceptsCallback) {
          console.log('BROWSER ' + url.href)
          return
        }
        console.log('CODE ' + url.href)
        input.once('line', line => {
          const code = line.trim()
          const credentials = interaction?.type === 'credentials'
          const request = credentials
            ? { ...flow, interactionId: interaction.id, response: { type: 'credentials', values: { code } } }
            : { ...flow, callbackUrl: code }
          console.log('VERIFY')
          call(credentials ? 'provider.auth.respond' : 'provider.auth.complete', request).catch(reject)
        })
      }).then(() => reject(Error('Sign-in ended')), reject)
    })
    flow = undefined
    console.log('Signed in.')
  } finally {
    input.close()
  }
}

async function cancel() {
  if (flow && socket?.readyState === WebSocket.OPEN) {
    await Promise.race([call('provider.auth.cancel', flow).catch(() => {}), new Promise(r => setTimeout(r, 1500))])
  }
  socket?.close()
}
// Cortex sends SIGHUP and closes the PTY. Closing it can send another SIGHUP
// while the first cancellation request is still on its way to T3.
let stopping
function stop() {
  stopping ??= cancel().finally(() => process.exit(1))
}
for (const signal of ['SIGINT', 'SIGHUP', 'SIGTERM']) process.on(signal, stop)
deadline.onabort = () => {
  console.log('Timed out. Start again from Shellcase.')
  stop()
}
try {
  await connect()
  if (login || logout) await changeAccount()
  else await check()
} catch {
  // Avoid logging exceptions with request payloads, client tickets or callback URLs.
  if (!stopping) console.log('Could not complete the request. Check the provider in T3 → Settings → Providers, then retry.')
  process.exitCode = 1
} finally {
  await (stopping ?? cancel())
}
