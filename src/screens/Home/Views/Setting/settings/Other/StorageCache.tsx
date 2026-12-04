import { memo, useCallback, useEffect, useState } from 'react'
import { TouchableOpacity, View } from 'react-native'

import SubTitle from '../../components/SubTitle'
import Button from '../../components/Button'
import Text from '@/components/common/Text'
import { updateSetting } from '@/core/common'
import { useI18n } from '@/lang'
import { clearCache, getCacheSize } from '@/plugins/player/utils'
import { useSettingValue } from '@/store/setting/hook'
import { useTheme } from '@/store/theme/hook'
import { M3Radius } from '@/theme/m3'
import { sizeFormate } from '@/utils'
import { clearLyric, clearMusicUrl, clearOtherSource, getMetaCache } from '@/utils/data'
import { hapticTick } from '@/utils/haptics'
import { clearAppCache, getAppCacheSize } from '@/utils/nativeModules/cache'
import {
  confirmDialog,
  createStyle,
  resetIgnoringBatteryOptimizationCheck,
  resetNotificationPermissionCheck,
  toast,
} from '@/utils/tools'

const CACHE_LIMIT_OPTIONS = [
  { id: '0', label: 'Off' },
  { id: '512', label: '512M' },
  { id: '1024', label: '1G' },
  { id: '2048', label: '2G' },
  { id: '4096', label: '4G' },
] as const

interface CacheState {
  size: string | null
  metaCount: number
  otherSourceKeys: string[]
  lyricKeys: string[]
}

export default memo(() => {
  const t = useI18n()
  const theme = useTheme()
  const rawCacheSize = useSettingValue('player.cacheSize')
  const activeLimit = rawCacheSize === '' ? '0' : rawCacheSize
  const [cleaning, setCleaning] = useState(false)
  const [cacheState, setCacheState] = useState<CacheState>({
    size: null,
    metaCount: 0,
    otherSourceKeys: [],
    lyricKeys: [],
  })

  const refreshCacheStats = useCallback(() => {
    void Promise.all([getAppCacheSize(), getCacheSize(), getMetaCache()]).then(
      ([appBytes, playerBytes, metaInfo]) => {
        setCacheState({
          size: sizeFormate(appBytes + playerBytes),
          metaCount: metaInfo.otherSourceKeys.length + metaInfo.lyricKeys.length,
          otherSourceKeys: metaInfo.otherSourceKeys,
          lyricKeys: metaInfo.lyricKeys,
        })
      },
    )
  }, [])

  useEffect(() => {
    refreshCacheStats()
  }, [refreshCacheStats])

  const handleSelectLimit = useCallback((value: string) => {
    if (activeLimit == value) return
    hapticTick()
    updateSetting({ 'player.cacheSize': value })
    toast(t('setting_play_cache_size_save_tip'))
  }, [activeLimit, t])

  const handleCleanAll = useCallback(() => {
    if (cacheState.size == null) return
    void confirmDialog({
      message: t('confirm_tip'),
      confirmButtonText: t('list_remove_tip_button'),
    }).then((confirm) => {
      if (!confirm) return
      setCleaning(true)
      const tasks: Array<Promise<unknown>> = [
        clearAppCache(),
        clearCache(),
        clearMusicUrl(),
        resetNotificationPermissionCheck(),
        resetIgnoringBatteryOptimizationCheck(),
      ]
      if (cacheState.otherSourceKeys.length) {
        tasks.push(clearOtherSource(cacheState.otherSourceKeys))
      }
      if (cacheState.lyricKeys.length) {
        tasks.push(clearLyric(cacheState.lyricKeys))
      }
      void Promise.all(tasks).then(() => {
        toast(t('setting_other_cache_clear_success_tip'))
      }).finally(() => {
        refreshCacheStats()
        setCleaning(false)
      })
    })
  }, [cacheState.lyricKeys, cacheState.otherSourceKeys, cacheState.size, refreshCacheStats, t])

  return (
    <>
      <SubTitle title={t('setting_storage_cache_limit')}>
        <View
          style={{
            ...styles.segmented,
            backgroundColor: theme['m3-surface-container-low'],
            borderColor: theme['m3-outline-variant'],
          }}
        >
          {CACHE_LIMIT_OPTIONS.map((opt) => {
            const active = activeLimit == opt.id
            const label = opt.id === '0' ? t('setting_storage_cache_off') : opt.label
            return (
              <TouchableOpacity
                key={opt.id}
                activeOpacity={0.75}
                style={{
                  ...styles.segBtn,
                  backgroundColor: active ? theme['m3-secondary-container'] : 'transparent',
                }}
                onPress={() => { handleSelectLimit(opt.id) }}
              >
                <Text
                  size={12.5}
                  style={{ fontWeight: active ? '700' : '500' }}
                  color={active ? theme['m3-on-secondary-container'] : theme['m3-on-surface-variant']}
                >
                  {label}
                </Text>
              </TouchableOpacity>
            )
          })}
        </View>
      </SubTitle>

      <SubTitle title={t('setting_storage_cache_clear_all')}>
        <View style={styles.summary}>
          <Text>
            {cacheState.size == null
              ? t('setting_other_cache_getting')
              : t('setting_storage_cache_summary', { size: cacheState.size, metaCount: cacheState.metaCount })}
          </Text>
        </View>
        <View style={styles.clearBtn}>
          <Button disabled={cleaning || cacheState.size == null} onPress={handleCleanAll}>
            {t('setting_storage_cache_clear_all')}
          </Button>
        </View>
      </SubTitle>
    </>
  )
})

const styles = createStyle({
  segmented: {
    flexDirection: 'row',
    alignItems: 'center',
    borderRadius: M3Radius.full,
    borderWidth: 0.6,
    padding: 3,
    gap: 4,
    maxWidth: 360,
  },
  segBtn: {
    flex: 1,
    paddingVertical: 6,
    paddingHorizontal: 8,
    borderRadius: M3Radius.full,
    alignItems: 'center',
    justifyContent: 'center',
  },
  summary: {
    marginBottom: 8,
  },
  clearBtn: {
    flexDirection: 'row',
  },
})
