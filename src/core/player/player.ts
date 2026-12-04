import { isInitialized, initial as playerInitial, isEmpty, setPause, setPlay, setResource, setStop, initTrackInfo, getPosition, updateTrackSwitchMetadata } from '@/plugins/player'
import {
  buildTrackCacheKey,
  clearQueuedNextTrack,
  isCached,
  prefetchTrackAudio,
  promoteAutoAdvancedTrack,
  queueNextTrackAudio,
} from '@/plugins/player/utils'
import { checkUrl } from '@/utils/request'
import { cancelPendingMusicUrlRequests } from '@/core/music/utils'
import {
  setStatusText,
} from '@/core/player/playStatus'
import playerState from '@/store/player/state'
import settingState from '@/store/setting/state'
import {
  getList,
  setPlayMusicInfo,
  setMusicInfo,
  setPlayListId,
  setLyricStatus,
  setPlayQualityInfo,
} from '@/core/player/playInfo'
import { setProgress } from '@/core/player/progress'
import {
  clearPlayedList,
  addPlayedList,
  removePlayedList,
} from '@/core/player/playedList'
import {
  clearTempPlayeList,
  removeTempPlayList,
} from '@/core/player/tempPlayList'
import { getMusicUrl, getPicPath, getLyricInfo } from '@/core/music'
import { type ResolvedMusicQualityMeta } from '@/core/music/online'
import { requestMsg } from '@/utils/message'
import { getRandom } from '@/utils/common'
import { filterList } from './utils'
import { cancelTimeoutExit } from './timeoutExit'
import BackgroundTimer from 'react-native-background-timer'
import { checkIgnoringBatteryOptimization, checkNotificationPermission, debounceBackgroundTimer } from '@/utils/tools'
import { LIST_IDS } from '@/config/constant'
import { addListMusics, removeListMusics } from '@/core/list'
import { addDislikeInfo } from '@/core/dislikeList'
import { setBgPic, updateSetting } from '@/core/common'
import { setCoverPalette } from '@/core/theme'
import { extractOnlineMusicInfo, getOnlineQualityAvailability, isQualityDowngraded } from '@/utils/quality'

// import { checkMusicFileAvailable } from '@renderer/utils/music'

const createDelayNextTimeout = (delay: number) => {
  let timeout: number | null
  const clearDelayNextTimeout = () => {
    // console.log(this.timeout)
    if (timeout) {
      BackgroundTimer.clearTimeout(timeout)
      timeout = null
    }
  }

  const addDelayNextTimeout = () => {
    clearDelayNextTimeout()
    timeout = BackgroundTimer.setTimeout(() => {
      timeout = null
      if (global.lx.isPlayedStop) return
      console.log('delay next timeout timeout', delay)
      void playNext(true)
    }, delay)
  }

  return {
    clearDelayNextTimeout,
    addDelayNextTimeout,
  }
}
const { addDelayNextTimeout, clearDelayNextTimeout } = createDelayNextTimeout(5000)
const { addDelayNextTimeout: addLoadTimeout, clearDelayNextTimeout: clearLoadTimeout } = createDelayNextTimeout(100000)

const createGettingUrlId = (musicInfo: LX.Music.MusicInfo | LX.Download.ListItem) => {
  const tInfo = 'progress' in musicInfo ? musicInfo.metadata.musicInfo.meta.toggleMusicInfo : musicInfo.meta.toggleMusicInfo
  return `${musicInfo.id}_${tInfo?.id ?? ''}`
}
/**
 * 检查音乐信息是否已更改
 */
const diffCurrentMusicInfo = (
  curMusicInfo: LX.Music.MusicInfo | LX.Download.ListItem,
  expectedGettingUrlId?: string,
  allowWhenPlaying = false,
): boolean => {
  const idToCompare = expectedGettingUrlId ?? createGettingUrlId(curMusicInfo)
  return idToCompare != global.lx.gettingUrlId ||
    curMusicInfo.id != playerState.playMusicInfo.musicInfo?.id ||
    (!allowWhenPlaying && playerState.isPlay)
}

let cancelDelayRetry: (() => void) | null = null
const delayRetry = async(
  musicInfo: LX.Music.MusicInfo | LX.Download.ListItem,
  isRefresh = false,
  expectedGettingUrlId?: string,
): Promise<string | null> => {
  // if (cancelDelayRetry) cancelDelayRetry()
  return new Promise<string | null>((resolve, reject) => {
    const time = getRandom(2, 6)
    setStatusText(global.i18n.t('player__getting_url_delay_retry', { time }))
    const tiemout = BackgroundTimer.setTimeout(() => {
      getMusicPlayUrl(musicInfo, isRefresh, true, expectedGettingUrlId).then((result) => {
        cancelDelayRetry = null
        resolve(result)
      }).catch(async(err: any) => {
        cancelDelayRetry = null
        reject(err)
      })
    }, time * 1000)
    cancelDelayRetry = () => {
      BackgroundTimer.clearTimeout(tiemout)
      cancelDelayRetry = null
      resolve(null)
    }
  })
}
let qualitySwitchToken = 0

