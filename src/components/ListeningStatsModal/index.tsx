import { forwardRef, memo, useCallback, useImperativeHandle, useMemo, useRef, useState } from 'react'
import { ScrollView, TouchableOpacity, View } from 'react-native'

import Popup, { type PopupProps, type PopupType } from '@/components/common/Popup'
import Text from '@/components/common/Text'
import { Icon } from '@/components/common/Icon'
import {
  getFilteredTopTracks,
  playRecentHistory,
  playTop50SmartPlaylist,
  syncTop50SmartPlaylist,
  useListeningStatsSnapshot,
  type ActivePeriodKey,
} from '@/core/listeningStats'
import { useI18n } from '@/lang'
import { useTheme } from '@/store/theme/hook'
import { M3Radius, withAlpha } from '@/theme/m3'
import { hapticConfirm, hapticLight } from '@/utils/haptics'
import { createStyle, toast } from '@/utils/tools'
import StatsPosterModal, { formatStatsDuration, type StatsPosterModalType } from './StatsPosterModal'

export interface ListeningStatsModalType {
  show: () => void
}

export interface ListeningStatsModalProps extends Omit<PopupProps, 'children'> {}

type StatsTab = 'overview' | 'recent'
type TrendRange = 7 | 30

const PERIOD_ORDER: ActivePeriodKey[] = ['morning', 'afternoon', 'evening', 'night']

const formatPlayedAt = (ts: number, t: ReturnType<typeof useI18n>): string => {
  const diffSec = Math.max(0, Math.floor((Date.now() - ts) / 1000))
  if (diffSec < 60) return t('stats_recent_just_now')
  if (diffSec < 3600) return t('date_format_minute', { num: Math.floor(diffSec / 60) })
  if (diffSec < 86400) return t('date_format_hour', { num: Math.floor(diffSec / 3600) })
  const d = new Date(ts)
  const mm = String(d.getMonth() + 1).padStart(2, '0')
  const dd = String(d.getDate()).padStart(2, '0')
  const hh = String(d.getHours()).padStart(2, '0')
  const mi = String(d.getMinutes()).padStart(2, '0')
  return `${mm}-${dd} ${hh}:${mi}`
}

