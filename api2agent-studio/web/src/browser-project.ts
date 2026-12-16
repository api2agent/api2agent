import { strToU8, zipSync } from 'fflate'
import type { BrowserRoute } from './browser-converter'
import type { Language, QuickConversion, QuickProtocol } from './quick-code'

const templates = import.meta.glob<string>('../../src/main/resources/{examples,native-java}/**/*', {
  query: '?raw', import: 'default', eager: true,
})
const java = 'src/main/java/example/agent/'
const files = { java: java + 'Agent.java', python: 'agent.py', node: 'agent.mjs', dotnet: 'Program.cs', go: 'main.go', rust: 'src/main.rs' }
const commands = {
  java: ['mvn spring-boot:run', 'mvn -q package\njava -jar target/rest-mcp-agent-1.0.0.jar'],
  python: ['python -m pip install -r requirements.txt\npython agent.py'],
  node: ['npm install\nnode agent.mjs'],
  go: ['go run .'],
  dotnet: ['dotnet run --project Agent.csproj', 'dotnet build Agent.csproj -c Release\ndotnet bin/Release/net10.0/Agent.dll'],
  rust: ['cargo run'],
}

function targetFiles(language: Language, agent: boolean) {
  const result: Record<string, string> = {}
  for (const [key, content] of Object.entries(templates)) {
    const path = key.split('/resources/')[1]
    if (language === 'java' && path.startsWith('native-java/')) {
      const file = path.slice('native-java/'.length)
      if (file === (agent ? 'pom.xml' : 'mcp-pom.xml')) result['pom.xml'] = content
      if (file === (agent ? 'Agent.java.template' : 'McpAgent.java.template')) result[files.java] = content
      if (file === 'RestAccess.java.template' || file === 'RequestArguments.java.template'
        || agent && file === 'AgentProtocol.java.template') result[java + file.replace('.template', '')] = content
      if (agent && file === 'application.properties') result['src/main/resources/' + file] = content
    } else if (path.startsWith('examples/' + language + '/')) {
      const [, , kind, ...parts] = path.split('/')
      const file = parts.join('/')
      if (kind === 'shared' || kind === (agent ? 'a2a' : 'mcp') || path === 'examples/rust/a2a/src/request.rs') {
        result[file === 'upstream.rs' ? 'src/upstream.rs' : file] = content
      }
    }
  }
  return result
}

function clean(text: unknown, fallback: string) {
  return typeof text === 'string' && text.trim()
    ? Array.from(text.replace(/[\u0000-\u001f\u007f-\u009f\u2028\u2029\u202a-\u202e\u2066-\u2069\ud800-\udfff]/gu, ' ')).slice(0, 180).join('')
    : fallback
}

const literal = JSON.stringify

function slots(route: BrowserRoute, info: Record<string, unknown>) {
  const { operation, path, method, profile, origin, rules, outputs, properties, required } = route
  const id = literal(operation)
  const summary = literal(clean(route.summary, operation))
  const input = { type: 'object', additionalProperties: false, properties, required }
  const args = Object.entries(rules).map(([field, rule]) => {
    const value = 'type' in rule ? 'RestAccess.TextSegment.VALUE'
      : 'new RestAccess.IntegerRange(' + rule.minimum + 'L, ' + rule.maximum + 'L)'
    return 'Map.entry(' + literal(field) + ', ' + value + ')'
  })
  const patterns = 'Map.ofEntries(' + args.join(', ') + ')'
  const cases = Object.entries(outputs).map(([status, output]) => {
    const array = typeof output === 'object' && Object.hasOwn(output, '$array')
    const fields = typeof output === 'string' ? {} : array ? output.$array as Record<string, unknown> : output
    const projection = Object.entries(fields).map(([field, type]) => 'Map.entry(' + literal(field) + ', ' + literal(type) + ')')
    return '                case ' + status + ' -> new Output(false, Map.ofEntries(' + projection.join(', ') + '), '
      + (output === 'int32-map') + ', ' + array + ');'
  })
  const request = Object.keys(profile).length
    ? 'api.request(' + literal(method) + ', ' + literal(path) + ', arguments)'
    : 'client.' + method.toLowerCase() + '().uri(' + literal(path) + ', arguments.path())'
  return {
    TITLE: literal(clean(info.title, 'REST agent')), VERSION: literal(clean(info.version, '1.0.0')),
    SERVER: literal(origin), JAVA_SERVER: origin ? literal(origin) : 'RestAccess.runtimeOrigin()',
    ID: id, DEFAULT_OPERATION: id, SUMMARY: summary, PATH: literal(path), METHOD: literal(method), KEY_HEADER: literal(route.key),
    RULES: literal(rules), RULES_TEXT: literal(literal(rules)), OUTPUTS: literal(outputs), OUTPUTS_TEXT: literal(literal(outputs)),
    REQUEST_TEXT: literal(literal(profile)), SCHEMA_TEXT: literal(literal(input)), JAVA_RULES: patterns, JAVA_REQUEST: request,
    ARGUMENTS: '            case ' + id + ' -> ' + patterns + ';',
    REQUESTS: '            case ' + id + ' -> ' + request + ';',
    SKILLS: '                .addSkills(skill(' + id + ', ' + summary + ', ' + literal(method + ' ' + path) + '))',
    JAVA_OUTPUTS: '            case ' + id + ' -> switch (status) {\n' + cases.join('\n') +
      '\n                default -> throw new IOException();\n            };',
  }
}