const applyResolvedQuality = (musicInfo: LX.Music.MusicInfo | LX.Download.ListItem, meta: ResolvedMusicQualityMeta) => {
  if (musicInfo.id != playerState.playMusicInfo.musicInfo?.id) return
  const onlineInfo = extractOnlineMusicInfo(musicInfo)
  if (!onlineInfo) return
  const targetQuality = settingState.setting['player.playQuality']
  const prev = playerState.playQualityInfo
  const streamChanged = prev.musicId !== musicInfo.id || prev.actualQuality !== meta.actualQuality || prev.actualSource !== meta.actualSource
  setPlayQualityInfo({
    musicId: musicInfo.id,
    targetQuality,
    requestedQuality: meta.requestedQuality,
    actualQuality: meta.actualQuality,
    source: onlineInfo.source,
    actualSource: meta.actualSource,
    isSourceToggled: meta.actualSource !== onlineInfo.source,
    isDowngraded: isQualityDowngraded(targetQuality, meta.actualQuality),
    ...(streamChanged ? { audioFormat: null } : {}),
    isSwitching: false,
  })
}

const getMusicPlayUrl = async(
  musicInfo: LX.Music.MusicInfo | LX.Download.ListItem,
  isRefresh = false,
  isRetryed = false,
  expectedGettingUrlId?: string,
): Promise<string | null> => {
  // this.musicInfo.url = await getMusicPlayUrl(targetSong, type)
  setStatusText(global.i18n.t('player__getting_url'))
  addLoadTimeout()

  // const type = getPlayType(settingState.setting['player.isPlayHighQuality'], musicInfo)
  let toggleMusicInfo = ('progress' in musicInfo ? musicInfo.metadata.musicInfo : musicInfo).meta.toggleMusicInfo

  return (toggleMusicInfo ? getMusicUrl({
    musicInfo: toggleMusicInfo,
    isRefresh,
    allowToggleSource: false,
    onResolvedQuality(meta) {
      if (diffCurrentMusicInfo(musicInfo, expectedGettingUrlId, isRefresh)) return
      applyResolvedQuality(musicInfo, meta)
    },
  }) : Promise.reject(new Error('not found'))).catch(async() => {
    return getMusicUrl({
      musicInfo,
      isRefresh,
      onToggleSource(mInfo) {
        if (diffCurrentMusicInfo(musicInfo, expectedGettingUrlId, isRefresh)) return
        setStatusText(global.i18n.t('toggle_source_try'))
      },
      onResolvedQuality(meta) {
        if (diffCurrentMusicInfo(musicInfo, expectedGettingUrlId, isRefresh)) return
        applyResolvedQuality(musicInfo, meta)
      },
    })
  }).then(url => {
    if (global.lx.isPlayedStop || diffCurrentMusicInfo(musicInfo, expectedGettingUrlId, isRefresh)) return null

    return url
  }).catch(async err => {
    // console.log('err', err.message)
    if (global.lx.isPlayedStop ||
      diffCurrentMusicInfo(musicInfo, expectedGettingUrlId, isRefresh) ||
      err.message == requestMsg.cancelRequest) return null

    if (err.message == requestMsg.tooManyRequests) return delayRetry(musicInfo, isRefresh, expectedGettingUrlId)

    if (!isRetryed) return getMusicPlayUrl(musicInfo, isRefresh, true, expectedGettingUrlId)

    throw err
  })
}

export const setMusicUrl = (musicInfo: LX.Music.MusicInfo | LX.Download.ListItem, isRefresh?: boolean) => {
  // addLoadTimeout()
  if (!isRefresh && !diffCurrentMusicInfo(musicInfo)) return
  if (cancelDelayRetry) cancelDelayRetry()
  const requestGettingUrlId = createGettingUrlId(musicInfo)
  global.lx.gettingUrlId = requestGettingUrlId
  void getMusicPlayUrl(musicInfo, isRefresh, false, requestGettingUrlId).then((url) => {
    if (!url) return
    setResource(musicInfo, url, playerState.progress.nowPlayTime)
  }).catch((err: any) => {
    console.log(err)
    setStatusText(err.message as string)
    global.app_event.error()
    addDelayNextTimeout()
  }).finally(() => {
    if (global.lx.gettingUrlId === requestGettingUrlId) {
      global.lx.gettingUrlId = ''
      clearLoadTimeout()
    }
  })
}

const clearCoverThemeIfNoPic = (musicId: string) => {
  if (musicId != playerState.playMusicInfo.musicInfo?.id) return
  if (playerState.musicInfo.pic && playerState.musicInfo.pic != playerState.loadErrorPicUrl) return
  setBgPic(null)
  setCoverPalette(null, null)
}

