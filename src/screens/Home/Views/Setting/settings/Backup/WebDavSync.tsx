import { memo, useCallback, useEffect, useRef, useState } from 'react'
import { ScrollView, TouchableOpacity, View } from 'react-native'

import Button from '../../components/Button'
import CheckBoxItem from '../../components/CheckBoxItem'
import InputItem from '../../components/InputItem'
import SubTitle from '../../components/SubTitle'
import Popup, { type PopupType } from '@/components/common/Popup'
import Text from '@/components/common/Text'
import {
  DEFAULT_WEBDAV_CONFIG,
  listWebDavSnapshots,
  loadWebDavConfig,
  restoreWebDavSnapshot,
  saveWebDavConfig,
  testWebDavConnection,
  uploadWebDavBackup,
  type WebDavConfig,
  type WebDavSnapshot,
} from '@/core/webdav'
import { useI18n } from '@/lang'
import { useTheme } from '@/store/theme/hook'
import { M3Radius } from '@/theme/m3'
import { sizeFormate } from '@/utils'
import { confirmDialog, createStyle, toast } from '@/utils/tools'

const formatLastBackupTime = (ts: number): string => {
  if (!ts) return ''
  const d = new Date(ts)
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

export default memo(() => {
  const t = useI18n()
  const theme = useTheme()
  const popupRef = useRef<PopupType>(null)
  const [config, setConfig] = useState<WebDavConfig>(DEFAULT_WEBDAV_CONFIG)
  const [busy, setBusy] = useState(false)
  const [popupVisible, setPopupVisible] = useState(false)
  const [snapshots, setSnapshots] = useState<WebDavSnapshot[]>([])

  useEffect(() => {
    void loadWebDavConfig().then(setConfig)
  }, [])

  const updateField = useCallback(<K extends keyof WebDavConfig>(key: K, val: WebDavConfig[K]) => {
    setConfig((prev) => {
      const next = { ...prev, [key]: val }
      void saveWebDavConfig(next)
      return next
    })
  }, [])

  const ensureValidUrl = useCallback((): boolean => {
    if (!/^https?:\/\//i.test(config.url.trim())) {
      toast(t('setting_webdav_url_invalid'))
      return false
    }
    return true
  }, [config.url, t])

  const handleTest = useCallback(async() => {
    if (busy || !ensureValidUrl()) return
    setBusy(true)
    try {
      await testWebDavConnection(config)
      toast(t('setting_webdav_test_ok'))
    } catch (err: any) {
      toast(t('setting_webdav_action_fail', { msg: err?.message ?? String(err) }), 'long')
    } finally {
      setBusy(false)
    }
  }, [busy, config, ensureValidUrl, t])

  const handleBackupNow = useCallback(async() => {
    if (busy || !ensureValidUrl()) return
    setBusy(true)
    try {
      const { lastBackupAt } = await uploadWebDavBackup(config)
      setConfig(prev => ({ ...prev, lastBackupAt }))
      toast(t('setting_webdav_backup_ok'))
    } catch (err: any) {
      toast(t('setting_webdav_action_fail', { msg: err?.message ?? String(err) }), 'long')
    } finally {
      setBusy(false)
    }
  }, [busy, config, ensureValidUrl, t])

  const handleOpenRestore = useCallback(async() => {
    if (busy || !ensureValidUrl()) return
    setBusy(true)
    try {
      const list = await listWebDavSnapshots(config)
      if (!list.length) {
        toast(t('setting_webdav_empty_snapshots'))
        return
      }
      setSnapshots(list)
      if (popupVisible) {
        popupRef.current?.setVisible(true)
      } else {
        setPopupVisible(true)
        requestAnimationFrame(() => {
          popupRef.current?.setVisible(true)
        })
      }
    } catch (err: any) {
      toast(t('setting_webdav_action_fail', { msg: err?.message ?? String(err) }), 'long')
    } finally {
      setBusy(false)
    }
  }, [busy, config, ensureValidUrl, popupVisible, t])

  const handleRestoreSnapshot = useCallback((snap: WebDavSnapshot) => {
    void confirmDialog({
      message: t('setting_webdav_restore_confirm', { name: snap.name }),
      cancelButtonText: t('dialog_cancel'),
      confirmButtonText: t('confirm_button_text'),
      bgClose: false,
    }).then(async(confirmed) => {
      if (!confirmed) return
      setBusy(true)
      try {
        await restoreWebDavSnapshot(config, snap.name)
        popupRef.current?.setVisible(false)
        toast(t('setting_webdav_restore_ok'))
      } catch (err: any) {
        toast(t('setting_webdav_action_fail', { msg: err?.message ?? String(err) }), 'long')
      } finally {
        setBusy(false)
      }
    })
  }, [config, t])

  const lastBackupText = config.lastBackupAt > 0
    ? t('setting_webdav_last_backup', { time: formatLastBackupTime(config.lastBackupAt) })
    : t('setting_webdav_never_backed_up')

  return (
    <>
      <SubTitle title={t('setting_webdav_title')}>
        <View style={styles.inputsWrap}>
          <InputItem
            label={t('setting_webdav_url')}
            value={config.url}
            placeholder="https://dav.jianguoyun.com/dav/"
            autoCapitalize="none"
            keyboardType="url"
            onChanged={(val, cb) => {
              const trimmed = val.trim()
              cb(trimmed)
              updateField('url', trimmed)
            }}
          />
          <InputItem
            label={t('setting_webdav_username')}
            value={config.username}
            placeholder={t('setting_webdav_username_tip')}
            autoCapitalize="none"
            onChanged={(val, cb) => {
              const trimmed = val.trim()
              cb(trimmed)
              updateField('username', trimmed)
            }}
          />
          <InputItem
            label={t('setting_webdav_password')}
            value={config.password}
            placeholder={t('setting_webdav_password_tip')}
            secureTextEntry
            autoCapitalize="none"
            onChanged={(val, cb) => {
              cb(val)
              updateField('password', val)
            }}
          />
          <InputItem
            label={t('setting_webdav_dir')}
            value={config.remoteDir}
            placeholder="/Xmusic"
            autoCapitalize="none"
            onChanged={(val, cb) => {
              const trimmed = val.trim() || '/Xmusic'
              cb(trimmed)
              updateField('remoteDir', trimmed)
            }}
          />
        </View>

        <CheckBoxItem
          check={config.autoBackup}
          label={t('setting_webdav_auto')}
          onChange={(val) => { updateField('autoBackup', val) }}
        />

        <Text size={12} color={theme['m3-on-surface-variant']} style={styles.statusText}>
          {lastBackupText}
        </Text>

        <View style={styles.btnRow}>
          <Button disabled={busy} onPress={() => { void handleTest() }}>{t('setting_webdav_test_btn')}</Button>
          <Button disabled={busy} onPress={() => { void handleBackupNow() }}>{t('setting_webdav_backup_btn')}</Button>
          <Button disabled={busy} onPress={() => { void handleOpenRestore() }}>{t('setting_webdav_restore_btn')}</Button>
        </View>
      </SubTitle>

      {popupVisible
        ? (
            <Popup ref={popupRef} title={t('setting_webdav_snapshots_title')}>
              <ScrollView style={styles.snapScroll} contentContainerStyle={styles.snapList}>
                {snapshots.map(item => (
                  <TouchableOpacity
                    key={item.name}
                    disabled={busy}
                    activeOpacity={0.75}
                    onPress={() => { handleRestoreSnapshot(item) }}
                    style={{
                      ...styles.snapRow,
                      backgroundColor: theme['m3-surface-container'],
                    }}
                  >
                    <View style={styles.snapMeta}>
                      <Text size={13.5} numberOfLines={1} color={theme['m3-on-surface']} style={styles.snapName}>
                        {item.name}
                      </Text>
                      <Text size={11.5} color={theme['m3-on-surface-variant']}>
                        {item.lastModifiedMs > 0 ? formatLastBackupTime(item.lastModifiedMs) : item.lastModified} · {sizeFormate(item.size)}
                      </Text>
                    </View>
                    <Text size={12.5} color={theme['m3-primary']} style={styles.restoreLabel}>
                      {t('setting_webdav_restore_item')}
                    </Text>
                  </TouchableOpacity>
                ))}
              </ScrollView>
            </Popup>
          )
        : null}
    </>
  )
})

const styles = createStyle({
  inputsWrap: {
    marginHorizontal: -25,
  },
  statusText: {
    marginBottom: 10,
  },
  btnRow: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: 8,
  },
  snapScroll: {
    maxHeight: 360,
  },
  snapList: {
    paddingHorizontal: 16,
    paddingBottom: 16,
    gap: 8,
  },
  snapRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingHorizontal: 14,
    paddingVertical: 12,
    borderRadius: M3Radius.lg,
    gap: 10,
  },
  snapMeta: {
    flex: 1,
    gap: 3,
  },
  snapName: {
    fontWeight: '600',
  },
  restoreLabel: {
    fontWeight: '700',
  },
})
