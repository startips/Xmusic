import { useRef, useState } from 'react'
import { Pressable, View } from 'react-native'
import { Icon } from '@/components/common/Icon'
import { SegmentedCardItem } from '@/components/common/m3e/SegmentedCard'
import Slider, { type SliderProps } from '@/components/common/Slider'
import Text from '@/components/common/Text'
import { updateSetting } from '@/core/common'
import { setPlaybackRate as setLyricPlaybackRate } from '@/core/lyric'
import { useI18n } from '@/lang'
import { setPlaybackRate, updateMetaData } from '@/plugins/player'
import playerState from '@/store/player/state'
import { useSettingValue } from '@/store/setting/hook'
import { useTheme } from '@/store/theme/hook'
import { hapticTick } from '@/utils/haptics'
import { createStyle } from '@/utils/tools'
import styles from './style'

const PLAYBACK_RATES = [0.5, 1, 1.5, 2] as const

const rateToIndex = (rate: number): number => {
  let bestIdx = 1
  let bestDiff = Number.POSITIVE_INFINITY
  for (let i = 0; i < PLAYBACK_RATES.length; i++) {
    const diff = Math.abs(PLAYBACK_RATES[i] - rate)
    if (diff < bestDiff) {
      bestDiff = diff
      bestIdx = i
    }
  }
  return bestIdx
}

export default () => {
  const theme = useTheme()
  const rawRate = useSettingValue('player.playbackRate')
  const activeIndex = rateToIndex(rawRate)
  const [sliderIndex, setSliderIndex] = useState(activeIndex)
  const [isSliding, setSliding] = useState(false)
  const lastHapticIdxRef = useRef(activeIndex)
  const t = useI18n()

  const applyRate = (idx: number, commitSetting: boolean) => {
    const clampedIdx = Math.max(0, Math.min(PLAYBACK_RATES.length - 1, Math.round(idx)))
    const rate = PLAYBACK_RATES[clampedIdx]
    void setPlaybackRate(rate)
    if (commitSetting) {
      void setLyricPlaybackRate(rate)
      void updateMetaData(playerState.musicInfo, playerState.isPlay, true)
      if (rawRate !== rate) {
        updateSetting({ 'player.playbackRate': rate })
      }
    }
  }

  const handleSlidingStart: SliderProps['onSlidingStart'] = () => {
    lastHapticIdxRef.current = activeIndex
    setSliderIndex(activeIndex)
    setSliding(true)
  }

  const handleValueChange: SliderProps['onValueChange'] = (value) => {
    const idx = Math.max(0, Math.min(PLAYBACK_RATES.length - 1, Math.round(value)))
    if (idx !== lastHapticIdxRef.current) {
      lastHapticIdxRef.current = idx
      hapticTick()
    }
    setSliderIndex(idx)
    applyRate(idx, false)
  }

  const handleSlidingComplete: SliderProps['onSlidingComplete'] = (value) => {
    setSliding(false)
    const idx = Math.max(0, Math.min(PLAYBACK_RATES.length - 1, Math.round(value)))
    setSliderIndex(idx)
    applyRate(idx, true)
  }

  const handleTapTick = (idx: number) => {
    if (idx === activeIndex && !isSliding) return
    hapticTick()
    lastHapticIdxRef.current = idx
    setSliderIndex(idx)
    setSliding(false)
    applyRate(idx, true)
  }

  const shownIdx = isSliding ? sliderIndex : activeIndex
  const shownRate = PLAYBACK_RATES[shownIdx]

  return (
    <SegmentedCardItem index={0} count={2}>
      <View style={styles.sliderCard}>
        <View style={styles.sliderHeader}>
          <View style={styles.sliderHeaderLeft}>
            <Icon name="playback-rate" size={14} color={theme['m3-on-surface-variant']} />
            <Text size={13.5} color={theme['m3-on-surface']} style={styles.titleText} numberOfLines={1}>
              {t('play_detail_setting_playback_rate')}
            </Text>
          </View>
          <View style={{ ...styles.valuePill, backgroundColor: theme['m3-surface-container-high'] }}>
            <Text size={12} color={theme['m3-primary']} style={styles.valueText}>
              {`${shownRate}x`}
            </Text>
          </View>
        </View>
        <View style={styles.sliderBleed}>
          <Slider
            minimumValue={0}
            maximumValue={PLAYBACK_RATES.length - 1}
            onSlidingComplete={handleSlidingComplete}
            onValueChange={handleValueChange}
            onSlidingStart={handleSlidingStart}
            step={1}
            value={activeIndex}
          />
        </View>
        <View style={tickStyles.row}>
          {PLAYBACK_RATES.map((rate, idx) => {
            const active = idx === shownIdx
            return (
              <Pressable
                key={rate}
                hitSlop={6}
                onPress={() => { handleTapTick(idx) }}
                style={tickStyles.tickBtn}
              >
                <Text
                  size={11.5}
                  color={active ? theme['m3-primary'] : theme['m3-on-surface-variant']}
                  style={active ? tickStyles.tickActive : tickStyles.tickText}
                >
                  {`${rate}x`}
                </Text>
              </Pressable>
            )
          })}
        </View>
      </View>
    </SegmentedCardItem>
  )
}

const tickStyles = createStyle({
  row: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingHorizontal: 10,
    paddingBottom: 6,
    marginTop: -4,
  },
  tickBtn: {
    paddingVertical: 2,
    paddingHorizontal: 4,
    minWidth: 32,
    alignItems: 'center',
  },
  tickText: {
    fontWeight: '500',
  },
  tickActive: {
    fontWeight: '700',
  },
})
