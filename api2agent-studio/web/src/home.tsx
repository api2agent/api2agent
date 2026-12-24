import { useEffect, useRef, useState } from 'react'
import { createRoot } from 'react-dom/client'
import { downloadExample, openStudioSession, studioBootstrap, StudioError, studioRequest } from './api'
import { primaryLanguages, additionalLanguages, isAdditionalLanguage } from './quick-code'
import type { Language, QuickConversion, QuickProtocol } from './quick-code'
import { CookiePreferences } from './home-preferences'
import { Consulting, consultingEmail } from './consulting'
import { Highlight, SourceEditor } from './editor-syntax'
import { formatJson, maxEditorBytes } from './json-format'
import { StudioIcon } from './studio-icons'
import agents from './agents.png?no-inline'
import swaggerIcon from './swagger.png?no-inline'
import './home.css'

const website = import.meta.env.MODE === 'website'
const example = {
  filename: 'example.json',
  source: `{
  "openapi": "3.1.0",
  "info": {
    "title": "Status API",
    "version": "1.0.0"
  },
  "servers": [
    { "url": "https://api.example.test" }
  ],
  "paths": {
    "/health": {
      "get": {
        "operationId": "getHealth",
        "responses": {
          "200": {
            "description": "Service status",
            "content": {
              "application/json": {
                "schema": {
                  "type": "object",
                  "properties": {
                    "status": { "type": "string" }
                  }
                }
              }
            }
          }
        }
      }
    },
    "/version": {
      "get": {
        "operationId": "getVersion",
        "responses": {
          "204": { "description": "Available" }
        }
      }
    }
  }
}`,
}

const maxBytes = 65_536
const donationLink = document.querySelector<HTMLMetaElement>('meta[name="api2agent-donation-link"]')?.content
const layouts = { columns: 'Side by side', rows: 'Stacked' }
type Layout = keyof typeof layouts
const narrowScreen = window.matchMedia('(max-width: 800px)')
type Source = typeof example
type Result = { input: Source; protocol: QuickProtocol; language: Language; operation?: string; data?: QuickConversion; error?: string; rateLimited?: boolean }
const languageKeys = Object.keys(primaryLanguages) as (keyof typeof primaryLanguages)[]

function HeroArt({ protocol }: { protocol: QuickProtocol }) {
  const inputs = 'M0 21 H21 L32 50 H50 M0 79 H21 L32 50'
  const toAgent = 'M50 50 H68 L79 21 H100'
  const toServer = 'M50 50 H68 L79 79 H100'
  return <div className="bridge-art" aria-hidden="true">
    <svg className="bridge-circuit" viewBox="0 0 100 100" preserveAspectRatio="none" focusable="false">
      <path d={inputs} /><path d={toAgent} /><path d={toServer} />
      <g key={protocol} className="bridge-signal">
        <path d={inputs} />
        <path d={protocol === 'A2A' ? toAgent : toServer} />
      </g>
    </svg>
    <span className="bridge-port bridge-source bridge-upper"><b>{'{ }'}</b><small>OpenAPI</small></span>
    <span className="bridge-port bridge-source bridge-lower"><img src={swaggerIcon} alt="" /><small>Swagger</small></span>
    <span className="bridge-core"><StudioIcon name={protocol === 'A2A' ? 'a2a' : 'mcp'} /></span>
    <span className={`bridge-port bridge-result bridge-upper${protocol === 'A2A' ? ' bridge-active' : ''}`}><b>{'</>'}</b><small>A2A</small></span>
    <span className={`bridge-port bridge-result bridge-lower${protocol === 'MCP' ? ' bridge-active' : ''}`}><StudioIcon name="mcp" /><small>MCP</small></span>
  </div>
}

