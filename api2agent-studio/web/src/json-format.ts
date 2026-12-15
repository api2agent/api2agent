export const maxEditorBytes = 512 * 1024

// Preserve number precision, escape sequences and key order. Only whitespace changes.
export function formatJson(source: string, pretty: boolean): string {
  JSON.parse(source)
  const tokens = source.match(/"(?:[^"\\]|\\.)*"|[{}\[\],:]|[^\s{}\[\],:"]+/g)!
  if (!pretty) return tokens.join('')

  let depth = 0
  let output = ''
  let previous = ''
  for (const token of tokens) {
    const afterOpening = previous === '{' || previous === '['
    const closing = token === '}' || token === ']'
    if (closing) depth--
    if (previous === ':') output += ' '
    const emptyContainer = afterOpening && closing
    if (!emptyContainer && (previous === ',' || afterOpening || closing)) {
      if (depth > 128) throw new RangeError('Too deeply nested to prettify.')
      output += '\n' + '  '.repeat(depth)
    }
    output += token
    if (output.length > maxEditorBytes) throw new RangeError('Too large to prettify.')
    if (token === '{' || token === '[') depth++
    previous = token
  }
  if (new TextEncoder().encode(output).length > maxEditorBytes) throw new RangeError('Too large to prettify.')
  return output
}
