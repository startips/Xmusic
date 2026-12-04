import { forwardRef, memo, useCallback, useImperativeHandle, useMemo, useRef, useState } from 'react'
import { findNodeHandle, ScrollView, StyleSheet, TouchableOpacity, View } from 'react-native'

import Popup, { type PopupType } from '@/components/common/Popup'
import Text from '@/components/common/Text'
import { Icon } from '@/components/common/Icon'
import { XmusicMark } from '@/components/common/XmusicMark'
import LinearGradientOverlay from '@/components/common/LinearGradientOverlay'
import type { ListeningStatsSnapshot } from '@/core/listeningStats'
import { useI18n } from '@/lang'
import { useCoverPalette, useTheme } from '@/store/theme/hook'
import { blendRgb, M3Radius, parseColorToRgb, withAlpha } from '@/theme/m3'
import { hapticConfirm } from '@/utils/haptics'
import { captureViewToPng, saveImageToGallery, shareImage } from '@/utils/nativeModules/utils'
import { createStyle, toast } from '@/utils/tools'

export interface StatsPosterModalType {
  show: (snap: ListeningStatsSnapshot) => void
}

export const formatStatsDuration = (seconds: number, t: ReturnType<typeof useI18n>): string => {
  const mins = Math.floor(seconds / 60)
  if (mins < 1) return seconds > 0 ? `${seconds}s` : `0 ${t('stats_unit_min')}`
  const hours = Math.floor(mins / 60)
  const remMins = mins % 60
  if (hours <= 0) return `${mins} ${t('stats_unit_min')}`
  return `${hours} ${t('stats_unit_hour')} ${remMins} ${t('stats_unit_min')}`
}

const rgbToHex = (r: number, g: number, b: number): string => {
  const clamp = (v: number) => Math.max(0, Math.min(255, Math.round(v))).toString(16).padStart(2, '0')
  return `#${clamp(r)}${clamp(g)}${clamp(b)}`
}

