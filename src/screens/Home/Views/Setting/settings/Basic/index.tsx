import { memo } from 'react'

import Theme from '../Theme'
import Section from '../../components/Section'
import IsShowAlbumName from '../List/IsShowAlbumName'
import Source from './Source'
import Language from './Language'
import { useI18n } from '@/lang/i18n'

export default memo(() => {
  const t = useI18n()

  return (
    <Section title={t('setting_basic')}>
      <Theme />
      <IsShowAlbumName />
      <Source />
      <Language />
    </Section>
  )
})
