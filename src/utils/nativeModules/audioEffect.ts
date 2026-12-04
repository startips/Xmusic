import { NativeEventEmitter, NativeModules, type NativeModule } from 'react-native'

export type AudioOutputDeviceType = 'speaker' | 'wired' | 'bluetooth'

export interface EqBandInfo {
  index: number
  centerFreqHz: number
  level: number
}

export interface AudioEffectInfo {
  supported: boolean
  audioSessionId: number
  minLevel: number
  maxLevel: number
  bands: EqBandInfo[]
}

const AudioEffectNative = NativeModules.AudioEffectModule as {
  bindAudioSession?: (sessionId: number) => Promise<number>
  setEffectConfig?: (enabled: boolean, bandLevels: number[], bassStrength: number, loudnessGainMb: number) => Promise<boolean>
  setVolumeNormEnabled?: (enabled: boolean) => Promise<boolean>
  getOutputDeviceType?: () => Promise<AudioOutputDeviceType>
  getEffectInfo?: () => Promise<AudioEffectInfo>
} | undefined

const XmusicPlayerNative = NativeModules.XmusicPlayerModule as {
  setAudioTransitionConfig?: (softPlayPause: boolean, crossfadeMs: number) => Promise<void>
  getAudioSessionId?: () => Promise<number>
} | undefined

const AudioEffectEventModule = NativeModules.AudioEffectModule as NativeModule | undefined

const audioEffectEmitter = AudioEffectEventModule
  ? new NativeEventEmitter(AudioEffectEventModule)
  : null

export const setNativeAudioTransitionConfig = async(softPlayPause: boolean, crossfadeMs: boolean | number) => {
  await XmusicPlayerNative?.setAudioTransitionConfig?.(Boolean(softPlayPause), Number(crossfadeMs))
}

export const syncNativeAudioSession = async() => {
  const sessionId = await XmusicPlayerNative?.getAudioSessionId?.()
  if (sessionId && sessionId > 0) {
    await AudioEffectNative?.bindAudioSession?.(sessionId)
  }
}

export const setNativeEffectConfig = async(
  enabled: boolean,
  bandLevels: number[],
  bassStrength: number,
  loudnessGainMb: number,
) => {
  await AudioEffectNative?.setEffectConfig?.(enabled, bandLevels, bassStrength, loudnessGainMb)
}

export const setNativeVolumeNorm = async(enabled: boolean) => {
  await AudioEffectNative?.setVolumeNormEnabled?.(enabled)
}

export const getNativeOutputDeviceType = async(): Promise<AudioOutputDeviceType> => {
  const dev = await AudioEffectNative?.getOutputDeviceType?.()
  if (dev === 'wired' || dev === 'bluetooth') return dev
  return 'speaker'
}

export const subscribeOutputDeviceChange = (
  listener: (deviceType: AudioOutputDeviceType) => void,
): (() => void) => {
  if (!audioEffectEmitter) return () => {}
  const sub = audioEffectEmitter.addListener('audio-output-device-changed', (dev: AudioOutputDeviceType) => {
    if (dev === 'speaker' || dev === 'wired' || dev === 'bluetooth') {
      listener(dev)
    }
  })
  return () => {
    sub.remove()
  }
}

export const getNativeEffectInfo = async(): Promise<AudioEffectInfo> => {
  const info = await AudioEffectNative?.getEffectInfo?.()
  if (info) return info
  return {
    supported: true,
    audioSessionId: 0,
    minLevel: -1500,
    maxLevel: 1500,
    bands: [
      { index: 0, centerFreqHz: 60, level: 0 },
      { index: 1, centerFreqHz: 230, level: 0 },
      { index: 2, centerFreqHz: 910, level: 0 },
      { index: 3, centerFreqHz: 3600, level: 0 },
      { index: 4, centerFreqHz: 14000, level: 0 },
    ],
  }
}
