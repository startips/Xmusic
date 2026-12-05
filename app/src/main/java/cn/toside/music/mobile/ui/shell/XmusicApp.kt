package cn.toside.music.mobile.ui.shell

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Leaderboard
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.toside.music.mobile.R
import cn.toside.music.mobile.core.AppGraph
import cn.toside.music.mobile.core.AppLanguage
import cn.toside.music.mobile.core.LocaleManager
import cn.toside.music.mobile.data.storage.AppSettings
import cn.toside.music.mobile.data.storage.ThemeMode
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButton
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonGroup
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonSize
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonVariant
import cn.toside.music.mobile.ui.components.m3e.ExpressiveGroupOption
import cn.toside.music.mobile.ui.components.m3e.ExpressiveIconButton
import cn.toside.music.mobile.ui.components.m3e.ExpressiveSwitch
import cn.toside.music.mobile.ui.components.m3e.FluidBackdrop
import cn.toside.music.mobile.ui.components.m3e.SegmentedCardGroup
import cn.toside.music.mobile.ui.components.m3e.SegmentedCardItem
import cn.toside.music.mobile.ui.theme.LocalXmusicHaptics
import cn.toside.music.mobile.ui.theme.XmusicMotion
import cn.toside.music.mobile.ui.theme.XmusicRadius
import cn.toside.music.mobile.ui.theme.XmusicSpacing
import cn.toside.music.mobile.ui.theme.XmusicTheme
import cn.toside.music.mobile.ui.theme.XmusicThemeSeeds
import cn.toside.music.mobile.utils.HapticType
import kotlin.math.roundToInt

enum class HomeTab(
  val tag: String,
  @param:StringRes val labelRes: Int,
  val icon: ImageVector,
) {
  SEARCH("nav_search", R.string.nav_search, Icons.Rounded.Search),
  SONGLIST("nav_songlist", R.string.nav_songlist, Icons.Rounded.Album),
  TOP("nav_top", R.string.nav_top, Icons.Rounded.Leaderboard),
  LOVE("nav_love", R.string.nav_love, Icons.Rounded.Favorite),
}

@OptIn(ExperimentalComposeUiApi::class, ExperimentalMaterial3Api::class)
@Composable
fun XmusicApp() {
  val settings by AppGraph.settingsRepository.settings.collectAsStateWithLifecycle()
  var activeTab by rememberSaveable { mutableStateOf(HomeTab.SEARCH) }
  var showSettingsSheet by rememberSaveable { mutableStateOf(false) }
  var demoPlaying by rememberSaveable { mutableStateOf(false) }

  XmusicTheme(settings = settings) {
    val scheme = MaterialTheme.colorScheme
    BoxWithConstraints(
      modifier = Modifier
        .fillMaxSize()
        .background(scheme.background)
        .semantics { testTagsAsResourceId = true },
    ) {
      val isHorizontal = maxWidth >= 600.dp && (maxWidth / maxHeight) > 1.15f

      FluidBackdrop(
        enabled = settings.dynamicBg,
        playing = demoPlaying,
        occluded = showSettingsSheet,
        modifier = Modifier.fillMaxSize(),
      )

      if (isHorizontal) {
        Row(modifier = Modifier.fillMaxSize()) {
          val safeInsets = WindowInsets.safeDrawing.asPaddingValues()
          NavigationRail(
            containerColor = scheme.surfaceContainerLow,
            modifier = Modifier
              .fillMaxHeight()
              .padding(top = safeInsets.calculateTopPadding()),
          ) {
            Spacer(Modifier.height(XmusicSpacing.md))
            HomeTab.entries.forEach { tab ->
              NavigationRailItem(
                selected = activeTab == tab,
                onClick = { activeTab = tab },
                icon = { Icon(tab.icon, contentDescription = stringResource(tab.labelRes)) },
                label = {
                  Text(
                    text = stringResource(tab.labelRes),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                },
                modifier = Modifier.testTag(tab.tag),
              )
            }
          }
          Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
            HomeTopBar(
              title = stringResource(activeTab.labelRes),
              onOpenSettings = { showSettingsSheet = true },
            )
            HomePlaceholderBody(
              tab = activeTab,
              modifier = Modifier.weight(1f).fillMaxWidth(),
            )
            FloatingPlayerBar(
              isPlaying = demoPlaying,
              onTogglePlay = { demoPlaying = !demoPlaying },
              isHorizontal = true,
            )
          }
        }
      } else {
        Column(modifier = Modifier.fillMaxSize()) {
          HomeTopBar(
            title = stringResource(activeTab.labelRes),
            onOpenSettings = { showSettingsSheet = true },
          )
          HomePlaceholderBody(
            tab = activeTab,
            modifier = Modifier.weight(1f).fillMaxWidth(),
          )
          FloatingPlayerBar(
            isPlaying = demoPlaying,
            onTogglePlay = { demoPlaying = !demoPlaying },
            isHorizontal = false,
          )
          BottomNavBar(
            activeTab = activeTab,
            onSelectTab = { activeTab = it },
          )
        }
      }

      if (showSettingsSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
          onDismissRequest = { showSettingsSheet = false },
          sheetState = sheetState,
          containerColor = scheme.surfaceContainerLow,
          scrimColor = scheme.scrim,
          shape = RoundedCornerShape(topStart = XmusicRadius.xl, topEnd = XmusicRadius.xl),
        ) {
          M0SettingsSheetContent(
            settings = settings,
            onClose = { showSettingsSheet = false },
          )
        }
      }
    }
  }
}

