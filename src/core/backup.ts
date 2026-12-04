import { LIST_IDS } from '@/config/constant'
import defaultSetting from '@/config/defaultSetting'
import { setLanguage, updateSetting } from '@/core/common'
import {
  exportEqProfilesData,
  importEqProfilesData,
  type PersistedEqStore,
} from '@/core/audioEffects'
import { overwirteDislikeInfo } from '@/core/dislikeList'
import { getListMusics, overwriteListFull, overwriteListMusics } from '@/core/list'
import {
  exportListeningStatsData,
  importListeningStatsData,
  type PersistedListeningStats,
} from '@/core/listeningStats'
import { state as dislikeState } from '@/store/dislikeList'
import listState from '@/store/list/state'
import settingState from '@/store/setting/state'
import { state as userApiState } from '@/store/userApi'
import { filterMusicList, fixNewMusicInfoQuality, toNewMusicInfo } from '@/utils'

export type BackupListEntry =
  | LX.List.MyDefaultListInfoFull
  | LX.List.MyLoveListInfoFull
  | LX.List.UserListInfoFull

export interface XmusicFullBackup {
  type: 'xmusic_all_v1'
  version: 1
  exportedAt: number
  playList: BackupListEntry[]
  setting: Partial<LX.AppSetting>
  dislikeRules: string
  listeningStats: PersistedListeningStats
  eqProfiles?: PersistedEqStore
}

export interface RestoreOptions {
  restoreLists?: boolean
  restoreSetting?: boolean
  restoreDislike?: boolean
  restoreStats?: boolean
}

export const collectAllLists = async(): Promise<BackupListEntry[]> => {
  const lists: BackupListEntry[] = []
  lists.push(await getListMusics(listState.defaultList.id).then(musics => ({ ...listState.defaultList, list: musics })))
  lists.push(await getListMusics(listState.loveList.id).then(musics => ({ ...listState.loveList, list: musics })))

  for await (const list of listState.userList) {
    lists.push(await getListMusics(list.id).then(musics => ({ ...list, list: musics })))
  }

  return lists
}

export const importOldListData = async(lists: any[]) => {
  const allLists = await collectAllLists()
  for (const list of lists) {
    try {
      const targetList = allLists.find(l => l.id == list.id)
      if (targetList) {
        targetList.list = filterMusicList((list.list as any[]).map(m => toNewMusicInfo(m)))
      } else {
        const listInfo = {
          name: list.name,
          id: list.id,
          list: filterMusicList((list.list as any[]).map(m => toNewMusicInfo(m))),
          source: list.source,
          sourceListId: list.sourceListId,
          locationUpdateTime: list.locationUpdateTime ?? null,
        }
        allLists.push(listInfo as LX.List.UserListInfoFull)
      }
    } catch (err) {
      console.log(err)
    }
  }
  const defaultList = allLists.shift()!.list
  const loveList = allLists.shift()!.list
  await overwriteListFull({ defaultList, loveList, userList: allLists as LX.List.UserListInfoFull[] })
}

export const importNewListData = async(lists: BackupListEntry[]) => {
  const allLists = await collectAllLists()
  for (const list of lists) {
    try {
      const targetList = allLists.find(l => l.id == list.id)
      if (targetList) {
        targetList.list = filterMusicList(list.list).map(m => fixNewMusicInfoQuality(m))
      } else {
        const data = {
          name: list.name,
          id: list.id,
          list: filterMusicList(list.list).map(m => fixNewMusicInfoQuality(m)),
          source: (list as LX.List.UserListInfoFull).source,
          sourceListId: (list as LX.List.UserListInfoFull).sourceListId,
          locationUpdateTime: (list as LX.List.UserListInfoFull).locationUpdateTime ?? null,
        }
        allLists.push(data as LX.List.UserListInfoFull)
      }
    } catch (err) {
      console.log(err)
    }
  }
  const defaultList = allLists.shift()!.list
  const loveList = allLists.shift()!.list
  await overwriteListFull({ defaultList, loveList, userList: allLists as LX.List.UserListInfoFull[] })
}

