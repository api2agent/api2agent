export type QuickProtocol = 'A2A' | 'MCP'

export interface QuickConversion {
  server?: string
  originAtRuntime?: boolean
  mappings: { operation: string; method: string; path: string; requiresApiKey?: boolean; requiresSetup?: boolean }[]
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
export const additionalLanguages = { go: 'Go', dotnet: 'C# / .NET', rust: 'Rust' } as const
export type Language = keyof typeof primaryLanguages | keyof typeof additionalLanguages

export function isAdditionalLanguage(language: string): language is keyof typeof additionalLanguages {
  return Object.hasOwn(additionalLanguages, language)
}