const StatsBody = memo(({ onClose, onOpenPoster }: {
  onClose: () => void
  onOpenPoster: (snap: ReturnType<typeof useListeningStatsSnapshot>[0]) => void
}) => {
  const t = useI18n()
  const theme = useTheme()
  const [snap] = useListeningStatsSnapshot()
  const [activeTab, setActiveTab] = useState<StatsTab>('overview')
  const [trendRange, setTrendRange] = useState<TrendRange>(7)
  const [selectedArtist, setSelectedArtist] = useState<string | null>(null)

  const activeArtist = useMemo(() => {
    if (!selectedArtist) return null
    return snap.topArtists.some(a => a.singer === selectedArtist) ? selectedArtist : null
  }, [selectedArtist, snap.topArtists])

  const displayTracks = useMemo(
    () => getFilteredTopTracks(snap, activeArtist, 50),
    [snap, activeArtist],
  )
  const visibleTracks = useMemo(
    () => displayTracks.slice(0, activeArtist ? 50 : 20),
    [activeArtist, displayTracks],
  )

  const trendPoints = trendRange === 7 ? snap.dailyTrend7 : snap.dailyTrend30
  const maxTrendSec = useMemo(
    () => Math.max(1, ...trendPoints.map(p => p.seconds)),
    [trendPoints],
  )
  const periodTotalSec = useMemo(
    () => PERIOD_ORDER.reduce((sum, key) => sum + snap.periodSeconds[key], 0),
    [snap.periodSeconds],
  )

  const playlistName = activeArtist
    ? t('stats_artist_playlist_name', { singer: activeArtist })
    : t('stats_smart_playlist_name')

  const handleSelectArtist = useCallback((singer: string | null) => {
    hapticLight()
    setSelectedArtist(prev => (singer === null ? null : (prev === singer ? null : singer)))
  }, [])

  const handleSyncPlaylist = useCallback(async() => {
    if (!displayTracks.length) {
      toast(t('stats_empty_tip'))
      return
    }
    hapticConfirm()
    const res = await syncTop50SmartPlaylist(playlistName, activeArtist)
    if (res.count > 0) {
      toast(
        activeArtist
          ? t('stats_artist_synced_toast', { count: res.count, name: playlistName })
          : t('stats_synced_toast', { count: res.count }),
      )
      onClose()
    }
  }, [activeArtist, displayTracks.length, onClose, playlistName, t])

  const handlePlayTop50 = useCallback(async(index = 0) => {
    if (!displayTracks.length) {
      toast(t('stats_empty_tip'))
      return
    }
    hapticLight()
    const ok = await playTop50SmartPlaylist(index, activeArtist)
    if (ok && index === 0) {
      onClose()
    }
  }, [activeArtist, displayTracks.length, onClose, t])

  const handlePlayRecent = useCallback(async(index = 0) => {
    if (!snap.recentHistory.length) {
      toast(t('stats_recent_empty'))
      return
    }
    hapticLight()
    await playRecentHistory(index)
  }, [snap.recentHistory.length, t])

  return (
    <View style={styles.wrapper}>
      {/* Top Tab Switcher */}
      <View style={styles.tabBarWrap}>
        <View style={{ ...styles.segmentedBar, backgroundColor: theme['m3-surface-container-low'], borderColor: theme['m3-outline-variant'] }}>
          {(['overview', 'recent'] as StatsTab[]).map((tab) => {
            const active = activeTab === tab
            return (
              <TouchableOpacity
                key={tab}
                activeOpacity={0.78}
                onPress={() => {
                  hapticLight()
                  setActiveTab(tab)
                }}
                style={{
                  ...styles.segBtn,
                  backgroundColor: active ? theme['m3-secondary-container'] : 'transparent',
                }}
              >
                <Text
                  size={12.5}
                  style={{ fontWeight: active ? '700' : '500' }}
                  color={active ? theme['m3-on-secondary-container'] : theme['m3-on-surface-variant']}
                >
                  {tab === 'overview' ? t('stats_tab_overview') : `${t('stats_tab_recent')} (${snap.recentHistory.length})`}
                </Text>
              </TouchableOpacity>
            )
          })}
        </View>
      </View>

      <ScrollView nestedScrollEnabled showsVerticalScrollIndicator={false} contentContainerStyle={styles.scrollContent}>
        {activeTab === 'overview'
          ? (
              <>
                {/* Hero Metrics Grid */}
                <View style={styles.heroRow}>
                  <View style={{ ...styles.heroCard, backgroundColor: withAlpha(theme['m3-primary-container'], 0.68) }}>
                    <Text size={11.5} color={theme['m3-on-primary-container']}>
                      {t('stats_total_duration')}
                    </Text>
                    <Text size={17} color={theme['m3-primary']} style={styles.heroValue} numberOfLines={1}>
                      {formatStatsDuration(snap.totalSeconds, t)}
                    </Text>
                    <Text size={10.5} color={theme['m3-on-surface-variant']} numberOfLines={1}>
                      {t('stats_week_prefix')} {formatStatsDuration(snap.weekSeconds, t)} · {t('stats_streak_days', { count: snap.streakDays })}
                    </Text>
                  </View>

                  <View style={{ ...styles.heroCard, backgroundColor: theme['m3-surface-container-high'] }}>
                    <Text size={11.5} color={theme['m3-on-surface-variant']}>
                      {t('stats_today_focus')}
                    </Text>
                    <Text size={17} color={theme['m3-on-surface']} style={styles.heroValue} numberOfLines={1}>
                      {formatStatsDuration(snap.todaySeconds, t)}
                    </Text>
                    <Text size={10.5} color={theme['m3-on-surface-variant']} numberOfLines={1}>
                      {t('stats_total_plays', { count: snap.totalPlays })}
                    </Text>
                  </View>
                </View>

                {/* Daily Trend Chart */}
                <View style={styles.block}>
                  <View style={styles.sectionHeaderRow}>
                    <Text size={12.5} color={theme['m3-primary']} style={styles.sectionTitleInline}>
                      {t('stats_trend_title')}
                    </Text>
                    <View style={styles.rangeRow}>
                      {([7, 30] as TrendRange[]).map((range) => {
                        const active = trendRange === range
                        return (
                          <TouchableOpacity
                            key={range}
                            activeOpacity={0.75}
                            onPress={() => {
                              hapticLight()
                              setTrendRange(range)
                            }}
                            style={{
                              ...styles.rangeChip,
                              backgroundColor: active ? theme['m3-primary'] : theme['m3-surface-container-high'],
                            }}
                          >
                            <Text size={11} color={active ? theme['m3-on-primary'] : theme['m3-on-surface-variant']} style={styles.rangeChipText}>
                              {range === 7 ? t('stats_trend_7d') : t('stats_trend_30d')}
                            </Text>
                          </TouchableOpacity>
                        )
                      })}
                    </View>
                  </View>

                  <View style={{ ...styles.chartCard, backgroundColor: theme['m3-surface-container'] }}>
                    <View style={{ ...styles.chartBars, gap: trendRange === 7 ? 8 : 2 }}>
                      {trendPoints.map((pt, idx) => {
                        const barH = pt.seconds > 0 ? Math.max(4, Math.round((pt.seconds / maxTrendSec) * 68)) : 3
                        const isToday = idx === trendPoints.length - 1
                        return (
                          <View key={pt.dateKey} style={styles.chartCol}>
                            <View
                              style={{
                                ...styles.chartBarFill,
                                width: trendRange === 7 ? '55%' : '82%',
                                height: barH,
                                backgroundColor: pt.seconds > 0
                                  ? (isToday ? theme['m3-primary'] : withAlpha(theme['m3-primary'], 0.45))
                                  : theme['m3-surface-container-highest'],
                              }}
                            />
                          </View>
                        )
                      })}
                    </View>
                    <View style={styles.chartAxisRow}>
                      {(trendRange === 7
                        ? trendPoints
                        : [0, 10, 20, trendPoints.length - 1].map(i => trendPoints[i]).filter(Boolean)
                      ).map(pt => (
                        <Text
                          key={pt.dateKey}
                          size={9.5}
                          color={theme['m3-on-surface-variant']}
                          style={trendRange === 7 ? styles.axisLabel7d : undefined}
                          numberOfLines={1}
                        >
                          {pt.label}
                        </Text>
                      ))}
                    </View>
                  </View>
                </View>

                {/* Active Time Distribution */}
                <View style={styles.block}>
                  <Text size={12.5} color={theme['m3-primary']} style={styles.sectionTitle}>
                    {t('stats_period_title')}
                  </Text>
                  <View style={{ ...styles.periodCard, backgroundColor: theme['m3-surface-container'] }}>
                    {PERIOD_ORDER.map((period) => {
                      const sec = snap.periodSeconds[period]
                      const ratio = periodTotalSec > 0 ? sec / periodTotalSec : 0
                      const isPeak = snap.peakPeriod === period && sec > 0
                      return (
                        <View key={period} style={styles.periodRow}>
                          <Text
                            size={11.5}
                            color={isPeak ? theme['m3-primary'] : theme['m3-on-surface-variant']}
                            style={{ ...styles.periodLabel, fontWeight: isPeak ? '700' : '500' }}
                            numberOfLines={1}
                          >
                            {t(`stats_period_${period}`)}
                          </Text>
                          <View style={{ ...styles.periodTrack, backgroundColor: theme['m3-surface-container-highest'] }}>
                            <View
                              style={{
                                ...styles.periodFill,
                                width: `${Math.round(ratio * 100)}%`,
                                backgroundColor: isPeak ? theme['m3-primary'] : withAlpha(theme['m3-primary'], 0.45),
                              }}
                            />
                          </View>
                          <Text size={11} color={theme['m3-on-surface-variant']} style={styles.periodVal} numberOfLines={1}>
                            {Math.round(ratio * 100)}%
                          </Text>
                        </View>
                      )
                    })}
                  </View>
                </View>

                {/* Top Artists */}
                {snap.topArtists.length > 0
                  ? (
                      <View style={styles.block}>
                        <Text size={12.5} color={theme['m3-primary']} style={styles.sectionTitle}>
                          {t('stats_top_artists')}
                        </Text>
                        <ScrollView
                          horizontal
                          nestedScrollEnabled
                          directionalLockEnabled
                          showsHorizontalScrollIndicator={false}
                          style={styles.artistScroll}
                          contentContainerStyle={styles.artistRow}
                        >
                          <TouchableOpacity
                            activeOpacity={0.76}
                            accessibilityRole="button"
                            accessibilityState={{ selected: activeArtist === null }}
                            onPress={() => { handleSelectArtist(null) }}
                            style={{
                              ...styles.artistChip,
                              backgroundColor: activeArtist === null
                                ? theme['m3-primary']
                                : theme['m3-surface-container-high'],
                            }}
                          >
                            <Text
                              size={12.5}
                              color={activeArtist === null ? theme['m3-on-primary'] : theme['m3-on-surface']}
                              style={styles.artistName}
                            >
                              {t('stats_filter_all')}
                            </Text>
                          </TouchableOpacity>
                          {snap.topArtists.map((a) => {
                            const isSelected = activeArtist === a.singer
                            return (
                              <TouchableOpacity
                                key={a.singer}
                                activeOpacity={0.76}
                                accessibilityRole="button"
                                accessibilityState={{ selected: isSelected }}
                                onPress={() => { handleSelectArtist(a.singer) }}
                                style={{
                                  ...styles.artistChip,
                                  backgroundColor: isSelected
                                    ? theme['m3-primary']
                                    : theme['m3-surface-container-high'],
                                }}
                              >
                                <Text
                                  size={12.5}
                                  color={isSelected ? theme['m3-on-primary'] : theme['m3-on-surface']}
                                  style={styles.artistName}
                                >
                                  {a.singer}
                                </Text>
                                <Text
                                  size={11}
                                  color={isSelected ? withAlpha(theme['m3-on-primary'], 0.85) : theme['m3-on-surface-variant']}
                                >
                                  {a.plays}×
                                </Text>
                              </TouchableOpacity>
                            )
                          })}
                        </ScrollView>
                      </View>
                    )
                  : null}

                {/* Top 50 Tracks */}
                <View style={styles.block}>
                  <Text size={12.5} color={theme['m3-primary']} style={styles.sectionTitle} numberOfLines={1}>
                    {activeArtist
                      ? t('stats_artist_tracks_title', { singer: activeArtist, count: displayTracks.length })
                      : t('stats_top_tracks_title', { count: displayTracks.length })}
                  </Text>

                  {visibleTracks.length === 0
                    ? (
                        <View style={{ ...styles.emptyBox, backgroundColor: theme['m3-surface-container'] }}>
                          <Icon name="music_time" size={24} color={theme['m3-on-surface-variant']} />
                          <Text size={13} color={theme['m3-on-surface-variant']} style={styles.emptyText}>
                            {t('stats_empty_tip')}
                          </Text>
                        </View>
                      )
                    : (
                        <View style={{ ...styles.trackCard, backgroundColor: theme['m3-surface-container'] }}>
                          {visibleTracks.map((entry, idx) => (
                            <TouchableOpacity
                              key={entry.musicInfo.id}
                              activeOpacity={0.72}
                              onPress={() => { void handlePlayTop50(idx) }}
                              style={styles.trackRow}
                            >
                              <Text
                                size={12.5}
                                color={idx < 3 ? theme['m3-primary'] : theme['m3-on-surface-variant']}
                                style={styles.rankCol}
                              >
                                {idx + 1}
                              </Text>
                              <View style={styles.trackMeta}>
                                <Text size={13.5} numberOfLines={1} color={theme['m3-on-surface']} style={styles.trackName}>
                                  {entry.musicInfo.name}
                                </Text>
                                <Text size={11.5} numberOfLines={1} color={theme['m3-on-surface-variant']}>
                                  {entry.musicInfo.singer}
                                </Text>
                              </View>
                              <View style={{ ...styles.playCountPill, backgroundColor: theme['m3-surface-container-highest'] }}>
                                <Text size={11} color={theme['m3-primary']} style={styles.countText}>
                                  {entry.count > 0 ? `${entry.count}×` : formatStatsDuration(entry.seconds, t)}
                                </Text>
                              </View>
                            </TouchableOpacity>
                          ))}
                        </View>
                      )}
                </View>
              </>
            )
          : (
              <View>
                {snap.recentHistory.length === 0
                  ? (
                      <View style={{ ...styles.emptyBox, backgroundColor: theme['m3-surface-container'] }}>
                        <Icon name="music_time" size={24} color={theme['m3-on-surface-variant']} />
                        <Text size={13} color={theme['m3-on-surface-variant']} style={styles.emptyText}>
                          {t('stats_recent_empty')}
                        </Text>
                      </View>
                    )
                  : (
                      <View style={{ ...styles.trackCard, backgroundColor: theme['m3-surface-container'] }}>
                        {snap.recentHistory.map((item, idx) => (
                          <TouchableOpacity
                            key={`${item.musicInfo.id}_${item.playedAt}_${idx}`}
                            activeOpacity={0.72}
                            onPress={() => { void handlePlayRecent(idx) }}
                            style={styles.trackRow}
                          >
                            <Icon name="play-outline" size={14} color={theme['m3-primary']} />
                            <View style={styles.trackMeta}>
                              <Text size={13.5} numberOfLines={1} color={theme['m3-on-surface']} style={styles.trackName}>
                                {item.musicInfo.name}
                              </Text>
                              <Text size={11.5} numberOfLines={1} color={theme['m3-on-surface-variant']}>
                                {item.musicInfo.singer}
                              </Text>
                            </View>
                            <Text size={11} color={theme['m3-on-surface-variant']} numberOfLines={1}>
                              {formatPlayedAt(item.playedAt, t)}
                            </Text>
                          </TouchableOpacity>
                        ))}
                      </View>
                    )}
              </View>
            )}
      </ScrollView>

      {/* Bottom Action Bar */}
      <View style={{ ...styles.bottomBar, borderTopColor: theme['m3-outline-variant'] }}>
        <TouchableOpacity
          activeOpacity={0.78}
          onPress={() => { void handleSyncPlaylist() }}
          style={{ ...styles.tonalBtn, backgroundColor: theme['m3-secondary-container'] }}
        >
          <Icon name="add-music" size={14} color={theme['m3-on-secondary-container']} />
          <Text
            size={12.5}
            color={theme['m3-on-secondary-container']}
            style={{ ...styles.btnText, ...styles.tonalBtnText }}
            numberOfLines={1}
            ellipsizeMode="tail"
          >
            {activeArtist
              ? t('stats_sync_artist_playlist_btn', { singer: activeArtist })
              : t('stats_sync_playlist_btn')}
          </Text>
        </TouchableOpacity>

        <TouchableOpacity
          activeOpacity={0.78}
          onPress={() => { void handlePlayTop50(0) }}
          style={{ ...styles.primaryBtn, backgroundColor: theme['m3-primary'] }}
        >
          <Icon name="play" size={13} color={theme['m3-on-primary']} />
          <Text size={12.5} color={theme['m3-on-primary']} style={styles.btnText} numberOfLines={1}>
            {t('stats_play_top_btn')}
          </Text>
        </TouchableOpacity>

        <TouchableOpacity
          activeOpacity={0.78}
          accessibilityLabel={t('stats_poster_title')}
          onPress={() => {
            hapticLight()
            onOpenPoster(snap)
          }}
          style={{ ...styles.posterIconBtn, backgroundColor: theme['m3-surface-container-high'] }}
        >
          <Icon name="share" size={16} color={theme['m3-primary']} />
        </TouchableOpacity>
      </View>
    </View>
  )
})