let prefetchedMusicId: string | null = null

const loadTrackLyric = (musicInfo: LX.Player.PlayMusic, isRefresh = false) => {
  setLyricStatus('loading')
  void getLyricInfo({ musicInfo, isRefresh }).then((lyricInfo) => {
    if (musicInfo.id != playerState.playMusicInfo.musicInfo?.id) return
    setMusicInfo({
      lrc: lyricInfo.lyric,
      tlrc: lyricInfo.tlyric,
      lxlrc: lyricInfo.lxlyric,
      rlrc: lyricInfo.rlyric,
      rawlrc: lyricInfo.rawlrcInfo.lyric,
    })
    global.app_event.lyricUpdated()
    setLyricStatus(lyricInfo.lyric?.trim() ? 'loaded' : 'empty')
  }).catch((err) => {
    console.log(err)
    if (musicInfo.id != playerState.playMusicInfo.musicInfo?.id) return
    setMusicInfo({
      lrc: null,
      tlrc: null,
      lxlrc: null,
      rlrc: null,
      rawlrc: null,
    })
    setLyricStatus('error')
    setStatusText(global.i18n.t('lyric__load_error'))
  })
}

export const refreshCurrentLyric = () => {
  const musicInfo = playerState.playMusicInfo.musicInfo
  if (!musicInfo) return
  loadTrackLyric(musicInfo, true)
}

// 恢复上次播放的状态
const handleRestorePlay = async(restorePlayInfo: LX.Player.SavedPlayInfo) => {
  const musicInfo = playerState.playMusicInfo.musicInfo
  if (!musicInfo) return

  const restoredTime = settingState.setting['player.isSavePlayTime'] ? restorePlayInfo.time : 0
  setProgress(restoredTime, restorePlayInfo.maxTime)
  BackgroundTimer.setTimeout(() => {
    global.app_event.setProgress(restoredTime, restorePlayInfo.maxTime)
  }, 0)

  const playMusicInfo = playerState.playMusicInfo

  void initTrackInfo(musicInfo, playerState.musicInfo)

  void getPicPath({ musicInfo, listId: playMusicInfo.listId }).then((url: string) => {
    if (musicInfo.id != playerState.playMusicInfo.musicInfo?.id) return
    if (!url || playerState.loadErrorPicUrl == url) {
      clearCoverThemeIfNoPic(musicInfo.id)
      return
    }
    if (playerState.musicInfo.pic == url) return
    setMusicInfo({ pic: url })
    global.app_event.picUpdated()
  }).catch(() => {
    clearCoverThemeIfNoPic(musicInfo.id)
  })

  loadTrackLyric(musicInfo)

  if (settingState.setting['player.togglePlayMethod'] == 'random' && !playMusicInfo.isTempPlay) addPlayedList(playMusicInfo as LX.Player.PlayMusicInfo)
}


const debouncePlay = debounceBackgroundTimer((musicInfo: LX.Player.PlayMusic) => {
  setMusicUrl(musicInfo)

  void getPicPath({ musicInfo, listId: playerState.playMusicInfo.listId }).then((url: string) => {
    if (musicInfo.id != playerState.playMusicInfo.musicInfo?.id) return
    if (!url || playerState.loadErrorPicUrl == url) {
      clearCoverThemeIfNoPic(musicInfo.id)
      return
    }
    if (playerState.musicInfo.pic == url) return
    setMusicInfo({ pic: url })
    global.app_event.picUpdated()
  }).catch(() => {
    clearCoverThemeIfNoPic(musicInfo.id)
  })

  loadTrackLyric(musicInfo)
}, 80)

// 处理音乐播放
const handlePlay = async() => {
  if (!isInitialized()) {
    await checkNotificationPermission()
    void checkIgnoringBatteryOptimization()
    await playerInitial({
      volume: 1,
      playRate: settingState.setting['player.playbackRate'],
      cacheSize: settingState.setting['player.cacheSize'] ? parseInt(settingState.setting['player.cacheSize']) : 0,
      isHandleAudioFocus: settingState.setting['player.isHandleAudioFocus'],
      isEnableAudioOffload: settingState.setting['player.isEnableAudioOffload'],
    })
  }

  if (global.lx.isPlayedStop) cancelTimeoutExit()
  qualitySwitchToken++
  cancelPendingMusicUrlRequests()
  clearGaplessNextTrack()
  cancelNextMusicPrefetch()
  prefetchedMusicId = null
  resetRandomNextMusicInfo()

  if (global.lx.restorePlayInfo) {
    void handleRestorePlay(global.lx.restorePlayInfo)
    global.lx.restorePlayInfo = null
    return
  }

  const playMusicInfo = playerState.playMusicInfo
  const musicInfo = playMusicInfo.musicInfo

  if (!musicInfo) return

  await setStop(true)
  void updateTrackSwitchMetadata(playerState.musicInfo)
  global.app_event.pause()

  clearDelayNextTimeout()
  clearLoadTimeout()


  if (settingState.setting['player.togglePlayMethod'] == 'random' && !playMusicInfo.isTempPlay) addPlayedList(playMusicInfo as LX.Player.PlayMusicInfo)

  debouncePlay(musicInfo)
}

