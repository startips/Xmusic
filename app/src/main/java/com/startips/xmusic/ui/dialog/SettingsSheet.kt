package com.startips.xmusic.ui.dialog

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Leaderboard
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import com.startips.xmusic.ui.components.m3e.XmusicFilledTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.startips.xmusic.R
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.core.AppLanguage
import com.startips.xmusic.core.LocaleManager
import com.startips.xmusic.data.download.DownloadTaskItem
import com.startips.xmusic.data.download.TrackDownloadManager
import com.startips.xmusic.data.local.LocalScanState
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.SongListItem
import com.startips.xmusic.data.musicsdk.common.formatPlayTime
import com.startips.xmusic.playback.PlaybackProgressState
import com.startips.xmusic.playback.PlaybackUiState
import com.startips.xmusic.data.storage.AppSettings
import com.startips.xmusic.data.storage.CacheManagerRepository
import com.startips.xmusic.data.storage.CacheStats
import com.startips.xmusic.data.storage.ThemeMode
import com.startips.xmusic.data.storage.UserPlaylistInfo
import com.startips.xmusic.data.script.UserApiInfo
import com.startips.xmusic.data.script.UserApiStatus
import com.startips.xmusic.ui.components.m3e.ExpressiveButton
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonGroup
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonSize
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonVariant
import com.startips.xmusic.ui.components.m3e.ExpressiveGroupOption
import com.startips.xmusic.ui.components.m3e.ExpressiveIconButton
import com.startips.xmusic.ui.components.m3e.ExpressiveIconMotion
import com.startips.xmusic.ui.components.m3e.ExpressiveSwitch
import com.startips.xmusic.ui.components.m3e.FluidBackdrop
import com.startips.xmusic.ui.components.m3e.SegmentedCardGroup
import com.startips.xmusic.ui.components.m3e.SegmentedCardItem
import com.startips.xmusic.ui.components.m3e.XmusicLoadingIndicator
import com.startips.xmusic.ui.components.m3e.XmusicSheetHeader
import com.startips.xmusic.ui.components.player.MiniWavyProgressBar
import com.startips.xmusic.ui.screen.detail.PlayDetailOverlay
import com.startips.xmusic.ui.screen.home.LeaderboardScreen
import com.startips.xmusic.ui.screen.home.MyLibraryScreen
import com.startips.xmusic.ui.screen.home.SearchScreen
import com.startips.xmusic.ui.screen.home.SongListScreen
import com.startips.xmusic.ui.theme.LocalXmusicHaptics
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import com.startips.xmusic.ui.theme.LocalXmusicExtraColors
import com.startips.xmusic.ui.theme.XmusicColorEngine
import com.startips.xmusic.ui.theme.XmusicMotion
import com.startips.xmusic.ui.theme.XmusicRadius
import com.startips.xmusic.ui.theme.XmusicSecondaryWeight
import com.startips.xmusic.ui.theme.XmusicSpacing
import com.startips.xmusic.ui.theme.XmusicTheme
import com.startips.xmusic.ui.theme.XmusicThemeSeeds
import com.startips.xmusic.core.util.BatteryOptimizationUtil
import com.startips.xmusic.core.util.HapticType
import com.startips.xmusic.data.log.AppLogRepository
import com.startips.xmusic.widget.XmusicCapsuleWidgetProvider
import com.startips.xmusic.widget.XmusicCardWidgetProvider
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import androidx.compose.ui.platform.LocalResources

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun SettingsSheetContent(
  settings: AppSettings,
  apis: List<UserApiInfo>,
  apiStatus: UserApiStatus,
  cacheStats: CacheStats,
  onOpenEqualizer: () -> Unit,
  onOpenBackupSync: () -> Unit,
  onOpenUpdate: () -> Unit,
  onOpenRuntimeLog: () -> Unit = {},
  onClose: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val context = LocalContext.current
  val resources = LocalResources.current
  val haptics = LocalXmusicHaptics.current
  val scope = rememberCoroutineScope()

  var urlInput by rememberSaveable { mutableStateOf("") }
  var importing by remember { mutableStateOf(false) }
  var importError by remember { mutableStateOf<String?>(null) }
  val storedCacheGb = remember(settings.cacheMaxSizeMb) {
    if (settings.cacheMaxSizeMb <= 0) 0 else (settings.cacheMaxSizeMb / 1024.0).roundToInt().coerceIn(1, 64)
  }
  var cacheGbInput by remember(settings.cacheMaxSizeMb) { mutableStateOf(storedCacheGb.toString()) }
  var widgetPinMessage by remember { mutableStateOf<String?>(null) }
  var desktopLyricPermTip by remember { mutableStateOf<String?>(null) }
  var notificationsGranted by remember { mutableStateOf(true) }
  var batteryUnrestricted by remember { mutableStateOf(false) }
  var overlayGranted by remember { mutableStateOf(false) }
  var contentReady by remember { mutableStateOf(false) }
  val logFileSizeBytes by AppGraph.appLogRepository.logFileSizeBytes.collectAsState()
  val logEntries by AppGraph.appLogRepository.entries.collectAsState()
  val lifecycleOwner = LocalLifecycleOwner.current

  fun refreshPermissions() {
    scope.launch {
      val (battery, overlay, notif) = withContext(Dispatchers.Default) {
        Triple(
          BatteryOptimizationUtil.isIgnoringBatteryOptimization(context, context.packageName),
          AppGraph.desktopLyricOverlay.hasOverlayPermission(),
          AppGraph.permissionHelper.isNotificationsEnabled(),
        )
      }
      batteryUnrestricted = battery
      overlayGranted = overlay
      notificationsGranted = notif
    }
  }

  val notifPermLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.RequestPermission(),
  ) { granted ->
    scope.launch {
      val enabled = granted || AppGraph.permissionHelper.isNotificationsEnabled()
      notificationsGranted = enabled
      if (!enabled) {
        AppGraph.permissionHelper.openNotificationPermissionActivity()
      }
    }
  }

  LaunchedEffect(Unit) {
    withFrameNanos {}
    contentReady = true
    AppGraph.cacheManagerRepository.refreshStats()
    refreshPermissions()
  }

  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        refreshPermissions()
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  fun importSource(url: String) {
    if (importing) return
    val cleanUrl = url.trim()
    if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) {
      importError = resources.getString(R.string.user_api_btn_import_online_input_tip)
      return
    }
    importing = true
    importError = null
    scope.launch {
      try {
        AppGraph.userApiRepository.importFromUrl(cleanUrl)
        urlInput = ""
      } catch (e: Exception) {
        importError = e.message ?: resources.getString(R.string.user_api_add_failed_tip)
      } finally {
        importing = false
      }
    }
  }

  fun importOnlineOrClipboard() {
    if (importing) return
    val typed = urlInput.trim()
    if (typed.isNotEmpty()) {
      importSource(typed)
      return
    }
    val clipText = runCatching {
      val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
      cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
    }.getOrNull().orEmpty()
    if (clipText.startsWith("http://") || clipText.startsWith("https://")) {
      urlInput = clipText
      importSource(clipText)
    } else {
      importError = resources.getString(R.string.user_api_btn_import_online_input_tip)
    }
  }

  val localScriptLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.OpenDocument(),
  ) { uri ->
    if (uri == null || importing) return@rememberLauncherForActivityResult
    importing = true
    importError = null
    scope.launch {
      try {
        val text = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
          ?: throw IllegalArgumentException(resources.getString(R.string.user_api_add_failed_tip))
        AppGraph.userApiRepository.importFromScript(text)
      } catch (e: Exception) {
        importError = e.message ?: resources.getString(R.string.user_api_add_failed_tip)
      } finally {
        importing = false
      }
    }
  }

  fun commitCacheGb() {
    val parsed = cacheGbInput.trim().toIntOrNull()
    val gb = (parsed ?: 1).coerceIn(0, 64)
    cacheGbInput = gb.toString()
    AppGraph.settingsRepository.update { it.copy(cacheMaxSizeMb = gb * 1024) }
  }

  val sectionGap = XmusicSpacing.md - 2.dp

  LazyColumn(
    modifier = Modifier
      .fillMaxWidth()
      .fillMaxHeight(0.88f)
      .semantics { testTagsAsResourceId = true }
      .testTag("settings_sheet"),
    contentPadding = PaddingValues(
      start = XmusicSpacing.md,
      end = XmusicSpacing.md,
      bottom = XmusicSpacing.xl,
    ),
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    item(key = "header") {
      XmusicSheetHeader(
        title = stringResource(R.string.nav_setting),
        onClose = onClose,
        closeTestTag = "settings_close",
        modifier = Modifier.padding(bottom = sectionGap),
      )
    }

    // Custom Music Source (UserApi)
    if (contentReady) {
    item(key = "source_import") {
      SegmentedCardItem(index = 0, count = 4, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(XmusicSpacing.md)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(
                text = stringResource(R.string.setting_basic_source),
                color = scheme.onSurface,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.SemiBold,
              )
              val statusLabel = when (apiStatus) {
                is UserApiStatus.Ready -> "${apiStatus.name} · ${stringResource(R.string.setting_basic_source_status_success)}"
                is UserApiStatus.Initializing -> stringResource(R.string.setting_basic_source_status_initing)
                is UserApiStatus.Failed -> "${stringResource(R.string.setting_basic_source_status_failed)}: ${apiStatus.error}"
                UserApiStatus.Idle -> stringResource(R.string.setting_basic_source_title)
              }
              Text(
                text = statusLabel,
                color = when (apiStatus) {
                  is UserApiStatus.Ready -> scheme.primary
                  is UserApiStatus.Failed -> scheme.error
                  else -> scheme.onSurfaceVariant
                },
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                  .padding(start = 8.dp)
                  .testTag("settings_api_status"),
              )
            }

            Spacer(Modifier.height(XmusicSpacing.xs))

            XmusicFilledTextField(
              value = urlInput,
              onValueChange = {
                urlInput = it
                importError = null
              },
              singleLine = true,
              label = { Text(stringResource(R.string.user_api_btn_import_online_input_tip), fontSize = 12.sp) },
              placeholder = { Text("https://.../script.js", fontSize = 12.sp) },
              trailingIcon = if (urlInput.isNotBlank()) {
                {
                  IconButton(onClick = { urlInput = "" }) {
                    Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                  }
                }
              } else null,
              modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_url_input"),
            )

            Spacer(Modifier.height(XmusicSpacing.xs))

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              ExpressiveButton(
                text = if (importing) "..." else stringResource(R.string.user_api_btn_import_online),
                onClick = { importOnlineOrClipboard() },
                enabled = !importing,
                variant = ExpressiveButtonVariant.Filled,
                size = ExpressiveButtonSize.Sm,
                modifier = Modifier.testTag("btn_import_source"),
              )
              ExpressiveButton(
                text = stringResource(R.string.user_api_btn_import_local),
                onClick = { localScriptLauncher.launch(arrayOf("*/*")) },
                enabled = !importing,
                variant = ExpressiveButtonVariant.Tonal,
                size = ExpressiveButtonSize.Sm,
                modifier = Modifier.testTag("btn_import_local_source"),
              )
              if (importing) {
                XmusicLoadingIndicator(size = 22.dp, contained = false)
              }
            }

            if (importError != null) {
              Spacer(Modifier.height(6.dp))
              Text(
                text = importError.orEmpty(),
                color = scheme.error,
                fontSize = 12.sp,
              )
            }

            if (apis.isNotEmpty()) {
              Spacer(Modifier.height(XmusicSpacing.sm))
              apis.forEach { api ->
                val isSelected = settings.apiSource == api.id
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_api_item_${api.id}")
                    .clip(RoundedCornerShape(XmusicRadius.sm))
                    .background(if (isSelected) scheme.primaryContainer.copy(alpha = 0.65f) else scheme.surfaceContainerHigh)
                    .clickable { AppGraph.userApiRepository.activateApi(api.id) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  if (isSelected) {
                    Icon(
                      imageVector = Icons.Rounded.CheckCircle,
                      contentDescription = null,
                      tint = scheme.primary,
                      modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                  }
                  Column(modifier = Modifier.weight(1f)) {
                    Text(
                      text = "${api.name} ${api.version}".trim(),
                      color = scheme.onSurface,
                      fontSize = 14.sp,
                      fontWeight = FontWeight.Medium,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                    if (api.description.isNotBlank()) {
                      Text(
                        text = api.description,
                        color = scheme.onSurfaceVariant,
                        fontSize = 12.sp,
                        fontWeight = XmusicSecondaryWeight,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                      )
                    }
                  }
                  IconButton(
                    onClick = { AppGraph.userApiRepository.removeApi(api.id) },
                    modifier = Modifier
                      .size(32.dp)
                      .testTag("settings_api_delete_${api.id}"),
                  ) {
                    Icon(
                      imageVector = Icons.Rounded.DeleteOutline,
                      contentDescription = null,
                      tint = scheme.onSurfaceVariant,
                      modifier = Modifier.size(17.dp),
                    )
                  }
                }
                Spacer(Modifier.height(4.dp))
              }
            }
          }
      }
    }

    item(key = "source_quality") {
      SegmentedCardItem(index = 1, count = 4, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(XmusicSpacing.md)) {
            Text(
              text = stringResource(R.string.setting_play_play_quality),
              color = scheme.onSurface,
              fontSize = 15.5.sp,
              fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(XmusicSpacing.xs))
            ExpressiveButtonGroup(
              options = listOf(
                ExpressiveGroupOption("128k", "SD", testTag = "quality_128k"),
                ExpressiveGroupOption("320k", "HQ", testTag = "quality_320k"),
                ExpressiveGroupOption("flac", "SQ", testTag = "quality_flac"),
                ExpressiveGroupOption("flac24bit", "HR", testTag = "quality_flac24bit"),
              ),
              selectedId = settings.playQuality,
              onSelect = { q -> AppGraph.settingsRepository.update { it.copy(playQuality = q) } },
              modifier = Modifier.fillMaxWidth(),
            )
          }
      }
    }

    item(key = "source_lyric_trans") {
      SegmentedCardItem(index = 2, count = 4, modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = XmusicSpacing.md, vertical = XmusicSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = stringResource(R.string.setting_play_show_translation),
              color = scheme.onSurface,
              fontSize = 15.sp,
              fontWeight = FontWeight.Medium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f).padding(end = XmusicSpacing.sm),
            )
            ExpressiveSwitch(
              checked = settings.showLyricTranslation,
              onCheckedChange = { enabled ->
                AppGraph.settingsRepository.update { it.copy(showLyricTranslation = enabled) }
              },
            )
          }
      }
    }

    item(key = "source_lyric_roma") {
      SegmentedCardItem(
        index = 3,
        count = 4,
        modifier = Modifier
          .fillMaxWidth()
          .padding(bottom = sectionGap),
      ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = XmusicSpacing.md, vertical = XmusicSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = stringResource(R.string.setting_play_show_roma),
              color = scheme.onSurface,
              fontSize = 15.sp,
              fontWeight = FontWeight.Medium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f).padding(end = XmusicSpacing.sm),
            )
            ExpressiveSwitch(
              checked = settings.showLyricRoma,
              onCheckedChange = { enabled ->
                AppGraph.settingsRepository.update { it.copy(showLyricRoma = enabled) }
              },
            )
          }
        }
    }

    // Theme & Appearance
    item(key = "theme_mode") {
      SegmentedCardItem(index = 0, count = 7, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(XmusicSpacing.md)) {
            Text(
              text = stringResource(R.string.setting_basic_theme_mode),
              color = scheme.onSurface,
              fontSize = 15.5.sp,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(XmusicSpacing.xs))
            ExpressiveButtonGroup(
              options = listOf(
                ExpressiveGroupOption(ThemeMode.SYSTEM, stringResource(R.string.setting_basic_theme_mode_system), testTag = "theme_system"),
                ExpressiveGroupOption(ThemeMode.LIGHT, stringResource(R.string.setting_basic_theme_mode_light), testTag = "theme_light"),
                ExpressiveGroupOption(ThemeMode.DARK, stringResource(R.string.setting_basic_theme_mode_dark), testTag = "theme_dark"),
              ),
              selectedId = settings.themeMode,
              onSelect = { mode ->
                AppGraph.settingsRepository.update { it.copy(themeMode = mode) }
              },
              modifier = Modifier.fillMaxWidth(),
            )
          }
      }
    }

    item(key = "theme_seed") {
      val extra = LocalXmusicExtraColors.current
      val supportsDynamic = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
      val dynamicPreview = remember(supportsDynamic, extra.isDark, context) {
        if (supportsDynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
          val ds = if (extra.isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
          Triple(ds.primary, ds.primaryContainer, ds.tertiary)
        } else {
          null
        }
      }
      SegmentedCardItem(index = 1, count = 7, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(XmusicSpacing.md)) {
            Text(
              text = stringResource(R.string.setting_basic_theme_seed),
              color = scheme.onSurface,
              fontSize = 15.5.sp,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(XmusicSpacing.xs))
            LazyRow(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(XmusicSpacing.xs),
            ) {
              if (dynamicPreview != null) {
                item(key = "seed_dynamic") {
                  val selected = !settings.dynamicCoverColor && settings.themeSeedId == XmusicThemeSeeds.DYNAMIC_SEED_ID
                  TriToneSwatchItem(
                    label = stringResource(R.string.setting_basic_theme_seed_dynamic),
                    topColor = dynamicPreview.first,
                    bottomLeftColor = dynamicPreview.second,
                    bottomRightColor = dynamicPreview.third,
                    selected = selected,
                    testTag = "seed_dynamic",
                    onClick = {
                      haptics.perform(HapticType.TICK)
                      AppGraph.settingsRepository.update {
                        it.copy(
                          themeSeedId = XmusicThemeSeeds.DYNAMIC_SEED_ID,
                          customSeedColor = null,
                          dynamicCoverColor = false,
                        )
                      }
                    },
                  )
                }
              }
              XmusicThemeSeeds.options.forEach { option ->
                item(key = "seed_${option.id}") {
                  val selected = !settings.dynamicCoverColor && settings.themeSeedId == option.id
                  val previewPalette = remember(option.seed, extra.isDark) {
                    XmusicColorEngine.buildPalette(option.seed, extra.isDark).colorScheme
                  }
                  TriToneSwatchItem(
                    label = stringResource(option.nameRes),
                    topColor = previewPalette.primary,
                    bottomLeftColor = previewPalette.primaryContainer,
                    bottomRightColor = previewPalette.tertiary,
                    selected = selected,
                    testTag = "seed_${option.id}",
                    onClick = {
                      haptics.perform(HapticType.TICK)
                      AppGraph.settingsRepository.update {
                        it.copy(themeSeedId = option.id, customSeedColor = null, dynamicCoverColor = false)
                      }
                    },
                  )
                }
              }
            }
          }
      }
    }

    item(key = "theme_dynamic_cover") {
      SegmentedCardItem(index = 2, count = 7, modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = XmusicSpacing.md, vertical = XmusicSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = stringResource(R.string.setting_basic_theme_dynamic_cover_color),
              color = scheme.onSurface,
              fontSize = 15.sp,
              fontWeight = FontWeight.Medium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f).padding(end = XmusicSpacing.sm),
            )
            ExpressiveSwitch(
              checked = settings.dynamicCoverColor,
              onCheckedChange = { enabled ->
                AppGraph.settingsRepository.update { it.copy(dynamicCoverColor = enabled) }
              },
              modifier = Modifier.testTag("settings_dynamic_cover_color_switch"),
            )
          }
      }
    }

    item(key = "theme_dynamic_bg") {
      SegmentedCardItem(index = 3, count = 7, modifier = Modifier.fillMaxWidth()) {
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
              fontSize = 15.sp,
              fontWeight = FontWeight.Medium,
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
    }

    item(key = "theme_show_album") {
      SegmentedCardItem(index = 4, count = 7, modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = XmusicSpacing.md, vertical = XmusicSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = stringResource(R.string.setting_list_show_album_name),
              color = scheme.onSurface,
              fontSize = 15.sp,
              fontWeight = FontWeight.Medium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f).padding(end = XmusicSpacing.sm),
            )
            ExpressiveSwitch(
              checked = settings.showAlbumName,
              onCheckedChange = { enabled ->
                AppGraph.settingsRepository.update { it.copy(showAlbumName = enabled) }
              },
              modifier = Modifier.testTag("settings_show_album_name_switch"),
            )
          }
      }
    }

    item(key = "theme_haptics") {
      SegmentedCardItem(index = 5, count = 7, modifier = Modifier.fillMaxWidth()) {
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
              fontSize = 15.sp,
              fontWeight = FontWeight.Medium,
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

    item(key = "theme_visualizer") {
      SegmentedCardItem(
        index = 6,
        count = 7,
        modifier = Modifier
          .fillMaxWidth()
          .padding(bottom = sectionGap),
      ) {
          Column(modifier = Modifier.padding(XmusicSpacing.md)) {
            Text(
              text = stringResource(R.string.play_detail_setting_visualizer),
              color = scheme.onSurface,
              fontSize = 15.5.sp,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(XmusicSpacing.xs))
            ExpressiveButtonGroup(
              options = listOf(
                ExpressiveGroupOption("off", stringResource(R.string.play_detail_setting_visualizer_off), testTag = "vis_off"),
                ExpressiveGroupOption("ambient", stringResource(R.string.play_detail_setting_visualizer_ambient), testTag = "vis_ambient"),
                ExpressiveGroupOption("bars", stringResource(R.string.play_detail_setting_visualizer_bars), testTag = "vis_bars"),
                ExpressiveGroupOption("ribbon", stringResource(R.string.play_detail_setting_visualizer_ribbon), testTag = "vis_ribbon"),
              ),
              selectedId = settings.visualizerMode,
              onSelect = { mode ->
                AppGraph.settingsRepository.update { it.copy(visualizerMode = mode) }
              },
              modifier = Modifier.fillMaxWidth(),
            )
          }
        }
    }

    // Language
    item(key = "section_lang") {
      SegmentedCardGroup(
        modifier = Modifier
          .fillMaxWidth()
          .padding(bottom = sectionGap),
      ) {
        SegmentedCardItem(index = 0, count = 1, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(XmusicSpacing.md)) {
            Text(
              text = stringResource(R.string.setting_basic_lang),
              color = scheme.onSurface,
              fontSize = 15.5.sp,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(XmusicSpacing.xs))
            val currentLang = AppLanguage.fromSetting(settings.langId)
            ExpressiveButtonGroup(
              options = listOf(
                ExpressiveGroupOption(AppLanguage.SYSTEM, stringResource(R.string.setting_basic_theme_mode_system), testTag = "lang_system"),
                ExpressiveGroupOption(AppLanguage.ZH_CN, "简体中文", testTag = "lang_zh_cn"),
                ExpressiveGroupOption(AppLanguage.ZH_TW, "繁體中文", testTag = "lang_zh_tw"),
                ExpressiveGroupOption(AppLanguage.EN_US, "English", testTag = "lang_en_us"),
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

    // Storage & Cache Management (M3)
    item(key = "section_storage") {
      SegmentedCardGroup(
        modifier = Modifier
          .fillMaxWidth()
          .padding(bottom = sectionGap)
          .testTag("settings_storage_cache_section"),
      ) {
        SegmentedCardItem(index = 0, count = 2, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(XmusicSpacing.md)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(
                text = stringResource(R.string.setting_storage_cache),
                color = scheme.onSurface,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = CacheManagerRepository.formatBytes(cacheStats.totalCacheBytes),
                color = scheme.primary,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.testTag("settings_cache_total_text"),
              )
            }
            Spacer(Modifier.height(6.dp))
            Text(
              text = "${stringResource(R.string.settings_cache_media)}: ${CacheManagerRepository.formatBytes(cacheStats.mediaCacheBytes)} · " +
                "${stringResource(R.string.settings_cache_app)}: ${CacheManagerRepository.formatBytes(cacheStats.appCacheBytes)}",
              color = scheme.onSurfaceVariant,
              fontSize = 12.5.sp,
              fontWeight = XmusicSecondaryWeight,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Text(
              text = "${stringResource(R.string.settings_cache_downloads)}: ${CacheManagerRepository.formatBytes(cacheStats.downloadsBytes)} (${cacheStats.downloadsCount})",
              color = scheme.onSurfaceVariant,
              fontSize = 12.5.sp,
              fontWeight = XmusicSecondaryWeight,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(XmusicSpacing.xs))
            val downloadDirPath = remember(context) {
              TrackDownloadManager.resolveDownloadsDir(context).absolutePath
            }
            var downloadPathCopied by remember { mutableStateOf(false) }
            LaunchedEffect(downloadPathCopied) {
              if (downloadPathCopied) {
                delay(1800L)
                downloadPathCopied = false
              }
            }
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(XmusicRadius.sm))
                .background(scheme.surfaceContainerHigh.copy(alpha = 0.55f))
                .clickable {
                  val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                  cm?.setPrimaryClip(ClipData.newPlainText("Download Path", downloadDirPath))
                  downloadPathCopied = true
                }
                .padding(horizontal = 10.dp, vertical = 8.dp)
                .testTag("settings_download_path_row"),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(
                imageVector = Icons.Rounded.FolderOpen,
                contentDescription = null,
                tint = scheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
              )
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = if (downloadPathCopied) {
                    "${stringResource(R.string.settings_download_path)} · ${stringResource(R.string.settings_download_path_copied)}"
                  } else {
                    stringResource(R.string.settings_download_path)
                  },
                  color = if (downloadPathCopied) scheme.primary else scheme.onSurfaceVariant,
                  fontSize = 11.5.sp,
                  fontWeight = FontWeight.Medium,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = downloadDirPath,
                  color = scheme.onSurface.copy(alpha = 0.85f),
                  fontSize = 11.5.sp,
                  lineHeight = 15.sp,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.testTag("settings_download_path_text"),
                )
              }
              Icon(
                imageVector = if (downloadPathCopied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                contentDescription = stringResource(R.string.settings_download_path),
                tint = if (downloadPathCopied) scheme.primary else scheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
              )
            }
            Spacer(Modifier.height(XmusicSpacing.xs))
            ExpressiveButton(
              text = if (cacheStats.isClearing) "..." else stringResource(R.string.setting_storage_cache_clear_all),
              icon = Icons.Rounded.DeleteOutline,
              iconMotion = ExpressiveIconMotion.Shake,
              variant = ExpressiveButtonVariant.Tonal,
              size = ExpressiveButtonSize.Sm,
              enabled = !cacheStats.isClearing,
              onClick = { AppGraph.cacheManagerRepository.clearAllCaches() },
              modifier = Modifier.testTag("settings_clear_cache_btn"),
            )
          }
        }

        SegmentedCardItem(index = 1, count = 2, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(XmusicSpacing.md)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(
                text = stringResource(R.string.setting_storage_cache_limit),
                color = scheme.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = if (storedCacheGb <= 0) stringResource(R.string.setting_storage_cache_off) else "$storedCacheGb GB",
                color = scheme.primary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
              )
            }
            Spacer(Modifier.height(XmusicSpacing.xs))
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              XmusicFilledTextField(
                value = cacheGbInput,
                onValueChange = { raw ->
                  cacheGbInput = raw.filter { it.isDigit() }.take(2)
                },
                singleLine = true,
                placeholder = { Text("1") },
                suffix = { Text("GB", fontWeight = FontWeight.SemiBold) },
                keyboardOptions = KeyboardOptions(
                  keyboardType = KeyboardType.Number,
                  imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { commitCacheGb() }),
                modifier = Modifier
                  .weight(1f)
                  .testTag("settings_cache_gb_input"),
              )
              ExpressiveButton(
                text = stringResource(R.string.common_confirm),
                variant = ExpressiveButtonVariant.Tonal,
                size = ExpressiveButtonSize.Sm,
                onClick = { commitCacheGb() },
                modifier = Modifier.testTag("settings_cache_gb_save_btn"),
              )
            }
            Spacer(Modifier.height(4.dp))
            Text(
              text = "0 GB = ${stringResource(R.string.setting_storage_cache_off)}",
              color = scheme.onSurfaceVariant,
              fontSize = 12.5.sp,
              fontWeight = XmusicSecondaryWeight,
            )
          }
        }
      }
    }

    // Desktop Widgets Pinning (M3)
    item(key = "section_widgets") {
      SegmentedCardGroup(
        modifier = Modifier
          .fillMaxWidth()
          .padding(bottom = sectionGap)
          .testTag("settings_widgets_section"),
      ) {
        SegmentedCardItem(index = 0, count = 1, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(XmusicSpacing.md)) {
            Text(
              text = stringResource(R.string.settings_widgets_title),
              color = scheme.onSurface,
              fontSize = 15.5.sp,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(XmusicSpacing.xs))
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              ExpressiveButton(
                text = stringResource(R.string.settings_widget_pin_capsule),
                variant = ExpressiveButtonVariant.Tonal,
                size = ExpressiveButtonSize.Sm,
                onClick = {
                  val mgr = AppWidgetManager.getInstance(context)
                  val supported = mgr != null && mgr.isRequestPinAppWidgetSupported &&
                    mgr.requestPinAppWidget(ComponentName(context, XmusicCapsuleWidgetProvider::class.java), null, null)
                  widgetPinMessage = resources.getString(
                    if (supported) R.string.settings_widget_pin_requested else R.string.settings_widget_pin_unsupported,
                  )
                },
                modifier = Modifier
                  .weight(1f)
                  .testTag("btn_pin_widget_capsule"),
              )
              ExpressiveButton(
                text = stringResource(R.string.settings_widget_pin_card),
                variant = ExpressiveButtonVariant.Tonal,
                size = ExpressiveButtonSize.Sm,
                onClick = {
                  val mgr = AppWidgetManager.getInstance(context)
                  val supported = mgr != null && mgr.isRequestPinAppWidgetSupported &&
                    mgr.requestPinAppWidget(ComponentName(context, XmusicCardWidgetProvider::class.java), null, null)
                  widgetPinMessage = resources.getString(
                    if (supported) R.string.settings_widget_pin_requested else R.string.settings_widget_pin_unsupported,
                  )
                },
                modifier = Modifier
                  .weight(1f)
                  .testTag("btn_pin_widget_card"),
              )
            }
            if (widgetPinMessage != null) {
              Spacer(Modifier.height(6.dp))
              Text(
                text = widgetPinMessage.orEmpty(),
                color = scheme.onSurfaceVariant,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                modifier = Modifier.testTag("settings_widget_pin_feedback"),
              )
            }
          }
        }
      }
    }

    // M4 Audio Effects, Transitions & Lyrics
    item(key = "section_audio") {
      SegmentedCardGroup(
        modifier = Modifier
          .fillMaxWidth()
          .padding(bottom = sectionGap)
          .testTag("settings_m4_audio_section"),
      ) {
        SegmentedCardItem(index = 0, count = 5, modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = XmusicSpacing.md, vertical = XmusicSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f).padding(end = XmusicSpacing.sm)) {
              Text(
                text = stringResource(R.string.eq_title),
                color = scheme.onSurface,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = stringResource(if (settings.eqEnabled) R.string.eq_on else R.string.eq_off),
                color = if (settings.eqEnabled) scheme.primary else scheme.onSurfaceVariant,
                fontSize = 12.5.sp,
                fontWeight = XmusicSecondaryWeight,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            ExpressiveButton(
              text = stringResource(R.string.eq_open_btn),
              icon = Icons.Rounded.Tune,
              iconMotion = ExpressiveIconMotion.Wiggle,
              variant = ExpressiveButtonVariant.Tonal,
              size = ExpressiveButtonSize.Sm,
              onClick = onOpenEqualizer,
              modifier = Modifier.testTag("settings_open_eq_btn"),
            )
          }
        }

        SegmentedCardItem(index = 1, count = 5, modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = XmusicSpacing.md, vertical = XmusicSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = stringResource(R.string.setting_player_save_play_time),
              color = scheme.onSurface,
              fontSize = 15.sp,
              fontWeight = FontWeight.Medium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f).padding(end = XmusicSpacing.sm),
            )
            ExpressiveSwitch(
              checked = settings.savePlayTime,
              onCheckedChange = { enabled ->
                AppGraph.settingsRepository.update { it.copy(savePlayTime = enabled) }
              },
              modifier = Modifier.testTag("settings_save_play_time_switch"),
            )
          }
        }

        SegmentedCardItem(index = 2, count = 5, modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = XmusicSpacing.md, vertical = XmusicSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f).padding(end = XmusicSpacing.sm)) {
              Text(
                text = stringResource(R.string.setting_play_crossfade),
                color = scheme.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = if (settings.crossfadeDurationSec > 0) "2s" else stringResource(R.string.setting_storage_cache_off),
                color = if (settings.crossfadeDurationSec > 0) scheme.primary else scheme.onSurfaceVariant,
                fontSize = 12.5.sp,
                fontWeight = XmusicSecondaryWeight,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            ExpressiveSwitch(
              checked = settings.crossfadeDurationSec > 0,
              onCheckedChange = { enabled ->
                AppGraph.settingsRepository.update { it.copy(crossfadeDurationSec = if (enabled) 2 else 0) }
              },
              modifier = Modifier.testTag("settings_crossfade_switch"),
            )
          }
        }

        SegmentedCardItem(index = 3, count = 5, modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = XmusicSpacing.md, vertical = XmusicSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = stringResource(R.string.setting_play_show_bluetooth_lyric),
              color = scheme.onSurface,
              fontSize = 15.sp,
              fontWeight = FontWeight.Medium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f).padding(end = XmusicSpacing.sm),
            )
            ExpressiveSwitch(
              checked = settings.showBluetoothLyric,
              onCheckedChange = { enabled ->
                AppGraph.settingsRepository.update { it.copy(showBluetoothLyric = enabled) }
              },
              modifier = Modifier.testTag("settings_bluetooth_lyric_switch"),
            )
          }
        }

        SegmentedCardItem(index = 4, count = 5, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(horizontal = XmusicSpacing.md, vertical = XmusicSpacing.sm)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Column(modifier = Modifier.weight(1f).padding(end = XmusicSpacing.sm)) {
                Text(
                  text = stringResource(R.string.settings_desktop_lyric),
                  color = scheme.onSurface,
                  fontSize = 15.sp,
                  fontWeight = FontWeight.Medium,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = stringResource(R.string.settings_desktop_lyric_desc),
                  color = scheme.onSurfaceVariant,
                  fontSize = 12.5.sp,
                  fontWeight = XmusicSecondaryWeight,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              ExpressiveSwitch(
                checked = settings.desktopLyricEnabled,
                onCheckedChange = { enabled ->
                  if (enabled && !AppGraph.desktopLyricOverlay.hasOverlayPermission()) {
                    desktopLyricPermTip = resources.getString(R.string.settings_desktop_lyric_perm_tip)
                    runCatching {
                      context.startActivity(
                        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                          .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                      )
                    }
                  } else {
                    desktopLyricPermTip = null
                    AppGraph.settingsRepository.update { it.copy(desktopLyricEnabled = enabled) }
                  }
                },
                modifier = Modifier.testTag("settings_desktop_lyric_switch"),
              )
            }
            if (settings.desktopLyricEnabled) {
              Spacer(Modifier.height(6.dp))
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Text(
                  text = stringResource(R.string.settings_desktop_lyric_lock),
                  color = scheme.onSurfaceVariant,
                  fontSize = 13.sp,
                  modifier = Modifier.weight(1f),
                )
                ExpressiveSwitch(
                  checked = settings.desktopLyricLocked,
                  onCheckedChange = { locked ->
                    AppGraph.settingsRepository.update { it.copy(desktopLyricLocked = locked) }
                  },
                  modifier = Modifier.testTag("settings_desktop_lyric_lock_switch"),
                )
              }
            }
            if (desktopLyricPermTip != null) {
              Spacer(Modifier.height(4.dp))
              Text(
                text = desktopLyricPermTip.orEmpty(),
                color = scheme.primary,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
              )
            }
          }
        }
      }
    }

    // M4 Backup, WebDAV & LX Sync
    item(key = "section_backup") {
      SegmentedCardGroup(
        modifier = Modifier
          .fillMaxWidth()
          .padding(bottom = sectionGap)
          .testTag("settings_m4_backup_sync_section"),
      ) {
        SegmentedCardItem(index = 0, count = 1, modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = XmusicSpacing.md, vertical = XmusicSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f).padding(end = XmusicSpacing.sm)) {
              Text(
                text = stringResource(R.string.setting_backup),
                color = scheme.onSurface,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = "${stringResource(R.string.setting_webdav_title)} · ${stringResource(R.string.setting_sync)}",
                color = scheme.onSurfaceVariant,
                fontSize = 12.5.sp,
                fontWeight = XmusicSecondaryWeight,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            ExpressiveButton(
              text = stringResource(R.string.setting_backup),
              icon = Icons.Rounded.Backup,
              variant = ExpressiveButtonVariant.Tonal,
              size = ExpressiveButtonSize.Sm,
              onClick = onOpenBackupSync,
              modifier = Modifier.testTag("settings_open_backup_sync_btn"),
            )
          }
        }
      }
    }

    // M4 Permissions & In-App Updates
    item(key = "section_permissions_update") {
      SegmentedCardGroup(
        modifier = Modifier
          .fillMaxWidth()
          .testTag("settings_m4_permissions_update_section"),
      ) {
        SegmentedCardItem(index = 0, count = 5, modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clickable {
                BatteryOptimizationUtil.requestIgnoreBatteryOptimization(context, context.packageName)
                batteryUnrestricted = BatteryOptimizationUtil.isIgnoringBatteryOptimization(context, context.packageName)
              }
              .padding(horizontal = XmusicSpacing.md, vertical = XmusicSpacing.sm)
              .testTag("settings_perm_battery_row"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Icon(Icons.Rounded.BatteryChargingFull, contentDescription = null, tint = scheme.primary)
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = stringResource(R.string.settings_perm_battery),
                color = scheme.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = stringResource(
                  if (batteryUnrestricted) R.string.settings_perm_battery_unrestricted
                  else R.string.settings_perm_battery_restricted,
                ),
                color = if (batteryUnrestricted) scheme.primary else scheme.onSurfaceVariant,
                fontSize = 12.5.sp,
                fontWeight = XmusicSecondaryWeight,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        }

        SegmentedCardItem(index = 1, count = 5, modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clickable {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationsGranted) {
                  notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                  scope.launch {
                    AppGraph.permissionHelper.openNotificationPermissionActivity()
                    notificationsGranted = AppGraph.permissionHelper.isNotificationsEnabled()
                  }
                }
              }
              .padding(horizontal = XmusicSpacing.md, vertical = XmusicSpacing.sm)
              .testTag("settings_perm_notif_row"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Icon(Icons.Rounded.Notifications, contentDescription = null, tint = scheme.primary)
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = stringResource(R.string.settings_perm_notification),
                color = scheme.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = stringResource(
                  if (notificationsGranted) R.string.settings_perm_granted
                  else R.string.settings_perm_not_granted,
                ),
                color = if (notificationsGranted) scheme.primary else scheme.onSurfaceVariant,
                fontSize = 12.5.sp,
                fontWeight = XmusicSecondaryWeight,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        }

        SegmentedCardItem(index = 2, count = 5, modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clickable {
                runCatching {
                  context.startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                  )
                }
                overlayGranted = AppGraph.desktopLyricOverlay.hasOverlayPermission()
              }
              .padding(horizontal = XmusicSpacing.md, vertical = XmusicSpacing.sm)
              .testTag("settings_perm_overlay_row"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Icon(Icons.Rounded.PictureInPictureAlt, contentDescription = null, tint = scheme.primary)
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = stringResource(R.string.settings_perm_overlay),
                color = scheme.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = stringResource(
                  if (overlayGranted) R.string.settings_perm_granted
                  else R.string.settings_perm_not_granted,
                ),
                color = if (overlayGranted) scheme.primary else scheme.onSurfaceVariant,
                fontSize = 12.5.sp,
                fontWeight = XmusicSecondaryWeight,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        }

        SegmentedCardItem(index = 3, count = 5, modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = XmusicSpacing.md, vertical = XmusicSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f).padding(end = XmusicSpacing.sm)) {
              Text(
                text = stringResource(R.string.setting_version),
                color = scheme.onSurface,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = stringResource(
                  if (settings.updateChannel == "dev") R.string.setting_version_channel_dev
                  else R.string.setting_version_channel_stable,
                ),
                color = scheme.onSurfaceVariant,
                fontSize = 12.5.sp,
                fontWeight = XmusicSecondaryWeight,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            ExpressiveButton(
              text = stringResource(R.string.version_check_btn),
              icon = Icons.Rounded.SystemUpdate,
              iconMotion = ExpressiveIconMotion.SpinFull,
              variant = ExpressiveButtonVariant.Tonal,
              size = ExpressiveButtonSize.Sm,
              onClick = onOpenUpdate,
              modifier = Modifier.testTag("settings_open_update_btn"),
            )
          }
        }

        SegmentedCardItem(index = 4, count = 5, modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clickable {
                haptics.perform(HapticType.TICK)
                onOpenRuntimeLog()
              }
              .padding(horizontal = XmusicSpacing.md, vertical = XmusicSpacing.sm)
              .testTag("settings_runtime_log_row"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Icon(Icons.Rounded.Description, contentDescription = null, tint = scheme.primary)
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = stringResource(R.string.runtime_log_title),
                color = scheme.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = "${AppLogRepository.formatByteSize(logFileSizeBytes)} / 5 MB · ${logEntries.size}",
                color = scheme.onSurfaceVariant,
                fontSize = 12.5.sp,
                fontWeight = XmusicSecondaryWeight,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            ExpressiveButton(
              text = stringResource(R.string.setting_other_log_btn_show),
              variant = ExpressiveButtonVariant.Tonal,
              size = ExpressiveButtonSize.Sm,
              onClick = onOpenRuntimeLog,
              modifier = Modifier.testTag("settings_open_runtime_log_btn"),
            )
          }
        }
      }
    }
    }
  }
}

