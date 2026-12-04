import { memo, useRef } from 'react'
import { View } from 'react-native'

import Section from '../../components/Section'
import SubTitle from '../../components/SubTitle'
import Button from '../../components/Button'
import CheckBoxItem from '../../components/CheckBoxItem'
import EqualizerModal, { type EqualizerModalType } from '@/components/EqualizerModal'
import Text from '@/components/common/Text'
import { getEqPresetDisplayName, useEqStore } from '@/core/audioEffects'
import { updateSetting } from '@/core/common'
import { useI18n } from '@/lang'
import { useSettingValue } from '@/store/setting/hook'
import { useTheme } from '@/store/theme/hook'
import { hapticTick } from '@/utils/haptics'
import { createStyle } from '@/utils/tools'

export default memo(() => {
  const t = useI18n()
  const theme = useTheme()
  const eqModalRef = useRef<EqualizerModalType>(null)

  const eqEnabled = useSettingValue('player.eqEnabled')
  const eqPreset = useSettingValue('player.eqPreset')
  const volumeNorm = useSettingValue('player.volumeNorm')
  const crossfadeDuration = useSettingValue('player.crossfadeDuration')
  const { customProfiles } = useEqStore()

  return (
    <Section title={t('setting_audio_enhance')}>
      <SubTitle title={t('eq_title')}>
        <View style={styles.eqRow}>
          <Button onPress={() => { eqModalRef.current?.show() }}>
            {t('eq_open_btn')}
          </Button>
          <Text size={13} color={eqEnabled ? theme['m3-primary'] : theme['m3-on-surface-variant']}>
            {eqEnabled ? `${t('eq_on')} · ${getEqPresetDisplayName(eqPreset, customProfiles, t)}` : t('eq_off')}
          </Text>
        </View>
      </SubTitle>

      <CheckBoxItem
        check={volumeNorm}
        label={t('eq_volume_norm_label')}
        helpDesc={t('eq_volume_norm_desc')}
        onChange={(val) => {
          hapticTick()
          updateSetting({ 'player.volumeNorm': val })
        }}
      />

      <CheckBoxItem
        check={crossfadeDuration > 0}
        label={t('setting_play_crossfade')}
        onChange={(val) => {
          hapticTick()
          updateSetting({ 'player.crossfadeDuration': val ? 2 : 0 })
        }}
      />

      <EqualizerModal ref={eqModalRef} />
    </Section>
  )
})

const styles = createStyle({
  eqRow: {
    flexDirection: 'row',
    alignItems: 'center',
    flexWrap: 'wrap',
    gap: 10,
  },
})
