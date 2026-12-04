import { memo } from 'react'

import Section from '../../components/Section'
import StorageCache from './StorageCache'
import Log from './Log'
import { useI18n } from '@/lang'

export default memo(() => {
  const t = useI18n()

  return (
    <Section title={t('setting_storage_cache')}>
      <StorageCache />
      <Log />
    </Section>
  )
})
