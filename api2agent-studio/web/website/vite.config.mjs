import { readFileSync } from 'node:fs'
import { defineConfig } from 'vite'

const rules = readFileSync(new URL('./public/_headers', import.meta.url), 'utf8').trim().split(/\r?\n/)
const headers = Object.fromEntries(rules.slice(1).map(line => line.trim().split(': ')))

export default defineConfig({ appType: 'mpa', preview: { headers } })
