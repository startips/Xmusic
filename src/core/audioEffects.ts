import { useEffect, useState } from 'react'

import { updateSetting } from '@/core/common'
import type { useI18n } from '@/lang'
import { getData, saveData } from '@/plugins/storage'
import settingState from '@/store/setting/state'
import {
  getNativeOutputDeviceType,
  setNativeAudioTransitionConfig,
  setNativeEffectConfig,
  setNativeVolumeNorm,
  subscribeOutputDeviceChange,
  syncNativeAudioSession,
  type AudioOutputDeviceType,
} from '@/utils/nativeModules/audioEffect'

const EQ_STORE_KEY = '@xmusic_eq_profiles_v1'

export const BUILTIN_EQ_PRESETS = [
  'flat',
  'pop',
  'rock',
  'classical',
  'jazz',
  'vocal',
  'bass',
] as const

export type BuiltinEqPresetId = typeof BUILTIN_EQ_PRESETS[number]
export type EqPresetId = BuiltinEqPresetId | 'custom' | string

export const EQ_PRESET_LEVELS: Record<BuiltinEqPresetId, [number, number, number, number, number]> = {
  flat: [0, 0, 0, 0, 0],
  pop: [-100, 280, 450, 180, -120],
  rock: [480, 260, -140, 320, 500],
  classical: [420, 260, -160, 340, 420],
  jazz: [360, 180, -140, 220, 440],
  vocal: [-220, 120, 520, 380, 80],
  bass: [680, 450, 60, -80, -120],
}

export const EQ_PRESET_LIST: BuiltinEqPresetId[] = [...BUILTIN_EQ_PRESETS]

export interface SavedEqProfile {
  id: string
  name: string
  bands: string
  bassBoost: number
  loudnessGain: number
}

export interface DeviceEqSnapshot {
  eqEnabled: boolean
  eqPreset: string
  eqBands: string
  bassBoost: number
  loudnessGain: number
}

export interface PersistedEqStore {
  customProfiles: SavedEqProfile[]
  deviceProfiles: Partial<Record<AudioOutputDeviceType, DeviceEqSnapshot>>
}

const memStore: PersistedEqStore = {
  customProfiles: [],
  deviceProfiles: {},
}

let currentDevice: AudioOutputDeviceType = 'speaker'
let storeLoaded = false
let deviceSyncInited = false
let suppressDeviceRecord = false
const storeListeners = new Set<() => void>()

const notifyStoreListeners = () => {
  for (const fn of storeListeners) fn()
}

const persistStore = () => {
  void saveData(EQ_STORE_KEY, memStore)
}

const loadStore = async() => {
  if (storeLoaded) return
  storeLoaded = true
  try {
    const saved = await getData<Partial<PersistedEqStore>>(EQ_STORE_KEY)
    if (saved && typeof saved === 'object') {
      memStore.customProfiles = Array.isArray(saved.customProfiles)
        ? saved.customProfiles.filter(p => p && typeof p.id === 'string' && typeof p.name === 'string')
        : []
      memStore.deviceProfiles = saved.deviceProfiles && typeof saved.deviceProfiles === 'object'
        ? { ...saved.deviceProfiles }
        : {}
      notifyStoreListeners()
    }
  } catch {}
}

export const parseEqBands = (raw: string | undefined, count = 5): number[] => {
  const parts = (raw ?? '').split(',').map(s => Number.parseInt(s.trim(), 10))
  const out: number[] = []
  for (let i = 0; i < count; i++) {
    const val = parts[i]
    out.push(Number.isFinite(val) ? Math.max(-1500, Math.min(1500, val)) : 0)
  }
  return out
}

export const serializeEqBands = (levels: number[]): string => {
  return levels.map(v => Math.round(v)).join(',')
}

export const saveCustomEqProfile = (
  rawName: string,
  snapshot: { bands: string, bassBoost: number, loudnessGain: number },
): SavedEqProfile => {
  const name = rawName.trim().slice(0, 28)
  const existing = memStore.customProfiles.find(p => p.name.toLowerCase() === name.toLowerCase())
  if (existing) {
    existing.name = name
    existing.bands = snapshot.bands
    existing.bassBoost = snapshot.bassBoost
    existing.loudnessGain = snapshot.loudnessGain
    persistStore()
    notifyStoreListeners()
    return existing
  }
  const created: SavedEqProfile = {
    id: `saved_${Date.now()}`,
    name,
    bands: snapshot.bands,
    bassBoost: snapshot.bassBoost,
    loudnessGain: snapshot.loudnessGain,
  }
  memStore.customProfiles.unshift(created)
  persistStore()
  notifyStoreListeners()
  return created
}

