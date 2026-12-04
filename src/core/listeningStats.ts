import { useCallback, useEffect, useState } from 'react'
import { AppState } from 'react-native'
import BackgroundTimer from 'react-native-background-timer'

import { LIST_IDS } from '@/config/constant'
import { createList, overwriteListMusics, setActiveList, setTempList } from '@/core/list'
import { resolveCurrentPlayMusicInfo } from '@/core/player/favoriteSync'
import { playList } from '@/core/player/player'
import { getData, saveData } from '@/plugins/storage'
import listState from '@/store/list/state'
import playerState from '@/store/player/state'

const STORAGE_KEY = '@xmusic_listening_stats_v1'
export const SMART_TOP50_LIST_ID = 'userlist_xmusic_top50'
export const RECENT_PLAY_LIST_ID = 'userlist_xmusic_recent'
const MAX_STORED_TRACKS = 300
const MAX_STORED_DAYS = 60
const MAX_RECENT_HISTORY = 100
const CHECKPOINT_INTERVAL_MS = 60_000
const PERSIST_MIN_INTERVAL_MS = 60_000
const MAX_SINGLE_FLUSH_SEC = 600

export interface TrackListenEntry {
  musicInfo: LX.Music.MusicInfo
  count: number
  seconds: number
  lastPlayedAt: number
}

export interface RecentPlayRecord {
  musicInfo: LX.Music.MusicInfo
  playedAt: number
}

export interface DailyTrendPoint {
  dateKey: string
  label: string
  seconds: number
}

export type ActivePeriodKey = 'night' | 'morning' | 'afternoon' | 'evening'

export interface PeriodSecondsMap {
  night: number
  morning: number
  afternoon: number
  evening: number
}

export interface PersistedListeningStats {
  totalSeconds: number
  totalPlays: number
  dailySeconds: Record<string, number>
  hourlySeconds: number[]
  tracks: Record<string, TrackListenEntry>
  recentHistory: RecentPlayRecord[]
}

export interface ArtistStatItem {
  singer: string
  plays: number
  seconds: number
}

export interface ListeningStatsSnapshot {
  totalSeconds: number
  totalPlays: number
  todaySeconds: number
  weekSeconds: number
  streakDays: number
  dailyTrend7: DailyTrendPoint[]
  dailyTrend30: DailyTrendPoint[]
  hourlySeconds: number[]
  periodSeconds: PeriodSecondsMap
  peakPeriod: ActivePeriodKey | null
  topArtists: ArtistStatItem[]
  topTracks: TrackListenEntry[]
  allTracks: TrackListenEntry[]
  recentHistory: RecentPlayRecord[]
}

export const extractSingers = (rawSinger?: string): string[] => {
  const trimmed = rawSinger?.trim()
  if (!trimmed) return []
  const parts = trimmed.split(/[、/,&]/).map(s => s.trim()).filter(Boolean)
  const seen = new Set<string>()
  const result: string[] = []
  for (const part of parts) {
    const key = part.toLowerCase()
    if (seen.has(key)) continue
    seen.add(key)
    result.push(part)
  }
  return result.length > 0 ? result : [trimmed]
}

const matchesArtist = (musicInfo: LX.Music.MusicInfo, targetSinger: string): boolean => {
  const target = targetSinger.trim().toLowerCase()
  if (!target) return true
  return extractSingers(musicInfo.singer).some(s => s.toLowerCase() === target)
}

export const getArtistTop50ListId = (singer: string): string => {
  const normalized = singer.trim().toLowerCase()
  let hash = 0x811c9dc5
  for (let i = 0; i < normalized.length; i++) {
    hash ^= normalized.charCodeAt(i)
    hash = Math.imul(hash, 0x01000193)
  }
  return `userlist_xmusic_top50_artist_${(hash >>> 0).toString(16).padStart(8, '0')}`
}

const createEmptyHourly = (): number[] => Array.from({ length: 24 }, () => 0)

const normalizeHourly = (raw?: unknown): number[] => {
  const out = createEmptyHourly()
  if (!Array.isArray(raw)) return out
  for (let i = 0; i < 24; i++) {
    const val = Number(raw[i])
    out[i] = Number.isFinite(val) && val > 0 ? val : 0
  }
  return out
}

const memStats: PersistedListeningStats = {
  totalSeconds: 0,
  totalPlays: 0,
  dailySeconds: {},
  hourlySeconds: createEmptyHourly(),
  tracks: {},
  recentHistory: [],
}

