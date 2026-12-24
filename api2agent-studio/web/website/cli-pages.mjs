import { mkdir, readFile, writeFile } from 'node:fs/promises'
import { join } from 'node:path'
import manifest from '../../../distribution/npm/package.json' with { type: 'json' }

const install = 'npm install -g https://github.com/api2agent/api2agent/releases/download/cli-v' + manifest.version + '/api2agent.tgz'
const languages = { python: 'Python', java: 'Java', node: 'Node.js', go: 'Go', dotnet: 'C#', rust: 'Rust' }
const picture = await readFile(new URL('./flow.svg', import.meta.url), 'utf8')
const paths = {
  logo: 'M8 6H16a3 3 0 1 1 0 6H8a3 3 0 1 0 0 6h8M8 6a2.5 2.5 0 1 1-5 0 2.5 2.5 0 1 1 5 0M21 18a2.5 2.5 0 1 1-5 0 2.5 2.5 0 1 1 5 0',
  heart: 'M20.4 4.8a5 5 0 0 0-7.1 0L12 6.1l-1.3-1.3a5 5 0 0 0-7.1 7.1L12 20.3l8.4-8.4a5 5 0 0 0 0-7.1Z',
  terminal: 'm5 6 6 6-6 6m8 0h7',
  link: 'M6 18 18 6M7 6h11v11',
  folder: 'M2 7V5h8l2 3h10v12H2ZM2 10h20',
  file: 'M5 2h9l5 5v15H5ZM14 2v6h5M9 13h6m-6 4h5',
  zip: 'M5 2h9l5 5v15H5ZM14 2v6h5M10 3h1m-1 3h1m-1 3h1m-2 3h3v4H9Z',
  check: 'm4 12 5 5 11-11',
  copy: 'M9 9h11v12H9ZM5 15H3V3h11v2'
}
function icon(name) {
  return `<svg class="icon" viewBox="0 0 24 24" aria-hidden="true"><path d="${paths[name]}"/></svg>`
}
function command(value, id = '') {
  const display = value === install ? value.replace('/releases/', '/<wbr>releases/') : value
  return `<div class="command"><code${id ? ' id="' + id + '"' : ''}>${display}</code>
    <button hidden type="button">${icon('copy')}<span>Copy</span></button></div>`
}

function preview(key, language) {
  return `<aside aria-label="Example output">
    <div class="bar"><strong>Petstore 3 preview</strong><span>OpenAPI 3.0.4</span></div>
    <div id="preview" aria-live="polite" aria-atomic="true">
      <section id="archive">
        <h3>${icon('zip')}<span id="zip">${key}-${language}.zip</span></h3>
        <ul class="tree">
          <li>${icon('file')}README.md</li>
          <li class="multi">${icon('file')}operations.json</li>
          <li class="multi">${icon('folder')}operations/
            <ul>
              <li>${icon('folder')}1-addPet/</li>
              <li>${icon('folder')}2-createUser/</li>
              <li class="more">17 more folders</li>
            </ul>
          </li>
          <li class="single" hidden>${icon('file')}<span id="main"></span></li>
          <li class="single" hidden>${icon('file')}request.json</li>
        </ul>
      </section>
      <section id="listing" hidden>
        <h3>${icon('terminal')}Terminal output</h3>
        <pre>addPet       POST /api/v3/pet
createUser   POST /api/v3/user
…
getOrderById GET  /api/v3/store/order/{orderId}
…</pre>
      </section>
      <div class="total">${icon('check')}<strong id="count">19 projects</strong><span>0 excluded</span></div>
    </div>
    <p id="hint">Unzip and open the README in any project folder.</p>
  </aside>`
}

