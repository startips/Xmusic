import { useCallback, useEffect, useMemo, useRef } from 'react'

import listState from '@/store/list/state'
import { searchPlaylistTracks } from '@/plugins/storage'
import ListMenu, { type ListMenuType, type Position, type SelectInfo } from './ListMenu'
import { clearMusicUrl, findListMusicMatchIndices, handleDislikeMusic, handlePlay, handlePlayLater, handleRemove, handleShare, handleShowMusicSourceDetail, handleUpdateMusicInfo, handleUpdateMusicPosition } from './listAction'
import List, { type ListType } from './List'
import ListMusicAdd, { type MusicAddModalType as ListMusicAddType } from '@/components/MusicAddModal'
import ListMusicMultiAdd, { type MusicMultiAddModalType as ListAddMultiType } from '@/components/MusicMultiAddModal'
import { debounce } from '@/utils'
import { createStyle } from '@/utils/tools'
import { View } from 'react-native'
import ActiveList, { type ActiveListType } from './ActiveList'
import MultipleModeBar, { type SelectMode, type MultipleModeBarType } from './MultipleModeBar'
import ListSearchBar, { type ListSearchBarType } from './ListSearchBar'
import MusicPositionModal, { type MusicPositionModalType } from './MusicPositionModal'
import MetadataEditModal, { type MetadataEditType, type MetadataEditProps } from '@/components/MetadataEditModal'
import MusicToggleModal, { type MusicToggleModalType } from './MusicToggleModal'
import ListeningStatsModal, { type ListeningStatsModalType } from '@/components/ListeningStatsModal'