export const buildFullBackupData = async(): Promise<XmusicFullBackup> => {
  const playList = await collectAllLists()
  return JSON.parse(JSON.stringify({
    type: 'xmusic_all_v1',
    version: 1,
    exportedAt: Date.now(),
    playList,
    setting: { ...settingState.setting },
    dislikeRules: dislikeState.dislikeInfo.rules ?? '',
    listeningStats: exportListeningStatsData(),
    eqProfiles: exportEqProfilesData(),
  })) as XmusicFullBackup
}

export const restoreFullBackupData = async(
  raw: Record<string, any>,
  options: RestoreOptions = {},
): Promise<void> => {
  const {
    restoreLists = true,
    restoreSetting = true,
    restoreDislike = true,
    restoreStats = true,
  } = options

  if (restoreLists) {
    if (raw.type === 'defautlList' && raw.data?.list) {
      await overwriteListMusics(
        LIST_IDS.DEFAULT,
        filterMusicList((raw.data as LX.List.MyDefaultListInfoFull).list.map(m => toNewMusicInfo(m))),
      )
    } else if (raw.type === 'playList' && Array.isArray(raw.data)) {
      await importOldListData(raw.data)
    } else if (raw.type === 'playList_v2' && Array.isArray(raw.data)) {
      await importNewListData(raw.data as BackupListEntry[])
    } else if (raw.type === 'allData') {
      if (raw.defaultList?.list) {
        await overwriteListMusics(
          LIST_IDS.DEFAULT,
          filterMusicList((raw.defaultList as LX.List.MyDefaultListInfoFull).list.map(m => toNewMusicInfo(m))),
        )
      } else if (Array.isArray(raw.playList)) {
        await importOldListData(raw.playList)
      }
    } else if ((raw.type === 'allData_v2' || raw.type === 'xmusic_all_v1') && Array.isArray(raw.playList)) {
      await importNewListData(raw.playList as BackupListEntry[])
    }
  }

  if (restoreSetting && raw.setting && typeof raw.setting === 'object') {
    const incoming = raw.setting as Record<string, unknown>
    const filtered: Partial<LX.AppSetting> = {}
    const allowedKeys = Object.keys(defaultSetting) as Array<keyof LX.AppSetting>
    for (const key of allowedKeys) {
      if (key === 'version') continue
      if (Object.prototype.hasOwnProperty.call(incoming, key)) {
        const val = incoming[key]
        if (typeof val === typeof defaultSetting[key] || (key === 'common.langId' && (val === null || typeof val === 'string'))) {
          // @ts-expect-error runtime validated against defaultSetting shape
          filtered[key] = val
        }
      }
    }
    filtered['common.isAgreePact'] = true

    const incomingApi = filtered['common.apiSource']
    if (typeof incomingApi === 'string' && /^user_api/.test(incomingApi)) {
      const existsLocally = userApiState.list.some(item => item.id === incomingApi)
      if (!existsLocally) {
        filtered['common.apiSource'] = settingState.setting['common.apiSource']
      }
    }

    const nextLang = filtered['common.langId']
    delete filtered['common.langId']
    updateSetting(filtered)
    if (nextLang && nextLang !== settingState.setting['common.langId']) {
      setLanguage(nextLang)
    }
  }

  if (restoreDislike && typeof raw.dislikeRules === 'string') {
    await overwirteDislikeInfo(raw.dislikeRules)
  }

  if (restoreStats && raw.listeningStats && typeof raw.listeningStats === 'object') {
    await importListeningStatsData(raw.listeningStats as Partial<PersistedListeningStats>)
  }

  if (restoreSetting && raw.eqProfiles && typeof raw.eqProfiles === 'object') {
    await importEqProfilesData(raw.eqProfiles as Partial<PersistedEqStore>)
  }
}
