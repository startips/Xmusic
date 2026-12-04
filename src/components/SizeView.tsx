import { memo, useCallback, useRef, useEffect } from 'react'
import { type LayoutChangeEvent, StyleSheet, View, StatusBar, Dimensions, Keyboard } from 'react-native'
import commonState from '@/store/common/state'
import settingState from '@/store/setting/state'
import { setNavigationBarHeight, setSafeAreaInsets, setStatusbarHeight } from '@/core/common'
import { getNavigationBarHeight, getSafeAreaInsets, onDisplayChange } from '@/utils/nativeModules/utils'
import { windowSizeTools, getWindowSize } from '@/utils/windowSizeTools'

const pxToDp = (px: number, scale: number) => Math.round((px / scale) * 100) / 100

const resolveStatusbarHeight = (winHeight: number, layoutHeight: number, topInsetDp: number, hasRootInsets: boolean) => {
  if (hasRootInsets) {
    if (settingState.setting['common.alwaysKeepStatusbarHeight']) {
      return Math.max(topInsetDp, StatusBar.currentHeight ?? 0)
    }
    return topInsetDp
  }
  return (!settingState.setting['common.alwaysKeepStatusbarHeight'] &&
          parseFloat(winHeight.toFixed(2)) >= parseFloat(layoutHeight.toFixed(2)))
    ? 0
    : (StatusBar.currentHeight ?? 0)
}

let latestMeasureSeq = 0
const mountedSizeViews: symbol[] = []
const topListeners = new Set<() => void>()
const isTopSizeView = (id: symbol) => mountedSizeViews[mountedSizeViews.length - 1] === id

const sameOrientation = (w1: number, h1: number, w2: number, h2: number) => (w1 > h1) === (w2 > h2)

