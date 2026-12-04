import { forwardRef, memo, useCallback, useEffect, useImperativeHandle, useRef, useState } from 'react'
import { ScrollView, TouchableOpacity, View } from 'react-native'

import ConfirmAlert, { type ConfirmAlertType } from '@/components/common/ConfirmAlert'
import { Icon } from '@/components/common/Icon'
import Input, { type InputType } from '@/components/common/Input'
import Popup, { type PopupProps, type PopupType } from '@/components/common/Popup'
import { ExpressiveButton } from '@/components/common/m3e/ExpressiveButton'
import ExpressiveSwitch from '@/components/common/m3e/ExpressiveSwitch'
import Slider from '@/components/common/Slider'
import Text from '@/components/common/Text'
import {
  EQ_PRESET_LEVELS,
  EQ_PRESET_LIST,
  deleteCustomEqProfile,
  getEqPresetDisplayName,
  parseEqBands,
  saveCustomEqProfile,
  serializeEqBands,
  useEqStore,
  type BuiltinEqPresetId,
  type SavedEqProfile,
} from '@/core/audioEffects'
import { updateSetting } from '@/core/common'
import { useI18n } from '@/lang'
import { useSettingValue } from '@/store/setting/hook'
import { useTheme } from '@/store/theme/hook'
import { M3Radius, withAlpha } from '@/theme/m3'
import { hapticTick } from '@/utils/haptics'
import { getNativeEffectInfo, syncNativeAudioSession, type EqBandInfo } from '@/utils/nativeModules/audioEffect'
import { createStyle, toast } from '@/utils/tools'

export interface EqualizerModalType {
  show: () => void
}

export interface EqualizerModalProps extends Omit<PopupProps, 'children'> {}

const formatFreq = (hz: number): string => {
  if (hz >= 1000) {
    const khz = hz / 1000
    return `${Number.isInteger(khz) ? khz : khz.toFixed(1)}kHz`
  }
  return `${hz}Hz`
}

const formatDb = (mb: number): string => {
  const db = mb / 100
  return `${db > 0 ? '+' : ''}${db.toFixed(1)} dB`
}

const BandRow = memo(({
  freqHz,
  valueMb,
  minMb,
  maxMb,
  disabled,
  onCommit,
}: {
  freqHz: number
  valueMb: number
  minMb: number
  maxMb: number
  disabled: boolean
  onCommit: (nextMb: number) => void
}) => {
  const theme = useTheme()
  const [slidingVal, setSlidingVal] = useState(valueMb)
  const [isSliding, setSliding] = useState(false)

  useEffect(() => {
    if (!isSliding) setSlidingVal(valueMb)
  }, [isSliding, valueMb])

  const shown = isSliding ? slidingVal : valueMb

  return (
    <View style={{ ...styles.bandRow, opacity: disabled ? 0.45 : 1 }}>
      <View style={styles.bandLabelCol}>
        <Text size={13} color={theme['m3-on-surface']} style={styles.freqText}>
          {formatFreq(freqHz)}
        </Text>
        <Text size={11.5} color={theme['m3-primary']} style={styles.dbText}>
          {formatDb(shown)}
        </Text>
      </View>
      <Slider
        disabled={disabled}
        minimumValue={minMb}
        maximumValue={maxMb}
        step={50}
        value={valueMb}
        onSlidingStart={() => { setSliding(true) }}
        onValueChange={setSlidingVal}
        onSlidingComplete={(val) => {
          setSliding(false)
          onCommit(Math.round(val))
        }}
      />
    </View>
  )
})

