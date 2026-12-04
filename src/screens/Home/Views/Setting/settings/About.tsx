import { memo } from 'react'
import { View, TouchableOpacity } from 'react-native'

import Section from '../components/Section'

import { createStyle, openUrl } from '@/utils/tools'
import { useTheme } from '@/store/theme/hook'
import { useI18n } from '@/lang'
import Text from '@/components/common/Text'
import { showPactModal } from '@/core/common'

export default memo(() => {
  const theme = useTheme()
  const t = useI18n()
  const openAuthorPage = () => {
    void openUrl('https://github.com/startips')
  }
  const openUpstreamAuthorPage = () => {
    void openUrl('https://github.com/lyswhut')
  }
  const openForkRepoPage = () => {
    void openUrl('https://github.com/startips/Xmusic')
  }
  const openGHReleasePage = () => {
    void openUrl('https://github.com/startips/Xmusic/releases')
  }
  const openIssuePage = () => {
    void openUrl('https://github.com/startips/Xmusic/issues')
  }
  const openHomePage = () => {
    void openUrl('https://github.com/lyswhut/lx-music-mobile#readme')
  }
  const openFAQPage = () => {
    void openUrl('https://lyswhut.github.io/lx-music-doc/mobile/faq')
  }
  const openPactModal = () => {
    showPactModal()
  }
  const openPartPage = () => {
    void openUrl('https://github.com/startips/Xmusic#%E9%A1%B9%E7%9B%AE%E5%8D%8F%E8%AE%AE')
  }

  const textLinkStyle = {
    ...styles.text,
    textDecorationLine: 'underline',
    color: theme['c-primary-font'],
  } as const

  return (
    <Section title={t('setting_about')}>
      <View style={styles.part}>
        <Text style={styles.text}>{t('about_intro')}</Text>
      </View>
      <View style={styles.part}>
        <Text style={styles.text}>{t('about_repo_label')}</Text>
        <TouchableOpacity onPress={openForkRepoPage}>
          <Text style={textLinkStyle}>https://github.com/startips/Xmusic</Text>
        </TouchableOpacity>
      </View>
      <View style={styles.part}>
        <Text style={styles.text}>{t('about_release_label')}</Text>
        <TouchableOpacity onPress={openGHReleasePage}>
          <Text style={textLinkStyle}>{t('about_release_link')}</Text>
        </TouchableOpacity>
      </View>
      <View style={styles.part}>
        <Text style={styles.text}>{t('about_issue_label')}</Text>
        <TouchableOpacity onPress={openIssuePage}>
          <Text style={textLinkStyle}>{t('about_issue_link')}</Text>
        </TouchableOpacity>
      </View>
      <View style={styles.part}>
        <Text style={styles.text}>{t('about_upstream_label')}</Text>
        <TouchableOpacity onPress={openHomePage}>
          <Text style={textLinkStyle}>https://github.com/lyswhut/lx-music-mobile</Text>
        </TouchableOpacity>
      </View>
      <View style={styles.part}>
        <Text style={styles.text}>{t('about_faq_label')}</Text>
        <TouchableOpacity onPress={openFAQPage}>
          <Text style={textLinkStyle}>{t('about_faq_link')}</Text>
        </TouchableOpacity>
      </View>
      <View style={styles.part}>
        <Text style={styles.text}>{t('about_pure_statement')}</Text>
      </View>
      <View style={styles.part}>
        <Text style={styles.text}>{t('about_channel_prefix')}<Text style={styles.boldText}>GitHub</Text>{t('about_channel_suffix')}</Text>
      </View>
      <View style={styles.part}>
        <Text style={styles.boldText}>{t('about_no_official_account')}</Text>
      </View>
      <View style={styles.part}>
        <Text style={styles.text}>{t('about_repack_tip_1')}<Text style={styles.boldText}>{t('about_repack_bold_ad')}</Text>{t('about_repack_or')}<Text style={styles.boldText}>{t('about_repack_bold_promo')}</Text>{t('about_repack_tip_2')}<Text style={styles.boldText}>{t('about_repack_bold_sig')}</Text>{t('about_repack_tip_3')}<Text style={styles.boldText}>{t('about_repack_bold_unofficial')}</Text>{t('about_repack_tip_4')}</Text>
      </View>
      <View style={styles.part}>
        <Text style={styles.text}>{t('about_pact_signed_prefix')}</Text>
        <TouchableOpacity onPress={openPactModal}>
          <Text style={textLinkStyle}>{t('about_pact_local_link')}</Text>
        </TouchableOpacity>
        <Text style={styles.text}>{t('about_pact_online_mid')}</Text>
        <TouchableOpacity onPress={openPartPage}>
          <Text style={textLinkStyle}>{t('about_pact_online_link')}</Text>
        </TouchableOpacity>
        <Text style={styles.text}>{t('about_pact_signed_suffix')}</Text>
      </View>
      <View style={styles.part}>
        <Text style={styles.text}>{t('about_maintainer_label')}</Text>
        <TouchableOpacity onPress={openAuthorPage}>
          <Text style={textLinkStyle}>startips</Text>
        </TouchableOpacity>
        <Text style={styles.text}>{t('about_thanks_mid')}</Text>
        <TouchableOpacity onPress={openUpstreamAuthorPage}>
          <Text style={textLinkStyle}>lyswhut</Text>
        </TouchableOpacity>
      </View>
    </Section>
  )
})

const styles = createStyle({
  part: {
    marginLeft: 15,
    marginRight: 15,
    marginBottom: 10,
    flexDirection: 'row',
    flexWrap: 'wrap',
  },
  text: {
    fontSize: 14,
    textAlignVertical: 'bottom',
  },
  boldText: {
    fontSize: 14,
    fontWeight: 'bold',
    textAlignVertical: 'bottom',
  },
})