export default memo(() => {
  const instanceId = useRef(Symbol('SizeView')).current
  const viewRef = useRef<View>(null)
  const sizeRef = useRef({ winHeight: 0, layoutHeight: 0, topInsetDp: 0, hasRootInsets: false })
  const lastLayoutRef = useRef({ width: 0, height: 0 })
  const retryTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null)

  const runMeasure = useCallback((layoutWidth: number, layoutHeight: number) => {
    if (layoutWidth <= 0 || layoutHeight <= 0 || !isTopSizeView(instanceId)) return
    const seq = ++latestMeasureSeq
    void Promise.all([getWindowSize(), getNavigationBarHeight(), getSafeAreaInsets()]).then(([size, navBarPx, rawSafe]) => {
      if (seq !== latestMeasureSeq || !isTopSizeView(instanceId)) return
      const scale = Dimensions.get('window').scale || 1
      const safeInsets = {
        top: pxToDp(rawSafe.top, scale),
        bottom: pxToDp(rawSafe.bottom, scale),
        left: pxToDp(rawSafe.left, scale),
        right: pxToDp(rawSafe.right, scale),
      }
      setSafeAreaInsets(safeInsets)

      sizeRef.current = {
        winHeight: size.height,
        layoutHeight,
        topInsetDp: safeInsets.top,
        hasRootInsets: rawSafe.hasInsets,
      }
      const height = resolveStatusbarHeight(size.height, layoutHeight, safeInsets.top, rawSafe.hasInsets)

      if (commonState.statusbarHeight != height) {
        setStatusbarHeight(height)
      }
      const navHeight = pxToDp(navBarPx, scale)
      if (commonState.navigationBarHeight != navHeight) {
        setNavigationBarHeight(navHeight)
      }
      // Do not overwrite window aspect ratio with IME-shrunk height when keyboard is open or opening
      const kbVisible = typeof Keyboard.isVisible === 'function' ? Keyboard.isVisible() : false
      const currentSize = windowSizeTools.getSize()
      const isLikelyImeShrink = currentSize.width > 0 &&
        Math.abs(layoutWidth - currentSize.width) < 1 &&
        size.height > 0 &&
        layoutHeight < size.height - 100
      if (!kbVisible && !isLikelyImeShrink) {
        if (currentSize.width != Math.round(layoutWidth) || currentSize.height != Math.round(layoutHeight)) {
          windowSizeTools.setWindowSize(layoutWidth, layoutHeight)
        }
      }
    })
  }, [instanceId])

  const scheduleMeasure = useCallback((width: number, height: number) => {
    if (!isTopSizeView(instanceId)) return
    runMeasure(width, height)
    // Android may finish applying rotated DisplayCutout insets a frame after layout/rotation
    if (retryTimerRef.current) clearTimeout(retryTimerRef.current)
    retryTimerRef.current = setTimeout(() => {
      retryTimerRef.current = null
      if (!isTopSizeView(instanceId)) return
      if (viewRef.current) {
        viewRef.current.measure((_x, _y, mw, mh) => {
          if (!isTopSizeView(instanceId)) return
          if (mw > 0 && mh > 0) {
            lastLayoutRef.current = { width: mw, height: mh }
            runMeasure(mw, mh)
          } else {
            const w = lastLayoutRef.current.width || width
            const h = lastLayoutRef.current.height || height
            runMeasure(w, h)
          }
        })
      } else {
        const w = lastLayoutRef.current.width || width
        const h = lastLayoutRef.current.height || height
        runMeasure(w, h)
      }
    }, 120)
  }, [instanceId, runMeasure])

  const measureRootLayout = useCallback((fallbackWin?: { width: number, height: number }) => {
    if (!isTopSizeView(instanceId)) return
    const applyFallback = () => {
      const last = lastLayoutRef.current
      if (last.width > 0 && last.height > 0 &&
        (!fallbackWin || fallbackWin.width <= 0 || fallbackWin.height <= 0 || sameOrientation(last.width, last.height, fallbackWin.width, fallbackWin.height))) {
        scheduleMeasure(last.width, last.height)
        return
      }
      const win = fallbackWin && fallbackWin.width > 0 && fallbackWin.height > 0 ? fallbackWin : Dimensions.get('window')
      if (win.width > 0 && win.height > 0) {
        scheduleMeasure(win.width, win.height)
      }
    }

    if (viewRef.current) {
      viewRef.current.measure((_x, _y, mw, mh) => {
        if (!isTopSizeView(instanceId)) return
        if (mw > 0 && mh > 0) {
          if (fallbackWin && fallbackWin.width > 0 && fallbackWin.height > 0 && !sameOrientation(mw, mh, fallbackWin.width, fallbackWin.height)) {
            scheduleMeasure(fallbackWin.width, fallbackWin.height)
          } else {
            lastLayoutRef.current = { width: mw, height: mh }
            scheduleMeasure(mw, mh)
          }
          return
        }
        applyFallback()
      })
    } else {
      applyFallback()
    }
  }, [instanceId, scheduleMeasure])

  const handleLayout = useCallback(({ nativeEvent: { layout } }: LayoutChangeEvent) => {
    if (lastLayoutRef.current.width === layout.width && lastLayoutRef.current.height === layout.height) return
    lastLayoutRef.current = { width: layout.width, height: layout.height }
    if (!isTopSizeView(instanceId)) return
    scheduleMeasure(layout.width, layout.height)
  }, [instanceId, scheduleMeasure])

  useEffect(() => {
    mountedSizeViews.push(instanceId)
    const triggerTopMeasure = () => {
      measureRootLayout()
    }
    topListeners.add(triggerTopMeasure)

    const subscription = Dimensions.addEventListener('change', ({ window }) => {
      measureRootLayout(window)
    })

    const unlistenDisplay = onDisplayChange(() => {
      measureRootLayout(Dimensions.get('window'))
    })

    const handleSettingUpdate = (keys: Array<keyof LX.AppSetting>) => {
      if (!isTopSizeView(instanceId)) return
      if (!keys.includes('common.alwaysKeepStatusbarHeight') || !sizeRef.current.layoutHeight) return
      const { winHeight, layoutHeight, topInsetDp, hasRootInsets } = sizeRef.current
      const height = resolveStatusbarHeight(winHeight, layoutHeight, topInsetDp, hasRootInsets)
      if (commonState.statusbarHeight != height) {
        setStatusbarHeight(height)
      }
    }
    global.state_event.on('configUpdated', handleSettingUpdate)

    return () => {
      topListeners.delete(triggerTopMeasure)
      const idx = mountedSizeViews.indexOf(instanceId)
      const wasTop = idx === mountedSizeViews.length - 1
      if (idx >= 0) mountedSizeViews.splice(idx, 1)
      if (retryTimerRef.current) {
        clearTimeout(retryTimerRef.current)
        retryTimerRef.current = null
      }
      subscription.remove()
      unlistenDisplay()
      global.state_event.off('configUpdated', handleSettingUpdate)
      if (wasTop && mountedSizeViews.length > 0) {
        for (const fn of [...topListeners]) fn()
      }
    }
  }, [instanceId, measureRootLayout])

  return (<View ref={viewRef} collapsable={false} pointerEvents="none" style={StyleSheet.absoluteFill} onLayout={handleLayout} />)
}, () => true)
