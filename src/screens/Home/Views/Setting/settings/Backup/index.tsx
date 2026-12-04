import { memo } from 'react'

import Section from '../../components/Section'
import Part from './Part'
import WebDavSync from './WebDavSync'
import { useI18n } from '@/lang'

export default memo(() => {
  const t = useI18n()

  return (
    <Section title={t('setting_backup')}>
      <WebDavSync />
      <Part />
    </Section>
  )
})
