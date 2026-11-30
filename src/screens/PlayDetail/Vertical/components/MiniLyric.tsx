import { memo, useEffect, useMemo, useRef } from 'react'
import { Animated, Easing, Pressable, View, type TextStyle } from 'react-native'

import Text from '@/components/common/Text'
import { useLrcPlay, useLrcSet } from '@/plugins/lyric'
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

export default memo(({ active, onPress }: MiniLyricProps) => {
  const theme = useTheme()
  const lyricLines = useLrcSet()
  const { line, text } = useLrcPlay()
  const isShowKaraoke = useSettingValue('playDetail.isShowKaraokeLyric')
  const karaokeMap = useKaraokeLyricMap(active && isShowKaraoke)

  const currentLine = line >= 0 && line < lyricLines.length && text.trim().length > 0
    ? lyricLines[line]
    : null
  const primaryText = currentLine ? currentLine.text.trim() : ''
  const hasActiveLine = primaryText.length > 0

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

  const lineKey = hasActiveLine ? `${line}:${primaryText}` : ''
  const prevKeyRef = useRef(lineKey)
  const enterAnim = useRef(new Animated.Value(1)).current

  useEffect(() => {
    if (prevKeyRef.current === lineKey) return
    prevKeyRef.current = lineKey
    if (!hasActiveLine) return
    enterAnim.setValue(0)
    Animated.timing(enterAnim, {
      toValue: 1,
      duration: 240,
      easing: Easing.out(Easing.cubic),
      useNativeDriver: true,
    }).start()
  }, [enterAnim, hasActiveLine, lineKey])

  const translateY = enterAnim.interpolate({
    inputRange: [0, 1],
    outputRange: [6, 0],
  })

  return (
    <View style={styles.container}>
      <Pressable
        disabled={!hasActiveLine}
        onPress={onPress}
        hitSlop={8}
        style={({ pressed }) => [styles.pressable, pressed && styles.pressed]}
      >
        {hasActiveLine
          ? (
              <Animated.View
                style={[
                  styles.content,
                  { opacity: enterAnim, transform: [{ translateY }] },
                ]}
              >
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
    height: 50,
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
  },
  pressed: {
    opacity: 0.72,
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
