import { forwardRef, useCallback, useEffect, useImperativeHandle, useMemo, useRef, useState } from 'react'
import { Animated, Pressable, View, type ViewStyle } from 'react-native'

import Text from '@/components/common/Text'
import { Icon } from '@/components/common/Icon'
import { useTheme } from '@/store/theme/hook'
import { useI18n } from '@/lang'
import commonState, { type InitState as CommonState } from '@/store/common/state'
import { COMPONENT_IDS } from '@/config/constant'
import { useBackHandler } from '@/utils/hooks/useBackHandler'
import { createStyle } from '@/utils/tools'
import { M3Motion, M3Radius, withAlpha } from '@/theme/m3'

export interface MultiSelectBarProps {
  onSelectAll: (isAll: boolean) => void
  onExitSelectMode: () => void
  onPlayLater?: () => void
  onAdd?: () => void
  onRemove?: () => void
  slideFrom?: number
  wrapperStyle?: ViewStyle
  barStyle?: ViewStyle
  activeTabId?: CommonState['navActiveId']
  hostScreen?: COMPONENT_IDS
}

export interface MultiSelectBarType {
  show: () => void
  setVisibleBar: (visible: boolean) => void
  setIsSelectAll: (isAll: boolean) => void
  setSelectedCount: (count: number) => void
  exitSelectMode: () => void
}

