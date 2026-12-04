import { updateListMusics } from '@/core/list'
import { getSavedPlayQualityInfo } from '@/core/player/playInfo'
import { setBufferProgress, setMaxplayTime, setNowPlayTime } from '@/core/player/progress'
import { setCurrentTime, getDuration } from '@/plugins/player'
import nativePlayer from '@/plugins/player/nativePlayer'
import { formatPlayTime2 } from '@/utils/common'
import { savePlayInfo } from '@/utils/data'
import { getListMusicSync } from '@/utils/listManage'
import { debounceBackgroundTimer, throttleBackgroundTimer } from '@/utils/tools'
import BackgroundTimer from 'react-native-background-timer'
import playerState from '@/store/player/state'
import settingState from '@/store/setting/state'
import { onScreenStateChange } from '@/utils/nativeModules/utils'
import { AppState } from 'react-native'
import { prefetchNextMusic } from '@/core/player/player'

const saveCurrentPlayInfo = () => {
  if (playerState.playMusicInfo.isTempPlay) return
  const listId = playerState.playMusicInfo.listId
  const index = playerState.playInfo.playIndex
  const currentMusicId = playerState.playMusicInfo.musicInfo?.id
  if (!listId || index < 0 || !currentMusicId) return
  if (getListMusicSync(listId)[index]?.id !== currentMusicId) return
  void savePlayInfo({
    time: playerState.progress.nowPlayTime,
    maxTime: playerState.progress.maxPlayTime,
    listId,
    index,
    musicId: currentMusicId,
    qualityInfo: getSavedPlayQualityInfo(),
  })
}

const delaySavePlayInfo = throttleBackgroundTimer(() => {
  saveCurrentPlayInfo()
}, 2000)

const debounceSaveQualityPlayInfo = debounceBackgroundTimer(() => {
  saveCurrentPlayInfo()
}, 150)