let loaded = false
let dirty = false
let lastPersistMs = 0
let sessionStartMs: number | null = null
let sessionTrack: LX.Music.MusicInfo | null = null
let sessionAccumSec = 0
let sessionCountedPlay = false
let checkpointTimer: number | null = null
const listeners = new Set<() => void>()

const notifyListeners = () => {
  for (const fn of listeners) fn()
}

const getDateKey = (date = new Date()): string => {
  const y = date.getFullYear()
  const m = String(date.getMonth() + 1).padStart(2, '0')
  const d = String(date.getDate()).padStart(2, '0')
  return `${y}-${m}-${d}`
}

const pruneStatsInPlace = () => {
  const dayKeys = Object.keys(memStats.dailySeconds).sort()
  if (dayKeys.length > MAX_STORED_DAYS) {
    const removeCount = dayKeys.length - MAX_STORED_DAYS
    for (let i = 0; i < removeCount; i++) {
      delete memStats.dailySeconds[dayKeys[i]]
    }
  }

  const entries = Object.entries(memStats.tracks)
  if (entries.length > MAX_STORED_TRACKS) {
    entries.sort((a, b) => {
      const scoreA = a[1].count * 120 + a[1].seconds + a[1].lastPlayedAt / 1e11
      const scoreB = b[1].count * 120 + b[1].seconds + b[1].lastPlayedAt / 1e11
      return scoreB - scoreA
    })
    const nextTracks: Record<string, TrackListenEntry> = {}
    for (let i = 0; i < MAX_STORED_TRACKS; i++) {
      const [id, entry] = entries[i]
      nextTracks[id] = entry
    }
    memStats.tracks = nextTracks
  }

  if (memStats.recentHistory.length > MAX_RECENT_HISTORY) {
    memStats.recentHistory = memStats.recentHistory.slice(0, MAX_RECENT_HISTORY)
  }
}

const recordRecentPlay = (musicInfo: LX.Music.MusicInfo, now: number) => {
  const top = memStats.recentHistory[0]
  if (top && top.musicInfo.id === musicInfo.id && now - top.playedAt < 10 * 60_000) {
    top.playedAt = now
    top.musicInfo = musicInfo
    return
  }
  memStats.recentHistory.unshift({ musicInfo, playedAt: now })
  if (memStats.recentHistory.length > MAX_RECENT_HISTORY) {
    memStats.recentHistory.length = MAX_RECENT_HISTORY
  }
}

const persistStats = (force = false) => {
  if (!dirty) return
  const now = Date.now()
  if (!force && now - lastPersistMs < PERSIST_MIN_INTERVAL_MS) return
  dirty = false
  lastPersistMs = now
  pruneStatsInPlace()
  void saveData(STORAGE_KEY, memStats)
}

const ensureTrackEntry = (musicInfo: LX.Music.MusicInfo, now: number): TrackListenEntry => {
  const existing = memStats.tracks[musicInfo.id]
  if (existing) {
    existing.musicInfo = musicInfo
    existing.lastPlayedAt = now
    return existing
  }
  const created: TrackListenEntry = {
    musicInfo,
    count: 0,
    seconds: 0,
    lastPlayedAt: now,
  }
  memStats.tracks[musicInfo.id] = created
  return created
}

const flushSessionElapsed = (now = Date.now(), forcePersist = false, minPlayCountSec = 15) => {
  if (sessionStartMs == null) {
    if (forcePersist) persistStats(true)
    return
  }
  const track = sessionTrack ?? resolveCurrentPlayMusicInfo()
  const rawDeltaSec = Math.floor((now - sessionStartMs) / 1000)
  if (rawDeltaSec > 0 && track) {
    const deltaSec = Math.min(rawDeltaSec, MAX_SINGLE_FLUSH_SEC)
    sessionStartMs = rawDeltaSec > MAX_SINGLE_FLUSH_SEC ? now : sessionStartMs + rawDeltaSec * 1000
    sessionAccumSec += deltaSec
    memStats.totalSeconds += deltaSec
    const date = new Date(now)
    const today = getDateKey(date)
    memStats.dailySeconds[today] = (memStats.dailySeconds[today] ?? 0) + deltaSec
    const hour = date.getHours()
    memStats.hourlySeconds[hour] = (memStats.hourlySeconds[hour] ?? 0) + deltaSec
    const entry = ensureTrackEntry(track, now)
    entry.seconds += deltaSec
    dirty = true

    if (!sessionCountedPlay && sessionAccumSec >= minPlayCountSec) {
      sessionCountedPlay = true
      entry.count += 1
      memStats.totalPlays += 1
      recordRecentPlay(track, now)
      notifyListeners()
    }
  } else if (rawDeltaSec < 0) {
    // Wall clock moved backward; resync anchor cleanly
    sessionStartMs = now
  }

  persistStats(forcePersist)
}