@Composable
private fun TriToneSwatchItem(
  label: String,
  topColor: androidx.compose.ui.graphics.Color,
  bottomLeftColor: androidx.compose.ui.graphics.Color,
  bottomRightColor: androidx.compose.ui.graphics.Color,
  selected: Boolean,
  testTag: String,
  onClick: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  val scale by animateFloatAsState(
    targetValue = when {
      pressed -> 0.91f
      selected -> 1.06f
      else -> 1f
    },
    animationSpec = if (pressed) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
    label = "swatchScale",
  )

  Column(
    modifier = Modifier
      .width(56.dp)
      .testTag(testTag)
      .clip(RoundedCornerShape(XmusicRadius.sm))
      .clickable(
        interactionSource = interactionSource,
        indication = null,
        onClick = onClick,
      )
      .padding(vertical = 6.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Box(
      modifier = Modifier
        .size(34.dp)
        .graphicsLayer {
          scaleX = scale
          scaleY = scale
        }
        .clip(CircleShape)
        .then(
          if (selected) Modifier.border(2.dp, scheme.primary, CircleShape)
          else Modifier,
        ),
      contentAlignment = Alignment.Center,
    ) {
      Canvas(modifier = Modifier.fillMaxSize()) {
        val diameter = size.minDimension
        val arcSize = Size(diameter, diameter)
        val topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
        // Top half: primary
        drawArc(
          color = topColor,
          startAngle = 180f,
          sweepAngle = 180f,
          useCenter = true,
          topLeft = topLeft,
          size = arcSize,
        )
        // Bottom-left quadrant: primaryContainer
        drawArc(
          color = bottomLeftColor,
          startAngle = 90f,
          sweepAngle = 90f,
          useCenter = true,
          topLeft = topLeft,
          size = arcSize,
        )
        // Bottom-right quadrant: tertiary
        drawArc(
          color = bottomRightColor,
          startAngle = 0f,
          sweepAngle = 90f,
          useCenter = true,
          topLeft = topLeft,
          size = arcSize,
        )
      }
      androidx.compose.animation.AnimatedVisibility(
        visible = selected,
        enter = androidx.compose.animation.scaleIn(
          initialScale = 0.4f,
          animationSpec = XmusicMotion.expressiveBounce(),
        ) + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(120)),
        exit = androidx.compose.animation.scaleOut(
          targetScale = 0.5f,
          animationSpec = androidx.compose.animation.core.tween(90),
        ) + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(90)),
      ) {
        Box(
          modifier = Modifier
            .size(18.dp)
            .clip(CircleShape)
            .background(scheme.primary),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.Check,
            contentDescription = null,
            tint = scheme.onPrimary,
            modifier = Modifier.size(12.dp),
          )
        }
      }
    }
    Spacer(Modifier.height(4.dp))
    Text(
      text = label,
      color = if (selected) scheme.onSurface else scheme.onSurfaceVariant,
      fontSize = 11.5.sp,
      fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}