function setup(route: BrowserRoute, agent: boolean, run: string) {
  const { origin, settings, profile } = route
  const local = /^http:\/\/(localhost|127\.0\.0\.1)(:\d+)?$/.test(origin)
  const names = new Set(settings)
  if (!origin) names.add('AGENT_UPSTREAM_ORIGIN')
  if (!local) names.add('AGENT_UPSTREAM_PEERS')
  if (agent && profile.callerProtected) names.add('AGENT_ACCESS_TOKEN')
  const variables = Array.from(names, key => key + '=REPLACE_ME')
  if (profile.sensitive) variables.push('AGENT_ALLOW_SENSITIVE_OPERATIONS=false')
  if (!local && origin.startsWith('http:')) variables.push('AGENT_ALLOW_REMOTE_HTTP=false')
  const readme = [
    '# ' + route.operation + ' — ' + (agent ? 'A2A' : 'MCP'), '',
    'Review the generated code and use a test API before making requests.',
    variables.length && 'Set the environment variables shown in .env.example in your shell. Replace each REPLACE_ME with the appropriate value. Keep credentials out of source control.',
    !origin && 'Set AGENT_UPSTREAM_ORIGIN to the HTTPS origin without a path. The project already includes the path prefix.',
    !local && 'Set AGENT_UPSTREAM_PEERS to the approved public IPv4 addresses of the upstream host, separated by commas.',
    profile.requiresHttps && 'Configure the upstream credentials separately. Credentials require HTTPS.',
    !local && origin.startsWith('http:') && (profile.sensitive || profile.requiresHttps) && 'Switch the upstream server to HTTPS in OpenAPI and convert again before running this operation.',
    profile.sensitive && 'Only set AGENT_ALLOW_SENSITIVE_OPERATIONS=true when you intend to perform a write or session action.',
    !local && origin.startsWith('http:') && 'For anonymous reads over remote HTTP, explicitly set AGENT_ALLOW_REMOTE_HTTP=true. Use HTTPS for protected or sensitive calls.',
    '## Run', '~~~', run, '~~~',
    agent ? 'Read /.well-known/agent-card.json on http://127.0.0.1:8080 and POST request.json to /message:send with Content-Type application/a2a+json.'
      : 'Configure the command above in your MCP client. Send the example tools/call in request.json after initialization over stdio.',
    agent && profile.callerProtected && 'Use AGENT_ACCESS_TOKEN as a separate caller bearer token.',
    'Adapt request.json to your API. Only declared scalar response fields are projected. Other results may contain just the HTTP status.',
  ].filter(Boolean).join('\n')
  return { readme, variables }
}

export function renderProject(route: BrowserRoute, info: Record<string, unknown>, protocol: QuickProtocol,
                              language: Language): Partial<QuickConversion> {
  const agent = protocol === 'A2A'
  const file = files[language]
  const run = commands[language][agent ? 0 : 1] ?? commands[language][0]
  const values = slots(route, info)
  const entries: Record<string, Uint8Array> = {}
  let code = ''
  for (const [path, template] of Object.entries(targetFiles(language, agent))) {
    const rendered = template.replace(/@@([A-Z_]+)@@/g, (_, key: keyof typeof values) => {
      if (!Object.hasOwn(values, key)) throw new Error('Missing project template value.')
      return values[key]
    })
    if (path === file) code = rendered
    entries[path] = strToU8(rendered)
  }
  if (!code) throw new Error('Missing project template.')
  const data = { operation: route.operation, arguments: route.sample }
  const request = agent ? { message: { role: 'ROLE_USER', messageId: 'example-request', parts: [{ data }] } }
    : { jsonrpc: '2.0', id: 2, method: 'tools/call', params: { name: route.operation, arguments: route.sample } }
  const { readme, variables } = setup(route, agent, run)
  if (variables.length) entries['.env.example'] = strToU8(variables.join('\n') + '\n')
  entries['request.json'] = strToU8(JSON.stringify(request, null, agent ? 2 : 0) + '\n')
  entries['README.md'] = strToU8(readme + '\n')
  const bytes = zipSync(entries, { level: 3 })
  let binary = ''
  for (let i = 0; i < bytes.length; i += 8192) binary += String.fromCharCode(...bytes.subarray(i, i + 8192))
  return { operation: route.operation, file, code, project: btoa(binary), run,
    server: route.origin || undefined, originAtRuntime: !route.origin, requiresApiKey: Boolean(route.key),
    sensitiveOperation: Boolean(route.profile.sensitive), requiresSetup: Boolean(route.profile.callerProtected) }
}
