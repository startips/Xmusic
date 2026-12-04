import { getAppearance, getIsSupportedAutoTheme, onAppearanceChange } from '@/utils/tools'
import { setShouldUseDarkColors, applyThemeByMode } from '@/core/theme'
import StatusBar from '@/components/common/StatusBar'
import { navigations } from '@/navigation'
import { toOpaqueColor } from '@/theme/m3'

export default async(setting: LX.AppSetting) => {
  let lastIsDark: boolean | null = null
  let lastSurfaceBg = ''

  global.state_event.on('themeUpdated', (theme) => {
    const surfaceBg = toOpaqueColor(theme['c-main-background'] || theme['c-content-background'])
    const darkChanged = lastIsDark !== theme.isDark
    if (darkChanged) {
      lastIsDark = theme.isDark
      StatusBar.setBarStyle(theme.isDark ? 'light-content' : 'dark-content')
    }
    if (darkChanged || lastSurfaceBg !== surfaceBg) {
      lastSurfaceBg = surfaceBg
      navigations.syncScreenNavigationTheme(theme)
    }
  })

  global.state_event.on('configUpdated', (keys) => {
    if (
      keys.includes('common.themeMode') ||
      keys.includes('theme.id') ||
      keys.includes('theme.dynamicCoverColor')
    ) applyThemeByMode()
  })

  if (getIsSupportedAutoTheme()) {
    setShouldUseDarkColors(getAppearance() == 'dark')

    onAppearanceChange(color => {
      setShouldUseDarkColors((color ?? 'light') == 'dark')
    })
  }

  applyThemeByMode()
}