export default forwardRef<ListeningStatsModalType, ListeningStatsModalProps>((props, ref) => {
  const [visible, setVisible] = useState(false)
  const [refreshKey, setRefreshKey] = useState(0)
  const popupRef = useRef<PopupType>(null)
  const posterRef = useRef<StatsPosterModalType>(null)
  const t = useI18n()

  const handleClose = useCallback(() => {
    popupRef.current?.setVisible(false)
  }, [])

  const handleOpenPoster = useCallback((snap: ReturnType<typeof useListeningStatsSnapshot>[0]) => {
    posterRef.current?.show(snap)
  }, [])

  useImperativeHandle(ref, () => ({
    show() {
      setRefreshKey(k => k + 1)
      if (visible) popupRef.current?.setVisible(true)
      else {
        setVisible(true)
        requestAnimationFrame(() => {
          popupRef.current?.setVisible(true)
        })
      }
    },
  }))

  const { onHide: propOnHide, ...restProps } = props
  const handleHide = useCallback(() => {
    setVisible(false)
    propOnHide?.()
  }, [propOnHide])

  return (
    <>
      {visible
        ? (
            <Popup ref={popupRef} title={t('stats_modal_title')} {...restProps} onHide={handleHide}>
              <StatsBody key={refreshKey} onClose={handleClose} onOpenPoster={handleOpenPoster} />
            </Popup>
          )
        : null}
      <StatsPosterModal ref={posterRef} />
    </>
  )
})

