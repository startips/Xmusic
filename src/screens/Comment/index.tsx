import { memo, useMemo, useEffect, useRef, useState, useCallback } from 'react'
import { View, TouchableOpacity } from 'react-native'
import PagerView, { type PagerViewOnPageSelectedEvent } from 'react-native-pager-view'
import Header from './components/Header'
import { Icon } from '@/components/common/Icon'
import CommentHot from './CommentHot'
import CommentNew from './CommentNew'
import { createStyle, toast } from '@/utils/tools'
import { useTheme } from '@/store/theme/hook'
import Text from '@/components/common/Text'
import { useI18n } from '@/lang'
import { COMPONENT_IDS } from '@/config/constant'
import { removeComponentId, setComponentId } from '@/core/common'
import PageContent from '@/components/PageContent'
import EdgeSwipeContainer from '@/components/common/EdgeSwipeContainer'
import playerState from '@/store/player/state'
import { M3Radius } from '@/theme/m3'
import { pop } from '@/navigation'
import { useBackHandler } from '@/utils/hooks/useBackHandler'
import music from '@/utils/musicSdk'

type ActiveId = 'hot' | 'new'

const HeaderItem = ({ id, label, isActive, onPress }: {
  id: ActiveId
  label: string
  isActive: boolean
  onPress: (id: ActiveId) => void
}) => {
  const theme = useTheme()
  const components = useMemo(() => (
    <TouchableOpacity
      style={{
        ...styles.tabBtn,
        backgroundColor: isActive ? theme['m3-secondary-container'] : 'transparent',
      }}
      activeOpacity={0.75}
      onPress={() => { !isActive && onPress(id) }}
    >
      <Text
        size={13.5}
        style={{ fontWeight: isActive ? '700' : '500' }}
        color={isActive ? theme['m3-on-secondary-container'] : theme['m3-on-surface-variant']}
      >
        {label}
      </Text>
    </TouchableOpacity>
  ), [isActive, theme, label, onPress, id])

  return components
}

const HotCommentPage = memo(({ activeId, musicInfo, refreshTick, onUpdateTotal }: {
  activeId: ActiveId
  musicInfo: LX.Music.MusicInfoOnline
  refreshTick: number
  onUpdateTotal: (total: number) => void
}) => {
  const initedRef = useRef(false)
  const comment = useMemo(() => <CommentHot musicInfo={musicInfo} refreshTick={refreshTick} onUpdateTotal={onUpdateTotal} />, [musicInfo, refreshTick, onUpdateTotal])
  switch (activeId) {
    case 'hot':
      if (!initedRef.current) initedRef.current = true
      return comment
    default:
      return initedRef.current ? comment : null
  }
})

const NewCommentPage = memo(({ activeId, musicInfo, refreshTick, onUpdateTotal }: {
  activeId: ActiveId
  musicInfo: LX.Music.MusicInfoOnline
  refreshTick: number
  onUpdateTotal: (total: number) => void
}) => {
  const initedRef = useRef(false)
  const comment = useMemo(() => <CommentNew musicInfo={musicInfo} refreshTick={refreshTick} onUpdateTotal={onUpdateTotal} />, [musicInfo, refreshTick, onUpdateTotal])
  switch (activeId) {
    case 'new':
      if (!initedRef.current) initedRef.current = true
      return comment
    default:
      return initedRef.current ? comment : null
  }
})

