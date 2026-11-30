import { memo, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react'
import { Animated, Easing, Pressable, StyleSheet, View, type TextStyle } from 'react-native'

import Text from '@/components/common/Text'
import { useLrcPlay, useLrcSet } from '@/plugins/lyric'
import { usePlayerMusicInfo } from '@/store/player/hook'
import { useSettingValue } from '@/store/setting/hook'
import { useTheme } from '@/store/theme/hook'
import { withAlpha } from '@/theme/m3'
import { lookupKaraokeTokens, useKaraokeLyricMap } from '@/utils/karaokeLyric'
import { createStyle } from '@/utils/tools'
import KaraokeLineText from '../../components/KaraokeLineText'

interface MiniLyricProps {
  active: boolean
  onPress: () => void
}

type TransitionMode = 'up' | 'down' | 'fade'

interface MiniLyricSnapshot {
  key: string
  musicId: string
  line: number
  primaryText: string
  secondaryText: string
  isTranslation: boolean
}

export default memo(({ active, onPress }: MiniLyricProps) => {
  const theme = useTheme()
  const lyricLines = useLrcSet()
  const { line, text } = useLrcPlay()
  const musicInfo = usePlayerMusicInfo()
  const isShowKaraoke = useSettingValue('playDetail.isShowKaraokeLyric')
  const karaokeMap = useKaraokeLyricMap(active && isShowKaraoke)

  const currentLine = line >= 0 && line < lyricLines.length && text.trim().length > 0
    ? lyricLines[line]
    : null
  const primaryText = currentLine ? currentLine.text.trim() : ''
  const hasActiveLine = primaryText.length > 0
  const musicId = musicInfo.id ?? ''

  const tokens = useMemo(() => {
    if (!active || !isShowKaraoke || !currentLine) return null
    return lookupKaraokeTokens(karaokeMap, currentLine.time)
  }, [active, isShowKaraoke, currentLine, karaokeMap])

  const secondary = useMemo(() => {
    if (!currentLine) return { text: '', isTranslation: false }
    for (const ext of currentLine.extendedLyrics) {
      const trimmed = ext.trim()
      if (trimmed.length > 0) {
        return { text: trimmed, isTranslation: true }
      }
    }
    const maxLookahead = Math.min(lyricLines.length - 1, line + 3)
    for (let i = line + 1; i <= maxLookahead; i++) {
      const nextText = lyricLines[i]?.text.trim() ?? ''
      if (nextText.length > 0) {
        return { text: nextText, isTranslation: false }
      }
    }
    return { text: '', isTranslation: false }
  }, [currentLine, line, lyricLines])

  const currentSnapshot = useMemo<MiniLyricSnapshot>(() => ({
    key: hasActiveLine ? `${musicId}:${line}:${primaryText}:${secondary.text}` : '',
    musicId,
    line,
    primaryText,
    secondaryText: secondary.text,
    isTranslation: secondary.isTranslation,
  }), [hasActiveLine, line, musicId, primaryText, secondary.isTranslation, secondary.text])

  const prevSnapshotRef = useRef<MiniLyricSnapshot | null>(null)
  const progressAnim = useRef(new Animated.Value(1)).current
  const animTokenRef = useRef(0)
  const [exitingSnapshot, setExitingSnapshot] = useState<MiniLyricSnapshot | null>(null)
  const [transitionMode, setTransitionMode] = useState<TransitionMode>('fade')

  useEffect(() => {
    if (active) return
    animTokenRef.current += 1
    progressAnim.stopAnimation()
    progressAnim.setValue(1)
    setExitingSnapshot(null)
  }, [active, progressAnim])

  useLayoutEffect(() => {
    const prev = prevSnapshotRef.current
    if (prev?.key === currentSnapshot.key) return
    prevSnapshotRef.current = currentSnapshot

    animTokenRef.current += 1
    const token = animTokenRef.current
    progressAnim.stopAnimation()

    if (!hasActiveLine || !active) {
      setExitingSnapshot(null)
      progressAnim.setValue(1)
      return
    }

    let mode: TransitionMode = 'fade'
    if (prev?.primaryText && prev.musicId === currentSnapshot.musicId) {
      const delta = currentSnapshot.line - prev.line
      if (delta > 0 && delta <= 2) mode = 'up'
      else if (delta < 0 && delta >= -2) mode = 'down'
    }

    setExitingSnapshot(prev?.primaryText ? prev : null)
    setTransitionMode(mode)
    progressAnim.setValue(0)

    Animated.timing(progressAnim, {
      toValue: 1,
      duration: mode === 'fade' ? 240 : 320,
      easing: Easing.bezier(0.2, 0, 0, 1),
      useNativeDriver: true,
    }).start(({ finished }) => {
      if (finished && animTokenRef.current === token) {
        setExitingSnapshot(null)
      }
    })
  }, [active, currentSnapshot, hasActiveLine, progressAnim])

  const enterStyle = useMemo(() => {
    if (transitionMode === 'fade') {
      return {
        opacity: progressAnim,
        transform: [
          {
            scale: progressAnim.interpolate({
              inputRange: [0, 1],
              outputRange: [0.985, 1],
            }),
          },
        ],
      }
    }
    const startY = transitionMode === 'up' ? 18 : -18
    return {
      opacity: progressAnim.interpolate({
        inputRange: [0, 0.25, 1],
        outputRange: [0, 0.55, 1],
      }),
      transform: [
        {
          translateY: progressAnim.interpolate({
            inputRange: [0, 1],
            outputRange: [startY, 0],
          }),
        },
        {
          scale: progressAnim.interpolate({
            inputRange: [0, 1],
            outputRange: [0.97, 1],
          }),
        },
      ],
    }
  }, [progressAnim, transitionMode])

  const exitStyle = useMemo(() => {
    if (transitionMode === 'fade') {
      return {
        opacity: progressAnim.interpolate({
          inputRange: [0, 0.55, 1],
          outputRange: [1, 0, 0],
        }),
      }
    }
    const endY = transitionMode === 'up' ? -14 : 14
    return {
      opacity: progressAnim.interpolate({
        inputRange: [0, 0.65, 1],
        outputRange: [1, 0, 0],
      }),
      transform: [
        {
          translateY: progressAnim.interpolate({
            inputRange: [0, 1],
            outputRange: [0, endY],
          }),
        },
        {
          scale: progressAnim.interpolate({
            inputRange: [0, 1],
            outputRange: [1, 0.96],
          }),
        },
      ],
    }
  }, [progressAnim, transitionMode])

  return (
    <View style={styles.container}>
      <Pressable
        disabled={!hasActiveLine}
        onPress={onPress}
        hitSlop={8}
        style={({ pressed }) => [styles.pressable, pressed && styles.pressed]}
      >
        {exitingSnapshot
          ? (
              <Animated.View
                pointerEvents="none"
                style={[styles.layer, styles.content, exitStyle]}
              >
                <Text
                  size={14.5}
                  color={withAlpha(theme['m3-on-surface'], 0.86)}
                  numberOfLines={1}
                  ellipsizeMode="tail"
                  style={styles.primaryText}
                >
                  {exitingSnapshot.primaryText}
                </Text>
                {exitingSnapshot.secondaryText
                  ? (
                      <Text
                        size={12}
                        color={withAlpha(theme['m3-on-surface-variant'], exitingSnapshot.isTranslation ? 0.68 : 0.44)}
                        numberOfLines={1}
                        ellipsizeMode="tail"
                        style={styles.secondaryText}
                      >
                        {exitingSnapshot.secondaryText}
                      </Text>
                    )
                  : null}
              </Animated.View>
            )
          : null}
        {hasActiveLine
          ? (
              <Animated.View style={[styles.content, enterStyle]}>
                {active && isShowKaraoke && tokens && tokens.length > 0
                  ? (
                      <KaraokeLineText
                        tokens={tokens}
                        lineStartMs={currentLine!.time}
                        size={14.5}
                        numberOfLines={1}
                        ellipsizeMode="tail"
                        style={styles.primaryText as TextStyle}
                      />
                    )
                  : (
                      <Text
                        size={14.5}
                        color={withAlpha(theme['m3-on-surface'], 0.86)}
                        numberOfLines={1}
                        ellipsizeMode="tail"
                        style={styles.primaryText}
                      >
                        {primaryText}
                      </Text>
                    )}
                {secondary.text
                  ? (
                      <Text
                        size={12}
                        color={withAlpha(theme['m3-on-surface-variant'], secondary.isTranslation ? 0.68 : 0.44)}
                        numberOfLines={1}
                        ellipsizeMode="tail"
                        style={styles.secondaryText}
                      >
                        {secondary.text}
                      </Text>
                    )
                  : null}
              </Animated.View>
            )
          : null}
      </Pressable>
    </View>
  )
})

const styles = createStyle({
  container: {
    height: 52,
    marginTop: -6,
    paddingHorizontal: 24,
    justifyContent: 'center',
    alignItems: 'center',
  },
  pressable: {
    width: '100%',
    height: '100%',
    justifyContent: 'center',
    alignItems: 'center',
    overflow: 'hidden',
  },
  pressed: {
    opacity: 0.72,
  },
  layer: {
    ...StyleSheet.absoluteFillObject,
  },
  content: {
    width: '100%',
    alignItems: 'center',
    justifyContent: 'center',
  },
  primaryText: {
    textAlign: 'center',
    fontWeight: '700',
    lineHeight: 21,
  },
  secondaryText: {
    textAlign: 'center',
    lineHeight: 16,
    marginTop: 2,
  },
})
