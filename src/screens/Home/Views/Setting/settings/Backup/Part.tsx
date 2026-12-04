import { memo, useRef } from 'react'
import { StyleSheet, View } from 'react-native'

import SubTitle from '../../components/SubTitle'
import Button from '../../components/Button'
import Text from '@/components/common/Text'
import { useI18n } from '@/lang'
import { useTheme } from '@/store/theme/hook'
import ListImportExport, { type ListImportExportType } from './ListImportExport'


export default memo(() => {
  const t = useI18n()
  const theme = useTheme()
  const listImportExportRef = useRef<ListImportExportType>(null)

  return (
    <>
      <SubTitle title={t('setting_backup_local_title')}>
        <Text size={12.5} color={theme['m3-on-surface-variant']} style={styles.desc}>
          {t('setting_backup_all_desc')}
        </Text>
        <View style={styles.list}>
          <Button onPress={() => listImportExportRef.current?.exportAll()}>{t('setting_backup_all_export_btn')}</Button>
          <Button onPress={() => listImportExportRef.current?.export()}>{t('setting_backup_part_export_list')}</Button>
          <Button onPress={() => listImportExportRef.current?.import()}>{t('setting_backup_import_btn')}</Button>
        </View>
      </SubTitle>
      <ListImportExport ref={listImportExportRef} />
    </>
  )
})

const styles = StyleSheet.create({
  desc: {
    marginBottom: 10,
    lineHeight: 18,
  },
  list: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: 8,
  },
})
