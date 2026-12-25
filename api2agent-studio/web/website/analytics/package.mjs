import { copyFile, mkdir, readFile, writeFile } from 'node:fs/promises'
import { join } from 'node:path'
import { googleTagUrl } from './policy.mjs'

const banner = `<button type="button" id="analytics-settings">Privacy settings</button>
<section id="analytics-consent" aria-labelledby="analytics-title" hidden>
  <strong id="analytics-title">Allow optional analytics?</strong>
  <p>Google Analytics uses cookies and a random ID to measure visits and actions for up to 180 days. Your OpenAPI, code and contact details stay out of analytics. Change your choice anytime in Privacy settings.</p>
  <div><button type="button" data-decline>Decline</button><button type="button" data-accept>Allow analytics</button></div>
</section>`

const frame = `<!doctype html><html lang="en"><head>
<meta charset="utf-8"><meta name="robots" content="noindex">
<meta name="referrer" content="no-referrer"><title>Site analytics</title>
<script defer src="/metrics/frame.js"></script></head><body></body></html>`

const policy = `
/metrics/*
  ! X-Frame-Options
  ! Content-Security-Policy
  X-Robots-Tag: noindex
  Content-Security-Policy: sandbox allow-scripts allow-same-origin; default-src 'none'; script-src 'self' https://www.googletagmanager.com; connect-src https://*.google-analytics.com https://*.analytics.google.com https://www.googletagmanager.com; img-src https://*.google-analytics.com https://www.googletagmanager.com; frame-ancestors https://api2agents.com https://www.api2agents.com; base-uri 'none'; form-action 'none'
`

export async function addAnalytics(directory, id, container) {
  const tag = googleTagUrl(id, container)
  if (!tag) return
  const loader = `<script type="module" src="/consent.js" data-google-tag="${tag}"></script>`
  const destination = join(directory, 'metrics')
  await mkdir(destination, { recursive: true })
  for (const file of ['consent.js', 'policy.mjs', 'consent.css']) {
    await copyFile(new URL(file, import.meta.url), join(directory, file))
  }
  const script = await readFile(new URL('frame.js', import.meta.url), 'utf8')
  await writeFile(join(destination, 'frame.js'), script.replace('__MEASUREMENT__', id).replace('__GOOGLE_TAG__', tag))
  await writeFile(join(destination, 'index.html'), frame)
  const headers = join(directory, '_headers')
  const rules = await readFile(headers, 'utf8')
  await writeFile(headers, rules.replace("frame-ancestors 'none'", "frame-ancestors 'none'; frame-src https://api2agents.com https://www.api2agents.com") + policy)
  for (const route of ['', 'cli-a2a', 'cli-mcp', 'openapi-to-a2a', 'openapi-to-mcp']) {
    const file = join(directory, route, 'index.html')
    const html = await readFile(file, 'utf8')
    if (html.includes('googletagmanager.com') || html.includes('/consent.js')) throw Error('Duplicate tag in ' + route)
    if (!html.includes('<head>') || !html.includes('</head>') || !html.includes('</body>')) throw Error('Incomplete page ' + route)
    await writeFile(file, html.replace('<head>', '<head>\n  ' + loader)
      .replace('</head>', '<link rel="stylesheet" href="/consent.css"></head>')
      .replace('</body>', banner + '</body>'))
  }
}
