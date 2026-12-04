import { useMemo, useState, useEffect, useCallback } from 'react'
import { View, ScrollView, Alert } from 'react-native'
import { Navigation } from 'react-native-navigation'

import Button from '@/components/common/Button'
import { createStyle, openUrl } from '@/utils/tools'
import { useSettingValue } from '@/store/setting/hook'
import { useTheme } from '@/store/theme/hook'
import Text from '@/components/common/Text'
import ModalContent from './ModalContent'
import { exitApp } from '@/utils/nativeModules/utils'
import { updateSetting } from '@/core/common'
import { checkUpdate } from '@/core/version'
import { initDeeplink } from '@/core/init/deeplink'
import settingState from '@/store/setting/state'
import { M3Radius } from '@/theme/m3'
import { useI18n } from '@/lang'
import { useBackHandler } from '@/utils/hooks/useBackHandler'

const Content = () => {
  const theme = useTheme()
  const t = useI18n()

  const openHomePage = () => {
    void openUrl('https://github.com/startips/Xmusic#readme')
  }
  const openLicensePage = () => {
    void openUrl('http://www.apache.org/licenses/LICENSE-2.0')
  }

  const textLinkStyle = {
    ...styles.text,
    textDecorationLine: 'underline',
    color: theme['c-primary-font'],
  } as const

  return (
    <View style={styles.main}>
      <Text style={styles.title} size={18}>{t('pact_title')}</Text>
      <ScrollView style={styles.content} keyboardShouldPersistTaps={'always'}>
        {!settingState.setting['common.isAgreePact'] && <Text selectable style={styles.bold}>{t('pact_must_agree')}{'\n'}</Text>}
        <Text selectable style={styles.text}>{t('pact_apache_prefix')}<Text onPress={openLicensePage} style={textLinkStyle}>Apache License 2.0</Text>{t('pact_apache_suffix')}{'\n'}</Text>
        <Text selectable style={styles.text}>{t('pact_terms')}{'\n'}</Text>
        <Text selectable style={styles.bold}>{t('pact_s1_title')}{'\n'}</Text>
        <Text selectable style={styles.text}>{t('pact_s1_1')}{'\n'}</Text>
        <Text selectable style={styles.text}>{t('pact_s1_2')}{'\n'}</Text>
        <Text selectable style={styles.text}>{t('pact_s1_3')}{'\n'}</Text>
        <Text selectable style={styles.bold}>{t('pact_s2_title')}{'\n'}</Text>
        <Text selectable style={styles.text}>{t('pact_s2_prefix')}<Text style={styles.bold}>{t('pact_s2_bold')}</Text>{t('pact_s2_suffix')}{'\n'}</Text>
        <Text selectable style={styles.bold}>{t('pact_s3_title')}{'\n'}</Text>
        <Text selectable style={styles.text}>{t('pact_s3_1')}{'\n'}</Text>
        <Text selectable style={styles.bold}>{t('pact_s4_title')}{'\n'}</Text>
        <Text selectable style={styles.text}>{t('pact_s4_1')}{'\n'}</Text>
        <Text selectable style={styles.bold}>{t('pact_s5_title')}{'\n'}</Text>
        <Text selectable style={styles.text}>{t('pact_s5_1')}{'\n'}</Text>
        <Text selectable style={styles.bold}>{t('pact_s6_title')}{'\n'}</Text>
        <Text selectable style={styles.text}>{t('pact_s6_1_prefix')}<Text onPress={openHomePage} style={textLinkStyle}>GitHub</Text>{t('pact_s6_1_suffix')}{'\n'}</Text>
        <Text selectable style={styles.text}>{t('pact_s6_2_prefix')}<Text style={styles.bold}>{t('pact_s6_2_bold')}</Text>{t('pact_s6_2_suffix')}{'\n'}</Text>
        <Text selectable style={styles.bold}>{t('pact_s7_title')}{'\n'}</Text>
        <Text selectable style={styles.text}>{t('pact_s7_1')}{'\n'}</Text>
        <Text selectable style={styles.bold}>{t('pact_s8_title')}{'\n'}</Text>
        <Text selectable style={styles.text}>{t('pact_s8_1')}{'\n'}</Text>
        <Text selectable style={styles.bold}>{t('pact_s9_title')}{'\n'}</Text>
        <Text selectable style={styles.text}>{t('pact_s9_1')}{'\n'}</Text>
        <Text selectable style={styles.text}>{t('pact_footer_note')}</Text>
      </ScrollView>
    </View>
  )
}

