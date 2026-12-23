// Which optional external-AI features this server has turned on. Anything
// unexpected - a failed request, an odd response - is treated as "none", so
// the app never offers to send text to an AI provider it can't confirm.

export type AiCapabilities = {
  semanticMatchingAvailable: boolean
  aiAnalysisAvailable: boolean
}

export const NO_AI_CAPABILITIES: AiCapabilities = {
  semanticMatchingAvailable: false,
  aiAnalysisAvailable: false,
}

export function isAiCapabilities(value: unknown): value is AiCapabilities {
  if (!value || typeof value !== 'object') {
    return false
  }
  const candidate = value as Record<string, unknown>
  return (
    typeof candidate.semanticMatchingAvailable === 'boolean' &&
    typeof candidate.aiAnalysisAvailable === 'boolean'
  )
}

export function anyExternalAi(capabilities: AiCapabilities): boolean {
  return capabilities.semanticMatchingAvailable || capabilities.aiAnalysisAvailable
}

export async function fetchAiCapabilities(): Promise<AiCapabilities> {
  try {
    const response = await fetch('/api/ai/capabilities')
    if (!response.ok) {
      return NO_AI_CAPABILITIES
    }
    const data: unknown = await response.json()
    return isAiCapabilities(data) ? data : NO_AI_CAPABILITIES
  } catch {
    return NO_AI_CAPABILITIES
  }
}

export type MatchingMode = 'KEYWORD' | 'SEMANTIC' | 'KEYWORD_FALLBACK'

export function describeMatchingMode(mode: string | undefined): string {
  switch (mode) {
    case 'SEMANTIC':
      return 'Keyword score; semantic similarity from the external AI provider is reported separately (uncalibrated)'
    case 'KEYWORD_FALLBACK':
      return 'Keyword matching - semantic matching was unavailable'
    default:
      return 'Keyword matching on this server (no external AI)'
  }
}
