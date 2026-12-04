import { AppState } from 'react-native'

import { buildFullBackupData, restoreFullBackupData } from '@/core/backup'
import { getData, saveData } from '@/plugins/storage'
import { log } from '@/utils/log'

const WEBDAV_CONFIG_KEY = '@xmusic_webdav_config_v1'
const REQUEST_TIMEOUT_MS = 20_000
const AUTO_BACKUP_INTERVAL_MS = 6 * 3600 * 1000

const PROPFIND_BODY = `<?xml version="1.0" encoding="utf-8" ?>
<d:propfind xmlns:d="DAV:">
  <d:prop>
    <d:resourcetype />
    <d:getcontentlength />
    <d:getlastmodified />
  </d:prop>
</d:propfind>`

export interface WebDavConfig {
  url: string
  username: string
  password: string
  remoteDir: string
  autoBackup: boolean
  maxSnapshots: number
  lastBackupAt: number
}

export interface WebDavSnapshot {
  name: string
  href: string
  size: number
  lastModified: string
  lastModifiedMs: number
}

export const DEFAULT_WEBDAV_CONFIG: WebDavConfig = {
  url: '',
  username: '',
  password: '',
  remoteDir: '/Xmusic',
  autoBackup: false,
  maxSnapshots: 5,
  lastBackupAt: 0,
}

export const normalizeWebDavBaseUrl = (raw: string): string => {
  return raw.trim().replace(/\/+$/, '')
}

export const normalizeRemoteDirSegments = (raw: string): string[] => {
  const parts = raw
    .trim()
    .split('/')
    .map(s => s.trim())
    .filter(s => Boolean(s) && s !== '.' && s !== '..')
  return parts.length > 0 ? parts : ['Xmusic']
}

export const joinWebDavUrl = (baseUrl: string, remoteDir: string, fileName?: string): string => {
  const base = normalizeWebDavBaseUrl(baseUrl)
  const segments = normalizeRemoteDirSegments(remoteDir).map(s => encodeURIComponent(s))
  const dirUrl = `${base}/${segments.join('/')}/`
  if (!fileName) return dirUrl
  return `${dirUrl}${encodeURIComponent(fileName)}`
}

export const parsePropfindSnapshots = (xml: string): WebDavSnapshot[] => {
  if (!xml) return []
  const snapshots: WebDavSnapshot[] = []
  const responseRegex = /<(?:[a-zA-Z0-9_-]+:)?response\b[^>]*>([\s\S]*?)<\/(?:[a-zA-Z0-9_-]+:)?response>/gi
  let match: RegExpExecArray | null
  while ((match = responseRegex.exec(xml)) !== null) {
    const block = match[1]
    if (/<(?:[a-zA-Z0-9_-]+:)?collection\b/i.test(block)) continue

    const hrefMatch = /<(?:[a-zA-Z0-9_-]+:)?href\b[^>]*>([\s\S]*?)<\/(?:[a-zA-Z0-9_-]+:)?href>/i.exec(block)
    if (!hrefMatch) continue
    const rawHref = hrefMatch[1].trim()
    if (!rawHref || rawHref.endsWith('/')) continue

    const pathOnly = rawHref.replace(/^[a-zA-Z]+:\/\/[^/]+/, '')
    const lastSeg = pathOnly.split('/').filter(Boolean).pop() ?? ''
    let fileName = lastSeg
    try {
      fileName = decodeURIComponent(lastSeg)
    } catch {}
    if (!fileName.toLowerCase().endsWith('.json')) continue

    const sizeMatch = /<(?:[a-zA-Z0-9_-]+:)?getcontentlength\b[^>]*>(\d+)<\/(?:[a-zA-Z0-9_-]+:)?getcontentlength>/i.exec(block)
    const size = sizeMatch ? Number(sizeMatch[1]) || 0 : 0

    const modMatch = /<(?:[a-zA-Z0-9_-]+:)?getlastmodified\b[^>]*>([\s\S]*?)<\/(?:[a-zA-Z0-9_-]+:)?getlastmodified>/i.exec(block)
    const lastModified = modMatch ? modMatch[1].trim() : ''
    const parsedMs = lastModified ? Date.parse(lastModified) : 0

    snapshots.push({
      name: fileName,
      href: rawHref,
      size,
      lastModified,
      lastModifiedMs: Number.isFinite(parsedMs) ? parsedMs : 0,
    })
  }

  snapshots.sort((a, b) => {
    if (b.lastModifiedMs !== a.lastModifiedMs) return b.lastModifiedMs - a.lastModifiedMs
    return b.name.localeCompare(a.name)
  })
  return snapshots
}

