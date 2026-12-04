import { memo, useRef } from 'react'
import { View, Pressable } from 'react-native'
import { LIST_ITEM_HEIGHT } from '@/config/constant'
import { Icon } from '@/components/common/Icon'
import { createStyle, type RowInfo } from '@/utils/tools'
import { useTheme } from '@/store/theme/hook'
import { useAssertApiSupport } from '@/store/common/hook'
import { scaleSizeH } from '@/utils/pixelRatio'
import Text from '@/components/common/Text'
import Badge from '@/components/common/Badge'
import { M3Radius, withAlpha } from '@/theme/m3'

export const ITEM_HEIGHT = scaleSizeH(LIST_ITEM_HEIGHT)


export default memo(({ item, index, activeIndex, onPress, onShowMenu, onLongPress, isSelected, isMultiSelectMode, rowInfo, isShowAlbumName, isShowInterval, searchHighlight = 0 }: {
  item: LX.Music.MusicInfo
  index: number
  activeIndex: number
  onPress: (item: LX.Music.MusicInfo, index: number) => void
  onLongPress: (item: LX.Music.MusicInfo, index: number) => void
  onShowMenu: (item: LX.Music.MusicInfo, index: number, position: { x: number, y: number, w: number, h: number }) => void
  isSelected: boolean
  isMultiSelectMode: boolean
  rowInfo: RowInfo
  isShowAlbumName: boolean
  isShowInterval: boolean
  searchHighlight?: 0 | 1 | 2
}) => {
  const theme = useTheme()

  const isSupported = useAssertApiSupport(item.source)
  const moreButtonRef = useRef<View>(null)
  const handleShowMenu = () => {
    if (moreButtonRef.current?.measure) {
      moreButtonRef.current.measure((fx, fy, width, height, px, py) => {
        onShowMenu(item, index, { x: Math.ceil(px), y: Math.ceil(py), w: Math.ceil(width), h: Math.ceil(height) })
      })
    }
  }
  const active = activeIndex == index
  const isFocusedMatch = searchHighlight === 2
  const isMatch = searchHighlight === 1

  const singer = `${item.singer}${isShowAlbumName && item.meta.albumName ? ` · ${item.meta.albumName}` : ''}`
  const rowBg = isSelected
    ? theme['m3-primary-container']
    : isFocusedMatch
      ? withAlpha(theme['m3-secondary-container'], 0.92)
      : active
        ? withAlpha(theme['m3-primary-container'], 0.65)
        : isMatch
          ? withAlpha(theme['m3-secondary-container'], 0.36)
          : 'transparent'

  const titleColor = isSelected
    ? theme['m3-on-primary-container']
    : isFocusedMatch
      ? theme['m3-primary']
      : active
        ? theme['m3-on-primary-container']
        : theme['m3-on-surface']

  return (
    <View style={{ ...styles.listItem, width: rowInfo.rowWidth, height: ITEM_HEIGHT, opacity: isSupported ? 1 : 0.5 }}>
      <View
        style={{
          ...styles.rowInner,
          backgroundColor: rowBg,
          ...(isFocusedMatch && !isSelected
            ? { borderWidth: 1.2, borderColor: withAlpha(theme['m3-primary'], 0.65) }
            : null),
        }}
      >
        <Pressable
          style={styles.listItemLeft}
          android_ripple={{ color: withAlpha(theme['m3-primary'], 0.14) }}
          onPress={() => { onPress(item, index) }}
          onLongPress={() => { onLongPress(item, index) }}
        >
          {
            active
              ? <Icon style={styles.sn} name="play-outline" size={14} color={theme['m3-primary']} />
              : <Text style={styles.sn} size={13} color={isFocusedMatch ? theme['m3-primary'] : theme['m3-on-surface-variant']}>{index + 1}</Text>
          }
          <View style={styles.itemInfo}>
            <Text
              size={15}
              style={active || isFocusedMatch ? styles.titleActive : styles.titleText}
              color={titleColor}
              numberOfLines={1}
            >
              {item.name}
            </Text>
            <View style={styles.listItemSingle}>
              <Badge>{item.source.toUpperCase()}</Badge>
              <Text
                style={styles.listItemSingleText}
                size={12}
                color={isSelected || active ? theme['m3-on-primary-container'] : theme['m3-on-surface-variant']}
                numberOfLines={1}
              >
                {singer}
              </Text>
            </View>
          </View>
          {
            isShowInterval ? (
              <Text style={styles.intervalText} size={12} color={isSelected || active ? theme['m3-on-primary-container'] : theme['m3-on-surface-variant']}>{item.interval}</Text>
            ) : null
          }
        </Pressable>
        <View ref={moreButtonRef} collapsable={false} style={styles.moreButtonWrap}>
          {isMultiSelectMode
            ? (
                <Pressable
                  onPress={() => { onPress(item, index) }}
                  android_ripple={{ color: withAlpha(theme['m3-primary'], 0.14), borderless: true }}
                  style={styles.moreButton}
                >
                  <Icon
                    name={isSelected ? 'checkbox-marked' : 'checkbox-blank-outline'}
                    color={isSelected ? theme['m3-primary'] : theme['m3-on-surface-variant']}
                    size={17}
                  />
                </Pressable>
              )
            : (
                <Pressable
                  onPress={handleShowMenu}
                  android_ripple={{ color: withAlpha(theme['m3-on-surface'], 0.12), borderless: true }}
                  style={styles.moreButton}
                >
                  <Icon name="dots-vertical" color={isSelected || active ? theme['m3-on-primary-container'] : theme['m3-on-surface-variant']} size={13} />
                </Pressable>
              )}
        </View>
      </View>
    </View>
  )
}, (prevProps, nextProps) => {
  return !!(prevProps.item === nextProps.item &&
    prevProps.index === nextProps.index &&
    prevProps.rowInfo.rowWidth === nextProps.rowInfo.rowWidth &&
    prevProps.isShowAlbumName === nextProps.isShowAlbumName &&
    prevProps.isShowInterval === nextProps.isShowInterval &&
    prevProps.searchHighlight === nextProps.searchHighlight &&
    prevProps.isMultiSelectMode === nextProps.isMultiSelectMode &&
    (prevProps.activeIndex === prevProps.index) === (nextProps.activeIndex === nextProps.index) &&
    prevProps.isSelected === nextProps.isSelected
  )
})