const TABS = [
  'hot',
  'new',
] as const
const getMusicInfo = (musicInfo: LX.Player.PlayMusic | null) => {
  if (!musicInfo) return null
  return 'progress' in musicInfo ? musicInfo.metadata.musicInfo : musicInfo
}
export default memo(({ componentId }: {
  componentId: string
}) => {
  const pagerViewRef = useRef<PagerView>(null)
  const [activeId, setActiveId] = useState<ActiveId>('hot')
  const [musicInfo, setMusicInfo] = useState<LX.Music.MusicInfo | null>(getMusicInfo(playerState.playMusicInfo.musicInfo))
  const t = useI18n()
  const theme = useTheme()
  const [total, setTotal] = useState({ hot: 0, new: 0 })
  const [refreshTick, setRefreshTick] = useState(0)
  const isDismissingRef = useRef(false)

  useEffect(() => {
    setComponentId(COMPONENT_IDS.comment, componentId)
    return () => {
      removeComponentId(componentId)
    }
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  const handleBack = useCallback(() => {
    if (isDismissingRef.current) return
    isDismissingRef.current = true
    void pop(componentId)
  }, [componentId])

  useBackHandler(useCallback(() => {
    handleBack()
    return true
  }, [handleBack]))

  const tabs = useMemo(() => {
    return [
      { id: TABS[0], label: t('comment_tab_hot', { total: total.hot ? `(${total.hot})` : '' }) },
      { id: TABS[1], label: t('comment_tab_new', { total: total.new ? `(${total.new})` : '' }) },
    ] as const
  }, [total, t])

  const toggleTab = useCallback((id: ActiveId) => {
    setActiveId(id)
    pagerViewRef.current?.setPage(TABS.findIndex(tab => tab == id))
  }, [])

  const onPageSelected = useCallback(({ nativeEvent }: PagerViewOnPageSelectedEvent) => {
    setActiveId(TABS[nativeEvent.position])
  }, [])

  const refreshComment = useCallback(() => {
    if (!playerState.playMusicInfo.musicInfo) return
    let playerMusicInfo = playerState.playMusicInfo.musicInfo
    if ('progress' in playerMusicInfo) playerMusicInfo = playerMusicInfo.metadata.musicInfo

    if (musicInfo && musicInfo.id == playerMusicInfo.id) {
      toast(t('comment_refresh', { name: musicInfo.name }))
      setRefreshTick(v => v + 1)
      return
    }
    setTotal({ hot: 0, new: 0 })
    setMusicInfo(playerMusicInfo)
  }, [musicInfo, t])

  const setHotTotal = useCallback((total: number) => {
    setTotal(totalInfo => ({ ...totalInfo, hot: total }))
  }, [])
  const setNewTotal = useCallback((total: number) => {
    setTotal(totalInfo => ({ ...totalInfo, new: total }))
  }, [])

  const commentComponent = useMemo(() => {
    return (
      <View style={styles.container}>
        <View style={styles.tabHeader}>
          <View style={{ ...styles.segmentedWrap, backgroundColor: theme['m3-surface-container-low'], borderColor: theme['m3-outline-variant'] }}>
            {tabs.map(({ id, label }) => <HeaderItem id={id} label={label} key={id} isActive={activeId == id} onPress={toggleTab} />)}
          </View>
          <TouchableOpacity
            onPress={refreshComment}
            activeOpacity={0.7}
            style={{ ...styles.btn, backgroundColor: theme['m3-surface-container'] }}
          >
            <Icon name="available_updates" size={18} color={theme['m3-on-surface-variant']} />
          </TouchableOpacity>
        </View>
        <PagerView
          ref={pagerViewRef}
          onPageSelected={onPageSelected}
          // onPageScrollStateChanged={onPageScrollStateChanged}
          style={styles.pagerView}
        >
          <View collapsable={false} style={styles.pageStyle}>
            <HotCommentPage activeId={activeId} musicInfo={musicInfo as LX.Music.MusicInfoOnline} refreshTick={refreshTick} onUpdateTotal={setHotTotal} />
          </View>
          <View collapsable={false} style={styles.pageStyle}>
            <NewCommentPage activeId={activeId} musicInfo={musicInfo as LX.Music.MusicInfoOnline} refreshTick={refreshTick} onUpdateTotal={setNewTotal} />
          </View>
        </PagerView>
      </View>
    )
  }, [activeId, musicInfo, onPageSelected, refreshComment, refreshTick, setHotTotal, setNewTotal, tabs, theme, toggleTab])

  return (
    <EdgeSwipeContainer
      edgeWidth={24}
      dismissDistance={64}
      mode="slide"
      onEdgeDismiss={handleBack}
      style={{ flex: 1 }}
    >
      <PageContent>
        {
          musicInfo == null
            ? null
            : <>
              <Header musicInfo={musicInfo} onBack={handleBack} />
              {
                musicInfo.source == 'local' || !music[musicInfo.source]?.comment
                  ? (
                  <View style={{ ...styles.container, alignItems: 'center', justifyContent: 'center' }}>
                    <Text>{t('comment_not support')}</Text>
                  </View>
                    )
                  : commentComponent
              }
          </>
        }

      </PageContent>
    </EdgeSwipeContainer>
  )
})

const styles = createStyle({
  container: {
    flex: 1,
  },
  tabHeader: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingHorizontal: 14,
    paddingVertical: 8,
  },
  segmentedWrap: {
    flexDirection: 'row',
    alignItems: 'center',
    borderRadius: M3Radius.full,
    borderWidth: 0.6,
    padding: 3,
    gap: 4,
  },
  tabBtn: {
    paddingHorizontal: 16,
    paddingVertical: 6,
    borderRadius: M3Radius.full,
    alignItems: 'center',
    justifyContent: 'center',
  },
  btn: {
    width: 36,
    height: 36,
    borderRadius: M3Radius.full,
    alignItems: 'center',
    justifyContent: 'center',
  },
  pagerView: {
    flex: 1,
  },
  pageStyle: {
    overflow: 'hidden',
  },
})