export const deleteCustomEqProfile = (id: string) => {
  const next = memStore.customProfiles.filter(p => p.id !== id)
  if (next.length === memStore.customProfiles.length) return
  memStore.customProfiles = next
  for (const key of Object.keys(memStore.deviceProfiles) as AudioOutputDeviceType[]) {
    const devSnap = memStore.deviceProfiles[key]
    if (devSnap && devSnap.eqPreset === id) {
      devSnap.eqPreset = 'custom'
    }
  }
  if (settingState.setting['player.eqPreset'] === id) {
    updateSetting({ 'player.eqPreset': 'custom' })
  }
  persistStore()
  notifyStoreListeners()
}

export const getEqPresetDisplayName = (
  presetId: string,
  customProfiles: SavedEqProfile[],
  t: ReturnType<typeof useI18n>,
): string => {
  const custom = customProfiles.find(p => p.id === presetId)
  if (custom) return custom.name
  if ((BUILTIN_EQ_PRESETS as readonly string[]).includes(presetId)) {
    return t(`eq_preset_${presetId as BuiltinEqPresetId}`)
  }
  return t('eq_preset_custom')
}

export const useEqStore = () => {
  const [, setTick] = useState(0)

  useEffect(() => {
    void loadStore()
    const fn = () => { setTick(v => v + 1) }
    storeListeners.add(fn)
    return () => {
      storeListeners.delete(fn)
    }
  }, [])

  return {
    customProfiles: memStore.customProfiles,
    currentDevice,
    deviceProfiles: memStore.deviceProfiles,
  }
}

export const recordCurrentDeviceEqProfile = (setting: LX.AppSetting = settingState.setting) => {
  if (suppressDeviceRecord || !setting['player.eqAutoDevice']) return
  memStore.deviceProfiles[currentDevice] = {
    eqEnabled: setting['player.eqEnabled'],
    eqPreset: setting['player.eqPreset'],
    eqBands: setting['player.eqBands'],
    bassBoost: setting['player.bassBoost'] ?? 0,
    loudnessGain: setting['player.loudnessGain'] ?? 0,
  }
  persistStore()
  notifyStoreListeners()
}

const applyOutputDeviceChange = (nextDevice: AudioOutputDeviceType) => {
  if (nextDevice === currentDevice) return
  currentDevice = nextDevice
  notifyStoreListeners()

  if (!settingState.setting['player.eqAutoDevice']) return
  const saved = memStore.deviceProfiles[nextDevice]
  if (!saved) {
    // Seed new device with current profile so subsequent edits stay isolated
    recordCurrentDeviceEqProfile(settingState.setting)
    return
  }
  suppressDeviceRecord = true
  try {
    updateSetting({
      'player.eqEnabled': saved.eqEnabled,
      'player.eqPreset': saved.eqPreset,
      'player.eqBands': saved.eqBands,
      'player.bassBoost': saved.bassBoost,
      'player.loudnessGain': saved.loudnessGain,
    })
  } finally {
    suppressDeviceRecord = false
  }
}

export const initAudioEffectsDeviceSync = async() => {
  await loadStore()
  if (deviceSyncInited) return
  deviceSyncInited = true

  try {
    const dev = await getNativeOutputDeviceType()
    currentDevice = dev
    notifyStoreListeners()
    if (settingState.setting['player.eqAutoDevice'] && !memStore.deviceProfiles[dev]) {
      recordCurrentDeviceEqProfile(settingState.setting)
    }
  } catch {}

  subscribeOutputDeviceChange(applyOutputDeviceChange)
}

export const exportEqProfilesData = (): PersistedEqStore => {
  return JSON.parse(JSON.stringify(memStore)) as PersistedEqStore
}

export const importEqProfilesData = async(data?: Partial<PersistedEqStore> | null): Promise<void> => {
  if (!data || typeof data !== 'object') return
  memStore.customProfiles = Array.isArray(data.customProfiles)
    ? data.customProfiles.filter(p => p && typeof p.id === 'string' && typeof p.name === 'string')
    : []
  memStore.deviceProfiles = data.deviceProfiles && typeof data.deviceProfiles === 'object'
    ? { ...data.deviceProfiles }
    : {}
  storeLoaded = true
  await saveData(EQ_STORE_KEY, memStore)
  notifyStoreListeners()
}

export const syncAudioTransitionFromSetting = (setting: LX.AppSetting = settingState.setting) => {
  const softPlayPause = setting['player.isSoftPlayPause']
  const crossfadeMs = Math.max(0, Math.round((setting['player.crossfadeDuration'] ?? 0) * 1000))
  void setNativeAudioTransitionConfig(softPlayPause, crossfadeMs)
}

export const syncAudioEffectsFromSetting = (setting: LX.AppSetting = settingState.setting) => {
  const enabled = setting['player.eqEnabled']
  const bands = parseEqBands(setting['player.eqBands'], 5)
  const bass = setting['player.bassBoost'] ?? 0
  const loudness = setting['player.loudnessGain'] ?? 0
  const volumeNorm = Boolean(setting['player.volumeNorm'])
  void setNativeEffectConfig(enabled, bands, bass, loudness)
  void setNativeVolumeNorm(volumeNorm)
  if (enabled || volumeNorm) {
    void syncNativeAudioSession()
  }
}