const styles = createStyle({
  wrapper: {
    maxHeight: 540,
    flexShrink: 1,
  },
  tabBarWrap: {
    paddingHorizontal: 16,
    paddingBottom: 10,
  },
  segmentedBar: {
    flexDirection: 'row',
    alignItems: 'center',
    borderRadius: M3Radius.full,
    borderWidth: 0.6,
    padding: 3,
    gap: 4,
  },
  segBtn: {
    flex: 1,
    paddingVertical: 6,
    paddingHorizontal: 10,
    borderRadius: M3Radius.full,
    alignItems: 'center',
    justifyContent: 'center',
  },
  scrollContent: {
    paddingHorizontal: 16,
    paddingBottom: 12,
  },
  heroRow: {
    flexDirection: 'row',
    gap: 10,
  },
  heroCard: {
    flex: 1,
    paddingVertical: 12,
    paddingHorizontal: 14,
    borderRadius: M3Radius.lg,
    gap: 4,
  },
  heroValue: {
    fontWeight: '800',
    fontVariant: ['tabular-nums'],
  },
  block: {
    marginTop: 14,
  },
  sectionHeaderRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    marginBottom: 8,
  },
  sectionTitleInline: {
    fontWeight: '700',
  },
  sectionTitle: {
    fontWeight: '700',
    marginBottom: 8,
  },
  rangeRow: {
    flexDirection: 'row',
    gap: 6,
  },
  rangeChip: {
    paddingHorizontal: 10,
    paddingVertical: 4,
    borderRadius: M3Radius.full,
  },
  rangeChipText: {
    fontWeight: '700',
  },
  chartCard: {
    borderRadius: M3Radius.lg,
    paddingHorizontal: 12,
    paddingVertical: 10,
    gap: 6,
  },
  chartBars: {
    flexDirection: 'row',
    alignItems: 'flex-end',
    height: 74,
  },
  chartCol: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'flex-end',
  },
  chartBarFill: {
    borderRadius: 4,
  },
  chartAxisRow: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
  },
  axisLabel7d: {
    flex: 1,
    textAlign: 'center',
  },
  periodCard: {
    borderRadius: M3Radius.lg,
    padding: 12,
    gap: 8,
  },
  periodRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
  },
  periodLabel: {
    width: 96,
  },
  periodTrack: {
    flex: 1,
    height: 7,
    borderRadius: M3Radius.full,
    overflow: 'hidden',
  },
  periodFill: {
    height: '100%',
    borderRadius: M3Radius.full,
  },
  periodVal: {
    width: 34,
    textAlign: 'right',
    fontVariant: ['tabular-nums'],
  },
  artistScroll: {
    flexGrow: 0,
    marginHorizontal: -16,
  },
  artistRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
    paddingHorizontal: 16,
  },
  artistChip: {
    flexShrink: 0,
    flexDirection: 'row',
    alignItems: 'center',
    gap: 6,
    paddingHorizontal: 12,
    paddingVertical: 7,
    borderRadius: M3Radius.full,
  },
  artistName: {
    fontWeight: '600',
  },
  emptyBox: {
    paddingVertical: 28,
    paddingHorizontal: 18,
    borderRadius: M3Radius.lg,
    alignItems: 'center',
    justifyContent: 'center',
    gap: 8,
  },
  emptyText: {
    textAlign: 'center',
    lineHeight: 19,
  },
  trackCard: {
    borderRadius: M3Radius.lg,
    paddingVertical: 6,
    paddingHorizontal: 8,
  },
  trackRow: {
    flexDirection: 'row',
    alignItems: 'center',
    paddingVertical: 8,
    paddingHorizontal: 4,
    gap: 8,
  },
  rankCol: {
    width: 24,
    textAlign: 'center',
    fontWeight: '800',
    fontVariant: ['tabular-nums'],
  },
  trackMeta: {
    flex: 1,
  },
  trackName: {
    fontWeight: '600',
  },
  playCountPill: {
    paddingHorizontal: 9,
    paddingVertical: 3,
    borderRadius: M3Radius.full,
  },
  countText: {
    fontWeight: '700',
    fontVariant: ['tabular-nums'],
  },
  bottomBar: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
    paddingHorizontal: 16,
    paddingTop: 10,
    paddingBottom: 10,
    borderTopWidth: 0.5,
  },
  tonalBtn: {
    flex: 1.5,
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    gap: 5,
    height: 42,
    paddingHorizontal: 10,
    borderRadius: M3Radius.full,
  },
  primaryBtn: {
    flex: 0.9,
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    gap: 5,
    height: 42,
    paddingHorizontal: 10,
    borderRadius: M3Radius.full,
  },
  posterIconBtn: {
    width: 42,
    height: 42,
    borderRadius: M3Radius.full,
    alignItems: 'center',
    justifyContent: 'center',
  },
  btnText: {
    fontWeight: '700',
  },
  tonalBtnText: {
    flexShrink: 1,
  },
})