function Home() {
  const [input, setInput] = useState(example)
  const userConversion = useRef(false)
  const [validation, setValidation] = useState<'idle' | 'valid' | 'invalid'>('idle')
  const [formatted, setFormatted] = useState<string>()
  const [numbered, setNumbered] = useState(false)
  const editorText = formatted ?? input.source
  const [layout, setLayout] = useState<Layout>()
  const [narrow, setNarrow] = useState(narrowScreen.matches)
  const activeLayout = layout ?? (narrow ? 'rows' : 'columns')
  const [protocol, setProtocol] = useState<QuickProtocol>('A2A')
  const [language, setLanguage] = useState<Language>('java')
  const [response, setResponse] = useState<Result>()
  const [available, setAvailable] = useState<{ input: Source; protocol: QuickProtocol; data: QuickConversion }>()
  const [attempt, setAttempt] = useState(0)
  const [uploadError, setUploadError] = useState('')
  const [dragging, setDragging] = useState(false)
  const [notice, setNotice] = useState('')
  const fileInput = useRef<HTMLInputElement>(null)
  const startingSession = useRef<Promise<unknown> | null>(null)
  const uploadVersion = useRef(0)
  const [operation, setOperation] = useState<string>()
  const result = response?.input === input && response.protocol === protocol &&
    response.language === language && response.operation === operation ? response : undefined
  const conversion = result?.data
  const options = available?.input === input && available.protocol === protocol ? available.data : undefined
  const code = conversion?.code ?? ''
  const upstream = conversion?.server ? new URL(conversion.server) : undefined
  const remoteHttp = upstream?.protocol === 'http:' && !['localhost', '127.0.0.1'].includes(upstream.hostname)
  const empty = !input.source.trim()

  function measure(name: string, target = protocol, selected = language) {
    if (website) window.dispatchEvent(new CustomEvent('api2agent:usage', {
      detail: { name, protocol: target, language: selected },
    }))
  }

  function changeLanguage(next: Language) {
    measure('language_selected', protocol, next)
    userConversion.current = true
    setLanguage(next)
    setNotice('')
  }

  useEffect(() => {
    if (website) return
    const bootstrap = studioBootstrap()
    if (bootstrap) startingSession.current = openStudioSession(bootstrap).catch(() => undefined)
  }, [])

  useEffect(() => {
    const update = () => setNarrow(narrowScreen.matches)
    narrowScreen.addEventListener('change', update)
    return () => narrowScreen.removeEventListener('change', update)
  }, [])

  useEffect(() => {
    if (!input.source.trim()) return
    let active = true
    const timer = window.setTimeout(async () => {
      try {
        if (new TextEncoder().encode(input.source).length > maxBytes) throw new Error('Use an OpenAPI document up to 64 KiB.')
        const body = { ...input, protocol, language, operation }
        const data = website ? (await import('./browser-converter')).convert(body)
          : await studioRequest<QuickConversion>('/quick-convert', { method: 'POST', body })
        if (active) {
          if (userConversion.current && data.code && data.project) {
            measure('conversion_completed')
            userConversion.current = false
          }
          setAvailable({ input, protocol, data })
          setResponse({ input, protocol, language, operation, data })
        }
      } catch (failure) {
        if (active) setResponse({
          input, protocol, language, operation, error: (failure as Error).message,
          rateLimited: failure instanceof StudioError && failure.code === 'CONVERSION_LIMIT',
        })
      }
    }, 350)
    return () => { active = false; window.clearTimeout(timer) }
  }, [input, protocol, language, operation, attempt])

  async function upload(file?: File) {
    if (!file) return
    const version = ++uploadVersion.current
    try {
      if (!/\.(?:json|ya?ml)$/i.test(file.name)) throw new Error('Choose a JSON or YAML file.')
      if (file.size > maxBytes || file.size === 0) throw new Error('Choose a file up to 64 KiB with OpenAPI content.')
      const source = new TextDecoder('utf-8', { fatal: true }).decode(await file.arrayBuffer())
      if (version === uploadVersion.current) changeSource({ filename: file.name, source })
    } catch (error) {
      if (version === uploadVersion.current) setUploadError(error instanceof TypeError ? 'Use a UTF-8 file.' : (error as Error).message)
    }
  }

  function changeSource(value: Source, editing = false) {
    uploadVersion.current++
    // Allow edits to a view that grew past the transfer limit only through indentation.
    const expanded = editing && numbered && new TextEncoder().encode(editorText).length > maxBytes
    const limit = expanded ? maxEditorBytes : maxBytes
    if (value.source.length > limit || new TextEncoder().encode(value.source).length > limit) {
      setUploadError('Use an OpenAPI document up to 64 KiB.')
      return
    }
    setFormatted(undefined)
    setValidation('idle')
    if (!editing || !value.source.includes('\n')) setNumbered(false)
    setOperation(undefined)
    userConversion.current = true
    setInput(value)
    setUploadError('')
    setNotice('')
  }

  function validateJson() {
    setUploadError('')
    try {
      JSON.parse(editorText)
      setValidation('valid')
    } catch {
      setValidation('invalid')
    }
  }

  function toggleFormat() {
    if (validation !== 'valid') return
    try {
      const text = formatJson(editorText, !numbered)
      // Whitespace-only changes keep the selected operation and generated project.
      if (new TextEncoder().encode(input.source).length > maxBytes && numbered) {
        setInput({ ...input, source: text })
      }
      setFormatted(text)
      setNumbered(!numbered)
      setUploadError('')
    } catch {
      setUploadError('This document is too large or deeply nested to prettify.')
    }
  }

  async function openStudio() {
    await startingSession.current
    const token = studioBootstrap()
    window.location.assign(token ? '/studio/#bootstrap=' + encodeURIComponent(token) : '/studio/')
  }

  function changeProtocol(next: QuickProtocol) {
    measure('protocol_selected', next)
    userConversion.current = true
    setProtocol(next)
    setOperation(undefined)
    setNotice('')
  }

  async function copy() {
    try {
      await navigator.clipboard.writeText(code)
      measure('code_copied')
      setNotice('Copied to clipboard.')
    } catch {
      setNotice('Clipboard unavailable. Download the file or select the code to copy it.')
    }
  }

  function download() {
    if (!conversion?.project) return
    downloadExample(conversion.project, protocol.toLowerCase() + '-' + language + '-agent.zip')
    measure('project_download')
  }

  return <main className="home">
    <header className="home-header">
      <a className="home-brand" href="/" aria-label="API2Agent home"><span className="home-mark"><StudioIcon name="a2a" /></span><span className="home-wordmark">API2Agent</span></a>
      <div className="home-actions">
        <a className="star-button" href="https://github.com/api2agent/api2agent"
          target="_blank" rel="noopener noreferrer" aria-label="Star API2Agent on GitHub">
          <StudioIcon name="github" /> Star
        </a>
        <div className="home-outreach">
          <Consulting />
          {donationLink && <a className="support-button" href={donationLink} target="_blank" rel="noopener noreferrer"
            title={!website && donationLink.startsWith('https://buy.stripe.com/test_') ? 'Stripe test checkout' : undefined}>
            <StudioIcon name="heart" />Support API2Agent
          </a>}
        </div>
        {website ? <a className="pro-button" href="https://studio.api2agents.com/studio/">Studio Pro <StudioIcon name="chevron" /></a>
          : <button className="pro-button" type="button" onClick={() => void openStudio()}>Studio Pro <StudioIcon name="chevron" /></button>}
      </div>
    </header>
    <section className="home-hero" aria-labelledby="home-title">
      <div className="hero-copy">
        <h1 id="home-title">Turn an API into an agent</h1>
      </div>
      <div className="agent-scene" aria-hidden="true">
        <img src={agents} alt="" width="300" height="124" />
        <span className="agent-streams" key={protocol} />
      </div>
      <HeroArt protocol={protocol} />
    </section>
    <section className="workbench" aria-label="Quick converter">
      <div className="protocol-rail">
        <a className="cli-guide" href={`${website ? '' : 'https://api2agents.com'}/cli-${protocol.toLowerCase()}/`}
          title={`Open the ${protocol} command-line guide`}>
          <StudioIcon name="terminal" />CLI
        </a>
        <fieldset className="protocol-choice">
          <legend className="sr-only">Target protocol</legend>
          {(['A2A', 'MCP'] as const).map(item => <label key={item}>
            <input type="radio" name="target" checked={item === protocol} onChange={() => changeProtocol(item)} />
            <span><StudioIcon name={item === 'A2A' ? 'a2a' : 'mcp'} />{item}</span>
          </label>)}
        </fieldset>
        <fieldset className="layout-choice">
          <legend className="sr-only">Editor layout</legend>
          {(['columns', 'rows'] as const).map(item => <label key={item} title={layouts[item]}>
            <input type="radio" name="layout" aria-label={layouts[item]} checked={activeLayout === item}
              onChange={() => setLayout(item)} />
            <span><StudioIcon name={item} /></span>
          </label>)}
        </fieldset>
      </div>
      <div className="bench-columns" data-layout={activeLayout}>
        <section className={`bench-pane input-pane${dragging ? ' drag-active' : ''}`} aria-labelledby="source-title"
          onDragOver={event => {
            if (event.dataTransfer.types.includes('Files')) { event.preventDefault(); setDragging(true) }
          }}
          onDragLeave={event => { if (!event.currentTarget.contains(event.relatedTarget as Node | null)) setDragging(false) }}
          onDrop={event => {
            if (!event.dataTransfer.files.length) return
            event.preventDefault()
            setDragging(false)
            void upload(event.dataTransfer.files[0])
          }}>
          <div className="pane-heading">
            <h2 id="source-title">OpenAPI</h2>
            <div className="pane-actions">
              <button type="button" className="example-button" onClick={() => changeSource({ ...example })}>Load example</button>
              <button type="button" className="utility-button" onClick={() => fileInput.current?.click()}><StudioIcon name="upload" />Upload file</button>
              <input ref={fileInput} className="sr-only" type="file" tabIndex={-1} aria-label="OpenAPI file" accept=".json,.yaml,.yml"
                onChange={event => { void upload(event.target.files?.[0]); event.target.value = '' }} />
            </div>
          </div>
          <div className="editor">
            <div className="editor-bar">
              <span className="editor-file"><StudioIcon name="file" /><span>{input.filename}</span></span>
              <span className="source-limit">JSON or YAML · 64 KiB max</span>
            </div>
            <SourceEditor text={editorText} numbered={numbered}
              onEdit={source => changeSource({ ...input, source }, true)} />
          </div>
          <div className="source-tools">
            <div className="json-actions">
              <button type="button" className="validate-button" disabled={empty} onClick={validateJson}>
                <StudioIcon name="check" /> Validate
              </button>
              <button type="button" className="utility-button" disabled={!editorText}
                onClick={() => changeSource({ filename: 'openapi.json', source: '' })}>Clear</button>
              <button type="button" className="utility-button" disabled={validation !== 'valid'} onClick={toggleFormat}>
                {numbered ? 'Compress' : 'Prettify'}
              </button>
            </div>
            <span className="json-status" role="status">
              {validation === 'valid' && <><StudioIcon name="check" /> Valid JSON</>}
              {validation === 'invalid' && <span>Invalid JSON</span>}
            </span>
            <p className="pane-hint" role={uploadError || result?.error ? 'alert' : 'status'}>
              {uploadError || result?.error || (empty ? 'Paste JSON or upload a file.' : !result ? 'Converting…' : '')}
              {result?.rateLimited && <button className="home-text-button" type="button" onClick={() => {
                setResponse(undefined)
                setAttempt(value => value + 1)
              }}>Try again</button>}
            </p>
          </div>
        </section>
        <section className="bench-pane output-pane" aria-labelledby="output-title" aria-busy={!empty && !result}>
          <div className="pane-heading">
            <h2 id="output-title">{protocol === 'A2A' ? 'Agent code' : 'MCP server'}</h2>
            <div className="language-controls">
              <fieldset className="languages">
                <legend className="sr-only">Programming language</legend>
                {languageKeys.map(key => <label key={key}>
                  <input type="radio" name="language" checked={key === language} onChange={() => changeLanguage(key)} />
                  <span>{primaryLanguages[key]}</span>
                </label>)}
              </fieldset>
              <select className="more-languages" aria-label="More languages"
                value={isAdditionalLanguage(language) ? language : ''} onChange={event => {
                  const key = event.target.value
                  if (isAdditionalLanguage(key)) changeLanguage(key)
                }}>
                <option value="" disabled>More languages</option>
                {Object.entries(additionalLanguages).map(([key, value]) => <option value={key} key={key}>{value}</option>)}
              </select>
            </div>
          </div>
          <div className="editor">
            <div className="editor-bar">
              <span className="editor-file"><b aria-hidden="true">{'</>'}</b><span>{conversion?.file?.split('/').pop() ?? 'Source'}</span></span>
              <div className="editor-actions">
                <button type="button" className="editor-button" disabled={!code} onClick={() => void copy()}
                  aria-label="Copy code" title="Copy code">
                  <StudioIcon name="copy" /><span>Copy code</span>
                </button>
                <button type="button" className="editor-button" disabled={!conversion?.project} onClick={download}
                  aria-label="Download project" title="Download project">
                  <StudioIcon name="download" /><span>Download project</span>
                </button>
              </div>
            </div>
            {code ? <pre className="code-surface" aria-label="Generated source code" tabIndex={0}>
              <code><Highlight text={code} language={language} /></code>
            </pre> : <div className="code-empty">
              <span aria-hidden="true">{'</>'}</span>
              <strong>{conversion ? 'OpenAPI imported. No available operations.'
                : result?.error ? 'Conversion unavailable' : empty ? 'Waiting for an OpenAPI document' : 'Generating code…'}</strong>
            </div>}
          </div>
          {options?.operation && <div className="pane-hint mapping-status">
            <span aria-hidden="true" />
            <select aria-label="Example operation" className="operation-choice" value={operation ?? options.operation}
              onChange={event => { userConversion.current = true; setOperation(event.target.value); setNotice('') }}>
              {options.mappings.map(route => <option key={route.operation} value={route.operation}>
                {route.method} {route.path} · {route.operation}
              </option>)}
            </select>
            {conversion?.originAtRuntime && <span>Origin set at runtime</span>}
            {conversion?.requiresApiKey && <span>API key required</span>}
            {conversion?.requiresSetup && !conversion.requiresApiKey && <span>Setup required</span>}
          </div>}
        </section>
      </div>
      <div className="bench-bottom">
        <p role="status">{notice}</p>
        {conversion && <p role="status" className="operation-coverage">
          {conversion.mappings.length + conversion.excluded.length} discovered · {conversion.mappings.length} available · {conversion.excluded.length} excluded
        </p>}
        {conversion && conversion.excluded.length > 0 && <details open={conversion.mappings.length === 0}>
          <summary>{conversion.excluded.length} {conversion.excluded.length === 1 ? 'operation needs' : 'operations need'} review</summary>
          <ul>{conversion.excluded.map(item => <li key={item.operation}>
            <code>{item.method} {item.path}</code><span>{item.operation}</span><span>{item.reason}</span>
          </li>)}</ul>
        </details>}
        {code && conversion?.run && <details>
          <summary>Run this project</summary>
          <p>Unzip the project. See README.md for upstream settings and the sample request.</p>
          {conversion.requiresApiKey && <p>Use an HTTPS API origin and set <code>AGENT_UPSTREAM_API_KEY</code>.</p>}
          {conversion.requiresSetup && protocol === 'A2A' && <p>Set a separate <code>AGENT_ACCESS_TOKEN</code> for local A2A clients.</p>}
          {conversion.sensitiveOperation && <p>Set <code>AGENT_ALLOW_SENSITIVE_OPERATIONS=true</code> to enable this operation.</p>}
          {conversion.originAtRuntime && <p>Set <code>AGENT_UPSTREAM_ORIGIN</code> to the API origin before running.</p>}
          {remoteHttp && <p>Set <code>AGENT_ALLOW_REMOTE_HTTP=true</code> and <code>AGENT_UPSTREAM_PEERS</code> to run this remote HTTP example.</p>}
          <code className="run-command">{conversion.run}</code>
          {protocol === 'A2A' && <p>Agent Card <code>http://127.0.0.1:8080/.well-known/agent-card.json</code></p>}
        </details>}
      </div>
    </section>
    <footer className="home-footer">
      Copyright © 2026 Api2Agent. All rights reserved.
      <a href={`mailto:${consultingEmail}`}>Contact us</a>
      {website ? <a href="/licenses.txt">Open source licenses</a> : <CookiePreferences />}
    </footer>
  </main>
}

createRoot(document.getElementById('root')!).render(<Home />)