function page(key, support) {
  const a2a = key === 'a2a'
  const protocol = key.toUpperCase()
  const title = 'OpenAPI to ' + protocol + ' from the command line'
  const subject = a2a ? 'A2A agent' : 'MCP server'
  const description = `Convert Petstore or your own OpenAPI file into ${protocol} projects with API2Agent CLI. Install, test locally and export all eligible operations or just one.`
  const tab = id => `<a href="/cli-${id}/"${id === key ? ' aria-current="page"' : ''}>${id.toUpperCase()}</a>`
  const language = a2a ? 'python' : 'java'
  const base = 'api2agent convert openapi.json' + (a2a ? '' : ' --protocol mcp')
  const initial = base + (a2a ? '' : ' --language java')
  return `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <link rel="icon" type="image/svg+xml" href="/favicon.svg">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <title>${title} | API2Agent</title>
  <meta name="description" content="${description}">
  <link rel="canonical" href="https://api2agents.com/cli-${key}/">
  <link rel="stylesheet" href="/cli.css">
  <script defer src="/cli.js"></script>
</head>
<body data-protocol="${key}">
  <header>
    <a class="brand" href="/">${icon('logo')}API2Agent</a>
    <nav aria-label="CLI guides">${tab('a2a')}${tab('mcp')}</nav>
    <div class="actions">
      <a class="support" href="${support}" target="_blank" rel="noopener noreferrer">${icon('heart')}Support API2Agent</a>
      <a class="web" href="/">Open converter ${icon('link')}</a>
    </div>
  </header>
  <main>
    <div class="intro">
      <div>
        <span class="terminal">${icon('terminal')}Command line</span>
        <h1>OpenAPI to ${protocol}</h1>
        <p>Generate one ${subject} project per eligible operation.</p>
      </div>
      ${picture}
    </div>
    <div class="workspace">
      <ol role="list">
        <li>
          <div class="row"><h2>Install the CLI</h2>
            <div class="requirements"><a href="https://nodejs.org/en/download">Node.js 22+</a> &amp; <a href="https://adoptium.net/temurin/releases/?version=25">JDK 25</a></div>
          </div>
          ${command(install, 'install')}
        </li>
        <li>
          <div class="row"><h2>Check locally</h2><span>Mock response</span></div>
          ${command('api2agent serve ' + key + ' --example --check')}
          <samp>${icon('check')}MOCK_VERIFIED ${protocol} getHealth passed locally.</samp>
        </li>
        <li>
          <h2>Convert Petstore</h2>
          <p>Save <a href="https://petstore3.swagger.io/api/v3/openapi.json" target="_blank" rel="noopener noreferrer">Petstore 3 ${icon('link')}</a> as <code>openapi.json</code> or use your own file.</p>
          <div id="controls" hidden data-base="${base}">
            <div role="group" aria-label="Operations">
              <button type="button" value="all" aria-pressed="true">All operations</button>
              <button type="button" value="one" aria-pressed="false">One</button>
              <button type="button" value="list" aria-pressed="false">List</button>
            </div>
            <select id="language" aria-label="Project language">${Object.entries(languages).map(([id, name]) => '<option value="' + id + '"' + (id === language ? ' selected' : '') + '>' + name + '</option>').join('')}</select>
          </div>
          ${command(initial, 'convert')}
          <noscript>${command(initial + ' --operation getOrderById --output order.zip')}${command(base + ' --list')}</noscript>
        </li>
      </ol>
      ${preview(key, language)}
    </div>
    <details>
      <summary>Convert the built-in sample</summary>
      ${command('api2agent convert --example --protocol ' + key + ' --language python')}
      <p>Unzip <code>${key}-python.zip</code> and follow <code>README.md</code>. ${a2a ? 'The Agent Card lists getHealth. Send request.json to /message:send.' : 'Call getHealth over stdio using the tools/call example in request.json.'}</p>
    </details>
    <details>
      <summary>Convert your own file</summary>
      <p>Use a local OpenAPI 3.0 or 3.1 file in JSON or YAML, up to 64 KiB. Keep secrets out of the file.</p>
      ${command('api2agent convert openapi.yaml --protocol ' + key + ' --language java --output projects.zip')}
      <p>Use <code>--list</code> for IDs and exclusions. Substitute your ID in <code>--operation getOrderById</code>. Choose a fresh ZIP name for each export.</p>
    </details>
    <details>
      <summary>Run locally</summary>
      ${command('api2agent serve ' + key + ' --example')}
      <p>Temporary HTTPS session · 15 minutes · Ctrl+C to stop. Keep the connection file private.</p>
      ${a2a ? `<p>In another terminal, use the connection file printed above.</p>
      ${command('api2agent local-call --connection "PATH_TO_CONNECTION_FILE" --operation getHealth')}` :
      '<p>For stdio, use the generated MCP server instead.</p>'}
    </details>
    <details>
      <summary>PowerShell blocked a script?</summary>
      <p>Use <code>npm.cmd</code> and <code>api2agent.cmd</code> with your current execution policy.</p>
    </details>
  </main>
  <footer><a href="/openapi-to-${key}/">${protocol} web guide</a><a href="https://github.com/api2agent/api2agent/blob/develop/docs/CLI.md">CLI reference ${icon('link')}</a></footer>
</body>
</html>
`
}

export async function writeGuides(directory, support) {
  for (const key of ['a2a', 'mcp']) {
    const dir = join(directory, 'cli-' + key)
    await mkdir(dir, { recursive: true })
    await writeFile(join(dir, 'index.html'), page(key, support))
  }
}
