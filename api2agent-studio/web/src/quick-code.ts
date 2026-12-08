export type QuickProtocol = 'A2A' | 'MCP'

export interface QuickConversion {
  server?: string
  originAtRuntime?: boolean
  relativeServer?: string
  originError?: string
  mappings: { operation: string; method: string; path: string; requiresApiKey?: boolean }[]
  excluded: { operation: string; method: string; path: string; reason: string }[]
  requiresApiKey?: boolean
  requiresSetup?: boolean
  sensitiveOperation?: boolean
  operation?: string
  code?: string
  project?: string
  file?: string
  run?: string
}

export const primaryLanguages = { python: 'Python', java: 'Java', node: 'Node.js' } as const
export const a2aLanguages = { go: 'Go', dotnet: 'C# / .NET', rust: 'Rust' } as const
export type Language = keyof typeof primaryLanguages | keyof typeof a2aLanguages

export function isA2aLanguage(language: string): language is keyof typeof a2aLanguages {
  return Object.hasOwn(a2aLanguages, language)
}
