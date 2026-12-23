#!/usr/bin/env node
import { spawn } from 'node:child_process'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'

const resource = name => fileURLToPath(new URL(name, import.meta.url))
const args = process.argv.slice(2)
const input = args[0] === 'convert' ? 1 : args[0] === 'serve' ? 2 : -1
if (args[input] === '--example') args[input] = resource('health.yaml')
if (!args.length || args[0] === '--help') {
  console.log('Try: api2agent serve a2a --example --check\n     api2agent convert --example\n')
}

const java = process.env.JAVA_HOME ? join(process.env.JAVA_HOME, 'bin', 'java') : 'java'
const child = spawn(java, ['-jar', resource('api2agent.jar'), ...args], { stdio: 'inherit' })
child.on('error', () => {
  console.error('Cannot start Java. Install JDK 25 and check JAVA_HOME or PATH.')
  process.exitCode = 1
})
for (const signal of ['SIGINT', 'SIGTERM']) {
  process.on(signal, () => {
    if (!child.killed && child.exitCode === null) child.kill(signal)
  })
}
child.on('exit', (code, signal) => {
  process.exitCode = code ?? (signal === 'SIGINT' ? 130 : 143)
})
