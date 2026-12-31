// Whether this server is a public demo (GET /api/demo), and how to describe
// an account's expiry. The server enforces the demo's rules - sample inputs
// only, seven-day accounts - whatever this says; this only decides which
// inputs and notices to show. A failed or malformed response is treated as
// "not a demo": uploads would then be refused by the server with its own
// message, never accepted.

export type SampleResume = { id: string; title: string }
export type SampleJobDescription = { id: string; title: string; text: string }

export type DemoConfig = {
  enabled: boolean
  retentionDays: number
  sampleResumes: SampleResume[]
  sampleJobDescriptions: SampleJobDescription[]
}

export const NOT_A_DEMO: DemoConfig = Object.freeze({
  enabled: false,
  retentionDays: 0,
  sampleResumes: [],
  sampleJobDescriptions: [],
}) as DemoConfig

function isRecord(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === 'object' && !Array.isArray(value)
}

function isSampleResume(value: unknown): value is SampleResume {
  return isRecord(value) && typeof value.id === 'string' && typeof value.title === 'string'
}

function isSampleJobDescription(value: unknown): value is SampleJobDescription {
  return isSampleResume(value) && typeof (value as Record<string, unknown>).text === 'string'
}

export function parseDemoConfig(value: unknown): DemoConfig {
  if (!isRecord(value) || value.enabled !== true) {
    return NOT_A_DEMO
  }
  const { retentionDays, sampleResumes, sampleJobDescriptions } = value
  if (
    typeof retentionDays !== 'number' ||
    !Number.isInteger(retentionDays) ||
    retentionDays < 1 ||
    !Array.isArray(sampleResumes) ||
    !sampleResumes.every(isSampleResume) ||
    !Array.isArray(sampleJobDescriptions) ||
    !sampleJobDescriptions.every(isSampleJobDescription)
  ) {
    return NOT_A_DEMO
  }
  return {
    enabled: true,
    retentionDays,
    sampleResumes: sampleResumes.map(({ id, title }) => ({ id, title })),
    sampleJobDescriptions: sampleJobDescriptions.map(({ id, title, text }) => ({ id, title, text })),
  }
}

export async function fetchDemoConfig(): Promise<DemoConfig> {
  try {
    const response = await fetch('/api/demo')
    if (!response.ok) {
      return NOT_A_DEMO
    }
    return parseDemoConfig(await response.json())
  } catch {
    return NOT_A_DEMO
  }
}

const MINUTE_MS = 60 * 1000
const HOUR_MS = 60 * MINUTE_MS
const DAY_MS = 24 * HOUR_MS

/** "2027-01-07 at 10:15 UTC" - fixed format, never the viewer's locale or zone. */
export function formatUtc(instant: Date): string {
  const iso = instant.toISOString()
  return `${iso.slice(0, 10)} at ${iso.slice(11, 16)} UTC`
}

/**
 * When the account stops working and is deleted, for the notice shown while
 * signed in. Null if the account doesn't expire or the date is unreadable.
 */
export function describeExpiry(expiresAt: string | null | undefined, now: Date): string | null {
  if (typeof expiresAt !== 'string') {
    return null
  }
  const expiry = new Date(expiresAt)
  if (Number.isNaN(expiry.getTime())) {
    return null
  }
  const remaining = expiry.getTime() - now.getTime()
  const when = formatUtc(expiry)
  if (remaining <= 0) {
    return `This account expired on ${when} and is being deleted.`
  }
  const plural = (n: number, unit: string) => `${n} ${unit}${n === 1 ? '' : 's'}`
  let left: string
  if (remaining >= DAY_MS) {
    // Days and hours, so a new account reads "6 days and 23 hours", not "6 days".
    const days = Math.floor(remaining / DAY_MS)
    const hours = Math.floor((remaining % DAY_MS) / HOUR_MS)
    left = hours > 0 ? `${plural(days, 'day')} and ${plural(hours, 'hour')}` : plural(days, 'day')
  } else if (remaining >= HOUR_MS) {
    const hours = Math.floor(remaining / HOUR_MS)
    left = `${hours} hour${hours === 1 ? '' : 's'}`
  } else {
    left = 'less than an hour'
  }
  return `This account and everything in it will be deleted on ${when} (${left} from now).`
}