/**
 * 播放列表内歌曲
 * @param listId 列表id
 * @param id 歌曲id
 */
export const playListById = async(listId: string, id: string) => {
  const prevListId = playerState.playInfo.playerListId
  setPlayListId(listId)
  const musicInfo = getList(listId).find(m => m.id == id)
  if (!musicInfo) return
  setPlayMusicInfo(listId, musicInfo)
  if (settingState.setting['player.isAutoCleanPlayedList'] || prevListId != listId) clearPlayedList()
  clearTempPlayeList()
  await handlePlay()
}

/**
 * 播放列表内歌曲
 * @param listId 列表id
 * @param index 播放的歌曲位置
 */
export const playList = async(listId: string, index: number) => {
  const prevListId = playerState.playInfo.playerListId
  setPlayListId(listId)
  setPlayMusicInfo(listId, getList(listId)[index])
  if (settingState.setting['player.isAutoCleanPlayedList'] || prevListId != listId) clearPlayedList()
  clearTempPlayeList()
  await handlePlay()
}

export const jumpToQueueIndex = async(listId: string, index: number) => {
  const target = getList(listId)[index]
  if (!target) return
  const prevListId = playerState.playInfo.playerListId
  setPlayListId(listId)
  setPlayMusicInfo(listId, target, false)
  if (settingState.setting['player.isAutoCleanPlayedList'] || prevListId != listId) clearPlayedList()
  await handlePlay()
}

export const playTempPlayListIndex = async(index: number) => {
  const item = playerState.tempPlayList[index]
  if (!item) return
  removeTempPlayList(index)
  await handlePlayNext(item)
}

const handleToggleStop = async() => {
  qualitySwitchToken++
  cancelNextMusicPrefetch()
  prefetchedMusicId = null
  setLyricStatus('idle')
  await stop()
  BackgroundTimer.setTimeout(() => {
    setPlayMusicInfo(null, null)
  }, 0)
}

/**
 * 切换全局优先音质，并在当前歌曲支持该档位时从当前进度无缝重载新音质音频流
 */
export const switchPlayQuality = async(newQuality: LX.Quality): Promise<'reloaded' | 'preference_only' | 'unchanged' | 'failed'> => {
  const prevTarget = settingState.setting['player.playQuality']
  const targetMusic = playerState.playMusicInfo.musicInfo
  const onlineInfo = extractOnlineMusicInfo(targetMusic)

  if (prevTarget !== newQuality) {
    updateSetting({ 'player.playQuality': newQuality })
  }

  if (!targetMusic || !onlineInfo) {
    return prevTarget !== newQuality ? 'preference_only' : 'unchanged'
  }

  const availability = getOnlineQualityAvailability(onlineInfo, newQuality)
  const curActual = playerState.playQualityInfo.actualQuality
  if (!availability.supported) {
    setPlayQualityInfo({
      targetQuality: newQuality,
      isDowngraded: isQualityDowngraded(newQuality, curActual),
      isSwitching: false,
    })
    return prevTarget !== newQuality ? 'preference_only' : 'unchanged'
  }

  if (prevTarget === newQuality && curActual === newQuality && !playerState.playQualityInfo.isDowngraded) {
    return 'unchanged'
  }

  const token = ++qualitySwitchToken
  const wasPlaying = playerState.isPlay
  const initialPos = await getPosition().catch(() => playerState.progress.nowPlayTime)
  setPlayQualityInfo({
    targetQuality: newQuality,
    isSwitching: true,
  })

  if (onlineInfo.meta.toggleMusicInfo && (newQuality === '128k' || onlineInfo.meta._qualitys[newQuality])) {
    onlineInfo.meta.toggleMusicInfo = null
  }

  let resolvedMeta: ResolvedMusicQualityMeta | null = null
  try {
    const url = await getMusicUrl({
      musicInfo: targetMusic,
      quality: newQuality,
      isRefresh: false,
      allowToggleSource: true,
      onResolvedQuality(meta) {
        resolvedMeta = meta
      },
    })

    if (token !== qualitySwitchToken || playerState.playMusicInfo.musicInfo?.id !== targetMusic.id) {
      return 'unchanged'
    }
    if (!url) {
      setPlayQualityInfo({ isSwitching: false })
      return 'failed'
    }

    const latestPos = await getPosition().catch(() => initialPos)
    const resumeTime = latestPos > 0 ? latestPos : (initialPos > 0 ? initialPos : playerState.progress.nowPlayTime)

    if (resolvedMeta) {
      applyResolvedQuality(targetMusic, resolvedMeta)
    } else {
      setPlayQualityInfo({
        targetQuality: newQuality,
        requestedQuality: newQuality,
        actualQuality: newQuality,
        isDowngraded: false,
        isSwitching: false,
      })
    }
    setPlayQualityInfo({ audioFormat: null, isSwitching: false })
    setResource(targetMusic, url, resumeTime, wasPlaying)
    return 'reloaded'
  } catch (err) {
    console.log('switchPlayQuality failed', err)
    if (token === qualitySwitchToken && playerState.playMusicInfo.musicInfo?.id === targetMusic.id) {
      setPlayQualityInfo({
        isDowngraded: isQualityDowngraded(newQuality, playerState.playQualityInfo.actualQuality),
        isSwitching: false,
      })
    }
    return 'failed'
  }
}