const PosterBody = memo(({ snap }: { snap: ListeningStatsSnapshot }) => {
  const t = useI18n()
  const theme = useTheme()
  const coverPalette = useCoverPalette()
  const posterRef = useRef<View>(null)
  const [busy, setBusy] = useState(false)

  const posterColors = useMemo(() => {
    const darkBase = { r: 18, g: 19, b: 26 }
    const seedStr = coverPalette?.[0] ?? theme['m3-primary']
    const secondStr = coverPalette?.[1] ?? theme['m3-tertiary']
    const seedRgb = parseColorToRgb(seedStr)
    const secRgb = parseColorToRgb(secondStr)
    const top = blendRgb(darkBase, seedRgb, 0.44)
    const mid = blendRgb(darkBase, secRgb, 0.26)
    const bot = blendRgb(darkBase, seedRgb, 0.14)
    const accent = blendRgb({ r: 255, g: 255, b: 255 }, seedRgb, 0.65)
    return {
      gradient: [rgbToHex(top.r, top.g, top.b), rgbToHex(mid.r, mid.g, mid.b), rgbToHex(bot.r, bot.g, bot.b)],
      accent: rgbToHex(accent.r, accent.g, accent.b),
    }
  }, [coverPalette, theme])

  const max7Sec = useMemo(
    () => Math.max(1, ...snap.dailyTrend7.map(d => d.seconds)),
    [snap.dailyTrend7],
  )
  const topArtists = useMemo(() => snap.topArtists.slice(0, 3), [snap.topArtists])
  const topTracks = useMemo(() => snap.topTracks.slice(0, 3), [snap.topTracks])
  const dateStr = useMemo(() => {
    const now = new Date()
    return `${now.getFullYear()}.${String(now.getMonth() + 1).padStart(2, '0')}.${String(now.getDate()).padStart(2, '0')}`
  }, [])

  const capturePosterFile = useCallback(async(): Promise<string | null> => {
    const node = findNodeHandle(posterRef.current)
    if (!node) return null
    return captureViewToPng(node)
  }, [])

  const handleSave = useCallback(async() => {
    if (busy) return
    setBusy(true)
    hapticConfirm()
    try {
      const path = await capturePosterFile()
      if (!path) throw new Error('capture failed')
      await saveImageToGallery(path, `xmusic_stats_${Date.now()}`)
      toast(t('lyric_poster_saved'))
    } catch {
      toast(t('lyric_poster_failed'))
    } finally {
      setBusy(false)
    }
  }, [busy, capturePosterFile, t])

  const handleShare = useCallback(async() => {
    if (busy) return
    setBusy(true)
    hapticConfirm()
    try {
      const path = await capturePosterFile()
      if (!path) throw new Error('capture failed')
      await shareImage(path, t('stats_poster_title'))
    } catch {
      toast(t('lyric_poster_failed'))
    } finally {
      setBusy(false)
    }
  }, [busy, capturePosterFile, t])

  return (
    <ScrollView showsVerticalScrollIndicator={false} contentContainerStyle={styles.scrollContent}>
      <View onStartShouldSetResponder={() => true}>
        <View ref={posterRef} collapsable={false} style={styles.posterCard}>
          <LinearGradientOverlay
            pointerEvents="none"
            colors={posterColors.gradient}
            locations={[0, 0.52, 1]}
            style={StyleSheet.absoluteFill}
          />

          <View style={styles.posterTop}>
            <Text size={13} color={posterColors.accent} style={styles.posterTag}>
              {t('stats_poster_title')}
            </Text>
            <Text size={11.5} color="rgba(255,255,255,0.68)">
              {dateStr}
            </Text>
          </View>

          <View style={styles.heroBlock}>
            <Text size={11.5} color="rgba(255,255,255,0.72)">
              {t('stats_total_duration')}
            </Text>
            <Text size={26} color="#FFFFFF" style={styles.heroValue}>
              {formatStatsDuration(snap.totalSeconds, t)}
            </Text>
            <View style={styles.badgesRow}>
              <View style={styles.badgePill}>
                <Text size={11} color="#FFFFFF">
                  {t('stats_total_plays', { count: snap.totalPlays })}
                </Text>
              </View>
              <View style={styles.badgePill}>
                <Text size={11} color="#FFFFFF">
                  {t('stats_streak_days', { count: snap.streakDays })}
                </Text>
              </View>
              {snap.peakPeriod
                ? (
                    <View style={styles.badgePill}>
                      <Text size={11} color="#FFFFFF">
                        {t(`stats_period_${snap.peakPeriod}`)}
                      </Text>
                    </View>
                  )
                : null}
            </View>
          </View>

          {/* Compact 7d mini chart */}
          <View style={styles.miniChartWrap}>
            {snap.dailyTrend7.map((d, idx) => {
              const barH = d.seconds > 0 ? Math.max(4, Math.round((d.seconds / max7Sec) * 34)) : 3
              const isToday = idx === snap.dailyTrend7.length - 1
              return (
                <View key={d.dateKey} style={styles.miniBarCol}>
                  <View
                    style={{
                      ...styles.miniBar,
                      height: barH,
                      backgroundColor: d.seconds > 0
                        ? (isToday ? posterColors.accent : 'rgba(255,255,255,0.55)')
                        : 'rgba(255,255,255,0.16)',
                    }}
                  />
                  <Text size={9.5} color="rgba(255,255,255,0.65)" numberOfLines={1}>
                    {d.label}
                  </Text>
                </View>
              )
            })}
          </View>

          {topArtists.length > 0
            ? (
                <View style={styles.section}>
                  <Text size={11} color="rgba(255,255,255,0.68)" style={styles.sectionLabel}>
                    {t('stats_top_artists')}
                  </Text>
                  <Text size={13.5} color="#FFFFFF" style={styles.artistsLine} numberOfLines={1}>
                    {topArtists.map(a => a.singer).join(' · ')}
                  </Text>
                </View>
              )
            : null}

          {topTracks.length > 0
            ? (
                <View style={styles.section}>
                  <Text size={11} color="rgba(255,255,255,0.68)" style={styles.sectionLabel}>
                    {t('stats_poster_top_songs')}
                  </Text>
                  {topTracks.map((item, i) => (
                    <View key={item.musicInfo.id} style={styles.songRow}>
                      <Text size={12} color={posterColors.accent} style={styles.songIdx}>
                        {i + 1}
                      </Text>
                      <Text size={12.5} color="#FFFFFF" numberOfLines={1} style={styles.songTitle}>
                        {item.musicInfo.name} - {item.musicInfo.singer}
                      </Text>
                      <Text size={11} color="rgba(255,255,255,0.72)">
                        {item.count > 0 ? `${item.count}×` : formatStatsDuration(item.seconds, t)}
                      </Text>
                    </View>
                  ))}
                </View>
              )
            : null}

          <View style={styles.posterFooter}>
            <View style={styles.brandRow}>
              <XmusicMark size={18} />
              <Text size={11} color="rgba(255,255,255,0.72)" style={styles.brandLabel}>
                {t('stats_modal_title')}
              </Text>
            </View>
            <Text size={10} color={posterColors.accent} style={styles.brandTag}>
              XMUSIC
            </Text>
          </View>
        </View>

        <View style={styles.actionsRow}>
          <TouchableOpacity
            disabled={busy}
            activeOpacity={0.78}
            onPress={() => { void handleSave() }}
            style={{
              ...styles.secondaryBtn,
              backgroundColor: theme['m3-secondary-container'],
            }}
          >
            <Icon name="download-2" size={15} color={theme['m3-on-secondary-container']} />
            <Text size={13.5} color={theme['m3-on-secondary-container']} style={styles.btnLabel}>
              {t('lyric_poster_save_btn')}
            </Text>
          </TouchableOpacity>

          <TouchableOpacity
            disabled={busy}
            activeOpacity={0.78}
            onPress={() => { void handleShare() }}
            style={{
              ...styles.primaryBtn,
              backgroundColor: theme['m3-primary'],
            }}
          >
            <Icon name="share" size={15} color={theme['m3-on-primary']} />
            <Text size={13.5} color={theme['m3-on-primary']} style={styles.btnLabel}>
              {t('stats_poster_share_btn')}
            </Text>
          </TouchableOpacity>
        </View>
      </View>
    </ScrollView>
  )
})