const buildAuthHeaders = (config: WebDavConfig): Record<string, string> => {
  const headers: Record<string, string> = {}
  if (config.username || config.password) {
    const token = Buffer.from(`${config.username}:${config.password}`, 'utf8').toString('base64')
    headers.Authorization = `Basic ${token}`
  }
  return headers
}

const validateConfig = (config: WebDavConfig) => {
  const url = normalizeWebDavBaseUrl(config.url)
  if (!/^https?:\/\//i.test(url)) {
    throw new Error('Invalid WebDAV URL')
  }
}

const webdavFetch = async(
  url: string,
  method: string,
  config: WebDavConfig,
  extraHeaders: Record<string, string> = {},
  body?: string,
): Promise<Response> => {
  const controller = new AbortController()
  const timer = setTimeout(() => { controller.abort() }, REQUEST_TIMEOUT_MS)
  try {
    const headers: Record<string, string> = {
      ...buildAuthHeaders(config),
      ...extraHeaders,
    }
    const init: RequestInit = {
      method,
      headers,
      signal: controller.signal,
    }
    if (body !== undefined) {
      init.body = body
    }
    return await fetch(url, init)
  } finally {
    clearTimeout(timer)
  }
}

export const loadWebDavConfig = async(): Promise<WebDavConfig> => {
  try {
    const saved = await getData<Partial<WebDavConfig>>(WEBDAV_CONFIG_KEY)
    if (saved && typeof saved === 'object') {
      return {
        ...DEFAULT_WEBDAV_CONFIG,
        ...saved,
        maxSnapshots: Math.max(1, Number(saved.maxSnapshots) || DEFAULT_WEBDAV_CONFIG.maxSnapshots),
        lastBackupAt: Number(saved.lastBackupAt) || 0,
      }
    }
  } catch {}
  return { ...DEFAULT_WEBDAV_CONFIG }
}

export const saveWebDavConfig = async(config: WebDavConfig): Promise<void> => {
  await saveData(WEBDAV_CONFIG_KEY, {
    ...DEFAULT_WEBDAV_CONFIG,
    ...config,
    url: normalizeWebDavBaseUrl(config.url),
  })
}

export const ensureRemoteDir = async(config: WebDavConfig): Promise<void> => {
  validateConfig(config)
  const base = normalizeWebDavBaseUrl(config.url)
  const segments = normalizeRemoteDirSegments(config.remoteDir)
  let current = base
  for (const seg of segments) {
    current = `${current}/${encodeURIComponent(seg)}`
    const resp = await webdavFetch(`${current}/`, 'MKCOL', config)
    // 201 Created, 200 OK, 405 Method Not Allowed (already exists), 301/302/409 (server variant)
    if (![200, 201, 204, 301, 302, 405].includes(resp.status)) {
      if (resp.status === 401 || resp.status === 403) {
        throw new Error(`HTTP ${resp.status}`)
      }
      // Re-check via PROPFIND Depth 0 in case server forbids MKCOL on existing dir
      const check = await webdavFetch(
        `${current}/`,
        'PROPFIND',
        config,
        { Depth: '0', 'Content-Type': 'application/xml; charset=utf-8' },
        PROPFIND_BODY,
      )
      if (!check.ok && check.status !== 207) {
        throw new Error(`HTTP ${resp.status}`)
      }
    }
  }
}

export const testWebDavConnection = async(config: WebDavConfig): Promise<void> => {
  validateConfig(config)
  await ensureRemoteDir(config)
  const dirUrl = joinWebDavUrl(config.url, config.remoteDir)
  const resp = await webdavFetch(
    dirUrl,
    'PROPFIND',
    config,
    { Depth: '0', 'Content-Type': 'application/xml; charset=utf-8' },
    PROPFIND_BODY,
  )
  if (!resp.ok && resp.status !== 207) {
    throw new Error(`HTTP ${resp.status}`)
  }
}