export default () => {
  // const t = useI18n()
  const activeListRef = useRef<ActiveListType>(null)
  const statsModalRef = useRef<ListeningStatsModalType>(null)
  const listRef = useRef<ListType>(null)
  const multipleModeBarRef = useRef<MultipleModeBarType>(null)
  const listSearchBarRef = useRef<ListSearchBarType>(null)
  const listMusicAddRef = useRef<ListMusicAddType>(null)
  const listMusicMultiAddRef = useRef<ListAddMultiType>(null)
  const musicPositionModalRef = useRef<MusicPositionModalType>(null)
  const metadataEditTypeRef = useRef<MetadataEditType>(null)
  const listMenuRef = useRef<ListMenuType>(null)
  const musicToggleModalRef = useRef<MusicToggleModalType>(null)
  const isShowMultipleModeBar = useRef(false)
  const isShowSearchBarModeBar = useRef(false)
  const searchKeywordRef = useRef('')
  const searchMatchesRef = useRef<number[]>([])
  const searchCursorRef = useRef(-1)
  const searchSeqRef = useRef(0)
  const selectedInfoRef = useRef<SelectInfo>()

  useEffect(() => {
    const handleShowStats = () => {
      statsModalRef.current?.show()
    }
    global.app_event.on('showListeningStatsModal', handleShowStats)
    return () => {
      global.app_event.off('showListeningStatsModal', handleShowStats)
    }
  }, [])

  const clearSearchState = useCallback(() => {
    searchSeqRef.current += 1
    searchKeywordRef.current = ''
    searchMatchesRef.current = []
    searchCursorRef.current = -1
    listRef.current?.clearSearchHighlight()
    listSearchBarRef.current?.setMatchInfo(0, 0, false)
  }, [])

  const applySearch = useCallback(async(keyword: string, list: LX.List.ListMusics, animated = true) => {
    if (!keyword) {
      clearSearchState()
      return
    }
    const reqSeq = ++searchSeqRef.current
    const targetListId = listState.activeListId
    let matches: number[] = []
    if (targetListId) {
      try {
        const matchedIds = await searchPlaylistTracks(targetListId, keyword)
        if (searchSeqRef.current !== reqSeq || listState.activeListId !== targetListId || !isShowSearchBarModeBar.current) {
          return
        }
        if (matchedIds.length) {
          const idSet = new Set(matchedIds)
          for (let i = 0; i < list.length; i++) {
            if (idSet.has(list[i].id)) matches.push(i)
          }
        }
      } catch {}
    }
    if (!matches.length) {
      matches = findListMusicMatchIndices(list, keyword)
    }
    if (searchSeqRef.current !== reqSeq || listState.activeListId !== targetListId || !isShowSearchBarModeBar.current) {
      return
    }
    searchMatchesRef.current = matches
    if (!matches.length) {
      searchCursorRef.current = -1
      listRef.current?.setSearchHighlight([], -1)
      listSearchBarRef.current?.setMatchInfo(0, 0, true)
      return
    }
    const targetIndex = matches[0]
    searchCursorRef.current = 0
    listRef.current?.setSearchHighlight(matches, targetIndex)
    listSearchBarRef.current?.setMatchInfo(0, matches.length, true)
    requestAnimationFrame(() => {
      listRef.current?.scrollToMatchIndex(targetIndex, animated)
    })
  }, [clearSearchState])

  const debouncedApplySearch = useMemo(() => debounce((keyword: string) => {
    if (!isShowSearchBarModeBar.current || searchKeywordRef.current !== keyword) return
    void applySearch(keyword, listRef.current?.getCurrentList() ?? [], true)
  }, 150), [applySearch])

  const handleSearch = useCallback((keyword: string) => {
    searchKeywordRef.current = keyword
    if (!keyword) {
      clearSearchState()
      return
    }
    debouncedApplySearch(keyword)
  }, [clearSearchState, debouncedApplySearch])

  const handleStepMatch = useCallback((delta: -1 | 1) => {
    const matches = searchMatchesRef.current
    if (!matches.length) return
    const cur = searchCursorRef.current
    const nextCursor = cur < 0 ? 0 : (cur + delta + matches.length) % matches.length
    const targetIndex = matches[nextCursor]
    searchCursorRef.current = nextCursor
    listRef.current?.setSearchHighlight(matches, targetIndex)
    listSearchBarRef.current?.setMatchInfo(nextCursor, matches.length, true)
    listRef.current?.scrollToMatchIndex(targetIndex, true)
  }, [])

  const handlePrevMatch = useCallback(() => {
    handleStepMatch(-1)
  }, [handleStepMatch])

  const handleNextMatch = useCallback(() => {
    handleStepMatch(1)
  }, [handleStepMatch])

  const handleListDataChanged = useCallback((list: LX.List.ListMusics) => {
    if (isShowSearchBarModeBar.current && searchKeywordRef.current) {
      void applySearch(searchKeywordRef.current, list, false)
    }
  }, [applySearch])

  const hancelMultiSelect = useCallback(() => {
    if (isShowSearchBarModeBar.current) {
      isShowSearchBarModeBar.current = false
      clearSearchState()
      listSearchBarRef.current?.hide()
    } else activeListRef.current?.setVisibleBar(false)
    isShowMultipleModeBar.current = true
    multipleModeBarRef.current?.show()
    listRef.current?.setIsMultiSelectMode(true)
  }, [clearSearchState])
  const hancelExitSelect = useCallback(() => {
    if (!isShowSearchBarModeBar.current) {
      activeListRef.current?.setVisibleBar(true)
    }
    multipleModeBarRef.current?.exitSelectMode()
    listRef.current?.setIsMultiSelectMode(false)
    isShowMultipleModeBar.current = false
  }, [])
  const hancelSwitchSelectMode = useCallback((mode: SelectMode) => {
    multipleModeBarRef.current?.setSwitchMode(mode)
    listRef.current?.setSelectMode(mode)
  }, [])
  const hancelScrollToTop = useCallback(() => {
    listRef.current?.scrollToTop()
  }, [])

  const showMenu = useCallback((musicInfo: LX.Music.MusicInfo, index: number, position: Position) => {
    listMenuRef.current?.show({
      musicInfo,
      index,
      listId: listState.activeListId,
      single: false,
      selectedList: listRef.current!.getSelectedList(),
    }, position)
  }, [])
  const handleShowSearch = useCallback(() => {
    isShowSearchBarModeBar.current = true
    clearSearchState()
    if (isShowMultipleModeBar.current) {
      multipleModeBarRef.current?.setVisibleBar(false)
    } else activeListRef.current?.setVisibleBar(false)
    listSearchBarRef.current?.show()
  }, [clearSearchState])
  const handleExitSearch = useCallback(() => {
    isShowSearchBarModeBar.current = false
    clearSearchState()
    listSearchBarRef.current?.hide()
    // console.log('handleExitSearch', isShowMultipleModeBar.current)
    if (isShowMultipleModeBar.current) {
      multipleModeBarRef.current?.setVisibleBar(true)
    } else activeListRef.current?.setVisibleBar(true)
  }, [clearSearchState])

  const handleAddMusic = useCallback((info: SelectInfo) => {
    if (info.selectedList.length) {
      listMusicMultiAddRef.current?.show({ selectedList: info.selectedList, listId: info.listId, isMove: false })
    } else {
      listMusicAddRef.current?.show({ musicInfo: info.musicInfo, listId: info.listId, isMove: false })
    }
  }, [])
  const handleMoveMusic = useCallback((info: SelectInfo) => {
    if (info.selectedList.length) {
      listMusicMultiAddRef.current?.show({ selectedList: info.selectedList, listId: info.listId, isMove: true })
    } else {
      listMusicAddRef.current?.show({ musicInfo: info.musicInfo, listId: info.listId, isMove: true })
    }
  }, [])
  const handleEditMetadata = useCallback((info: SelectInfo) => {
    if (info.musicInfo.source != 'local') return
    selectedInfoRef.current = info
    metadataEditTypeRef.current?.show(info.musicInfo.meta.filePath)
  }, [])
  const handleUpdateMetadata = useCallback<MetadataEditProps['onUpdate']>((info) => {
    if (!selectedInfoRef.current || selectedInfoRef.current.musicInfo.source != 'local') return
    handleUpdateMusicInfo(selectedInfoRef.current.listId, selectedInfoRef.current.musicInfo, info)
  }, [])


  const handleBatchPlayLater = useCallback(() => {
    const selected = listRef.current?.getSelectedList() ?? []
    if (!selected.length) return
    handlePlayLater(listState.activeListId, selected[0], selected, hancelExitSelect)
  }, [hancelExitSelect])

  const handleBatchAdd = useCallback(() => {
    const selected = listRef.current?.getSelectedList() ?? []
    if (!selected.length) return
    listMusicMultiAddRef.current?.show({ selectedList: selected, listId: listState.activeListId, isMove: false })
  }, [])

  const handleBatchRemove = useCallback(() => {
    const selected = listRef.current?.getSelectedList() ?? []
    if (!selected.length) return
    handleRemove(listState.activeListId, selected[0], selected, hancelExitSelect)
  }, [hancelExitSelect])

  return (
    <View style={styles.container}>
      <View style={{ zIndex: 2 }}>
        <ActiveList
          ref={activeListRef}
          onShowSearchBar={handleShowSearch}
          onScrollToTop={hancelScrollToTop}
        />
        <MultipleModeBar
          ref={multipleModeBarRef}
          onSwitchMode={hancelSwitchSelectMode}
          onSelectAll={isAll => listRef.current?.selectAll(isAll)}
          onExitSelectMode={hancelExitSelect}
          onPlayLater={handleBatchPlayLater}
          onAdd={handleBatchAdd}
          onRemove={handleBatchRemove}
        />
        <ListSearchBar
          ref={listSearchBarRef}
          onSearch={handleSearch}
          onPrevMatch={handlePrevMatch}
          onNextMatch={handleNextMatch}
          onExitSearch={handleExitSearch}
        />
      </View>
      <View style={{ flex: 1 }}>
        <List
          ref={listRef}
          onShowMenu={showMenu}
          onMuiltSelectMode={hancelMultiSelect}
          onSelectAll={isAll => multipleModeBarRef.current?.setIsSelectAll(isAll)}
          onListDataChanged={handleListDataChanged}
        />
      </View>
      <ListMusicAdd ref={listMusicAddRef} onAdded={hancelExitSelect} />
      <ListMusicMultiAdd ref={listMusicMultiAddRef} onAdded={hancelExitSelect} />
      <MusicPositionModal ref={musicPositionModalRef}
        onUpdatePosition={(info, postion) => { handleUpdateMusicPosition(postion, info.listId, info.musicInfo, info.selectedList, hancelExitSelect) }} />
      <ListMenu
        ref={listMenuRef}
        onPlay={info => { handlePlay(info.listId, info.index) }}
        onPlayLater={info => { handlePlayLater(info.listId, info.musicInfo, info.selectedList, hancelExitSelect) }}
        onRemove={info => { handleRemove(info.listId, info.musicInfo, info.selectedList, hancelExitSelect) }}
        onDislikeMusic={info => { void handleDislikeMusic(info.musicInfo) }}
        onCopyName={info => { handleShare(info.musicInfo) }}
        onMusicSourceDetail={info => { void handleShowMusicSourceDetail(info.musicInfo) }}
        onAdd={handleAddMusic}
        onMove={handleMoveMusic}
        onEditMetadata={handleEditMetadata}
        onChangePosition={info => musicPositionModalRef.current?.show(info)}
        onToggleSource={info => musicToggleModalRef.current?.show(info)}
        onRemoveCache={info => { void clearMusicUrl(info.musicInfo) }}
      />
      <MetadataEditModal
        ref={metadataEditTypeRef}
        onUpdate={handleUpdateMetadata}
      />
      <MusicToggleModal ref={musicToggleModalRef} />
      <ListeningStatsModal ref={statsModalRef} />
    </View>
  )
}


const styles = createStyle({
  container: {
    flex: 1,
    flexDirection: 'column',
  },
})
