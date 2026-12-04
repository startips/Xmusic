import { forwardRef, memo, useImperativeHandle, useState } from 'react'

import Basic from './settings/Basic'
import Player from './settings/Player'
import Sync from './settings/Sync'
import Backup from './settings/Backup'
import Other from './settings/Other'
import Version from './settings/Version'
import About from './settings/About'
import Section from './components/Section'
import StorageCache from './settings/Other/StorageCache'
import { useI18n } from '@/lang'

export const SETTING_SCREENS = [
  'basic',
  'player',
  'sync_backup',
  'about',
] as const

export type SettingScreenIds = typeof SETTING_SCREENS[number]

export const normalizeSettingScreenId = (id?: string): SettingScreenIds => {
  if (id && (SETTING_SCREENS as readonly string[]).includes(id)) {
    return id as SettingScreenIds
  }
  return 'basic'
}

export const SettingGroupContent = memo(({ id }: { id: SettingScreenIds }) => {
  const t = useI18n()

  switch (id) {
    case 'player':
      return <Player />
    case 'sync_backup':
      return (
        <>
          <Sync />
          <Backup />
          <Section title={t('setting_storage_cache')}>
            <StorageCache />
          </Section>
        </>
      )
    case 'about':
      return (
        <>
          <Other />
          <Version />
          <About />
        </>
      )
    case 'basic':
    default:
      return <Basic />
  }
})

export interface MainType {
  setActiveId: (id: SettingScreenIds) => void
}

const Main = forwardRef<MainType, {}>((props, ref) => {
  const [id, setId] = useState<SettingScreenIds>(() => normalizeSettingScreenId(global.lx.settingActiveId))

  useImperativeHandle(ref, () => ({
    setActiveId(nextId) {
      requestAnimationFrame(() => {
        setId(nextId)
      })
    },
  }))

  return <SettingGroupContent id={id} />
})

export default Main