const EqualizerBody = () => {
  const t = useI18n()
  const theme = useTheme()
  const eqEnabled = useSettingValue('player.eqEnabled')
  const eqPreset = useSettingValue('player.eqPreset')
  const eqBandsRaw = useSettingValue('player.eqBands')
  const bassBoost = useSettingValue('player.bassBoost')
  const loudnessGain = useSettingValue('player.loudnessGain')
  const volumeNorm = useSettingValue('player.volumeNorm')
  const eqAutoDevice = useSettingValue('player.eqAutoDevice')
  const { customProfiles, currentDevice } = useEqStore()

  const pickerPopupRef = useRef<PopupType>(null)
  const [pickerVisible, setPickerVisible] = useState(false)
  const saveAlertRef = useRef<ConfirmAlertType>(null)
  const saveInputRef = useRef<InputType>(null)
  const [saveVisible, setSaveVisible] = useState(false)
  const [saveName, setSaveName] = useState('')

  const [bandDefs, setBandDefs] = useState<EqBandInfo[]>([
    { index: 0, centerFreqHz: 60, level: 0 },
    { index: 1, centerFreqHz: 230, level: 0 },
    { index: 2, centerFreqHz: 910, level: 0 },
    { index: 3, centerFreqHz: 3600, level: 0 },
    { index: 4, centerFreqHz: 14000, level: 0 },
  ])
  const [range, setRange] = useState({ min: -1500, max: 1500 })
  const [bassSlider, setBassSlider] = useState(bassBoost)
  const [bassSliding, setBassSliding] = useState(false)
  const [loudSlider, setLoudSlider] = useState(loudnessGain)
  const [loudSliding, setLoudSliding] = useState(false)

  useEffect(() => {
    if (!bassSliding) setBassSlider(bassBoost)
  }, [bassBoost, bassSliding])

  useEffect(() => {
    if (!loudSliding) setLoudSlider(loudnessGain)
  }, [loudSliding, loudnessGain])

  useEffect(() => {
    void syncNativeAudioSession().then(async() => getNativeEffectInfo()).then((info) => {
      if (info.bands.length) setBandDefs(info.bands)
      setRange({ min: info.minLevel, max: info.maxLevel })
    })
  }, [])

  const levels = parseEqBands(eqBandsRaw, bandDefs.length)
  const activePresetLabel = getEqPresetDisplayName(eqPreset, customProfiles, t)

  const handleToggleEnable = (nextEnabled: boolean) => {
    updateSetting({ 'player.eqEnabled': nextEnabled })
  }

  const handleSelectBuiltinPreset = (preset: BuiltinEqPresetId) => {
    hapticTick()
    const base = EQ_PRESET_LEVELS[preset]
    const mapped = bandDefs.map((_, idx) => base[Math.min(idx, base.length - 1)] ?? 0)
    updateSetting({
      'player.eqEnabled': true,
      'player.eqPreset': preset,
      'player.eqBands': serializeEqBands(mapped),
    })
    pickerPopupRef.current?.setVisible(false)
  }

  const handleSelectCustomProfile = (profile: SavedEqProfile) => {
    hapticTick()
    updateSetting({
      'player.eqEnabled': true,
      'player.eqPreset': profile.id,
      'player.eqBands': profile.bands,
      'player.bassBoost': profile.bassBoost,
      'player.loudnessGain': profile.loudnessGain,
    })
    pickerPopupRef.current?.setVisible(false)
  }

  const handleDeleteCustomProfile = (profile: SavedEqProfile) => {
    hapticTick()
    deleteCustomEqProfile(profile.id)
    toast(t('eq_deleted_toast'))
  }

  const handleOpenPicker = () => {
    hapticTick()
    setPickerVisible(true)
    requestAnimationFrame(() => {
      pickerPopupRef.current?.setVisible(true)
    })
  }

  const handleOpenSaveDialog = () => {
    hapticTick()
    const activeCustom = customProfiles.find(p => p.id == eqPreset)
    setSaveName(activeCustom ? activeCustom.name : '')
    setSaveVisible(true)
    requestAnimationFrame(() => {
      saveAlertRef.current?.setVisible(true)
    })
  }

  const handleConfirmSave = () => {
    const trimmed = saveName.trim()
    if (!trimmed) {
      toast(t('eq_save_empty_tip'))
      return
    }
    const saved = saveCustomEqProfile(trimmed, {
      bands: eqBandsRaw,
      bassBoost,
      loudnessGain,
    })
    updateSetting({
      'player.eqEnabled': true,
      'player.eqPreset': saved.id,
    })
    saveAlertRef.current?.setVisible(false)
    toast(t('eq_saved_toast'))
  }

  const handleBandCommit = useCallback((idx: number, nextMb: number) => {
    hapticTick()
    const current = parseEqBands(eqBandsRaw, bandDefs.length)
    current[idx] = nextMb
    updateSetting({
      'player.eqEnabled': true,
      'player.eqPreset': 'custom',
      'player.eqBands': serializeEqBands(current),
    })
  }, [bandDefs.length, eqBandsRaw])

  return (
    <>
      <ScrollView showsVerticalScrollIndicator={false} style={styles.scroll}>
      <View style={styles.container} onStartShouldSetResponder={() => true}>
        <View
          style={{
            ...styles.masterRow,
            backgroundColor: eqEnabled
              ? withAlpha(theme['m3-primary-container'], 0.65)
              : theme['m3-surface-container-high'],
          }}
        >
          <View style={styles.masterInfo}>
            <View style={styles.masterHeaderRow}>
              <Text size={14.5} color={theme['m3-on-surface']} style={styles.masterTitle}>
                {t('eq_enable_label')}
              </Text>
              <View
                style={{
                  ...styles.deviceBadge,
                  backgroundColor: eqEnabled
                    ? withAlpha(theme['m3-primary'], 0.14)
                    : theme['m3-surface-container'],
                }}
              >
                <Text size={11} color={eqEnabled ? theme['m3-primary'] : theme['m3-on-surface-variant']} style={styles.deviceBadgeText}>
                  {t(`eq_device_${currentDevice}`)}
                </Text>
              </View>
            </View>
            <Text size={12} color={theme['m3-on-surface-variant']}>
              {t('eq_enable_desc')}
            </Text>
          </View>
          <ExpressiveSwitch value={eqEnabled} onValueChange={handleToggleEnable} />
        </View>

        <Text size={13} color={theme['m3-on-surface-variant']} style={styles.sectionTitle}>
          {t('eq_presets')}
        </Text>
        <View style={styles.schemeBar}>
          <TouchableOpacity
            activeOpacity={0.75}
            onPress={handleOpenPicker}
            style={{
              ...styles.schemeDropdown,
              backgroundColor: theme['m3-surface-container'],
              borderColor: eqEnabled ? theme['m3-primary'] : theme['m3-outline-variant'],
            }}
          >
            <Text size={13.5} color={theme['m3-on-surface']} style={styles.schemeDropdownText} numberOfLines={1}>
              {activePresetLabel}
            </Text>
            <Text size={13} color={theme['m3-on-surface-variant']}>▾</Text>
          </TouchableOpacity>
          <ExpressiveButton
            size="sm"
            variant="tonal"
            leftRadius={12}
            rightRadius={12}
            pressRadius={8}
            textSize={13}
            onPress={handleOpenSaveDialog}
            style={styles.saveBtn}
          >
            {t('eq_save_btn')}
          </ExpressiveButton>
        </View>

        <Text size={13} color={theme['m3-on-surface-variant']} style={styles.sectionTitle}>
          {t('eq_bands_title')}
        </Text>
        <View style={{ ...styles.card, backgroundColor: theme['m3-surface-container'] }}>
          {bandDefs.map((b, idx) => (
            <BandRow
              key={b.index}
              freqHz={b.centerFreqHz}
              valueMb={levels[idx] ?? 0}
              minMb={range.min}
              maxMb={range.max}
              disabled={!eqEnabled}
              onCommit={(val) => { handleBandCommit(idx, val) }}
            />
          ))}
        </View>

        <Text size={13} color={theme['m3-on-surface-variant']} style={styles.sectionTitle}>
          {t('eq_enhance_title')}
        </Text>
        <View style={{ ...styles.card, backgroundColor: theme['m3-surface-container'], opacity: eqEnabled ? 1 : 0.45 }}>
          <View style={styles.bandRow}>
            <View style={styles.bandLabelCol}>
              <Text size={13} color={theme['m3-on-surface']} style={styles.freqText}>
                {t('eq_bass_boost')}
              </Text>
              <Text size={11.5} color={theme['m3-primary']} style={styles.dbText}>
                {Math.round((bassSliding ? bassSlider : bassBoost) / 10)}%
              </Text>
            </View>
            <Slider
              disabled={!eqEnabled}
              minimumValue={0}
              maximumValue={1000}
              step={25}
              value={bassBoost}
              onSlidingStart={() => { setBassSliding(true) }}
              onValueChange={setBassSlider}
              onSlidingComplete={(val) => {
                setBassSliding(false)
                hapticTick()
                const isCustom = customProfiles.some(p => p.id == eqPreset)
                updateSetting({
                  'player.bassBoost': Math.round(val),
                  ...(isCustom ? { 'player.eqPreset': 'custom' } : null),
                })
              }}
            />
          </View>

          <View style={styles.bandRow}>
            <View style={styles.bandLabelCol}>
              <Text size={13} color={theme['m3-on-surface']} style={styles.freqText}>
                {t('eq_loudness_gain')}
              </Text>
              <Text size={11.5} color={theme['m3-primary']} style={styles.dbText}>
                +{((loudSliding ? loudSlider : loudnessGain) / 100).toFixed(1)} dB
              </Text>
            </View>
            <Slider
              disabled={!eqEnabled}
              minimumValue={0}
              maximumValue={1000}
              step={50}
              value={loudnessGain}
              onSlidingStart={() => { setLoudSliding(true) }}
              onValueChange={setLoudSlider}
              onSlidingComplete={(val) => {
                setLoudSliding(false)
                hapticTick()
                const isCustom = customProfiles.some(p => p.id == eqPreset)
                updateSetting({
                  'player.loudnessGain': Math.round(val),
                  ...(isCustom ? { 'player.eqPreset': 'custom' } : null),
                })
              }}
            />
          </View>
        </View>

        <View style={{ ...styles.card, ...styles.optionCard, backgroundColor: theme['m3-surface-container'] }}>
          <View style={styles.optionRow}>
            <View style={styles.optionInfo}>
              <Text size={13.5} color={theme['m3-on-surface']} style={styles.optionTitle}>
                {t('eq_volume_norm_label')}
              </Text>
              <Text size={11.5} color={theme['m3-on-surface-variant']}>
                {t('eq_volume_norm_desc')}
              </Text>
            </View>
            <ExpressiveSwitch
              value={volumeNorm}
              onValueChange={(val) => {
                hapticTick()
                updateSetting({ 'player.volumeNorm': val })
              }}
            />
          </View>

          <View style={{ ...styles.optionDivider, backgroundColor: theme['m3-outline-variant'] }} />

          <View style={styles.optionRow}>
            <View style={styles.optionInfo}>
              <Text size={13.5} color={theme['m3-on-surface']} style={styles.optionTitle}>
                {t('eq_auto_device_label')}
              </Text>
              <Text size={11.5} color={theme['m3-on-surface-variant']}>
                {t('eq_auto_device_desc')}
              </Text>
            </View>
            <ExpressiveSwitch
              value={eqAutoDevice}
              onValueChange={(val) => {
                hapticTick()
                updateSetting({ 'player.eqAutoDevice': val })
              }}
            />
          </View>
        </View>
      </View>
      </ScrollView>

      {pickerVisible && (
        <Popup
          ref={pickerPopupRef}
          title={t('eq_picker_title')}
          onHide={() => { setPickerVisible(false) }}
        >
          <ScrollView showsVerticalScrollIndicator={false} style={styles.pickerScroll}>
            <View style={styles.pickerContainer} onStartShouldSetResponder={() => true}>
              {customProfiles.length > 0 && (
                <>
                  <Text size={12.5} color={theme['m3-on-surface-variant']} style={styles.pickerSectionTitle}>
                    {t('eq_picker_custom_section')}
                  </Text>
                  <View style={{ ...styles.pickerGroupCard, backgroundColor: theme['m3-surface-container'] }}>
                    {customProfiles.map((profile, idx) => {
                      const active = eqPreset == profile.id
                      return (
                        <View
                          key={profile.id}
                          style={{
                            ...styles.pickerRow,
                            ...(idx > 0
                              ? { borderTopWidth: 0.5, borderTopColor: withAlpha(theme['m3-outline-variant'], 0.6) }
                              : null),
                          }}
                        >
                          <TouchableOpacity
                            activeOpacity={0.75}
                            style={styles.pickerRowMain}
                            onPress={() => { handleSelectCustomProfile(profile) }}
                          >
                            <Text
                              size={14}
                              color={active ? theme['m3-primary'] : theme['m3-on-surface']}
                              style={{ fontWeight: active ? '700' : '500' }}
                              numberOfLines={1}
                            >
                              {profile.name}
                            </Text>
                          </TouchableOpacity>
                          <TouchableOpacity
                            activeOpacity={0.65}
                            onPress={() => { handleDeleteCustomProfile(profile) }}
                            style={styles.pickerDeleteBtn}
                          >
                            <Icon name="remove" size={16} color={theme['m3-on-surface-variant']} />
                          </TouchableOpacity>
                        </View>
                      )
                    })}
                  </View>
                </>
              )}

              <Text size={12.5} color={theme['m3-on-surface-variant']} style={styles.pickerSectionTitle}>
                {t('eq_picker_builtin_section')}
              </Text>
              <View style={{ ...styles.pickerGroupCard, backgroundColor: theme['m3-surface-container'] }}>
                {EQ_PRESET_LIST.map((preset, idx) => {
                  const active = eqPreset == preset
                  return (
                    <TouchableOpacity
                      key={preset}
                      activeOpacity={0.75}
                      onPress={() => { handleSelectBuiltinPreset(preset) }}
                      style={{
                        ...styles.pickerRow,
                        ...(idx > 0
                          ? { borderTopWidth: 0.5, borderTopColor: withAlpha(theme['m3-outline-variant'], 0.6) }
                          : null),
                      }}
                    >
                      <Text
                        size={14}
                        color={active ? theme['m3-primary'] : theme['m3-on-surface']}
                        style={{ fontWeight: active ? '700' : '500' }}
                      >
                        {t(`eq_preset_${preset}`)}
                      </Text>
                    </TouchableOpacity>
                  )
                })}
              </View>
            </View>
          </ScrollView>
        </Popup>
      )}

      {saveVisible && (
        <ConfirmAlert
          ref={saveAlertRef}
          title={t('eq_save_modal_title')}
          confirmText={t('eq_save_btn')}
          onHide={() => { setSaveVisible(false) }}
          onConfirm={handleConfirmSave}
        >
          <View
            style={{
              ...styles.saveInputWrap,
              backgroundColor: theme['m3-surface-container-highest'],
            }}
          >
            <Input
              ref={saveInputRef}
              value={saveName}
              onChangeText={setSaveName}
              placeholder={t('eq_save_placeholder')}
              maxLength={28}
              returnKeyType="done"
              onSubmitEditing={handleConfirmSave}
            />
          </View>
        </ConfirmAlert>
      )}
    </>
  )
}