let earlyPrefetchTimer: number | null = null
let queuedGaplessNext: {
  trackId: string
  playMusicInfo: LX.Player.PlayMusicInfo
  url: string
} | null = null
let isConsumingGaplessTempPlay = false

export const isGaplessTempPlayConsuming = () => isConsumingGaplessTempPlay

export const clearGaplessNextTrack = () => {
  if (queuedGaplessNext != null) {
    queuedGaplessNext = null
  }
  if (isInitialized()) {
    void clearQueuedNextTrack().catch(() => {})
  }
}

export const cancelNextMusicPrefetch = () => {
  if (earlyPrefetchTimer != null) {
    BackgroundTimer.clearTimeout(earlyPrefetchTimer)
    earlyPrefetchTimer = null
  }
}

export const resetNextMusicPrefetch = () => {
  cancelNextMusicPrefetch()
  clearGaplessNextTrack()
  prefetchedMusicId = null
  resetRandomNextMusicInfo()
}

export const scheduleNextMusicPrefetch = (delayMs = 3000) => {
  cancelNextMusicPrefetch()
  const targetId = playerState.playMusicInfo.musicInfo?.id
  if (!targetId || prefetchedMusicId === targetId) return
  const toggleMethod = settingState.setting['player.togglePlayMethod']
  if (toggleMethod === 'singleLoop' || toggleMethod === 'none') return

  earlyPrefetchTimer = BackgroundTimer.setTimeout(() => {
    earlyPrefetchTimer = null
    if (!playerState.isPlay || global.lx.isPlayedStop) return
    if (playerState.playMusicInfo.musicInfo?.id !== targetId) return
    prefetchNextMusic()
  }, delayMs)
}

/**
 * 歌曲稳定播放后或临近结束时静默预解析下一首直链（校验未完整缓存曲目的链接有效性）、歌词、
 * 音频前 4 MiB 缓存并原生预挂载至 ExoPlayer 实现 Gapless 无缝切歌
 */
export const prefetchNextMusic = () => {
  cancelNextMusicPrefetch()
  const currentId = playerState.playMusicInfo.musicInfo?.id
  if (!currentId || prefetchedMusicId === currentId) return
  const toggleMethod = settingState.setting['player.togglePlayMethod']
  if (toggleMethod === 'singleLoop' || toggleMethod === 'none') return
  prefetchedMusicId = currentId

  void getNextPlayMusicInfo().then(async(nextInfo) => {
    const nextMusic = nextInfo?.musicInfo
    if (!nextMusic || nextMusic.id === currentId) return
    if (playerState.playMusicInfo.musicInfo?.id !== currentId) return

    void getLyricInfo({
      musicInfo: nextMusic,
    }).catch(() => {})

    let url = await getMusicUrl({
      musicInfo: nextMusic,
      isRefresh: false,
      allowToggleSource: true,
    }).catch(() => '')
    if (!url || playerState.playMusicInfo.musicInfo?.id !== currentId) return

    const isRemote = /^https?:\/\//i.test(url)
    if (isRemote) {
      const cacheKey = buildTrackCacheKey(nextMusic, url)
      const fullyCached = await isCached(cacheKey ?? url).catch(() => false)
      if (playerState.playMusicInfo.musicInfo?.id !== currentId) return

      if (!fullyCached) {
        const available = await checkUrl(url).then(() => true).catch(() => false)
        if (playerState.playMusicInfo.musicInfo?.id !== currentId) return
        if (!available) {
          url = await getMusicUrl({
            musicInfo: nextMusic,
            isRefresh: true,
            allowToggleSource: true,
          }).catch(() => '')
          if (!url || playerState.playMusicInfo.musicInfo?.id !== currentId) return
        }
        void prefetchTrackAudio(nextMusic, url).catch(() => {})
      }
    }

    if (playerState.playMusicInfo.musicInfo?.id !== currentId || !playerState.isPlay) return
    const queuedTrackId = await queueNextTrackAudio(nextMusic, url).catch(() => null)
    if (queuedTrackId && playerState.playMusicInfo.musicInfo?.id === currentId) {
      queuedGaplessNext = {
        trackId: queuedTrackId,
        playMusicInfo: nextInfo,
        url,
      }
    }
  }).catch(() => {})
}

