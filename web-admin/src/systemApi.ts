import { useCallback, useEffect, useState } from 'react'
import type { Intent } from '@blueprintjs/core'
import { AdminDashboardApi } from '@ysocialoss/shared'
import { AdminAccessError, admin } from './adminApi'

type Probe = { status: string; checkedAt: string; latencyMs: number }
/** `error` when the server could not read it. */
type Section<T> = T | { error: true }
type Days = { day: string; count: number }[]

type Database = {
  version: string; sizeBytes: number; startedAt: string; latencyMs: number
  connections: { open: number; max: number }
  pool: { total: number; idle: number; waiting: number; max: number }
  cacheHitRatio: number | null
  transactions: { commits: number; rollbacks: number }
  deadlocks: number
  migrations: { applied: number } | null
  tables: { name: string; rows: number; bytes: number }[]
}
type Queues = {
  mediaDeletions: { pending: number; due: number; retrying: number }
  voiceJobs: { pending: number; failed: number }
  githubContributions: { due: number }
  pushDeliveries: { pending: number; retrying: number }
  pushSubscriptions: number
}
type Community = {
  users: {
    total: number; pendingApproval: number; banned: number
    admins: number; moderators: number; ogs: number; signups7d: number
  }
  posts: { total: number; topLevel: number; replies: number; last7d: number }
  activeSessions: number; images: number; conversations: number
  signupsByDay: Days; postsByDay: Days
}
type ModerationLoad = {
  openReports: number; oldestOpenReportAt: string | null; reports7d: number; handled7d: number
  imageFlags7d: number; actions24h: number; actions7d: number; waitlist: number
  openByReason: { reason: string; count: number }[]
}
type Feed = {
  events: number; events24h: number; trackedUsers7d: number; personalizationOff: number
  byType24h: { type: string; count: number }[]
  eventsByDay: Days
}
type Runtime = {
  node: string; platform: string; pid: number; environment: string; startedAt: string
  uptimeSeconds: number; draining: boolean
  memory: { rss: number; heapUsed: number; heapTotal: number; external: number }
  eventLoopMs: { mean: number; p99: number; max: number }
  host: { cores: number; load: number[]; memoryTotal: number; memoryFree: number }
  liveStreams: { open: number; max: number }
}
export type SystemStatus = {
  generatedAt: string
  services: Record<string, Probe>
  runtime: Runtime
  configured: Record<string, boolean>
  database: Section<Database>
  queues: Section<Queues>
  community: Section<Community>
  moderation: Section<ModerationLoad>
  feed: Section<Feed> | null
}
export const available = <T extends object>(value: T | { error: true }): value is T => !('error' in value)

export const serviceLabels: Record<string, string> = {
  database: 'Database', r2: 'Media storage', cns: 'Login provider (CNS)', klipy: 'GIF provider (Klipy)', nsfw: 'NSFW scanner',
  voice: 'Voice chat server (LiveKit)',
}
export const integrationLabels: Record<string, string> = {
  mediaStorage: 'Media storage (R2)', gifSearch: 'GIF search', webPush: 'Web push', github: 'GitHub connections',
  discord: 'Discord connections', twitch: 'Twitch connections', steam: 'Steam connections', domainConnect: 'Domain Connect',
  adminOrigin: 'Admin origin (moderation writes)', encryptedSessions: 'Session encryption key',
  voiceChats: 'Voice chats (LiveKit)',
}

export function useSystemStatus(onAccessLost: () => void, pollMs: number | null = 30_000) {
  const [state, setState] = useState<{ data: SystemStatus | null; error: string; loading: boolean }>({ data: null, error: '', loading: true })
  const [revision, setRevision] = useState(0)
  useEffect(() => {
    const controller = new AbortController()
    async function load() {
      try {
        const data = await admin<SystemStatus>(AdminDashboardApi.system(controller.signal))
        if (!controller.signal.aborted) setState({ data, error: '', loading: false })
      } catch (cause) {
        if (controller.signal.aborted) return
        if (cause instanceof AdminAccessError) onAccessLost()
        else setState(current => ({ ...current, loading: false, error: cause instanceof Error ? cause.message : 'Could not load system status.' }))
      }
    }
    void load()
    const timer = pollMs ? window.setInterval(() => void load(), pollMs) : undefined
    return () => { controller.abort(); window.clearInterval(timer) }
  }, [revision, pollMs, onAccessLost])
  const refresh = useCallback(() => setRevision(value => value + 1), [])
  return { ...state, refresh }
}

export function formatBytes(bytes: number) {
  const units = ['B', 'KB', 'MB', 'GB', 'TB']
  let value = bytes
  let unit = 0
  while (value >= 1024 && unit < units.length - 1) { value /= 1024; unit++ }
  return `${value >= 100 || unit === 0 ? Math.round(value) : value.toFixed(1)} ${units[unit]}`
}

export function formatDuration(seconds: number) {
  const days = Math.floor(seconds / 86_400)
  const hours = Math.floor(seconds % 86_400 / 3600)
  const minutes = Math.floor(seconds % 3600 / 60)
  if (days) return `${days}d ${hours}h`
  if (hours) return `${hours}h ${minutes}m`
  if (minutes) return `${minutes}m`
  return `${Math.floor(seconds)}s`
}

export function formatAge(iso: string, now = Date.now()) {
  return formatDuration(Math.max(0, (now - new Date(iso).getTime()) / 1000))
}

export const statusIntent = (status: string): Intent =>
  status === 'ok' ? 'success' : status === 'off' ? 'none' : status === 'rate_limited' ? 'warning' : 'danger'
export const statusText = (status: string) =>
  status === 'ok' ? 'Operational' : status === 'off' ? 'Not configured' : status === 'rate_limited' ? 'Rate limited' : 'Unavailable'

export function overallStatus(services: SystemStatus['services']) {
  const entries = Object.entries(services).filter(([, check]) => check.status !== 'off')
  if (services.database && services.database.status !== 'ok') return { intent: 'danger' as const, text: 'Major outage' }
  if (entries.some(([, check]) => check.status !== 'ok')) return { intent: 'warning' as const, text: 'Degraded' }
  return { intent: 'success' as const, text: 'All systems operational' }
}

