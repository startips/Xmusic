import { useState, useRef, useCallback, useMemo, forwardRef, useImperativeHandle } from 'react'
import { Animated, View, Pressable } from 'react-native'

import Text from '@/components/common/Text'
import Input, { type InputType } from '@/components/common/Input'
import { Icon } from '@/components/common/Icon'

import { useTheme } from '@/store/theme/hook'
import { useI18n } from '@/lang'
import { hapticTick } from '@/utils/haptics'
import { notifyImeDismissed, notifyImeOpening } from '@/utils/hooks/useKeyboard'
import { createStyle } from '@/utils/tools'
import { M3Motion, M3Radius, withAlpha } from '@/theme/m3'

interface SearchInputProps {
  onSearch: (keyword: string) => void
  onSubmitEditing: () => void
}
interface SearchInputType {
  focus: () => void
  blur: () => void
  clear: () => void
}

const SearchInput = forwardRef<SearchInputType, SearchInputProps>(({ onSearch, onSubmitEditing }, ref) => {
  const t = useI18n()
  const [text, setText] = useState('')
  const inputRef = useRef<InputType>(null)

  useImperativeHandle(ref, () => ({
    focus() {
      inputRef.current?.focus()
    },
    blur() {
      inputRef.current?.blur()
    },
    clear() {
      inputRef.current?.clear()
      setText('')
    },
  }))

  const handleChangeText = (nextText: string) => {
    setText(nextText)
    onSearch(nextText.trim())
  }

  return (
    <Input
      onChangeText={handleChangeText}
      onSubmitEditing={onSubmitEditing}
      returnKeyType="search"
      blurOnSubmit={false}
      placeholder={t('search_input_placeholder')}
      value={text}
      style={styles.input}
      clearBtn
      ref={inputRef}
    />
  )
})


export interface ListSearchBarProps {
  onSearch: (keyword: string) => void
  onPrevMatch: () => void
  onNextMatch: () => void
  onExitSearch: () => void
}
export interface ListSearchBarType {
  show: () => void
  hide: () => void
  setMatchInfo: (current: number, total: number, hasKeyword: boolean) => void
}