/**
 * 响应 ExoPlayer 原生 Gapless 自动无缝过渡到已预挂载的下一首曲目
 */
export const handleAutoAdvancedTrack = async(trackId: string) => {
  const next = queuedGaplessNext
  if (!next || next.trackId !== trackId) return
  queuedGaplessNext = null
  prefetchedMusicId = null
  resetRandomNextMusicInfo()
  clearDelayNextTimeout()
  clearLoadTimeout()

  const { playMusicInfo } = next
  const musicInfo = playMusicInfo.musicInfo
  if (playMusicInfo.isTempPlay && playerState.tempPlayList[0]?.musicInfo.id === musicInfo.id) {
    isConsumingGaplessTempPlay = true
    try {
      removeTempPlayList(0)
    } finally {
      isConsumingGaplessTempPlay = false
    }
  }

  setPlayMusicInfo(playMusicInfo.listId, musicInfo, playMusicInfo.isTempPlay)
  if (settingState.setting['player.togglePlayMethod'] == 'random' && !playMusicInfo.isTempPlay) {
    addPlayedList(playMusicInfo)
  }

  promoteAutoAdvancedTrack(trackId, playerState.musicInfo)
  global.app_event.play()

  void getPicPath({ musicInfo, listId: playMusicInfo.listId }).then((url: string) => {
    if (musicInfo.id != playerState.playMusicInfo.musicInfo?.id) return
    if (!url || playerState.loadErrorPicUrl == url) {
      clearCoverThemeIfNoPic(musicInfo.id)
      return
    }
    if (playerState.musicInfo.pic == url) return
    setMusicInfo({ pic: url })
    global.app_event.picUpdated()
  }).catch(() => {
    clearCoverThemeIfNoPic(musicInfo.id)
  })

  loadTrackLyric(musicInfo)
  scheduleNextMusicPrefetch(3000)
}


const randomNextMusicInfo = {
  info: null as LX.Player.PlayMusicInfo | null,
  // index: -1,
}
export const resetRandomNextMusicInfo = () => {
  if (randomNextMusicInfo.info) {
    randomNextMusicInfo.info = null
    // randomNextMusicInfo.index = -1
  }
}

export const getNextPlayMusicInfo = async(): Promise<LX.Player.PlayMusicInfo | null> => {
  if (playerState.tempPlayList.length) { // 如果稍后播放列表存在歌曲则直接播放改列表的歌曲
    const playMusicInfo = playerState.tempPlayList[0]
    return playMusicInfo
  }

  if (playerState.playMusicInfo.musicInfo == null) return null

  if (randomNextMusicInfo.info) return randomNextMusicInfo.info

  const playMusicInfo = playerState.playMusicInfo
  const playInfo = playerState.playInfo
  // console.log(playInfo.playerListId)
  const currentListId = playInfo.playerListId
  if (!currentListId) return null
  const currentList = getList(currentListId)

  const playedList = playerState.playedList
  if (playedList.length) { // 移除已播放列表内不存在原列表的歌曲
    let currentId: string
    if (playMusicInfo.isTempPlay) {
      const musicInfo = currentList[playInfo.playerPlayIndex]
      if (musicInfo) currentId = musicInfo.id
    } else {
      currentId = playMusicInfo.musicInfo!.id
    }
    // 从已播放列表移除播放列表已删除的歌曲
    let index
    for (index = playedList.findIndex(m => m.musicInfo.id === currentId) + 1; index < playedList.length; index++) {
      const playMusicInfo = playedList[index]
      const currentId = playMusicInfo.musicInfo.id
      if (playMusicInfo.listId == currentListId && !currentList.some(m => m.id === currentId)) {
        removePlayedList(index)
        continue
      }
      break
    }

    if (index < playedList.length) return playedList[index]
  }
  // const isCheckFile = findNum > 2 // 针对下载列表，如果超过两次都碰到无效歌曲，则过滤整个列表内的无效歌曲
  let { filteredList, playerIndex } = await filterList({ // 过滤已播放歌曲
    listId: currentListId,
    list: currentList,
    playedList,
    playerMusicInfo: currentList[playInfo.playerPlayIndex],
    isNext: true,
  })

  if (!filteredList.length) return null
  // let currentIndex: number = filteredList.indexOf(currentList[playInfo.playerPlayIndex])
  if (playerIndex == -1 && filteredList.length) playerIndex = 0
  let nextIndex = playerIndex

  let togglePlayMethod = settingState.setting['player.togglePlayMethod']
  switch (togglePlayMethod) {
    case 'listLoop':
      nextIndex = playerIndex === filteredList.length - 1 ? 0 : playerIndex + 1
      break
    case 'random':
      nextIndex = getRandom(0, filteredList.length)
      break
    case 'list':
      nextIndex = playerIndex === filteredList.length - 1 ? -1 : playerIndex + 1
      break
    case 'singleLoop':
      break
    default:
      return null
  }
  if (nextIndex < 0) return null

  const nextPlayMusicInfo = {
    musicInfo: filteredList[nextIndex],
    listId: currentListId,
    isTempPlay: false,
  }

  if (togglePlayMethod == 'random') {
    randomNextMusicInfo.info = nextPlayMusicInfo
    // randomNextMusicInfo.index = nextIndex
  }
  return nextPlayMusicInfo
}

