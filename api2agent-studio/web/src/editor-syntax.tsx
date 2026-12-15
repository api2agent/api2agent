import { memo, useLayoutEffect, useMemo, useRef, useState } from 'react'
import type { Language } from './quick-code'

// Also consume unfinished strings while typing, without rescanning escaped quotes.
const jsonTokens = /"(?:[^"\\\n]|\\.)*"?|-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?|\b(?:true|false|null)\b/g
const codeTokens = /\/\/[^\n]*|\/\*[\s\S]*?\*\/|"(?:[^"\\\n]|\\.)*"|'(?:[^'\\\n]|\\.)*'|`(?:[^`\\]|\\.)*`|@[\w.]+|\b(?:0x[\da-fA-F]+|\d+(?:\.\d+)?)\b|[a-zA-Z_]\w*/g
const pythonTokens = /#[^\n]*|"(?:[^"\\\n]|\\.)*"|'(?:[^'\\\n]|\\.)*'|@[\w.]+|\b\d+(?:\.\d+)?\b|[a-zA-Z_]\w*/g
const keywords = new Set((
  'abstract as async await bool boolean break byte case catch char class const continue crate default def defer ' +
  'do double else enum except export extends false False final finally float fn for foreach from func function ' +
  'go if impl implements import in instanceof int interface is let long match mod mut namespace new nil None not or and ' +
  'null package pass private protected pub public raise record ref return self static string struct super switch ' +
  'this throw throws trait true True try type undefined use using var void while with yield'
).split(' '))

function tokenColor(token: string, next: string, json: boolean) {
  if (/^["'`]/.test(token)) return json && next === ':' ? 'key' : 'string'
  if (/^[-\d]/.test(token)) return 'number'
  if (json || keywords.has(token)) return 'keyword'
  if (token.startsWith('/') || token.startsWith('#')) return 'comment'
  if (token.startsWith('@')) return 'annotation'
  if (next === '(' || next === '!') return 'function'
  if (/^[A-Z]/.test(token)) return 'type'
}

export const Highlight = memo(function Highlight({ text, language }: { text: string; language: Language | 'json' }) {
  const json = language === 'json'
  const pattern = json ? jsonTokens : language === 'python' ? pythonTokens : codeTokens
  const parts = []
  let offset = 0
  let count = 0
  for (const match of text.matchAll(pattern)) {
    // A dense single-line array can otherwise mount tens of thousands of spans.
    if (json && ++count > 4000) return text
    const end = match.index + match[0].length
    const next = json ? text.slice(end, end + 32).trimStart()[0] : text[end]
    const color = tokenColor(match[0], next, json)
    if (!color) continue
    if (offset < match.index) parts.push(text.slice(offset, match.index))
    parts.push(<span key={match.index} className={`token-${color}`}>{match[0]}</span>)
    offset = end
  }
  return <>{parts}{text.slice(offset)}</>
})

type SourceProps = {
  text: string
  numbered: boolean
  onEdit: (text: string) => void
}

const blockLines = 100

export function SourceEditor({ text, numbered, onEdit }: SourceProps) {
  const field = useRef<HTMLTextAreaElement>(null)
  const colors = useRef<HTMLPreElement>(null)
  const gutter = useRef<HTMLPreElement>(null)
  const [block, setBlock] = useState(0)
  const lines = useMemo(() => {
    if (!numbered) return
    const offsets = [0]
    for (const match of text.matchAll(/\n/g)) offsets.push(match.index + 1)
    return { offsets, labels: offsets.map((_, i) => i + 1).join('\n') }
  }, [text, numbered])
  // Keep plain text outside the visible block so the scrollbar retains its full range.
  const start = lines?.offsets[Math.max(0, block - 1) * blockLines] ?? 0
  const end = lines?.offsets[(block + 2) * blockLines] ?? text.length

  function syncScroll() {
    const input = field.current!
    colors.current!.scrollTo(input.scrollLeft, input.scrollTop)
    if (gutter.current) {
      gutter.current.scrollTop = input.scrollTop
      const lineHeight = parseFloat(getComputedStyle(input).lineHeight)
      setBlock(Math.floor(input.scrollTop / lineHeight / blockLines))
    }
  }

  useLayoutEffect(syncScroll, [text, numbered])

  return <div className="source-editor">
    {lines && <pre className="line-numbers" ref={gutter} aria-hidden="true">{lines.labels}</pre>}
    <div className="source-layers">
      <pre className="source-colors" ref={colors} aria-hidden="true" tabIndex={-1}>
        {text.slice(0, start)}<Highlight text={text.slice(start, end)} language="json" />{text.slice(end)}
        {text.endsWith('\n') && ' '}
      </pre>
      <textarea ref={field} className="source-area" aria-label="OpenAPI document" autoCapitalize="off"
        autoComplete="off" spellCheck={false} wrap={numbered ? 'off' : 'soft'}
        placeholder="Paste an OpenAPI document here…" value={text}
        onScroll={syncScroll} onChange={event => onEdit(event.target.value)} />
    </div>
  </div>
}
