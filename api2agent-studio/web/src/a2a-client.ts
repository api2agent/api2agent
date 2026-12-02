import type { Arguments } from './model'

const extension = 'https://github.com/api2agent/api2agent/blob/main/docs/extensions/structured-invocation/v1.md'

export function productionA2a(origin: string): { agentCard: string; a2a: string } | undefined {
  try {
    const supplied = origin.trim().replace(/\/$/, '')
    const url = new URL(supplied)
    if (url.protocol !== 'https:' || url.origin !== supplied) return undefined
    return { agentCard: new URL('/.well-known/agent-card.json', url).href, a2a: new URL('/a2a', url).href }
  } catch {
    return undefined
  }
}

export function a2aClient(endpoint: string, operation: string, args: Arguments, local: boolean): string {
  const data = JSON.stringify(JSON.stringify({ ...args, operation }))
  const authentication = local ? `
const connection = JSON.parse(readFileSync(process.argv[2] ?? 'api2agent-local-connection.json', 'utf8'))
if (connection.a2a !== endpoint) throw new Error('Use the connection file for this local agent.')
const token = connection.a2aToken
const ca = new X509Certificate(Buffer.from(connection.certificate, 'base64')).toString()
` : `
const token = process.env.A2A_TOKEN
`
  return `import { request } from 'node:https'
import { randomUUID${local ? ', X509Certificate' : ''} } from 'node:crypto'
${local ? "import { readFileSync } from 'node:fs'\n" : ''}
const endpoint = ${JSON.stringify(endpoint)}
const extension = ${JSON.stringify(extension)}
${authentication}
if (!token) throw new Error('Provide an A2A access token for this agent.')

const payload = JSON.stringify({
  jsonrpc: '2.0',
  id: randomUUID(),
  method: 'SendMessage',
  params: {
    message: {
      messageId: randomUUID(),
      role: 'ROLE_USER',
      extensions: [extension],
      parts: [{ mediaType: 'application/json', data: JSON.parse(${data}) }],
    },
    configuration: { acceptedOutputModes: ['application/json'] },
  },
})

const response = await new Promise((resolve, reject) => {
  const call = request(endpoint, {
    method: 'POST',${local ? '\n    ca,' : ''}
    headers: {
      'Authorization': 'Bearer ' + token,
      'Content-Type': 'application/json',
      'Content-Length': Buffer.byteLength(payload),
      'A2A-Version': '1.0',
      'A2A-Extensions': extension,
    },
  }, resolve)
  call.setTimeout(12000, () => call.destroy(new Error('A2A request timed out.')))
  call.on('error', reject)
  call.end(payload)
})

let text = ''
response.setEncoding('utf8')
for await (const chunk of response) {
  text += chunk
  if (text.length > 1048576) throw new Error('A2A response exceeds the example client limit.')
}
if (response.statusCode !== 200) throw new Error('A2A HTTP ' + response.statusCode)
const reply = JSON.parse(text)
if (reply.error) throw new Error('A2A error ' + reply.error.code)
console.log(JSON.stringify(reply.result.message.parts[0].data, null, 2))
`
}