export const listWebDavSnapshots = async(config: WebDavConfig): Promise<WebDavSnapshot[]> => {
  validateConfig(config)
  await ensureRemoteDir(config)
  const dirUrl = joinWebDavUrl(config.url, config.remoteDir)
  const resp = await webdavFetch(
    dirUrl,
    'PROPFIND',
    config,
    { Depth: '1', 'Content-Type': 'application/xml; charset=utf-8' },
    PROPFIND_BODY,
  )
  if (!resp.ok && resp.status !== 207) {
    throw new Error(`HTTP ${resp.status}`)
  }
  const xml = await resp.text()
  return parsePropfindSnapshots(xml)
}

const formatSnapshotFileName = (ts: number): string => {
  const d = new Date(ts)
  const pad = (n: number) => String(n).padStart(2, '0')
  return `xmusic_backup_${d.getFullYear()}${pad(d.getMonth() + 1)}${pad(d.getDate())}_${pad(d.getHours())}${pad(d.getMinutes())}${pad(d.getSeconds())}.json`
}

export const uploadWebDavBackup = async(config: WebDavConfig): Promise<{ fileName: string, lastBackupAt: number }> => {
  validateConfig(config)
  await ensureRemoteDir(config)
  const now = Date.now()
  const fileName = formatSnapshotFileName(now)
  const payload = await buildFullBackupData()
  const targetUrl = joinWebDavUrl(config.url, config.remoteDir, fileName)

  const resp = await webdavFetch(
    targetUrl,
    'PUT',
    config,
    { 'Content-Type': 'application/json; charset=utf-8' },
    JSON.stringify(payload),
  )
  if (!resp.ok && resp.status !== 201 && resp.status !== 204) {
    throw new Error(`HTTP ${resp.status}`)
  }

  const nextConfig: WebDavConfig = { ...config, lastBackupAt: now }
  await saveWebDavConfig(nextConfig)

  // Best-effort snapshot retention pruning
  const keepCount = Math.max(1, config.maxSnapshots || DEFAULT_WEBDAV_CONFIG.maxSnapshots)
  try {
    const allSnapshots = await listWebDavSnapshots(nextConfig)
    const managed = allSnapshots.filter(s => s.name.startsWith('xmusic_backup_'))
    for (const old of managed.slice(keepCount)) {
      const delUrl = joinWebDavUrl(nextConfig.url, nextConfig.remoteDir, old.name)
      await webdavFetch(delUrl, 'DELETE', nextConfig)
    }
  } catch (err) {
    log.warn('WebDAV prune snapshots failed:', err)
  }

  return { fileName, lastBackupAt: now }
}

export const restoreWebDavSnapshot = async(config: WebDavConfig, fileName: string): Promise<void> => {
  validateConfig(config)
  const targetUrl = joinWebDavUrl(config.url, config.remoteDir, fileName)
  const resp = await webdavFetch(targetUrl, 'GET', config)
  if (!resp.ok) {
    throw new Error(`HTTP ${resp.status}`)
  }
  const text = await resp.text()
  const parsed = JSON.parse(text) as Record<string, any>
  await restoreFullBackupData(parsed)
}

let autoBackupDirty = false
let autoBackupPromise: Promise<void> | null = null
let autoBackupInited = false

const tryRunAutoBackup = () => {
  if (!autoBackupDirty || autoBackupPromise) return
  autoBackupDirty = false
  autoBackupPromise = (async() => {
    try {
      const config = await loadWebDavConfig()
      if (!config.autoBackup || !/^https?:\/\//i.test(config.url)) return
      if (Date.now() - config.lastBackupAt < AUTO_BACKUP_INTERVAL_MS) return
      await uploadWebDavBackup(config)
    } catch (err) {
      autoBackupDirty = true
      log.warn('WebDAV auto backup failed:', err)
    }
  })().finally(() => {
    autoBackupPromise = null
  })
}

export const initWebDavAutoBackup = () => {
  if (autoBackupInited) return
  autoBackupInited = true

  const markDirty = async() => {
    autoBackupDirty = true
  }

  global.list_event.on('list_data_overwrite', markDirty)
  global.list_event.on('list_create', markDirty)
  global.list_event.on('list_remove', markDirty)
  global.list_event.on('list_update', markDirty)
  global.list_event.on('list_music_overwrite', markDirty)
  global.list_event.on('list_music_add', markDirty)
  global.list_event.on('list_music_remove', markDirty)
  global.list_event.on('list_music_clear', markDirty)

  AppState.addEventListener('change', (state) => {
    if (state !== 'active') {
      tryRunAutoBackup()
    }
  })
}