const styles = createStyle({
  listItem: {
    paddingHorizontal: 8,
    paddingVertical: 2,
  },
  rowInner: {
    flex: 1,
    flexDirection: 'row',
    flexWrap: 'nowrap',
    borderRadius: M3Radius.md,
    overflow: 'hidden',
    alignItems: 'center',
  },
  listItemLeft: {
    flex: 1,
    flexGrow: 1,
    flexShrink: 1,
    flexDirection: 'row',
    alignItems: 'center',
    paddingLeft: 4,
    paddingRight: 4,
    height: '100%',
  },
  sn: {
    width: 34,
    textAlign: 'center',
    paddingLeft: 3,
    paddingRight: 3,
    fontWeight: '500',
  },
  itemInfo: {
    flexGrow: 1,
    flexShrink: 1,
    paddingRight: 6,
  },
  titleText: {
    fontWeight: '500',
  },
  titleActive: {
    fontWeight: '700',
  },
  listItemSingle: {
    paddingTop: 3,
    flexDirection: 'row',
    alignItems: 'center',
  },
  listItemSingleText: {
    flexGrow: 0,
    flexShrink: 1,
    fontWeight: '400',
  },
  intervalText: {
    flexShrink: 0,
    fontVariant: ['tabular-nums'],
    paddingLeft: 4,
    paddingRight: 2,
  },
  listItemRight: {
    flexGrow: 0,
    flexShrink: 0,
    flexBasis: 'auto',
    justifyContent: 'center',
  },
  moreButtonWrap: {
    width: 38,
    height: 38,
    marginRight: 2,
    borderRadius: M3Radius.full,
    overflow: 'hidden',
    justifyContent: 'center',
    alignItems: 'center',
  },
  moreButton: {
    width: '100%',
    height: '100%',
    justifyContent: 'center',
    alignItems: 'center',
  },
})
