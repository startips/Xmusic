import { setApiSource } from '@/core/apiSource'
import { importUserApi } from '@/core/userApi'
import { readFile } from '@/utils/fs'
import { log } from '@/utils/log'
import { toast } from '@/utils/tools'


export const handleImportScript = async(script: string): Promise<LX.UserApi.UserApiInfo | null> => {
  try {
    const info = await importUserApi(script)
    setApiSource(info.id)
    toast(global.i18n.t('user_api_import_and_enabled_tip', { name: info.name }))
    return info
  } catch (error: any) {
    log.error(error?.stack ?? String(error))
    toast(global.i18n.t('user_api_import_failed_tip', { message: error?.message ?? String(error) }), 'long')
    return null
  }
}

export const handleImportLocalFile = (path: string) => {
  void readFile(path).then(async script => {
    if (script == null) throw new Error('Read file failed')
    await handleImportScript(script)
  }).catch((error: any) => {
    toast(global.i18n.t('user_api_import_failed_tip', { message: error?.message ?? String(error) }), 'long')
  })
}