const handlePlayNext = async(playMusicInfo: LX.Player.PlayMusicInfo) => {
  setPlayMusicInfo(playMusicInfo.listId, playMusicInfo.musicInfo, playMusicInfo.isTempPlay)
  await handlePlay()
}
/**
 * 下一曲
 * @param isAutoToggle 是否自动切换
 * @returns
 */
export const playNext = async(isAutoToggle = false): Promise<void> => {
  if (playerState.tempPlayList.length) { // 如果稍后播放列表存在歌曲则直接播放改列表的歌曲
    const playMusicInfo = playerState.tempPlayList[0]
    removeTempPlayList(0)
    await handlePlayNext(playMusicInfo)
    return
  }

  const playMusicInfo = playerState.playMusicInfo
  const playInfo = playerState.playInfo
  if (playMusicInfo.musicInfo == null) return handleToggleStop()

  // console.log(playInfo.playerListId)
  const currentListId = playInfo.playerListId
  if (!currentListId) return handleToggleStop()
  const currentList = getList(currentListId)

  const playedList = playerState.playedList

  if (playedList.length) { // 移除已播放列表内不存在原列表的歌曲
    let currentId: string
    if (playMusicInfo.isTempPlay) {
      const musicInfo = currentList[playInfo.playerPlayIndex]
      if (musicInfo) currentId = musicInfo.id
    } else {
      currentId = playMusicInfo.musicInfo.id
    }
    // 从已播放列表移除播放列表已删除的歌曲
    let index
    for (index = playedList.findIndex(m => m.musicInfo.id === currentId) + 1; index < playedList.length; index++) {
      const playMusicInfo = playedList[index]
      const currentId = playMusicInfo.musicInfo.id
      if (playMusicInfo.listId == currentListId && !currentList.some(m => m.id === currentId)) {
        removePlayedList(index)
        continue
      }
      break
    }

    if (index < playedList.length) {
      await handlePlayNext(playedList[index])
      return
    }
  }
  if (randomNextMusicInfo.info) {
    await handlePlayNext(randomNextMusicInfo.info)
    return
  }
  // const isCheckFile = findNum > 2 // 针对下载列表，如果超过两次都碰到无效歌曲，则过滤整个列表内的无效歌曲
  let { filteredList, playerIndex } = await filterList({ // 过滤已播放歌曲
    listId: currentListId,
    list: currentList,
    playedList,
    playerMusicInfo: currentList[playInfo.playerPlayIndex],
    isNext: true,
  })

  if (!filteredList.length) return handleToggleStop()
  // let currentIndex: number = filteredList.indexOf(currentList[playInfo.playerPlayIndex])
  if (playerIndex == -1 && filteredList.length) playerIndex = 0
  let nextIndex = playerIndex

  let togglePlayMethod = settingState.setting['player.togglePlayMethod']
  if (!isAutoToggle) {
    switch (togglePlayMethod) {
      case 'list':
      case 'singleLoop':
      case 'none':
        togglePlayMethod = 'listLoop'
    }
  }
  switch (togglePlayMethod) {
    case 'listLoop':
      nextIndex = playerIndex === filteredList.length - 1 ? 0 : playerIndex + 1
      break
    case 'random':
      nextIndex = getRandom(0, filteredList.length)
      break
    case 'list':
      nextIndex = playerIndex === filteredList.length - 1 ? -1 : playerIndex + 1
      break
    case 'singleLoop':
      break
    default:
      nextIndex = -1
      return
  }
  if (nextIndex < 0) return

  await handlePlayNext({
    musicInfo: filteredList[nextIndex],
    listId: currentListId,
    isTempPlay: false,
  })
}

/**
 * 上一曲
 */