export default forwardRef<ListSearchBarType, ListSearchBarProps>(({ onSearch, onPrevMatch, onNextMatch, onExitSearch }, ref) => {
  const t = useI18n()
  const [visible, setVisible] = useState(false)
  const [animatePlayed, setAnimatPlayed] = useState(true)
  const [matchInfo, setMatchInfo] = useState({ current: 0, total: 0, hasKeyword: false })
  const animFade = useRef(new Animated.Value(0)).current
  const animTranslateY = useRef(new Animated.Value(-14)).current
  const searchInputRef = useRef<SearchInputType>(null)

  const theme = useTheme()

  const handleShow = useCallback(() => {
    animFade.stopAnimation()
    animTranslateY.stopAnimation()
    animFade.setValue(0)
    animTranslateY.setValue(-14)
    setVisible(true)
    setAnimatPlayed(false)
    requestAnimationFrame(() => {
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
      ]).start(() => {
        setAnimatPlayed(true)
      })
    })
  }, [animFade, animTranslateY])

  const handleHide = useCallback(() => {
    notifyImeDismissed()
    setAnimatPlayed(false)
    searchInputRef.current?.blur()
    searchInputRef.current?.clear()
    setMatchInfo({ current: 0, total: 0, hasKeyword: false })
    Animated.parallel([
      Animated.timing(animFade, {
        toValue: 0,
        duration: 160,
        useNativeDriver: true,
      }),
      Animated.timing(animTranslateY, {
        toValue: -14,
        duration: 160,
        useNativeDriver: true,
      }),
    ]).start(({ finished }) => {
      if (!finished) return
      setVisible(false)
      setAnimatPlayed(true)
    })
  }, [animFade, animTranslateY])

  useImperativeHandle(ref, () => ({
    show() {
      notifyImeOpening()
      handleShow()
      requestAnimationFrame(() => {
        searchInputRef.current?.focus()
      })
    },
    hide() {
      handleHide()
    },
    setMatchInfo(current, total, hasKeyword) {
      setMatchInfo({ current, total, hasKeyword })
    },
  }))

  const animaStyle = useMemo(() => ({
    ...styles.container,
    backgroundColor: theme['m3-surface-container-high'],
    borderColor: theme['m3-outline-variant'],
    opacity: animFade,
    transform: [
      { translateY: animTranslateY },
    ],
  }), [animFade, animTranslateY, theme])

  const rippleColor = useMemo(() => withAlpha(theme['m3-primary'], 0.14), [theme])
  const canStep = matchInfo.total > 1

  if (!visible && animatePlayed) return null

  return (
    <View style={styles.overlayWrap} pointerEvents="box-none">
      <Animated.View style={animaStyle}>
        <View style={styles.content}>
          <SearchInput ref={searchInputRef} onSearch={onSearch} onSubmitEditing={onNextMatch} />
        </View>
        {matchInfo.hasKeyword
          ? (
              <View style={styles.matchNav}>
                <Text
                  size={11.5}
                  color={matchInfo.total > 0 ? theme['m3-primary'] : theme['m3-error']}
                  style={styles.matchCountText}
                  numberOfLines={1}
                >
                  {matchInfo.total > 0 ? matchInfo.current + 1 : 0}/{matchInfo.total}
                </Text>
                <Pressable
                  hitSlop={4}
                  disabled={!canStep}
                  onPress={() => {
                    hapticTick()
                    onPrevMatch()
                  }}
                  android_ripple={{ color: rippleColor, borderless: true }}
                  style={{ ...styles.navBtn, opacity: canStep ? 1 : 0.32 }}
                >
                  <View style={{ transform: [{ rotate: '90deg' }] }}>
                    <Icon name="chevron-left" size={12} color={theme['m3-on-surface-variant']} />
                  </View>
                </Pressable>
                <Pressable
                  hitSlop={4}
                  disabled={!canStep}
                  onPress={() => {
                    hapticTick()
                    onNextMatch()
                  }}
                  android_ripple={{ color: rippleColor, borderless: true }}
                  style={{ ...styles.navBtn, opacity: canStep ? 1 : 0.32 }}
                >
                  <View style={{ transform: [{ rotate: '-90deg' }] }}>
                    <Icon name="chevron-left" size={12} color={theme['m3-on-surface-variant']} />
                  </View>
                </Pressable>
              </View>
            )
          : null}
        <View style={styles.btnWrap}>
          <Pressable
            onPress={onExitSearch}
            android_ripple={{ color: rippleColor }}
            style={styles.btn}
          >
            <Text size={13} style={styles.btnText} color={theme['m3-on-surface-variant']}>{t('list_select_cancel')}</Text>
          </Pressable>
        </View>
      </Animated.View>
    </View>
  )
})

const styles = createStyle({
  overlayWrap: {
    position: 'absolute',
    top: 0,
    left: 0,
    right: 0,
  },
  container: {
    marginHorizontal: 14,
    marginTop: 4,
    height: 42,
    flexDirection: 'row',
    alignItems: 'center',
    paddingLeft: 12,
    paddingRight: 6,
    borderRadius: M3Radius.full,
    borderWidth: 0.8,
    elevation: 3,
  },
  content: {
    flexDirection: 'row',
    flex: 1,
    minWidth: 0,
    alignItems: 'center',
  },
  input: {
    height: '100%',
  },
  matchNav: {
    flexDirection: 'row',
    alignItems: 'center',
    flexShrink: 0,
    gap: 1,
    marginRight: 2,
  },
  matchCountText: {
    fontVariant: ['tabular-nums'],
    fontWeight: '600',
    paddingHorizontal: 4,
  },
  navBtn: {
    width: 26,
    height: 28,
    alignItems: 'center',
    justifyContent: 'center',
    borderRadius: M3Radius.full,
  },
  btnWrap: {
    borderRadius: M3Radius.full,
    overflow: 'hidden',
    flexShrink: 0,
  },
  btn: {
    paddingHorizontal: 8,
    paddingVertical: 6,
    alignItems: 'center',
    justifyContent: 'center',
  },
  btnText: {
    fontWeight: '500',
  },
})
