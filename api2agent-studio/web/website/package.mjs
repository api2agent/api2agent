import { readFile, readdir, writeFile } from 'node:fs/promises'
import { join } from 'node:path'

const directory = 'website/dist'
const notices = ['react', 'react-dom', 'scheduler', 'fflate', 'yaml'].map(name => 'node_modules/' + name + '/LICENSE')
notices.push('../src/main/resources/META-INF/swagger-ui/LICENSE', '../src/main/resources/META-INF/swagger-ui/NOTICE')
const content = await Promise.all(notices.map(async path => path.split('/').at(-2) + '\n' + await readFile(path, 'utf8')))
await writeFile(join(directory, 'licenses.txt'), content.join('\n\n'))
for (const file of await readdir(directory, { recursive: true })) {
  if (file === 'assets') continue
  if (!/^(?:index\.html|404\.html|_headers|licenses\.txt|assets[\\/][\w-]+\.(?:css|js|png))$/.test(file)) throw Error(file)
  const bytes = await readFile(join(directory, file))
  const source = bytes.toString()
  const checked = file === 'index.html'
    ? source.replace(/<meta name="api2agent-donation-link" content="https:\/\/buy\.stripe\.com\/[a-zA-Z0-9]+">/, '')
    : source
  if (/agents-.*\.png|buy\.stripe\.com|sk_(test|live)_|rk_(test|live)_|\/studio\/api|#bootstrap=/.test(file + checked)) {
    throw Error('Local-only asset in website build: ' + file)
  }
}
