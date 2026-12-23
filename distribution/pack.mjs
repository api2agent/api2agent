import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { copyFileSync, mkdtempSync, readFileSync, renameSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = fileURLToPath(new URL('../', import.meta.url))
const target = join(root, 'api2agent-cli/target')
const cwd = mkdtempSync(join(target, 'npm-'))
const manifest = JSON.parse(readFileSync(join(root, 'distribution/npm/package.json'), 'utf8'))
try {
  const files = {
    'package.json': 'distribution/npm/package.json',
    'README.md': 'distribution/npm/README.md',
    'LICENSE': 'LICENSE',
    'health.yaml': 'examples/health.yaml',
    'api2agent.jar': 'api2agent-cli/target/api2agent-cli-0.1.0-SNAPSHOT-exec.jar'
  }
  for (const [name, source] of Object.entries(files)) copyFileSync(join(root, source), join(cwd, name))
  const launcher = readFileSync(join(root, 'distribution/npm/api2agent.mjs'), 'utf8').replaceAll('\r\n', '\n')
  writeFileSync(join(cwd, 'api2agent.mjs'), launcher, { mode: 0o755 })
  const windows = process.platform === 'win32'
  const [archive] = JSON.parse(execFileSync(windows ? 'cmd.exe' : 'npm',
    [...(windows ? ['/d', '/c', 'npm.cmd'] : []), 'pack', '--ignore-scripts', '--json'], { cwd, encoding: 'utf8' }))
  assert.equal(archive.name, 'api2agent')
  assert.equal(archive.version, manifest.version)
  assert.deepEqual(archive.files.map(file => file.path).sort(), [...Object.keys(files), 'api2agent.mjs'].sort())
  renameSync(join(cwd, archive.filename), join(target, 'api2agent.tgz'))
  console.log(archive.id, archive.size, archive.integrity)
} finally {
  rmSync(cwd, { recursive: true, force: true })
}