export default forwardRef<MultiSelectBarType, MultiSelectBarProps>(({
  onSelectAll,
  onExitSelectMode,
  onPlayLater,
  onAdd,
  onRemove,
  slideFrom = -18,
  wrapperStyle,
  barStyle,
  activeTabId,
  hostScreen = COMPONENT_IDS.home,
}, ref) => {
  const [visible, setVisible] = useState(false)
  const [animatePlayed, setAnimatePlayed] = useState(true)
  const animFade = useRef(new Animated.Value(0)).current
  const animTranslateY = useRef(new Animated.Value(0)).current
  const rafRef = useRef<number | null>(null)
  const [selectedCount, setSelectedCount] = useState(0)
  const [isSelectAll, setIsSelectAll] = useState(false)
  const [visibleBar, setVisibleBar] = useState(true)
  const theme = useTheme()
  const t = useI18n()

  useBackHandler(useCallback(() => {
    if (!visible || !visibleBar) return false
    const ids = commonState.componentIds
    if (hostScreen === COMPONENT_IDS.home) {
      if (ids.songlistDetail ?? ids.setting ?? ids.playDetail ?? ids.comment) return false
      if (activeTabId && commonState.navActiveId !== activeTabId) return false
    } else if (hostScreen === COMPONENT_IDS.songlistDetail) {
      if (ids.playDetail ?? ids.comment) return false
    }
    onExitSelectMode()
    return true
  }, [activeTabId, hostScreen, onExitSelectMode, visible, visibleBar]))

  useEffect(() => {
    return () => {
      if (rafRef.current != null) cancelAnimationFrame(rafRef.current)
    }
  }, [])

  const handleShow = useCallback(() => {
    if (rafRef.current != null) cancelAnimationFrame(rafRef.current)
    setVisible(true)
    setAnimatePlayed(false)
    rafRef.current = requestAnimationFrame(() => {
      rafRef.current = null
      animFade.stopAnimation()
      animTranslateY.stopAnimation()
      animTranslateY.setValue(slideFrom)

      Animated.parallel([
        Animated.timing(animFade, {
          toValue: 1,
          duration: 180,
          useNativeDriver: true,
        }),
        Animated.spring(animTranslateY, {
          toValue: 0,
          ...M3Motion.spatialFast,
        }),
      ]).start((res) => {
        if (res.finished) setAnimatePlayed(true)
      })
    })
  }, [animFade, animTranslateY, slideFrom])

  const handleHide = useCallback(() => {
    if (rafRef.current != null) {
      cancelAnimationFrame(rafRef.current)
      rafRef.current = null
    }
    animFade.stopAnimation()
    animTranslateY.stopAnimation()
    setAnimatePlayed(false)
    Animated.parallel([
      Animated.timing(animFade, {
        toValue: 0,
        duration: 160,
        useNativeDriver: true,
      }),
      Animated.timing(animTranslateY, {
        toValue: slideFrom,
        duration: 160,
        useNativeDriver: true,
      }),
    ]).start(res => {
      if (!res.finished) return
      setVisible(false)
      setSelectedCount(0)
      setIsSelectAll(false)
      setAnimatePlayed(true)
    })
  }, [animFade, animTranslateY, slideFrom])

  useImperativeHandle(ref, () => ({
    show() {
      handleShow()
    },
    setVisibleBar(nextVisible) {
      setVisibleBar(nextVisible)
    },
    setIsSelectAll(isAll) {
      setIsSelectAll(isAll)
    },
    setSelectedCount(count: number) {
      setSelectedCount(count)
    },
    exitSelectMode() {
      handleHide()
    },
  }), [handleHide, handleShow])

  const handleSelectAll = useCallback(() => {
    const nextSelectAll = !isSelectAll
    setIsSelectAll(nextSelectAll)
    onSelectAll(nextSelectAll)
  }, [isSelectAll, onSelectAll])

  const rippleColor = useMemo(() => withAlpha(theme['m3-primary'], 0.14), [theme])

  const animatedStyle = useMemo(() => ({
    ...styles.container,
    ...barStyle,
    backgroundColor: theme['m3-surface-container-high'],
    borderColor: theme['m3-outline-variant'],
    opacity: visibleBar ? animFade : 0,
    transform: [{ translateY: animTranslateY }],
  }), [animFade, animTranslateY, barStyle, theme, visibleBar])

  if (!visible && animatePlayed) return null

  const hasSelection = selectedCount > 0

  return (
    <View style={{ ...styles.overlayWrap, ...wrapperStyle }} pointerEvents={visibleBar ? 'box-none' : 'none'}>
      <Animated.View style={animatedStyle} pointerEvents={visibleBar ? 'auto' : 'none'}>
        <View style={styles.leftGroup}>
          <Text size={13} numberOfLines={1} style={styles.countText} color={theme['m3-on-surface']}>
            {t('list_select_count', { count: selectedCount })}
          </Text>
        </View>
        <View style={styles.actions}>
          {onPlayLater
            ? (
                <View style={{ ...styles.iconActionWrap, opacity: hasSelection ? 1 : 0.35 }}>
                  <Pressable disabled={!hasSelection} onPress={onPlayLater} android_ripple={{ color: rippleColor }} style={styles.iconActionBtn}>
                    <Icon name="play-outline" size={14} color={theme['m3-on-surface']} />
                  </Pressable>
                </View>
              )
            : null}
          {onAdd
            ? (
                <View style={{ ...styles.iconActionWrap, opacity: hasSelection ? 1 : 0.35 }}>
                  <Pressable disabled={!hasSelection} onPress={onAdd} android_ripple={{ color: rippleColor }} style={styles.iconActionBtn}>
                    <Icon name="add-music" size={14} color={theme['m3-on-surface']} />
                  </Pressable>
                </View>
              )
            : null}
          {onRemove
            ? (
                <View style={{ ...styles.iconActionWrap, opacity: hasSelection ? 1 : 0.35 }}>
                  <Pressable disabled={!hasSelection} onPress={onRemove} android_ripple={{ color: rippleColor }} style={styles.iconActionBtn}>
                    <Icon name="remove" size={13} color={theme['m3-error']} />
                  </Pressable>
                </View>
              )
            : null}
          <View style={styles.actionBtnWrap}>
            <Pressable
              onPress={handleSelectAll}
              android_ripple={{ color: rippleColor }}
              style={styles.actionBtn}
            >
              <Text size={12.5} style={styles.activeText} color={theme['m3-primary']}>
                {t(isSelectAll ? 'list_select_unall' : 'list_select_all')}
              </Text>
            </Pressable>
          </View>
          <View style={styles.actionBtnWrap}>
            <Pressable
              onPress={onExitSelectMode}
              android_ripple={{ color: rippleColor }}
              style={styles.actionBtn}
            >
              <Text size={12.5} style={styles.inactiveText} color={theme['m3-on-surface-variant']}>
                {t('list_select_cancel')}
              </Text>
            </Pressable>
          </View>
        </View>
      </Animated.View>
    </View>
  )
})

const styles = createStyle({
  overlayWrap: {
    position: 'absolute',
    left: 0,
    right: 0,
  },
  container: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingLeft: 5,
    paddingRight: 6,
    borderRadius: M3Radius.full,
    borderWidth: 0.8,
    elevation: 4,
  },
  leftGroup: {
    flexDirection: 'row',
    alignItems: 'center',
    flexShrink: 1,
    paddingLeft: 10,
  },
  countText: {
    fontWeight: '600',
  },
  actions: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 2,
  },
  iconActionWrap: {
    borderRadius: M3Radius.full,
    overflow: 'hidden',
  },
  iconActionBtn: {
    width: 30,
    height: 30,
    alignItems: 'center',
    justifyContent: 'center',
  },
  actionBtnWrap: {
    borderRadius: M3Radius.full,
    overflow: 'hidden',
  },
  actionBtn: {
    paddingHorizontal: 8,
    paddingVertical: 6,
    alignItems: 'center',
    justifyContent: 'center',
  },
  activeText: {
    fontWeight: '600',
  },
  inactiveText: {
    fontWeight: '500',
  },
})
