import { LIST_IDS } from '@/config/constant'
import {
  initAudioEffectsDeviceSync,
  recordCurrentDeviceEqProfile,
  syncAudioEffectsFromSetting,
  syncAudioTransitionFromSetting,
} from '@/core/audioEffects'
import { syncNativeAudioSession } from '@/utils/nativeModules/audioEffect'
import { syncCurrentTrackFavoriteNotification } from '@/core/player/favoriteSync'
import { addPlayedList, clearPlayedList } from '@/core/player/playedList'
import { cancelNextMusicPrefetch, isGaplessTempPlayConsuming, pause, playNext, resetNextMusicPrefetch, scheduleNextMusicPrefetch } from '@/core/player/player'
import { refreshIdlePlayQualityInfo, setPlayQualityInfo } from '@/core/player/playInfo'
import { setStatusText, setIsPlay } from '@/core/player/playStatus'
import { isQualityDowngraded } from '@/utils/quality'
// import { resetPlayerMusicInfo } from '@/core/player/playInfo'
import { isEmpty, setStop } from '@/plugins/player'
import { delayUpdateMusicInfo } from '@/plugins/player/playList'
import playerState from '@/store/player/state'
import settingState from '@/store/setting/state'


export default async(setting: LX.AppSetting) => {
  syncAudioTransitionFromSetting(setting)
  syncAudioEffectsFromSetting(setting)
  void initAudioEffectsDeviceSync()

  const setPlayStatus = () => {
    setIsPlay(true)
    if (settingState.setting['player.eqEnabled'] || settingState.setting['player.volumeNorm']) {
      void syncNativeAudioSession()
    }
    scheduleNextMusicPrefetch()
  }
  const setPauseStatus = () => {
    setIsPlay(false)
    cancelNextMusicPrefetch()
    if (global.lx.isPlayedStop) void pause()
  }

  const handleEnded = () => {
    // setTimeout(() => {
    if (global.lx.isPlayedStop) {
      setStatusText(global.i18n.t('player__end'))
      return
    }
    // resetPlayerMusicInfo()
    // global.app_event.stop()
    global.app_event.setProgress(0)
    setStatusText(global.i18n.t('player__end'))
    void playNext(true)
    // })
  }

  const setStopStatus = () => {
    setIsPlay(false)
    cancelNextMusicPrefetch()
    setStatusText('')
    void setStop()
  }

  const updatePic = () => {
    if (!settingState.setting['player.isShowNotificationImage']) return
    if (playerState.playMusicInfo.musicInfo && playerState.musicInfo.pic) {
      delayUpdateMusicInfo(playerState.musicInfo)
    }
  }

  const handleConfigUpdated: typeof global.state_event.configUpdated = (keys, settings) => {
    if (keys.includes('player.togglePlayMethod')) {
      const newValue = settings['player.togglePlayMethod']
      if (playerState.playedList.length) clearPlayedList()
      resetNextMusicPrefetch()
      const playMusicInfo = playerState.playMusicInfo
      if (newValue == 'random' && playMusicInfo.musicInfo && !playMusicInfo.isTempPlay) addPlayedList({ ...(playMusicInfo as LX.Player.PlayMusicInfo) })
      if (playerState.isPlay) scheduleNextMusicPrefetch(2000)
    }
    if (keys.includes('player.playQuality')) {
      const newQuality = settings['player.playQuality'] ?? settingState.setting['player.playQuality']
      resetNextMusicPrefetch()
      if (playerState.playMusicInfo.musicInfo) {
        setPlayQualityInfo({
          targetQuality: newQuality,
          isDowngraded: isQualityDowngraded(newQuality, playerState.playQualityInfo.actualQuality),
        })
      }
      if (playerState.isPlay) scheduleNextMusicPrefetch(2000)
    }
    if (keys.includes('player.isSoftPlayPause') || keys.includes('player.crossfadeDuration')) {
      syncAudioTransitionFromSetting(settingState.setting)
    }
    if (
      keys.includes('player.eqEnabled') ||
      keys.includes('player.eqPreset') ||
      keys.includes('player.eqBands') ||
      keys.includes('player.bassBoost') ||
      keys.includes('player.loudnessGain') ||
      keys.includes('player.volumeNorm') ||
      keys.includes('player.eqAutoDevice')
    ) {
      syncAudioEffectsFromSetting(settingState.setting)
      if (keys.includes('player.eqAutoDevice') ||
        keys.includes('player.eqEnabled') ||
        keys.includes('player.eqPreset') ||
        keys.includes('player.eqBands') ||
        keys.includes('player.bassBoost') ||
        keys.includes('player.loudnessGain')
      ) {
        recordCurrentDeviceEqProfile(settingState.setting)
      }
    }
  }


  const handleListMusicUpdate = (ids: string[]) => {
    if (!ids.includes(LIST_IDS.LOVE)) return
    void syncCurrentTrackFavoriteNotification()
  }

  const handlePlayMusicChanged = () => {
    void syncCurrentTrackFavoriteNotification()
  }

  const handleTempPlayListChanged = () => {
    if (isGaplessTempPlayConsuming()) return
    resetNextMusicPrefetch()
    if (playerState.isPlay) scheduleNextMusicPrefetch(1200)
  }

  const handleApiSourceUpdated = () => {
    refreshIdlePlayQualityInfo(isEmpty())
  }

  global.app_event.on('play', setPlayStatus)
  global.app_event.on('pause', setPauseStatus)
  global.app_event.on('error', setPauseStatus)
  global.app_event.on('stop', setStopStatus)
  global.app_event.on('playerEnded', handleEnded)
  global.app_event.on('picUpdated', updatePic)
  global.app_event.on('myListMusicUpdate', handleListMusicUpdate)
  global.state_event.on('playMusicInfoChanged', handlePlayMusicChanged)
  global.state_event.on('playTempPlayListChanged', handleTempPlayListChanged)
  global.state_event.on('configUpdated', handleConfigUpdated)
  global.state_event.on('apiSourceUpdated', handleApiSourceUpdated)
  void syncCurrentTrackFavoriteNotification()
}