export const playPrev = async(isAutoToggle = false): Promise<void> => {
  const playMusicInfo = playerState.playMusicInfo
  if (playMusicInfo.musicInfo == null) return handleToggleStop()
  const playInfo = playerState.playInfo

  const currentListId = playInfo.playerListId
  if (!currentListId) return handleToggleStop()
  const currentList = getList(currentListId)

  const playedList = playerState.playedList
  if (playedList.length) {
    let currentId: string
    if (playMusicInfo.isTempPlay) {
      const musicInfo = currentList[playInfo.playerPlayIndex]
      if (musicInfo) currentId = musicInfo.id
    } else {
      currentId = playMusicInfo.musicInfo.id
    }
    // 从已播放列表移除播放列表已删除的歌曲
    let index
    for (index = playedList.findIndex(m => m.musicInfo.id === currentId) - 1; index > -1; index--) {
      const playMusicInfo = playedList[index]
      const currentId = playMusicInfo.musicInfo.id
      if (playMusicInfo.listId == currentListId && !currentList.some(m => m.id === currentId)) {
        removePlayedList(index)
        continue
      }
      break
    }

    if (index > -1) {
      await handlePlayNext(playedList[index])
      return
    }
  }

  // const isCheckFile = findNum > 2
  let { filteredList, playerIndex } = await filterList({ // 过滤已播放歌曲
    listId: currentListId,
    list: currentList,
    playedList,
    playerMusicInfo: currentList[playInfo.playerPlayIndex],
    isNext: false,
  })
  if (!filteredList.length) return handleToggleStop()

  // let currentIndex = filteredList.indexOf(currentList[playInfo.playerPlayIndex])
  if (playerIndex == -1 && filteredList.length) playerIndex = 0
  let nextIndex = playerIndex
  if (!playMusicInfo.isTempPlay) {
    let togglePlayMethod = settingState.setting['player.togglePlayMethod']
    if (!isAutoToggle) {
      switch (togglePlayMethod) {
        case 'list':
        case 'singleLoop':
        case 'none':
          togglePlayMethod = 'listLoop'
      }
    }
    switch (togglePlayMethod) {
      case 'random':
        nextIndex = getRandom(0, filteredList.length)
        break
      case 'listLoop':
      case 'list':
        nextIndex = playerIndex === 0 ? filteredList.length - 1 : playerIndex - 1
        break
      case 'singleLoop':
        break
      default:
        nextIndex = -1
        return
    }
    if (nextIndex < 0) return
  }


  await handlePlayNext({
    musicInfo: filteredList[nextIndex],
    listId: currentListId,
    isTempPlay: false,
  })
}

/**
 * 恢复播放
 */
export const play = () => {
  if (playerState.playMusicInfo.musicInfo == null) return
  if (isEmpty()) {
    if (createGettingUrlId(playerState.playMusicInfo.musicInfo) != global.lx.gettingUrlId) setMusicUrl(playerState.playMusicInfo.musicInfo)
    return
  }
  void setPlay()
}

/**
 * 暂停播放
 */
export const pause = async() => {
  await setPause()
}

/**
 * 停止播放
 */
export const stop = async() => {
  if (cancelDelayRetry) cancelDelayRetry()
  cancelPendingMusicUrlRequests()
  clearDelayNextTimeout()
  clearLoadTimeout()
  global.lx.gettingUrlId = ''
  if (global.lx.isPlayedStop) cancelTimeoutExit()
  await setStop()
  BackgroundTimer.setTimeout(() => {
    global.app_event.stop()
  }, 0)
}

/**
 * 播放、暂停播放切换
 */
export const togglePlay = () => {
  if (global.lx.isPlayedStop) cancelTimeoutExit()
  if (playerState.isPlay) {
    void pause()
  } else {
    play()
  }
}

/**
 * 收藏当前播放的歌曲
 */
export const collectMusic = () => {
  if (!playerState.playMusicInfo.musicInfo) return
  void addListMusics(LIST_IDS.LOVE, [
    'progress' in playerState.playMusicInfo.musicInfo
      ? playerState.playMusicInfo.musicInfo.metadata.musicInfo
      : playerState.playMusicInfo.musicInfo,
  ], settingState.setting['list.addMusicLocationType'])
}

/**
 * 取消收藏当前播放的歌曲
 */
export const uncollectMusic = () => {
  if (!playerState.playMusicInfo.musicInfo) return
  void removeListMusics(LIST_IDS.LOVE, [
    'progress' in playerState.playMusicInfo.musicInfo
      ? playerState.playMusicInfo.musicInfo.metadata.musicInfo.id
      : playerState.playMusicInfo.musicInfo.id,
  ])
}

/**
 * 不喜欢当前播放的歌曲
 */
export const dislikeMusic = async() => {
  if (!playerState.playMusicInfo.musicInfo) return
  const minfo = 'progress' in playerState.playMusicInfo.musicInfo ? playerState.playMusicInfo.musicInfo.metadata.musicInfo : playerState.playMusicInfo.musicInfo
  await addDislikeInfo([{ name: minfo.name, singer: minfo.singer }])
  await playNext(true)
}

