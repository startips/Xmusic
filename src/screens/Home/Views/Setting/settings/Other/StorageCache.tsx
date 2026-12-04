import { memo, useCallback, useEffect, useRef, useState } from 'react'
import { Keyboard, View } from 'react-native'

import SubTitle from '../../components/SubTitle'
import Button from '../../components/Button'
import Input, { type InputType } from '@/components/common/Input'
import Text from '@/components/common/Text'
import { updateSetting } from '@/core/common'
import { useI18n } from '@/lang'
import { clearCache, getCacheSize } from '@/plugins/player/utils'
import { useSettingValue } from '@/store/setting/hook'
import { useTheme } from '@/store/theme/hook'
import { M3Radius } from '@/theme/m3'
import { sizeFormate } from '@/utils'
import { clearLyric, clearMusicUrl, clearOtherSource, getMetaCache } from '@/utils/data'
import { clearAppCache, getAppCacheSize } from '@/utils/nativeModules/cache'
import {
  confirmDialog,
  createStyle,
  resetIgnoringBatteryOptimizationCheck,
  resetNotificationPermissionCheck,
  toast,
} from '@/utils/tools'

const MAX_CACHE_GB = 64

const mbToGbInt = (raw: string): number => {
  const mb = Number.parseInt(raw, 10)
  if (!Number.isFinite(mb) || mb <= 0) return 0
  return Math.min(MAX_CACHE_GB, Math.max(1, Math.round(mb / 1024)))
}

interface CacheState {
  size: string | null
  otherSourceKeys: string[]
  lyricKeys: string[]
}

export default memo(() => {
  const t = useI18n()
  const theme = useTheme()
  const rawCacheSize = useSettingValue('player.cacheSize')
  const storedGb = String(mbToGbInt(rawCacheSize))
  const [gbInput, setGbInput] = useState(storedGb)
  const gbInputRef = useRef(storedGb)
  const storedGbRef = useRef(storedGb)
  storedGbRef.current = storedGb
  const rawCacheSizeRef = useRef(rawCacheSize)
  rawCacheSizeRef.current = rawCacheSize
  const inputRef = useRef<InputType>(null)
  const [cleaning, setCleaning] = useState(false)
  const [cacheState, setCacheState] = useState<CacheState>({
    size: null,
    otherSourceKeys: [],
    lyricKeys: [],
  })

  useEffect(() => {
    setGbInput(storedGb)
    gbInputRef.current = storedGb
  }, [storedGb])

  const refreshCacheStats = useCallback(() => {
    void Promise.all([getAppCacheSize(), getCacheSize(), getMetaCache()]).then(
      ([appBytes, playerBytes, metaInfo]) => {
        setCacheState({
          size: sizeFormate(appBytes + playerBytes),
          otherSourceKeys: metaInfo.otherSourceKeys,
          lyricKeys: metaInfo.lyricKeys,
        })
      },
    )
  }, [])

  useEffect(() => {
    refreshCacheStats()
  }, [refreshCacheStats])

  const commitGbValue = useCallback(() => {
    const trimmed = gbInputRef.current.trim()
    if (!trimmed) {
      setGbInput(storedGbRef.current)
      gbInputRef.current = storedGbRef.current
      return
    }
    const parsed = Number.parseInt(trimmed, 10)
    if (!Number.isFinite(parsed) || parsed < 0) {
      setGbInput(storedGbRef.current)
      gbInputRef.current = storedGbRef.current
      return
    }
    const clampedGb = Math.min(MAX_CACHE_GB, Math.max(0, parsed))
    const canonicalGb = String(clampedGb)
    setGbInput(canonicalGb)
    gbInputRef.current = canonicalGb

    const nextMb = String(clampedGb * 1024)
    if (nextMb === rawCacheSizeRef.current) return
    updateSetting({ 'player.cacheSize': nextMb })
    toast(t('setting_play_cache_size_save_tip'))
  }, [t])

  useEffect(() => {
    const sub = Keyboard.addListener('keyboardDidHide', () => {
      if (!inputRef.current?.isFocused()) return
      inputRef.current.blur()
      commitGbValue()
    })
    return () => {
      sub.remove()
    }
  }, [commitGbValue])

  const handleChangeText = useCallback((val: string) => {
    const digitsOnly = val.replace(/[^0-9]/g, '')
    setGbInput(digitsOnly)
    gbInputRef.current = digitsOnly
  }, [])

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
            ...styles.inputBox,
            backgroundColor: theme['m3-surface-container-high'],
            borderColor: theme['m3-outline-variant'],
          }}
        >
          <Input
            ref={inputRef}
            value={gbInput}
            onChangeText={handleChangeText}
            onBlur={commitGbValue}
            onSubmitEditing={commitGbValue}
            keyboardType="number-pad"
            maxLength={2}
            placeholder="1"
            style={styles.input}
          />
          <Text size={13} style={styles.unitText} color={theme['m3-on-surface-variant']}>
            GB
          </Text>
        </View>
      </SubTitle>

      <SubTitle title={t('setting_storage_cache_clear_all')}>
        <View style={styles.summary}>
          <Text>
            {cacheState.size == null
              ? t('setting_other_cache_getting')
              : t('setting_storage_cache_summary', { size: cacheState.size })}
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
  inputBox: {
    flexDirection: 'row',
    alignItems: 'center',
    maxWidth: 180,
    height: 42,
    borderRadius: M3Radius.md,
    borderWidth: 0.8,
    paddingHorizontal: 10,
  },
  input: {
    flexGrow: 1,
    flexShrink: 1,
    paddingVertical: 0,
    paddingHorizontal: 2,
    height: 36,
  },
  unitText: {
    fontWeight: '600',
    marginLeft: 6,
  },
  summary: {
    marginBottom: 8,
  },
  clearBtn: {
    flexDirection: 'row',
  },
})
