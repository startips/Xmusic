import { memo, useEffect, useRef, useState } from 'react'
import { Navigation } from 'react-native-navigation'

import themeState, { ThemeContext } from '../theme/state'


export default memo(({ children, componentId }: {
  children: React.ReactNode
  componentId?: string
}) => {
  const [theme, setTheme] = useState(themeState.theme)
  const isVisibleRef = useRef(true)
  const pendingThemeRef = useRef<LX.ActiveTheme | null>(null)
  const rafIdRef = useRef<number | null>(null)

  useEffect(() => {
    const flushTheme = (nextTheme: LX.ActiveTheme) => {
      if (rafIdRef.current != null) {
        cancelAnimationFrame(rafIdRef.current)
      }
      rafIdRef.current = requestAnimationFrame(() => {
        rafIdRef.current = null
        setTheme(nextTheme)
      })
    }

    const handleUpdateTheme = (nextTheme: LX.ActiveTheme) => {
      if (!isVisibleRef.current) {
        pendingThemeRef.current = nextTheme
        return
      }
      pendingThemeRef.current = null
      flushTheme(nextTheme)
    }

    global.state_event.on('themeUpdated', handleUpdateTheme)
    const sub = componentId
      ? Navigation.events().registerComponentListener(
        {
          componentDidAppear: () => {
            isVisibleRef.current = true
            const pending = pendingThemeRef.current
            if (pending) {
              pendingThemeRef.current = null
              setTheme(pending)
            }
          },
          componentDidDisappear: () => {
            isVisibleRef.current = false
          },
        },
        componentId,
      )
      : null

    return () => {
      global.state_event.off('themeUpdated', handleUpdateTheme)
      sub?.remove()
      if (rafIdRef.current != null) {
        cancelAnimationFrame(rafIdRef.current)
        rafIdRef.current = null
      }
    }
  }, [componentId])

  return (
    <ThemeContext.Provider value={theme}>
      {children}
    </ThemeContext.Provider>
  )
})