const buildDailyTrend = (days: number, now: number): DailyTrendPoint[] => {
  const result: DailyTrendPoint[] = []
  for (let i = days - 1; i >= 0; i--) {
    const d = new Date(now - i * 86_400_000)
    const dateKey = getDateKey(d)
    result.push({
      dateKey,
      label: `${d.getMonth() + 1}/${d.getDate()}`,
      seconds: memStats.dailySeconds[dateKey] ?? 0,
    })
  }
  return result
}

const computeStreakDays = (now: number): number => {
  const todayKey = getDateKey(new Date(now))
  let offset = (memStats.dailySeconds[todayKey] ?? 0) > 0 ? 0 : 1
  if (offset === 1) {
    const yesterdayKey = getDateKey(new Date(now - 86_400_000))
    if ((memStats.dailySeconds[yesterdayKey] ?? 0) <= 0) return 0
  }
  let streak = 0
  for (; offset < MAX_STORED_DAYS; offset++) {
    const key = getDateKey(new Date(now - offset * 86_400_000))
    if ((memStats.dailySeconds[key] ?? 0) > 0) streak++
    else break
  }
  return streak
}

const computePeriodStats = (hourly: number[]): { periodSeconds: PeriodSecondsMap, peakPeriod: ActivePeriodKey | null } => {
  const periodSeconds: PeriodSecondsMap = {
    night: 0,
    morning: 0,
    afternoon: 0,
    evening: 0,
  }
  for (let h = 0; h < 24; h++) {
    const sec = hourly[h] ?? 0
    if (h < 6) periodSeconds.night += sec
    else if (h < 12) periodSeconds.morning += sec
    else if (h < 18) periodSeconds.afternoon += sec
    else periodSeconds.evening += sec
  }
  let peakPeriod: ActivePeriodKey | null = null
  let peakVal = 0
  for (const key of ['morning', 'afternoon', 'evening', 'night'] as ActivePeriodKey[]) {
    if (periodSeconds[key] > peakVal) {
      peakVal = periodSeconds[key]
      peakPeriod = key
    }
  }
  return { periodSeconds, peakPeriod }
}

export const buildListeningStatsSnapshot = (): ListeningStatsSnapshot => {
  if (playerState.isPlay && sessionStartMs != null) {
    flushSessionElapsed(Date.now(), false)
  }

  const now = Date.now()
  const todayKey = getDateKey(new Date(now))
  const todaySeconds = memStats.dailySeconds[todayKey] ?? 0

  let weekSeconds = 0
  for (let i = 0; i < 7; i++) {
    const k = getDateKey(new Date(now - i * 86_400_000))
    weekSeconds += memStats.dailySeconds[k] ?? 0
  }

  const dailyTrend7 = buildDailyTrend(7, now)
  const dailyTrend30 = buildDailyTrend(30, now)
  const streakDays = computeStreakDays(now)
  const hourlySeconds = [...memStats.hourlySeconds]
  const { periodSeconds, peakPeriod } = computePeriodStats(hourlySeconds)

  const trackEntries = Object.values(memStats.tracks).sort((a, b) => {
    const scoreA = a.count * 120 + a.seconds
    const scoreB = b.count * 120 + b.seconds
    if (scoreB !== scoreA) return scoreB - scoreA
    return b.lastPlayedAt - a.lastPlayedAt
  })

  const artistMap = new Map<string, ArtistStatItem>()
  for (const item of trackEntries) {
    const singers = extractSingers(item.musicInfo.singer)
    for (const singer of singers) {
      const key = singer.toLowerCase()
      const prev = artistMap.get(key)
      if (prev) {
        prev.plays += Math.max(1, item.count)
        prev.seconds += item.seconds
      } else {
        artistMap.set(key, {
          singer,
          plays: Math.max(1, item.count),
          seconds: item.seconds,
        })
      }
    }
  }

  const topArtists = Array.from(artistMap.values())
    .sort((a, b) => (b.plays * 90 + b.seconds) - (a.plays * 90 + a.seconds))
    .slice(0, 12)

  const recentHistory = memStats.recentHistory.length > 0
    ? [...memStats.recentHistory]
    : [...trackEntries]
        .filter(item => item.lastPlayedAt > 0)
        .sort((a, b) => b.lastPlayedAt - a.lastPlayedAt)
        .slice(0, MAX_RECENT_HISTORY)
        .map(item => ({ musicInfo: item.musicInfo, playedAt: item.lastPlayedAt }))

  return {
    totalSeconds: memStats.totalSeconds,
    totalPlays: memStats.totalPlays,
    todaySeconds,
    weekSeconds,
    streakDays,
    dailyTrend7,
    dailyTrend30,
    hourlySeconds,
    periodSeconds,
    peakPeriod,
    topArtists,
    topTracks: trackEntries.slice(0, 50),
    allTracks: trackEntries,
    recentHistory,
  }
}