@Composable
private fun HomeTopBar(
  title: String,
  onOpenSettings: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(top = statusBarTop)
      .height(52.dp)
      .padding(horizontal = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    AnimatedContent(
      targetState = title,
      transitionSpec = {
        (slideInHorizontally { 24 } + fadeIn()) togetherWith (slideOutHorizontally { -24 } + fadeOut())
      },
      label = "headerTitle",
      modifier = Modifier.weight(1f).padding(end = XmusicSpacing.xs),
    ) { targetTitle ->
      Text(
        text = targetTitle,
        color = scheme.onSurface,
        fontSize = 21.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }

    ExpressiveIconButton(
      onClick = onOpenSettings,
      size = 40.dp,
      backgroundColor = scheme.surfaceContainer,
      contentColor = scheme.onSurfaceVariant,
      icon = Icons.Rounded.Settings,
      iconSize = 19.dp,
      contentDescription = stringResource(R.string.nav_setting),
      modifier = Modifier.testTag("btn_settings"),
    )
  }
}

@Composable
private fun HomePlaceholderBody(
  tab: HomeTab,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  Box(
    modifier = modifier.padding(horizontal = XmusicSpacing.md),
    contentAlignment = Alignment.Center,
  ) {
    SegmentedCardGroup(modifier = Modifier.fillMaxWidth()) {
      SegmentedCardItem(index = 0, count = 2, modifier = Modifier.fillMaxWidth()) {
        Row(
          modifier = Modifier.padding(XmusicSpacing.md),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(XmusicSpacing.sm),
        ) {
          Box(
            modifier = Modifier
              .size(44.dp)
              .clip(RoundedCornerShape(XmusicRadius.sm))
              .background(scheme.primaryContainer),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              imageVector = tab.icon,
              contentDescription = null,
              tint = scheme.onPrimaryContainer,
            )
          }
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = stringResource(tab.labelRes),
              color = scheme.onSurface,
              fontSize = 16.sp,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
              text = "Xmusic v4.0 · Jetpack Compose + M3 Expressive (M0)",
              color = scheme.onSurfaceVariant,
              fontSize = 12.sp,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
      SegmentedCardItem(index = 1, count = 2, modifier = Modifier.fillMaxWidth()) {
        Row(
          modifier = Modifier.padding(XmusicSpacing.md),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(XmusicSpacing.xs),
        ) {
          Icon(
            imageVector = Icons.Rounded.Equalizer,
            contentDescription = null,
            tint = scheme.primary,
            modifier = Modifier.size(18.dp),
          )
          Text(
            text = stringResource(R.string.setting_basic_theme_desc),
            color = scheme.onSurfaceVariant,
            fontSize = 12.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
          )
        }
      }
    }
  }
}

@Composable
private fun FloatingPlayerBar(
  isPlaying: Boolean,
  onTogglePlay: () -> Unit,
  isHorizontal: Boolean,
) {
  val scheme = MaterialTheme.colorScheme
  val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
  val bottomMargin = if (isHorizontal) 14.dp + navBottom else 8.dp

  Surface(
    shape = RoundedCornerShape(22.dp),
    color = scheme.surfaceContainerHigh,
    shadowElevation = 4.dp,
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 10.dp)
      .padding(top = 4.dp, bottom = bottomMargin),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(vertical = 7.dp, horizontal = 9.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Box(
        modifier = Modifier
          .size(44.dp)
          .clip(RoundedCornerShape(14.dp))
          .background(scheme.primaryContainer),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = Icons.Rounded.MusicNote,
          contentDescription = null,
          tint = scheme.onPrimaryContainer,
        )
      }
      Column(
        modifier = Modifier
          .weight(1f)
          .padding(horizontal = 10.dp),
      ) {
        Text(
          text = "Xmusic Compose v4",
          color = scheme.onSurface,
          fontSize = 15.sp,
          fontWeight = FontWeight.Medium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = stringResource(R.string.widget_card_idle_artist),
          color = scheme.onSurfaceVariant,
          fontSize = 12.sp,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        ExpressiveIconButton(
          onClick = onTogglePlay,
          active = isPlaying,
          size = 38.dp,
          backgroundColor = scheme.primary,
          contentColor = scheme.onPrimary,
          icon = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
          iconSize = 20.dp,
          contentDescription = stringResource(if (isPlaying) R.string.widget_action_pause else R.string.widget_action_play),
          modifier = Modifier.testTag("player_bar_toggle"),
        )
        ExpressiveIconButton(
          onClick = {},
          size = 36.dp,
          backgroundColor = scheme.surfaceContainerHighest,
          contentColor = scheme.onSurfaceVariant,
          icon = Icons.Rounded.SkipNext,
          iconSize = 19.dp,
          contentDescription = stringResource(R.string.widget_action_next),
        )
        ExpressiveIconButton(
          onClick = {},
          size = 36.dp,
          backgroundColor = scheme.surfaceContainerHighest,
          contentColor = scheme.onSurfaceVariant,
          icon = Icons.AutoMirrored.Rounded.QueueMusic,
          iconSize = 18.dp,
        )
      }
    }
  }
}

@Composable
private fun BottomNavBar(
  activeTab: HomeTab,
  onSelectTab: (HomeTab) -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val haptics = LocalXmusicHaptics.current
  val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
  val density = LocalDensity.current
  val pillWidth = 58.dp
  val pillHeight = 30.dp

  var rowWidthPx by remember { mutableStateOf(0) }
  val slotWidthDp = with(density) {
    if (rowWidthPx > 0) (rowWidthPx / HomeTab.entries.size.toFloat()).toDp() else 80.dp
  }
  val activeIndex = HomeTab.entries.indexOf(activeTab).coerceAtLeast(0)
  val targetOffsetDp = slotWidthDp * activeIndex + (slotWidthDp - pillWidth) / 2f
  val animatedOffset by animateDpAsState(
    targetValue = targetOffsetDp,
    animationSpec = spring(
      dampingRatio = 0.68f,
      stiffness = Spring.StiffnessMediumLow,
    ),
    label = "navPillX",
  )

  Box(
    modifier = Modifier
      .fillMaxWidth()
      .background(scheme.surfaceContainerLow)
      .padding(horizontal = 8.dp)
      .padding(top = 10.dp, bottom = 8.dp + navBottom),
  ) {
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .onSizeChanged { rowWidthPx = it.width },
    ) {
      if (rowWidthPx > 0) {
        Box(
          modifier = Modifier
            .offset { IntOffset(animatedOffset.roundToPx(), 0) }
            .size(width = pillWidth, height = pillHeight)
            .clip(CircleShape)
            .background(scheme.secondaryContainer),
        )
      }

      Row(modifier = Modifier.fillMaxWidth()) {
        HomeTab.entries.forEach { tab ->
          val active = tab == activeTab
          val interactionSource = remember(tab) { MutableInteractionSource() }
          val pressed by interactionSource.collectIsPressedAsState()
          val pressScale by animateFloatAsState(
            targetValue = if (pressed) 0.91f else 1f,
            animationSpec = if (pressed) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
            label = "navTabScale",
          )

          Column(
            modifier = Modifier
              .weight(1f)
              .testTag(tab.tag)
              .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
              }
              .clickable(
                interactionSource = interactionSource,
                indication = null,
              ) {
                if (!active) {
                  haptics.perform(HapticType.TICK)
                  onSelectTab(tab)
                }
              },
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            Box(
              modifier = Modifier
                .size(width = pillWidth, height = pillHeight)
                .padding(bottom = 3.dp),
              contentAlignment = Alignment.Center,
            ) {
              Icon(
                imageVector = tab.icon,
                contentDescription = stringResource(tab.labelRes),
                tint = if (active) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
              )
            }
            Text(
              text = stringResource(tab.labelRes),
              color = if (active) scheme.onSurface else scheme.onSurfaceVariant,
              fontSize = 11.sp,
              fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun M0SettingsSheetContent(
  settings: AppSettings,
  onClose: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val haptics = LocalXmusicHaptics.current

  LazyColumn(
    modifier = Modifier.fillMaxWidth(),
    contentPadding = PaddingValues(
      start = XmusicSpacing.md,
      end = XmusicSpacing.md,
      bottom = XmusicSpacing.xl,
    ),
    verticalArrangement = Arrangement.spacedBy(XmusicSpacing.md),
  ) {
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = stringResource(R.string.nav_setting),
          color = scheme.onSurface,
          fontSize = 20.sp,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        ExpressiveButton(
          text = "OK",
          onClick = onClose,
          variant = ExpressiveButtonVariant.Tonal,
          size = ExpressiveButtonSize.Sm,
          icon = Icons.AutoMirrored.Rounded.ArrowBack,
        )
      }
    }

    item {
      SegmentedCardGroup(modifier = Modifier.fillMaxWidth()) {
        SegmentedCardItem(index = 0, count = 4, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(XmusicSpacing.md)) {
            Text(
              text = stringResource(R.string.setting_basic_theme_mode),
              color = scheme.onSurface,
              fontSize = 14.sp,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(XmusicSpacing.xs))
            ExpressiveButtonGroup(
              options = listOf(
                ExpressiveGroupOption(ThemeMode.SYSTEM, stringResource(R.string.setting_basic_theme_mode_system)),
                ExpressiveGroupOption(ThemeMode.LIGHT, stringResource(R.string.setting_basic_theme_mode_light)),
                ExpressiveGroupOption(ThemeMode.DARK, stringResource(R.string.setting_basic_theme_mode_dark)),
              ),
              selectedId = settings.themeMode,
              onSelect = { mode ->
                AppGraph.settingsRepository.update { it.copy(themeMode = mode) }
              },
              modifier = Modifier.fillMaxWidth(),
            )
          }
        }

        SegmentedCardItem(index = 1, count = 4, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(XmusicSpacing.md)) {
            Text(
              text = stringResource(R.string.setting_basic_theme_seed),
              color = scheme.onSurface,
              fontSize = 14.sp,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(XmusicSpacing.xs))
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(XmusicSpacing.xs),
            ) {
              XmusicThemeSeeds.options.forEach { option ->
                val selected = settings.themeSeedId == option.id && settings.customSeedColor == null
                Column(
                  modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(XmusicRadius.sm))
                    .clickable {
                      haptics.perform(HapticType.TICK)
                      AppGraph.settingsRepository.update {
                        it.copy(themeSeedId = option.id, customSeedColor = null)
                      }
                    }
                    .padding(vertical = 6.dp),
                  horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                  Box(
                    modifier = Modifier
                      .size(28.dp)
                      .clip(CircleShape)
                      .background(option.seed)
                      .then(
                        if (selected) Modifier.border(2.5.dp, scheme.onSurface, CircleShape)
                        else Modifier,
                      ),
                  )
                  Spacer(Modifier.height(4.dp))
                  Text(
                    text = stringResource(option.nameRes),
                    color = if (selected) scheme.onSurface else scheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
              }
            }
          }
        }

        SegmentedCardItem(index = 2, count = 4, modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = XmusicSpacing.md, vertical = XmusicSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = stringResource(R.string.setting_basic_theme_dynamic_bg),
              color = scheme.onSurface,
              fontSize = 14.sp,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f).padding(end = XmusicSpacing.sm),
            )
            ExpressiveSwitch(
              checked = settings.dynamicBg,
              onCheckedChange = { enabled ->
                AppGraph.settingsRepository.update { it.copy(dynamicBg = enabled) }
              },
            )
          }
        }

        SegmentedCardItem(index = 3, count = 4, modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = XmusicSpacing.md, vertical = XmusicSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = stringResource(R.string.setting_common_enable_haptics),
              color = scheme.onSurface,
              fontSize = 14.sp,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f).padding(end = XmusicSpacing.sm),
            )
            ExpressiveSwitch(
              checked = settings.enableHaptics,
              onCheckedChange = { enabled ->
                AppGraph.settingsRepository.update { it.copy(enableHaptics = enabled) }
              },
            )
          }
        }
      }
    }

    item {
      SegmentedCardGroup(modifier = Modifier.fillMaxWidth()) {
        SegmentedCardItem(index = 0, count = 1, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(XmusicSpacing.md)) {
            Text(
              text = stringResource(R.string.setting_basic_lang),
              color = scheme.onSurface,
              fontSize = 14.sp,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(XmusicSpacing.xs))
            val currentLang = AppLanguage.fromSetting(settings.langId)
            ExpressiveButtonGroup(
              options = listOf(
                ExpressiveGroupOption(AppLanguage.SYSTEM, stringResource(R.string.setting_basic_theme_mode_system)),
                ExpressiveGroupOption(AppLanguage.ZH_CN, "简体中文"),
                ExpressiveGroupOption(AppLanguage.ZH_TW, "繁體中文"),
                ExpressiveGroupOption(AppLanguage.EN_US, "English"),
              ),
              selectedId = currentLang,
              onSelect = { lang ->
                AppGraph.settingsRepository.update { it.copy(langId = lang.settingValue) }
                LocaleManager.applyLanguage(lang.settingValue)
              },
              modifier = Modifier.fillMaxWidth(),
            )
          }
        }
      }
    }
  }
}
