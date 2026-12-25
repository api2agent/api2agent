import { addAnalytics } from './analytics/package.mjs'
import { writeGuides } from './cli-pages.mjs'
import { readFile, readdir, writeFile } from 'node:fs/promises'
import { join } from 'node:path'

const directory = 'website/dist'
const support = 'https://buy.stripe.com/9B6aEQgGv6Bn763avGdIA00'
await writeGuides(directory, support)
const notices = ['react', 'react-dom', 'scheduler', 'fflate', 'yaml'].map(name => 'node_modules/' + name + '/LICENSE')
notices.push('../src/main/resources/META-INF/swagger-ui/LICENSE', '../src/main/resources/META-INF/swagger-ui/NOTICE')
const content = await Promise.all(notices.map(async path => path.split('/').at(-2) + '\n' + await readFile(path, 'utf8')))
await writeFile(join(directory, 'licenses.txt'), content.join('\n\n'))
for (const file of await readdir(directory, { recursive: true })) {
  if (['assets', 'cli-a2a', 'cli-mcp', 'openapi-to-a2a', 'openapi-to-mcp'].includes(file)) continue
  if (!/^(?:index\.html|404\.html|favicon\.svg|_headers|robots\.txt|sitemap\.xml|guide\.css|cli\.(?:css|js)|(?:openapi-to|cli)-(?:a2a|mcp)[\\/]index\.html|licenses\.txt|assets[\\/][\w-]+\.(?:css|js|png))$/.test(file)) throw Error(file)
  const bytes = await readFile(join(directory, file))
  const source = bytes.toString()
  if (file.endsWith('.html') && !source.includes('href="/favicon.svg"')) throw Error('Missing favicon in ' + file)
  let checked = source
  if (file === 'index.html') {
    checked = source.replace(`<meta name="api2agent-donation-link" content="${support}">`, '')
    if (checked === source) throw Error('Unexpected support link')
  } else if (/^cli-(?:a2a|mcp)[\\/]index\.html$/.test(file)) {
    checked = source.replace(`<a class="support" href="${support}" target="_blank" rel="noopener noreferrer">`, '')
    if (checked === source) throw Error('Unexpected guide support link')
  }
  if (/buy\.stripe\.com|sk_(test|live)_|rk_(test|live)_|\/studio\/api|#bootstrap=/.test(file + checked)) {
    throw Error('Local-only asset in website build: ' + file)
  }
}

const origin = 'https://api2agents.com'
const robots = await readFile(join(directory, 'robots.txt'), 'utf8')
if (!robots.includes('Sitemap: ' + origin + '/sitemap.xml') || !/User-agent: [*]\s+Allow: \/\s/.test(robots)) throw Error('Search access')
const sitemap = await readFile(join(directory, 'sitemap.xml'), 'utf8')
const home = await readFile(join(directory, 'index.html'), 'utf8')
const titles = new Set()
for (const path of ['/', '/openapi-to-a2a/', '/openapi-to-mcp/']) {
  const html = await readFile(join(directory, path, 'index.html'), 'utf8')
  const title = html.match(/<title>([^<]+)<\/title>/)?.[1]
  if (!title || titles.has(title) || !html.includes('<link rel="canonical" href="' + origin + path + '">')
      || !sitemap.includes('<loc>' + origin + path + '</loc>') || !/<h1[^>]*>OpenAPI/.test(html)
      || !html.includes('getHealth') || /noindex/i.test(html)
      || (path !== '/' && (!home.includes('href="' + path + '"') || !html.includes('href="/"')))) throw Error(path)
  titles.add(title)
}
const app = JSON.parse(home.match(/<script type="application\/ld\+json">([\s\S]+?)<\/script>/)?.[1] ?? '{}')
if (app['@type'] !== 'WebApplication' || app.url !== origin + '/' || app.name !== 'API2Agent') throw Error('Converter metadata')

for (const protocol of ['a2a', 'mcp']) {
  const path = '/cli-' + protocol + '/'
  const html = await readFile(join(directory, path, 'index.html'), 'utf8')
  const title = html.match(/<title>([^<]+)<\/title>/)?.[1]
  const checks = [
    '<link rel="canonical" href="' + origin + path + '">',
    'api2agent serve ' + protocol + ' --example --check',
    'api2agent convert --example --protocol ' + protocol + ' --language python',
    'api2agent convert openapi.json' + (protocol === 'mcp' ? ' --protocol mcp --language java' : ''),
    'Support API2Agent', `href="${support}"`,
    '--operation getOrderById', '--list', 'operations.json', 'Petstore', '19 projects',
    protocol + '-python.zip', 'MOCK_VERIFIED', 'getHealth', 'href="/"', 'href="/openapi-to-' + protocol + '/"'
  ]
  if (!title || titles.has(title) || checks.some(value => !html.includes(value))
      || !sitemap.includes('<loc>' + origin + path + '</loc>') || !home.includes('href="' + path + '"')) throw Error(path)
  titles.add(title)
}

await addAnalytics(directory, process.env.API2AGENT_GA4_ID, process.env.API2AGENT_GTM_ID)
