import { mkdir, writeFile } from 'node:fs/promises'
import { join } from 'node:path'
import manifest from '../../../distribution/npm/package.json' with { type: 'json' }

const install = 'npm install -g https://github.com/api2agent/api2agent/releases/download/cli-v' + manifest.version + '/api2agent.tgz'
const languages = { python: 'Python', java: 'Java', node: 'Node.js', go: 'Go', dotnet: 'C#', rust: 'Rust' }

function command(value, id = '') {
  return `<div class="command"><code${id ? ' id="' + id + '"' : ''}>${value}</code></div>`
}

function diagram(a2a) {
  return `<figure aria-label="GET /health becomes a ${a2a ? 'skill' : 'tool'} named getHealth">
    <div class="source"><b>GET</b> /health</div>
    <svg viewBox="0 0 112 60" aria-hidden="true">
      <path d="M0 30H112" stroke="currentColor" stroke-dasharray="3 4"/>
      <rect x="31" y="5" width="50" height="50" rx="13" fill="currentColor"/>
      <path d="M44 21l9 9-9 9m12-1h12" stroke="white" stroke-width="3" stroke-linecap="round" fill="none"/>
    </svg>
    <div class="destination"><strong>${a2a ? 'Agent Card' : 'MCP server'}</strong>
      <span>${a2a ? 'Skill' : 'Tool'}</span><b>getHealth</b>
    </div>
  </figure>`
}

function page(key) {
  const a2a = key === 'a2a'
  const protocol = key.toUpperCase()
  const subject = a2a ? 'an A2A agent' : 'an MCP server'
  const title = 'OpenAPI to ' + protocol + ' from the command line'
  const description = 'Install API2Agent with npm, test GET /health locally and generate ' + subject + ' from your OpenAPI file.'
  const tab = id => `<a href="/cli-${id}/"${id === key ? ' aria-current="page"' : ''}>${id.toUpperCase()}</a>`
  return `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <title>${title} | API2Agent</title>
  <meta name="description" content="${description}">
  <link rel="canonical" href="https://api2agents.com/cli-${key}/">
  <link rel="stylesheet" href="/cli.css">
  <script defer src="/cli.js"></script>
</head>
<body data-protocol="${key}">
  <header>
    <a class="brand" href="/"><span aria-hidden="true">&gt;_</span> API2Agent</a>
    <nav aria-label="CLI guides">${tab('a2a')}${tab('mcp')}</nav>
    <a href="/">Open converter</a>
  </header>
  <main>
    <section class="intro">
      <div>
        <h1>OpenAPI to ${protocol}<br>from the terminal</h1>
        <p>Turn a REST endpoint into ${subject}. Try the built-in sample first, then use your own API.</p>
      </div>
      ${diagram(a2a)}
    </section>
    <ol>
      <li>
        <h2>Install the CLI</h2>
        <p>Use <a href="https://nodejs.org/en/download">Node.js 22+</a> and <a href="https://adoptium.net/temurin/releases/?version=25">JDK 25</a>. Run this once in PowerShell, bash or zsh.</p>
        ${command(install)}
      </li>
      <li>
        <h2>Test ${a2a ? 'the agent' : 'the tool'}</h2>
        <p>This calls <code>getHealth</code> with a simulated response on your computer. No API key needed.</p>
        ${command('api2agent serve ' + key + ' --example --check')}
        <p class="result">Expected output <samp>MOCK_VERIFIED ${protocol} getHealth passed locally.</samp></p>
      </li>
      <li>
        <h2>Generate your project</h2>
        <div hidden id="controls">
          <label>OpenAPI <select id="input"><option value="--example">Built-in sample</option><option value="openapi.yaml">My file</option></select></label>
          <label>Language <select id="language">${Object.entries(languages).map(([id, name]) => '<option value="' + id + '">' + name + '</option>').join('')}</select></label>
        </div>
        ${command('api2agent convert --example --protocol ' + key + ' --language python', 'convert')}
        <p aria-live="polite">Unzip <strong id="zip">${key}-python.zip</strong> and follow <code>README.md</code>. ${a2a ? 'The agent exposes an Agent Card and handles messages at <code>/message:send</code>.' : 'Configure the start command in your MCP client. The exported server uses stdio.'}</p>
        <p>The sample uses a placeholder server. For real calls replace <code>--example</code> with the path to your JSON or YAML file (up to 64 KiB). Keep credentials out of the file.</p>
        <p>By default the ZIP includes all eligible operations. If there are several, open <code>operations.json</code> to find each standalone project under <code>operations/</code>.</p>
      </li>
    </ol>
    <details>
      <summary>How do I choose an endpoint?</summary>
      <p>Run this in the folder containing your file. Replace <code>openapi.yaml</code> with its name.</p>
      ${command('api2agent convert openapi.yaml --protocol ' + key + ' --list')}
      <p>Append <code>--operation getHealth</code> to the conversion command, replacing <code>getHealth</code> with an ID from the list. This exports just that project at the ZIP root.</p>
    </details>
    <details>
      <summary>How do I keep the local ${a2a ? 'agent' : 'server'} running?</summary>
      ${command('api2agent serve ' + key + ' --example')}
      <p>Keep the terminal open for a temporary HTTPS session. It stops after 15 minutes or when you press Ctrl+C. Keep the connection file private.</p>
      ${a2a ? `<p>In a second terminal, use the printed connection file path to fetch the Agent Card and invoke the skill.</p>
      ${command('api2agent local-call --connection "PATH_TO_CONNECTION_FILE" --operation getHealth')}
      <p>Expected response <samp>{"status":200,"body":{"status":"ok"}}</samp></p>` :
      '<p>This temporary listener uses HTTPS. For a stdio client, use the project generated above and the sample <code>tools/call</code> in <code>request.json</code>.</p>'}
    </details>
    <details>
      <summary>What if PowerShell blocks scripts?</summary>
      <p>Use <code>npm.cmd</code> in the install command and <code>api2agent.cmd</code> in the other commands. You can keep your current execution policy.</p>
    </details>
  </main>
  <footer><a href="/openapi-to-${key}/">Use the web converter for ${protocol}</a><a href="https://github.com/api2agent/api2agent/blob/develop/docs/CLI.md">CLI reference</a></footer>
</body>
</html>
`
}

export async function writeGuides(directory) {
  for (const key of ['a2a', 'mcp']) {
    const dir = join(directory, 'cli-' + key)
    await mkdir(dir, { recursive: true })
    await writeFile(join(dir, 'index.html'), page(key))
  }
}