const Footer = ({ componentId }: { componentId: string }) => {
  const theme = useTheme()
  const t = useI18n()
  const isAgreePact = useSettingValue('common.isAgreePact')
  // const checkUpdate = useDispatch('common', 'checkUpdate')
  const [time, setTime] = useState(20)

  const handleRejct = () => {
    exitApp()
    // Navigation.dismissOverlay(componentId)
  }

  const handleConfirm = () => {
    let _isAgreePact = isAgreePact
    if (!isAgreePact) updateSetting({ 'common.isAgreePact': true })
    void Navigation.dismissOverlay(componentId)
    if (!_isAgreePact) {
      setTimeout(() => {
        Alert.alert(
          '',
          Buffer.from('e69cace8bdafe4bbb6e5ae8ce585a8e5858de8b4b9e4b894e5bc80e6ba90efbc8ce5a682e69e9ce4bda0e698afe88ab1e992b1e8b4ade4b9b0e79a84efbc8ce8afb7e79bb4e68ea5e7bb99e5b7aee8af84efbc810a0a5468697320736f667477617265206973206672656520616e64206f70656e20736f757263652e', 'hex').toString(),
          [{
            text: Buffer.from('e5a5bde79a8420284f4b29', 'hex').toString(),
            onPress: () => {
              void checkUpdate()
              void initDeeplink()
            },
          }],
        )
      }, 2e3)
    }
  }


  const confirmBtn = useMemo(() => {
    if (isAgreePact) return { disabled: false, text: t('close') }
    return time ? { disabled: true, text: t('pact_accept_wait', { time }) } : { disabled: false, text: t('pact_accept') }
  }, [isAgreePact, t, time])

  useEffect(() => {
    if (isAgreePact) return
    const timeoutTools = {
      timeout: null as NodeJS.Timeout | null,
      start() {
        this.timeout = setTimeout(() => {
          setTime(time => {
            time--
            if (time > 0) this.start()
            return time
          })
        }, 1000)
      },
      clear() {
        if (!this.timeout) return
        clearTimeout(this.timeout)
      },
    }
    timeoutTools.start()
    return () => {
      timeoutTools.clear()
    }
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  return (
    <>
      {
        isAgreePact
          ? null
          : (
              <Text selectable style={styles.tip} size={13}>{t('pact_agree_tip')}</Text>
            )
      }
      <View style={styles.btns}>
        {
          isAgreePact
            ? null
            : (
                <Button style={{ ...styles.btn, backgroundColor: theme['m3-surface-container-highest'] }} onPress={handleRejct}>
                  <Text style={styles.btnLabel} color={theme['m3-on-surface']}>{t('pact_reject')}</Text>
                </Button>
              )
        }
        <Button disabled={confirmBtn.disabled} style={{ ...styles.btn, backgroundColor: theme['m3-primary-container'] }} onPress={handleConfirm}>
          <Text style={styles.btnLabel} color={theme['m3-on-primary-container']}>{confirmBtn.text}</Text>
        </Button>
      </View>
    </>
  )
}

const PactModal = ({ componentId }: { componentId: string }) => {
  const isAgreePact = useSettingValue('common.isAgreePact')
  useBackHandler(useCallback(() => {
    if (isAgreePact) {
      void Navigation.dismissOverlay(componentId)
    }
    return true
  }, [componentId, isAgreePact]))

  return (
    <ModalContent>
      <Content />
      <Footer componentId={componentId} />
    </ModalContent>
  )
}

const styles = createStyle({
  main: {
    // flexGrow: 0,
    flexShrink: 1,
    marginTop: 15,
    marginBottom: 10,
  },
  content: {
    flexGrow: 0,
    marginLeft: 5,
    marginRight: 5,
    paddingLeft: 10,
    paddingRight: 10,
  },
  title: {
    textAlign: 'center',
    fontWeight: '700',
    marginBottom: 14,
  },
  part: {
    marginBottom: 10,
  },
  text: {
    fontSize: 14,
    textAlignVertical: 'bottom',
    marginBottom: 5,
  },
  bold: {
    fontSize: 14,
    textAlignVertical: 'bottom',
    fontWeight: 'bold',
  },
  tip: {
    textAlignVertical: 'bottom',
    fontWeight: 'bold',
    paddingHorizontal: 18,
    paddingBottom: 14,
  },
  btns: {
    flexDirection: 'row',
    justifyContent: 'center',
    paddingBottom: 16,
    paddingHorizontal: 16,
    gap: 10,
  },
  btn: {
    flex: 1,
    paddingVertical: 10,
    paddingHorizontal: 12,
    alignItems: 'center',
    borderRadius: M3Radius.full,
  },
  btnLabel: {
    fontWeight: '600',
  },
})

export default PactModal