export const getFilteredTopTracks = (
  snap: ListeningStatsSnapshot | null,
  singer?: string | null,
  limit = 50,
): TrackListenEntry[] => {
  const sourceTracks = (snap ?? buildListeningStatsSnapshot()).allTracks
  const normalized = singer?.trim()
  if (!normalized) return sourceTracks.slice(0, limit)
  return sourceTracks.filter(entry => matchesArtist(entry.musicInfo, normalized)).slice(0, limit)
}

export const useListeningStatsSnapshot = (): [ListeningStatsSnapshot, () => void] => {
  const [snap, setSnap] = useState<ListeningStatsSnapshot>(() => buildListeningStatsSnapshot())

  const refresh = useCallback(() => {
    setSnap(buildListeningStatsSnapshot())
  }, [])

  useEffect(() => {
    refresh()
    listeners.add(refresh)
    return () => {
      listeners.delete(refresh)
    }
  }, [refresh])

  return [snap, refresh]
}

export const syncTop50SmartPlaylist = async(listName: string, singer?: string | null): Promise<{ listId: string, count: number }> => {
  const trimmedSinger = singer?.trim() ?? ''
  const normalizedSinger = trimmedSinger.length > 0 ? trimmedSinger : null
  const listId = normalizedSinger ? getArtistTop50ListId(normalizedSinger) : SMART_TOP50_LIST_ID
  const musics = getFilteredTopTracks(null, normalizedSinger, 50).map(t => t.musicInfo)
  if (!musics.length) return { listId, count: 0 }

  const exists = listState.userList.some(l => l.id === listId)
  if (!exists) {
    await createList({
      id: listId,
      name: listName,
      list: musics,
      position: 0,
    })
  } else {
    await overwriteListMusics(listId, musics)
  }
  setActiveList(listId)
  return { listId, count: musics.length }
}

export const playTop50SmartPlaylist = async(index = 0, singer?: string | null): Promise<boolean> => {
  const trimmedSinger = singer?.trim() ?? ''
  const normalizedSinger = trimmedSinger.length > 0 ? trimmedSinger : null
  const musics = getFilteredTopTracks(null, normalizedSinger, 50).map(t => t.musicInfo)
  if (!musics.length) return false
  const tempMetaId = normalizedSinger ? getArtistTop50ListId(normalizedSinger) : SMART_TOP50_LIST_ID
  await setTempList(tempMetaId, musics)
  await playList(LIST_IDS.TEMP, Math.max(0, Math.min(index, musics.length - 1)))
  return true
}

export const playRecentHistory = async(index = 0): Promise<boolean> => {
  const musics = buildListeningStatsSnapshot().recentHistory.map(r => r.musicInfo)
  if (!musics.length) return false
  await setTempList(RECENT_PLAY_LIST_ID, musics)
  await playList(LIST_IDS.TEMP, Math.max(0, Math.min(index, musics.length - 1)))
  return true
}

export const exportListeningStatsData = (): PersistedListeningStats => {
  if (playerState.isPlay && sessionStartMs != null) {
    flushSessionElapsed(Date.now(), false)
  }
  pruneStatsInPlace()
  return JSON.parse(JSON.stringify(memStats)) as PersistedListeningStats
}

