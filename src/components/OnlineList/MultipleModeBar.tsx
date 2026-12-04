import { forwardRef, useImperativeHandle, useRef } from 'react'
import MultiSelectBar, { type MultiSelectBarType } from '@/components/common/MultiSelectBar'
import { createStyle } from '@/utils/tools'
import { scaleSizeH } from '@/utils/pixelRatio'
import { type COMPONENT_IDS } from '@/config/constant'
import { type InitState as CommonState } from '@/store/common/state'

export const MULTI_SELECT_BAR_HEIGHT = scaleSizeH(44)
export const MULTI_SELECT_BAR_OFFSET = MULTI_SELECT_BAR_HEIGHT + scaleSizeH(12)

export interface MultipleModeBarProps {
  onSelectAll: (isAll: boolean) => void
  onExitSelectMode: () => void
  onPlayLater?: () => void
  onAdd?: () => void
  activeTabId?: CommonState['navActiveId']
  hostScreen?: COMPONENT_IDS
}

export interface MultipleModeBarType {
  show: () => void
  setIsSelectAll: (isAll: boolean) => void
  setSelectedCount: (count: number) => void
  exitSelectMode: () => void
}

export default forwardRef<MultipleModeBarType, MultipleModeBarProps>((props, ref) => {
  const barRef = useRef<MultiSelectBarType>(null)

  useImperativeHandle(ref, () => ({
    show() {
      barRef.current?.show()
    },
    setIsSelectAll(isAll) {
      barRef.current?.setIsSelectAll(isAll)
    },
    setSelectedCount(count) {
      barRef.current?.setSelectedCount(count)
    },
    exitSelectMode() {
      barRef.current?.exitSelectMode()
    },
  }))

  return (
    <MultiSelectBar
      ref={barRef}
      slideFrom={20}
      wrapperStyle={styles.wrapper}
      barStyle={styles.bar}
      {...props}
    />
  )
})

const styles = createStyle({
  wrapper: {
    bottom: 0,
  },
  bar: {
    marginHorizontal: 12,
    marginBottom: 8,
    height: 44,
  },
})