export default forwardRef<EqualizerModalType, EqualizerModalProps>((props, ref) => {
  const [visible, setVisible] = useState(false)
  const popupRef = useRef<PopupType>(null)
  const t = useI18n()

  useImperativeHandle(ref, () => ({
    show() {
      if (visible) popupRef.current?.setVisible(true)
      else {
        setVisible(true)
        requestAnimationFrame(() => {
          popupRef.current?.setVisible(true)
        })
      }
    },
  }))

  const { onHide: propOnHide } = props
  const handleHide = useCallback(() => {
    setVisible(false)
    propOnHide?.()
  }, [propOnHide])

  return visible
    ? (
        <Popup ref={popupRef} title={t('eq_title')} {...props} onHide={handleHide}>
          <EqualizerBody />
        </Popup>
      )
    : null
})

const styles = createStyle({
  scroll: {
    maxHeight: 520,
  },
  container: {
    paddingHorizontal: 14,
    paddingBottom: 12,
  },
  masterRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingHorizontal: 14,
    paddingVertical: 12,
    borderRadius: M3Radius.lg,
    gap: 12,
  },
  masterInfo: {
    flex: 1,
    gap: 2,
  },
  masterHeaderRow: {
    flexDirection: 'row',
    alignItems: 'center',
    flexWrap: 'wrap',
    gap: 6,
  },
  masterTitle: {
    fontWeight: '700',
  },
  deviceBadge: {
    paddingHorizontal: 7,
    paddingVertical: 2,
    borderRadius: M3Radius.sm,
  },
  deviceBadgeText: {
    fontWeight: '600',
  },
  sectionTitle: {
    fontWeight: '600',
    marginTop: 14,
    marginBottom: 8,
  },
  schemeBar: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
  },
  schemeDropdown: {
    flex: 1,
    minHeight: 40,
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingHorizontal: 14,
    paddingVertical: 8,
    borderRadius: M3Radius.md,
    borderWidth: 1,
    gap: 8,
  },
  schemeDropdownText: {
    flex: 1,
    fontWeight: '600',
  },
  saveBtn: {
    paddingHorizontal: 16,
    minHeight: 40,
  },
  optionCard: {
    marginTop: 12,
    paddingVertical: 10,
    gap: 10,
  },
  optionRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: 12,
  },
  optionInfo: {
    flex: 1,
    gap: 2,
  },
  optionTitle: {
    fontWeight: '600',
  },
  optionDivider: {
    height: 0.5,
    opacity: 0.4,
  },
  pickerScroll: {
    maxHeight: 420,
  },
  pickerContainer: {
    paddingHorizontal: 14,
    paddingBottom: 16,
  },
  pickerSectionTitle: {
    fontWeight: '600',
    marginTop: 8,
    marginBottom: 6,
    paddingHorizontal: 4,
  },
  pickerGroupCard: {
    borderRadius: M3Radius.lg,
    overflow: 'hidden',
    marginBottom: 8,
  },
  pickerRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    minHeight: 46,
    paddingHorizontal: 14,
  },
  pickerRowMain: {
    flex: 1,
    paddingVertical: 12,
    justifyContent: 'center',
  },
  pickerDeleteBtn: {
    padding: 8,
    marginLeft: 4,
  },
  saveInputWrap: {
    borderRadius: M3Radius.md,
    paddingHorizontal: 10,
    paddingVertical: 4,
  },
  card: {
    borderRadius: M3Radius.lg,
    paddingHorizontal: 12,
    paddingVertical: 8,
    gap: 2,
  },
  bandRow: {
    flexDirection: 'row',
    alignItems: 'center',
    paddingVertical: 2,
  },
  bandLabelCol: {
    width: 68,
  },
  freqText: {
    fontWeight: '600',
    fontVariant: ['tabular-nums'],
  },
  dbText: {
    fontVariant: ['tabular-nums'],
    marginTop: 1,
  },
})