export default forwardRef<StatsPosterModalType, {}>((_props, ref) => {
  const [visible, setVisible] = useState(false)
  const [snapshot, setSnapshot] = useState<ListeningStatsSnapshot | null>(null)
  const popupRef = useRef<PopupType>(null)
  const t = useI18n()

  useImperativeHandle(ref, () => ({
    show(nextSnap: ListeningStatsSnapshot) {
      setSnapshot(nextSnap)
      if (visible) {
        popupRef.current?.setVisible(true)
      } else {
        setVisible(true)
        requestAnimationFrame(() => {
          popupRef.current?.setVisible(true)
        })
      }
    },
  }))

  const handleHide = useCallback(() => {
    setVisible(false)
    setSnapshot(null)
  }, [])

  return visible && snapshot
    ? (
        <Popup ref={popupRef} title={t('stats_poster_title')} onHide={handleHide}>
          <PosterBody snap={snapshot} />
        </Popup>
      )
    : null
})

const styles = createStyle({
  scrollContent: {
    paddingHorizontal: 16,
    paddingBottom: 16,
  },
  posterCard: {
    borderRadius: M3Radius.xl,
    padding: 18,
    overflow: 'hidden',
    gap: 14,
  },
  posterTop: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
  },
  posterTag: {
    fontWeight: '700',
  },
  heroBlock: {
    gap: 6,
  },
  heroValue: {
    fontWeight: '800',
    fontVariant: ['tabular-nums'],
  },
  badgesRow: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: 6,
  },
  badgePill: {
    backgroundColor: withAlpha('#FFFFFF', 0.14),
    paddingHorizontal: 9,
    paddingVertical: 4,
    borderRadius: M3Radius.full,
  },
  miniChartWrap: {
    flexDirection: 'row',
    alignItems: 'flex-end',
    justifyContent: 'space-between',
    height: 54,
    gap: 6,
    paddingTop: 6,
  },
  miniBarCol: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'flex-end',
    gap: 4,
  },
  miniBar: {
    width: '65%',
    borderRadius: 4,
  },
  section: {
    gap: 4,
  },
  sectionLabel: {
    fontWeight: '600',
  },
  artistsLine: {
    fontWeight: '700',
  },
  songRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
    paddingVertical: 2,
  },
  songIdx: {
    width: 14,
    fontWeight: '800',
  },
  songTitle: {
    flex: 1,
    fontWeight: '600',
  },
  posterFooter: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    marginTop: 4,
    paddingTop: 10,
    borderTopWidth: 0.6,
    borderTopColor: 'rgba(255,255,255,0.16)',
  },
  brandRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
  },
  brandLabel: {
    fontWeight: '600',
  },
  brandTag: {
    fontWeight: '800',
    letterSpacing: 1,
  },
  actionsRow: {
    flexDirection: 'row',
    gap: 10,
    marginTop: 14,
  },
  secondaryBtn: {
    flex: 1,
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    gap: 6,
    height: 44,
    borderRadius: M3Radius.full,
  },
  primaryBtn: {
    flex: 1,
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    gap: 6,
    height: 44,
    borderRadius: M3Radius.full,
  },
  btnLabel: {
    fontWeight: '700',
  },
})
