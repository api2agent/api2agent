import { useEffect, useRef, useState } from 'react'
import { createRoot } from 'react-dom/client'
import { studioRequest, takeBootstrap } from './api'
import { languages, primaryLanguages, quickCode } from './quick-code'
import { a2aLanguages, isA2aLanguage } from './quick-code-a2a'
import type { Language, QuickConversion, QuickProtocol } from './quick-code'
import { StudioIcon } from './studio-icons'
import swaggerIcon from './swagger.png?no-inline'
import './home.css'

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
type Source = typeof example
type Result = { input: Source; protocol: QuickProtocol; nativeJava: boolean; data?: QuickConversion; error?: string }
const languageKeys = Object.keys(primaryLanguages) as (keyof typeof primaryLanguages)[]
const codeTokens = /("(?:[^"\\\n]|\\.)*"|'(?:[^'\\\n]|\\.)*'|\b(?:import|from|const|function|class|static|private|public|void|var|if|else|throw|new|return|throws|try|def|raise|as)\b)/g

function Code({ text }: { text: string }) {
  return <pre className="code-surface" aria-label="Generated source code" tabIndex={0}><code>{text.split(codeTokens)
    .map((part, index) => index % 2 ? <span key={index} className={/^["']/.test(part) ? 'token-string' : 'token-keyword'}>{part}</span> : part)}</code></pre>
}

function HeroArt({ protocol }: { protocol: QuickProtocol }) {
  return <div className="bridge-art" aria-hidden="true">
    <span className="bridge-track bridge-track-top" /><span className="bridge-track bridge-track-bottom" />
    <span className="bridge-port bridge-source bridge-upper"><b>{'{ }'}</b><small>OpenAPI</small></span>
    <span className="bridge-port bridge-source bridge-lower"><img src={swaggerIcon} alt="" /><small>Swagger</small></span>
    <span className="bridge-core"><StudioIcon name={protocol === 'A2A' ? 'a2a' : 'mcp'} /></span>
    <span className={`bridge-port bridge-result bridge-upper${protocol === 'A2A' ? ' bridge-active' : ''}`}><b>{'</>'}</b><small>A2A</small></span>
    <span className={`bridge-port bridge-result bridge-lower${protocol === 'MCP' ? ' bridge-active' : ''}`}><StudioIcon name="mcp" /><small>MCP</small></span>
  </div>
}

function Home() {
  const [input, setInput] = useState(example)
  const [protocol, setProtocol] = useState<QuickProtocol>('A2A')
  const [language, setLanguage] = useState<Language>('java')
  const [response, setResponse] = useState<Result>()
  const [uploadError, setUploadError] = useState('')
  const [dragging, setDragging] = useState(false)
  const [notice, setNotice] = useState('')
  const fileInput = useRef<HTMLInputElement>(null)
  const bootstrap = useRef<string | null>(null)
  const uploadVersion = useRef(0)
  const nativeJava = protocol === 'A2A' && language === 'java'
  const result = response?.input === input && response.protocol === protocol && response.nativeJava === nativeJava ? response : undefined
  const conversion = result?.data
  const code = conversion ? nativeJava ? conversion.javaSource ?? '' : quickCode(conversion, language) : ''
  const active = languages[language]
  const empty = !input.source.trim()

  useEffect(() => { bootstrap.current = takeBootstrap() }, [])

  useEffect(() => {
    if (!input.source.trim()) return
    let active = true
    const timer = window.setTimeout(async () => {
      try {
        if (new TextEncoder().encode(input.source).length > maxBytes) throw new Error('Use an OpenAPI document up to 64 KiB.')
        const body = nativeJava ? { ...input, protocol, format: 'JAVA_A2A' } : { ...input, protocol }
        const data = await studioRequest<QuickConversion>('/quick-convert', { method: 'POST', body })
        if (active) setResponse({ input, protocol, nativeJava, data })
      } catch (failure) {
        if (active) setResponse({ input, protocol, nativeJava, error: (failure as Error).message })
      }
    }, 240)
    return () => { active = false; window.clearTimeout(timer) }
  }, [input, protocol, nativeJava])

  async function upload(file?: File) {
    if (!file) return
    const version = ++uploadVersion.current
    try {
      if (!/\.(?:json|ya?ml)$/i.test(file.name)) throw new Error('Choose a JSON or YAML file.')
      if (file.size > maxBytes || file.size === 0) throw new Error('Choose a file up to 64 KiB with OpenAPI content.')
      const source = new TextDecoder('utf-8', { fatal: true }).decode(await file.arrayBuffer())
      if (version === uploadVersion.current) {
        setInput({ filename: file.name, source })
        setUploadError('')
        setNotice('')
      }
    } catch (error) {
      if (version === uploadVersion.current) setUploadError(error instanceof TypeError ? 'Use a UTF-8 file.' : (error as Error).message)
    }
  }

  function changeSource(value: Source) {
    uploadVersion.current++
    setInput(value)
    setUploadError('')
    setNotice('')
  }

  function openStudio() {
    const token = bootstrap.current
    bootstrap.current = null
    window.location.assign(token ? '/studio/#bootstrap=' + encodeURIComponent(token) : '/studio/')
  }

  function changeProtocol(next: QuickProtocol) {
    setProtocol(next)
    if (next === 'MCP' && isA2aLanguage(language)) setLanguage('python')
    setNotice('')
  }

  async function copy() {
    try {
      await navigator.clipboard.writeText(code)
      setNotice('Copied to clipboard.')
    } catch {
      setNotice('Clipboard unavailable. Download the file or select the code to copy it.')
    }
  }

  function download() {
    const project = nativeJava && conversion?.project
    const file = project ? new Blob([Uint8Array.from(atob(project), character => character.charCodeAt(0))],
      { type: 'application/zip' }) : new Blob([code], { type: 'text/plain;charset=utf-8' })
    const url = URL.createObjectURL(file)
    const anchor = document.createElement('a')
    anchor.href = url
    anchor.download = project ? 'a2a-java-agent.zip' : active.file
    anchor.click()
    window.setTimeout(() => URL.revokeObjectURL(url), 1000)
  }

  return <main className="home">
    <header className="home-header">
      <a className="home-brand" href="/" aria-label="API2Agent home"><span className="home-mark"><StudioIcon name="a2a" /></span>API2Agent</a>
      <button className="pro-button" type="button" onClick={openStudio}>Studio Pro <StudioIcon name="chevron" /></button>
    </header>
    <section className="home-hero" aria-labelledby="home-title">
      <h1 id="home-title">Turn an API into an agent</h1>
      <HeroArt protocol={protocol} />
    </section>
    <section className="workbench" aria-label="Quick converter">
      <div className="protocol-rail">
        <fieldset className="protocol-choice">
          <legend className="sr-only">Target protocol</legend>
          {(['A2A', 'MCP'] as const).map(item => <label key={item}>
            <input type="radio" name="target" checked={item === protocol} onChange={() => changeProtocol(item)} />
            <span><StudioIcon name={item === 'A2A' ? 'a2a' : 'mcp'} />{item}</span>
          </label>)}
        </fieldset>
      </div>
      <div className="bench-columns">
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
            <div className="editor-bar"><StudioIcon name="file" /><span>{input.filename}</span>
              <button type="button" className="clear-button" disabled={empty} onClick={() => changeSource({ filename: 'openapi.json', source: '' })}>Clear</button></div>
            <textarea className="source-area" aria-label="OpenAPI document" autoCapitalize="off" autoComplete="off" spellCheck={false}
              placeholder="Paste an OpenAPI document here…" value={input.source}
              onChange={event => changeSource({ ...input, source: event.target.value })} />
          </div>
          <p className="pane-hint" role={uploadError || result?.error ? 'alert' : 'status'}>
            {uploadError || result?.error || (empty ? 'Paste JSON or upload a file.' : !result ? 'Converting…' : 'JSON or YAML · 64 KiB max')}
          </p>
        </section>
        <section className="bench-pane output-pane" aria-labelledby="output-title" aria-busy={!empty && !result}>
          <div className="pane-heading">
            <h2 id="output-title">{nativeJava ? 'Agent code' : 'Agent launcher'}</h2>
            <div className="language-controls">
              <fieldset className="languages">
                <legend className="sr-only">Programming language</legend>
                {languageKeys.map(key => <label key={key}>
                  <input type="radio" name="language" checked={key === language} onChange={() => { setLanguage(key); setNotice('') }} />
                  <span>{primaryLanguages[key].label}</span>
                </label>)}
              </fieldset>
              {protocol === 'A2A' && <select className="more-languages" aria-label="More languages"
                value={isA2aLanguage(language) ? language : ''} onChange={event => {
                  const key = event.target.value
                  if (isA2aLanguage(key)) { setLanguage(key); setNotice('') }
                }}>
                <option value="" disabled>More languages</option>
                {Object.entries(a2aLanguages).map(([key, value]) => <option value={key} key={key}>{value.label}</option>)}
              </select>}
            </div>
          </div>
          <div className="editor">
            <div className="editor-bar"><span className="code-file-symbol" aria-hidden="true">{'</>'}</span><span>{active.file}</span>
              <div className="editor-actions">
                <button type="button" className="editor-button" disabled={!code} onClick={() => void copy()}>Copy code</button>
                <button type="button" className="editor-button" disabled={!code || (nativeJava && !conversion?.project)} onClick={download}>
                  <StudioIcon name="download" /> {nativeJava ? 'Download project' : 'Download'}
                </button>
              </div>
            </div>
            {code ? <Code text={code} /> : <div className="code-empty">
              <span aria-hidden="true">{'</>'}</span>
              <strong>{conversion ? 'No eligible reads' : empty || result?.error ? 'Waiting for an OpenAPI document' : 'Generating code…'}</strong>
              {conversion && <p>Open Studio Pro to review credentials, parameters or destinations.</p>}
            </div>}
          </div>
          {code && conversion?.server && <p className="pane-hint mapping-status"><span aria-hidden="true" /><strong>{conversion.mappings.length} {conversion.mappings.length === 1 ? 'operation' : 'operations'}</strong>
            <span>{conversion.protocol} · {new URL(conversion.server).host}</span></p>}
        </section>
      </div>
      <div className="bench-bottom">
        <p role="status">{notice}</p>
        {conversion && conversion.excluded.length > 0 && <details>
          <summary>{conversion.excluded.length} {conversion.excluded.length === 1 ? 'operation needs' : 'operations need'} review</summary>
          <ul>{conversion.excluded.map(item => <li key={item.operation}><code>{item.operation}</code><span>{item.reason}</span></li>)}</ul>
        </details>}
        {code && nativeJava && <details>
          <summary>Run this project</summary>
          <p>Unzip the project and run it using Java 25 and Maven. Follow the README for the upstream setup and test request.</p>
          <code className="run-command">mvn spring-boot:run</code>
          <p>Agent Card <code>http://127.0.0.1:8080/.well-known/agent-card.json</code></p>
        </details>}
        {code && !nativeJava && <details>
          <summary>Run this script</summary>
          <p>Keep the API2Agent JAR beside the script as <code>api2agent.jar</code> and use Java 25. Set <code>API2AGENT_JAR</code> to use a different file.</p>
          {'build' in active && <code className="run-command">{active.build}</code>}
          <code className="run-command">{active.run} APPROVED_PEER_IPS</code>
          {'requirement' in active && <p>{active.requirement}</p>}
          <p>Use comma-separated IPs for the displayed HTTPS destination. The agent prints the local endpoint and connection file.</p>
        </details>}
      </div>
    </section>
    <footer className="home-footer">Copyright © 2026 Api2Agent. All rights reserved.</footer>
  </main>
}

createRoot(document.getElementById('root')!).render(<Home />)