export const importListeningStatsData = async(saved?: Partial<PersistedListeningStats> | null): Promise<void> => {
  if (!saved || typeof saved !== 'object') return
  memStats.totalSeconds = Math.max(0, Number(saved.totalSeconds) || 0)
  memStats.totalPlays = Math.max(0, Number(saved.totalPlays) || 0)
  memStats.dailySeconds = saved.dailySeconds && typeof saved.dailySeconds === 'object' ? { ...saved.dailySeconds } : {}
  memStats.hourlySeconds = normalizeHourly(saved.hourlySeconds)
  memStats.tracks = saved.tracks && typeof saved.tracks === 'object' ? { ...saved.tracks } : {}
  memStats.recentHistory = Array.isArray(saved.recentHistory)
    ? saved.recentHistory.filter(item => item && typeof item === 'object' && item.musicInfo?.id && Number.isFinite(item.playedAt))
    : []
  pruneStatsInPlace()
  loaded = true
  dirty = false
  lastPersistMs = Date.now()
  await saveData(STORAGE_KEY, memStats)
  notifyListeners()
}

export const initListeningStats = async() => {
  if (loaded) return
  loaded = true
  try {
    const saved = await getData<Partial<PersistedListeningStats>>(STORAGE_KEY)
    if (saved && typeof saved === 'object') {
      memStats.totalSeconds = Number(saved.totalSeconds) || 0
      memStats.totalPlays = Number(saved.totalPlays) || 0
      memStats.dailySeconds = saved.dailySeconds && typeof saved.dailySeconds === 'object' ? saved.dailySeconds : {}
      memStats.hourlySeconds = normalizeHourly(saved.hourlySeconds)
      memStats.tracks = saved.tracks && typeof saved.tracks === 'object' ? saved.tracks : {}
      memStats.recentHistory = Array.isArray(saved.recentHistory)
        ? saved.recentHistory.filter(item => item && typeof item === 'object' && item.musicInfo?.id)
        : []
    }
  } catch {}

  const stopCheckpointTimer = () => {
    if (checkpointTimer != null) {
      BackgroundTimer.clearInterval(checkpointTimer)
      checkpointTimer = null
    }
  }

  const startSession = () => {
    const now = Date.now()
    const current = resolveCurrentPlayMusicInfo()
    if (sessionStartMs != null) {
      flushSessionElapsed(now, false)
    }
    if (current && current.id !== sessionTrack?.id) {
      sessionTrack = current
      sessionAccumSec = 0
      sessionCountedPlay = false
    } else if (current) {
      sessionTrack = current
    }
    sessionStartMs = now
    stopCheckpointTimer()
    checkpointTimer = BackgroundTimer.setInterval(() => {
      if (!playerState.isPlay) {
        stopCheckpointTimer()
        return
      }
      flushSessionElapsed(Date.now(), true)
    }, CHECKPOINT_INTERVAL_MS)
  }

  const pauseSession = () => {
    flushSessionElapsed(Date.now(), true)
    sessionStartMs = null
    stopCheckpointTimer()
  }

  global.app_event.on('play', startSession)
  global.app_event.on('pause', pauseSession)
  global.app_event.on('stop', pauseSession)
  global.app_event.on('error', pauseSession)
  global.app_event.on('playerEnded', () => {
    const now = Date.now()
    flushSessionElapsed(now, false, 5)
    const current = sessionTrack ?? resolveCurrentPlayMusicInfo()
    if (current && !sessionCountedPlay && sessionAccumSec >= 5) {
      sessionCountedPlay = true
      const entry = ensureTrackEntry(current, now)
      entry.count += 1
      memStats.totalPlays += 1
      recordRecentPlay(current, now)
      dirty = true
      notifyListeners()
    }
    sessionStartMs = null
    stopCheckpointTimer()
    persistStats(true)
  })
  global.state_event.on('playMusicInfoChanged', () => {
    const now = Date.now()
    const nextTrack = resolveCurrentPlayMusicInfo()
    if (nextTrack?.id !== sessionTrack?.id) {
      flushSessionElapsed(now, true)
      sessionTrack = nextTrack
      sessionAccumSec = 0
      sessionCountedPlay = false
      sessionStartMs = playerState.isPlay && nextTrack ? now : null
    }
  })
  AppState.addEventListener('change', (state) => {
    if (state !== 'active') {
      flushSessionElapsed(Date.now(), true)
    }
  })

  if (playerState.isPlay) startSession()
}