export default () => {
  // const updateMusicInfo = useCommit('list', 'updateMusicInfo')

  let updateTimeout: number | null = null

  let isScreenOn = true
  let isAppActive = AppState.currentState == 'active'

  const getCurrentTime = () => {
    let id = playerState.musicInfo.id
    void nativePlayer.getPlaybackSnapshot().then(snap => {
      if (id != playerState.musicInfo.id) return
      const effectiveDuration = snap.duration > 0 ? snap.duration : playerState.progress.maxPlayTime
      if (snap.duration > 0 && playerState.progress.maxPlayTime <= 0) {
        setMaxplayTime(snap.duration)
      }
      if (effectiveDuration > 0) {
        setBufferProgress(snap.buffered / effectiveDuration)
      }
      const position = snap.position
      if (!position) return
      setNowPlayTime(position)
      if (!playerState.isPlay) return

      const maxTime = effectiveDuration || playerState.progress.maxPlayTime
      if (maxTime > 30 && position > 5 && maxTime - position <= 18) {
        prefetchNextMusic()
      }

      if (settingState.setting['player.isSavePlayTime'] && !playerState.playMusicInfo.isTempPlay && isScreenOn && isAppActive) {
        delaySavePlayInfo()
      }
    }).catch(() => {})
  }
  const getMaxTime = async() => {
    setMaxplayTime(await getDuration())

    if (playerState.playMusicInfo.musicInfo && 'source' in playerState.playMusicInfo.musicInfo && !playerState.playMusicInfo.musicInfo.interval) {
      // console.log(formatPlayTime2(playProgress.maxPlayTime))

      if (playerState.playMusicInfo.listId) {
        void updateListMusics([{
          id: playerState.playMusicInfo.listId,
          musicInfo: {
            ...playerState.playMusicInfo.musicInfo,
            interval: formatPlayTime2(playerState.progress.maxPlayTime),
          },
        }])
      }
    }
  }

  const clearUpdateTimeout = () => {
    if (!updateTimeout) return
    BackgroundTimer.clearInterval(updateTimeout)
    updateTimeout = null
  }
  const startUpdateTimeout = () => {
    if (!isScreenOn || !isAppActive) return
    clearUpdateTimeout()
    updateTimeout = BackgroundTimer.setInterval(() => {
      getCurrentTime()
    }, 1000 / settingState.setting['player.playbackRate'])
    getCurrentTime()
  }

  const setProgress = (time: number, maxTime?: number) => {
    if (!playerState.musicInfo.id) return
    // console.log('setProgress', time, maxTime)
    setNowPlayTime(time)
    void setCurrentTime(time)

    if (maxTime != null) setMaxplayTime(maxTime)

    // if (!isPlay) audio.play()
  }


  const handlePlay = () => {
    void getMaxTime()
    // prevProgressStatus = 'normal'
    // handleSetTaskBarState(playProgress.progress, prevProgressStatus)
    startUpdateTimeout()
  }
  const handlePause = () => {
    // prevProgressStatus = 'paused'
    // handleSetTaskBarState(playProgress.progress, prevProgressStatus)
    // clearBufferTimeout()
    clearUpdateTimeout()
  }

  const handleStop = () => {
    clearUpdateTimeout()
    setNowPlayTime(0)
    setMaxplayTime(0)
    setBufferProgress(0)
  }

  const handleError = () => {
    // if (!restorePlayTime) restorePlayTime = getCurrentTime() // 记录出错的播放时间
    // console.log('handleError')
    // prevProgressStatus = 'error'
    // handleSetTaskBarState(playProgress.progress, prevProgressStatus)
    clearUpdateTimeout()
  }


  const handleSetPlayInfo = () => {
    handlePause()
    setBufferProgress(0)
    saveCurrentPlayInfo()
  }

  const handlePlayQualityInfoChanged = (info: LX.Player.PlayQualityInfo) => {
    if (info.isSwitching || !info.musicId || info.musicId !== playerState.playMusicInfo.musicInfo?.id) return
    debounceSaveQualityPlayInfo()
  }

  // watch(() => playerState.progress.nowPlayTime, (newValue, oldValue) => {
  //   if (settingState.setting['player.isSavePlayTime'] && !playMusicInfo.isTempPlay) {
  //     delaySavePlayInfo({
  //       time: newValue,
  //       maxTime: playerState.progress.maxPlayTime,
  //       listId: playMusicInfo.listId as string,
  //       index: playInfo.playIndex,
  //     })
  //   }
  // })
  // watch(() => playerState.progress.maxPlayTime, maxPlayTime => {
  //   if (!playMusicInfo.isTempPlay) {
  //     delaySavePlayInfo({
  //       time: playerState.progress.nowPlayTime,
  //       maxTime: maxPlayTime,
  //       listId: playMusicInfo.listId as string,
  //       index: playInfo.playIndex,
  //     })
  //   }
  // })

  const handleConfigUpdated: typeof global.state_event.configUpdated = (keys, settings) => {
    if (keys.includes('player.playbackRate')) startUpdateTimeout()
  }

  const handleScreenStateChanged: Parameters<typeof onScreenStateChange>[0] = (state) => {
    isScreenOn = state == 'ON'
    if (isScreenOn && isAppActive) {
      if (playerState.isPlay) startUpdateTimeout()
    } else clearUpdateTimeout()
  }

  // 收敛退后台后的前端进度轮询，切回前台时立即对齐一次进度
  AppState.addEventListener('change', (state) => {
    isAppActive = state == 'active'
    if (isAppActive) {
      isScreenOn = true
      if (playerState.isPlay) startUpdateTimeout()
    } else {
      clearUpdateTimeout()
      if (!playerState.playMusicInfo.isTempPlay && playerState.playMusicInfo.musicInfo != null) {
        saveCurrentPlayInfo()
      }
    }
  })

  global.app_event.on('play', handlePlay)
  global.app_event.on('pause', handlePause)
  global.app_event.on('stop', handleStop)
  global.app_event.on('error', handleError)
  global.app_event.on('setProgress', setProgress)
  // global.app_event.on(eventPlayerNames.restorePlay, handleRestorePlay)
  // global.app_event.on('playerLoadeddata', handleLoadeddata)
  // global.app_event.on('playerCanplay', handleCanplay)
  // global.app_event.on('playerWaiting', handleWating)
  // global.app_event.on('playerEmptied', handleEmpied)
  global.app_event.on('musicToggled', handleSetPlayInfo)
  global.state_event.on('playQualityInfoChanged', handlePlayQualityInfoChanged)
  global.state_event.on('configUpdated', handleConfigUpdated)

  onScreenStateChange(handleScreenStateChanged)
}
