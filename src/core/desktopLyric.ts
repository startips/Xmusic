import {
  setSendLyricTextEvent,
  setLyric,
  play,
  pause,
  setPlaybackRate,
  toggleTranslation,
  toggleRoma,
} from '@/utils/nativeModules/lyricDesktop'
import playerState from '@/store/player/state'
import { getPosition } from '@/plugins/player'

export {
  onLyricLinePlay,
} from '@/utils/nativeModules/lyricDesktop'

export const playDesktopLyric = play
export const pauseDesktopLyric = pause
export const setDesktopLyric = setLyric
export const setDesktopLyricPlaybackRate = setPlaybackRate
export const toggleDesktopLyricTranslation = toggleTranslation
export const toggleDesktopLyricRoma = toggleRoma

export const showRemoteLyric = async(isSend: boolean) => {
  await setSendLyricTextEvent(isSend)
  if (isSend) {
    const lrc = playerState.musicInfo.lrc ?? ''
    const tlrc = playerState.musicInfo.tlrc ?? ''
    const rlrc = playerState.musicInfo.rlrc ?? ''
    await setLyric(lrc, tlrc, rlrc)
    if (playerState.isPlay && !global.lx.gettingUrlId) {
      void getPosition().then(position => {
        void play(position * 1000)
      })
    }
  }
}
