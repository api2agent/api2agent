import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'

const cwd = mkdtempSync(join(tmpdir(), 'api2agent install '))
const windows = process.platform === 'win32'
const archive = fileURLToPath(new URL('../api2agent-cli/target/api2agent.tgz', import.meta.url))

function run(command, args, expected = 0) {
  const result = spawnSync(command, args, { cwd, encoding: 'utf8', timeout: 90000,
    env: { ...process.env, API2AGENT_TEST_ARCHIVE: archive } })
  assert.ifError(result.error)
  assert.equal(result.status, expected, result.stderr + result.stdout)
  if (args.includes('--check')) assert.equal(result.stderr.trim(), '')
  return result.stdout
}

function cli(args, expected) {
  return windows ? run('cmd.exe', ['/d', '/c', 'node_modules\\.bin\\api2agent.cmd', ...args], expected)
    : run('./node_modules/.bin/api2agent', args, expected)
}

try {
  const install = ['install', '--offline', '--ignore-scripts', '--no-fund', '--no-audit']
  if (windows) run('cmd.exe', ['/d', '/c', 'npm.cmd', ...install, '%API2AGENT_TEST_ARCHIVE%'])
  else run('npm', [...install, archive])
  assert.match(cli(['--help']), /convert FILE/)
  assert.match(cli(['convert', '--example', '--output', 'my agent.zip']), /getHealth/)
  assert.equal(readFileSync(join(cwd, 'my agent.zip')).toString('ascii', 0, 2), 'PK')
  assert.match(cli(['convert', '--example', '--output', 'my agent.zip', '--json'], 1), /OUTPUT_EXISTS/)
  const paths = Object.fromEntries(Array.from({ length: 19 }, (_, i) => [
    '/items/' + i, { get: { operationId: 'item' + i, responses: { 200: { description: 'OK' } } } }
  ]))
  writeFileSync(join(cwd, 'store.json'), JSON.stringify({
    openapi: '3.0.4', info: { title: 'Store', version: '1' }, servers: [{ url: 'https://api.example.test' }], paths
  }))
  const bundle = JSON.parse(cli(['convert', 'store.json', '--json']))
  assert.equal(bundle.exported, 19)
  assert.equal(bundle.eligible, 19)
  assert.equal(bundle.excluded, 0)
  assert.equal(new Set(bundle.operations).size, 19)
  assert.equal(bundle.output, 'a2a-python.zip')
  for (const protocol of ['a2a', 'mcp']) {
    assert.equal(cli(['serve', protocol, '--example', '--check']).trim(),
      'MOCK_VERIFIED ' + protocol.toUpperCase() + ' getHealth passed locally.')
    const result = JSON.parse(cli(['serve', protocol, '--example', '--check', '--json']))
    assert.equal(result.code, 'MOCK_VERIFIED')
    console.log(result.message)
  }
} finally {
  rmSync(cwd, { recursive: true, force: true })
}
