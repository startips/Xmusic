import { memo } from 'react'

import Section from '../../components/Section'
import AudioEnhance from './AudioEnhance'
import PlayHighQuality from './PlayHighQuality'
import IsShowBluetoothLyric from './IsShowBluetoothLyric'
import IsShowKaraokeLyric from '../Lyric/IsShowKaraokeLyric'
import IsShowLyricTranslation from './IsShowLyricTranslation'
import IsShowLyricRoma from './IsShowLyricRoma'
import DislikeList from '../Other/DislikeList'
import { useI18n } from '@/lang'


export default memo(() => {
  const t = useI18n()

  return (
    <>
      <AudioEnhance />
      <Section title={t('setting_player')}>
        <PlayHighQuality />
        <IsShowBluetoothLyric />
        <DislikeList />
      </Section>
      <Section title={t('setting_lyric_play')}>
        <IsShowKaraokeLyric />
        <IsShowLyricTranslation />
        <IsShowLyricRoma />
      </Section>
    </>
  )
})
