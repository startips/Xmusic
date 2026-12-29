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
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.DataUsage
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.SyncDisabled
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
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
import com.startips.xmusic.core.util.BatteryOptimizationUtil
import com.startips.xmusic.core.util.HapticType
import com.startips.xmusic.core.util.PowerSaveMonitor
import com.startips.xmusic.data.download.TrackDownloadManager
import com.startips.xmusic.data.backup.BackupRepository
import com.startips.xmusic.data.log.AppLogRepository
import com.startips.xmusic.data.script.UserApiRepository
import com.startips.xmusic.data.script.UserApiAutoSwitchOrchestrator
import com.startips.xmusic.data.script.UserApiStatus
import com.startips.xmusic.data.storage.AppSettings
import com.startips.xmusic.data.storage.CacheManagerRepository
import com.startips.xmusic.data.storage.SettingsRepository
import com.startips.xmusic.data.storage.ThemeMode
import com.startips.xmusic.ui.components.m3e.ExpressiveButton
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonGroup
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonSize
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonVariant
import com.startips.xmusic.ui.components.m3e.ExpressiveGroupOption
import com.startips.xmusic.ui.components.m3e.ExpressiveIconButton
import com.startips.xmusic.ui.components.m3e.ExpressiveIconMotion
import com.startips.xmusic.ui.components.m3e.ExpressiveSwitch
import com.startips.xmusic.ui.components.m3e.rememberBouncyClickState
import com.startips.xmusic.ui.components.m3e.SegmentedCardItem
import com.startips.xmusic.ui.components.m3e.XmusicDialog
import com.startips.xmusic.ui.components.m3e.XmusicFilledTextField
import com.startips.xmusic.ui.components.m3e.XmusicGlass
import com.startips.xmusic.ui.components.m3e.XmusicLoadingIndicator
import com.startips.xmusic.ui.components.m3e.XmusicSheetHeader
import com.startips.xmusic.ui.theme.LocalXmusicExtraColors
import com.startips.xmusic.ui.theme.LocalXmusicHaptics
import com.startips.xmusic.ui.theme.XmusicColorEngine
import com.startips.xmusic.ui.theme.XmusicMotion
import com.startips.xmusic.ui.theme.XmusicRadius
import com.startips.xmusic.ui.theme.XmusicSecondaryWeight
import com.startips.xmusic.ui.theme.XmusicSpacing
import com.startips.xmusic.ui.theme.XmusicThemeSeeds
import com.startips.xmusic.widget.XmusicCapsuleWidgetProvider
import com.startips.xmusic.widget.XmusicCardWidgetProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal const val CACHE_LIMIT_DEFAULT_GB = 1
internal const val CACHE_LIMIT_MIN_GB = 1
internal const val CACHE_LIMIT_MAX_GB = 64

internal fun resolveDisplayCacheLimitGb(cacheMaxSizeMb: Int): Int {
  if (cacheMaxSizeMb <= 0) return CACHE_LIMIT_DEFAULT_GB
  return (cacheMaxSizeMb / 1024.0).roundToInt().coerceIn(CACHE_LIMIT_MIN_GB, CACHE_LIMIT_MAX_GB)
}

internal fun sanitizePositiveCacheGbInput(raw: String): String {
  return raw.filter { it.isDigit() }.trimStart('0').take(2)
}

internal fun parsePositiveCacheGb(raw: String): Int? {
  val clean = raw.trim()
  if (clean.isEmpty() || !clean.all { it.isDigit() }) return null
  val parsed = clean.toIntOrNull() ?: return null
  return if (parsed in CACHE_LIMIT_MIN_GB..CACHE_LIMIT_MAX_GB) parsed else null
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun SettingsSheetContent(
  settings: AppSettings,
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
  val apis by AppGraph.userApiRepository.apis.collectAsStateWithLifecycle()
  val apiStatus by AppGraph.userApiRepository.status.collectAsStateWithLifecycle()
  val apiStatusesById by AppGraph.userApiRepository.statusesById.collectAsStateWithLifecycle()
  val apiHealthSnapshots by AppGraph.userApiRepository.healthSnapshots.collectAsStateWithLifecycle()
  val orderedApis = remember(apis, settings.apiSourcePriority) {
    UserApiAutoSwitchOrchestrator.orderApisByPriority(apis, settings.apiSourcePriority)
  }
  val disabledFallbackSet = remember(settings.apiSourceDisabledFallbackIds) {
    settings.apiSourceDisabledFallbackIds.toSet()
  }
  val cacheStats by AppGraph.cacheManagerRepository.stats.collectAsStateWithLifecycle()

  var urlInput by rememberSaveable { mutableStateOf("") }
  var importing by remember { mutableStateOf(false) }
  var importError by remember { mutableStateOf<String?>(null) }
  var importExpandedOverride by rememberSaveable { mutableStateOf<Boolean?>(null) }
  val sourceImportExpanded = importExpandedOverride ?: (apis.isEmpty() && apiStatus !is UserApiStatus.Ready)

  val storedCacheGb = remember(settings.cacheMaxSizeMb) {
    resolveDisplayCacheLimitGb(settings.cacheMaxSizeMb)
  }
  var showCacheLimitDialog by rememberSaveable { mutableStateOf(false) }
  var cacheGbInput by rememberSaveable { mutableStateOf(storedCacheGb.toString()) }

  var widgetPinMessage by remember { mutableStateOf<String?>(null) }
  var desktopLyricPermTip by remember { mutableStateOf<String?>(null) }
  var permissionsExpanded by rememberSaveable { mutableStateOf(false) }
  var notificationsGranted by remember { mutableStateOf(true) }
  var batteryUnrestricted by remember { mutableStateOf(false) }
  var overlayGranted by remember { mutableStateOf(false) }
  var contentReady by remember { mutableStateOf(false) }
  val listState = rememberLazyListState()
  var lastKnownCarCardIndex by remember { mutableStateOf<Int?>(null) }
  var prevCarMode by remember { mutableStateOf(settings.carMode) }
  val updateState by AppGraph.appUpdateRepository.state.collectAsState()
  val lifecycleOwner = LocalLifecycleOwner.current

  LaunchedEffect(settings.carMode) {
    val turnedOn = !prevCarMode && settings.carMode
    prevCarMode = settings.carMode
    if (!turnedOn) return@LaunchedEffect
    // Wait for the critically-damped expand animation to settle, then only glide down
    // if the expanded Car Mode controls extend below the viewport.
    delay(220L)
    val layout = listState.layoutInfo
    val carItem = layout.visibleItemsInfo.firstOrNull { it.key == "car_mode_card" }
    if (carItem != null) {
      val overflow = (carItem.offset + carItem.size) - layout.viewportEndOffset
      if (overflow > 0) {
        listState.animateScrollBy(overflow.toFloat())
      }
    } else {
      val targetIdx = lastKnownCarCardIndex
      if (targetIdx != null && targetIdx in 0 until layout.totalItemsCount) {
        listState.animateScrollToItem((targetIdx - 1).coerceAtLeast(0))
      }
    }
  }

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
        importExpandedOverride = false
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
        val text = withContext(Dispatchers.IO) {
          context.contentResolver.openInputStream(uri)?.use { stream ->
            String(BackupRepository.readCappedBytes(stream, UserApiRepository.MAX_SCRIPT_BYTES), Charsets.UTF_8)
          }
        } ?: throw IllegalArgumentException(resources.getString(R.string.user_api_add_failed_tip))
        AppGraph.userApiRepository.importFromScript(text)
        importExpandedOverride = false
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: Exception) {
        importError = e.message ?: resources.getString(R.string.user_api_add_failed_tip)
      } finally {
        importing = false
      }
    }
  }

  val grantedPermCount = (if (batteryUnrestricted) 1 else 0) +
    (if (notificationsGranted) 1 else 0) +
    (if (overlayGranted) 1 else 0)

  LazyColumn(
    state = listState,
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
        modifier = Modifier.padding(bottom = 4.dp),
      )
    }

    if (contentReady) {
      // ================================================================
      // Section 1: Playback & Source (音源与播放)
      // ================================================================
      item(key = "hdr_playback") {
        SettingsSectionLabel(
          title = stringResource(R.string.settings_section_playback),
          topPadding = 6.dp,
        )
      }

      item(key = "playback_source") {
        SegmentedCardItem(index = 0, count = 8, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(XmusicSpacing.md)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                  text = stringResource(R.string.setting_basic_source),
                  color = scheme.onSurface,
                  fontSize = 15.sp,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                val statusLabel = when (val currentApiStatus = apiStatus) {
                  is UserApiStatus.Ready -> "${currentApiStatus.name} · ${stringResource(R.string.setting_basic_source_status_success)}"
                  is UserApiStatus.Initializing -> stringResource(R.string.setting_basic_source_status_initing)
                  is UserApiStatus.Failed -> "${stringResource(R.string.setting_basic_source_status_failed)}: ${currentApiStatus.error}"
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
                  modifier = Modifier.testTag("settings_api_status"),
                )
              }

              Row(
                modifier = Modifier
                  .clip(CircleShape)
                  .background(scheme.secondaryContainer.copy(alpha = 0.72f))
                  .clickable {
                    haptics.perform(HapticType.TICK)
                    importExpandedOverride = !sourceImportExpanded
                  }
                  .padding(horizontal = 10.dp, vertical = 5.dp)
                  .testTag("settings_source_import_toggle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
              ) {
                Icon(
                  imageVector = if (sourceImportExpanded) Icons.Rounded.Close else Icons.Rounded.Add,
                  contentDescription = null,
                  tint = scheme.onSecondaryContainer,
                  modifier = Modifier.size(14.dp),
                )
                Text(
                  text = stringResource(
                    if (sourceImportExpanded) R.string.settings_source_collapse_btn
                    else R.string.settings_source_import_btn,
                  ),
                  color = scheme.onSecondaryContainer,
                  fontSize = 12.sp,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1,
                )
              }
            }

            AnimatedVisibility(
              visible = sourceImportExpanded,
              enter = expandVertically(XmusicMotion.spatialSmooth()) + fadeIn(tween(150)),
              exit = shrinkVertically(XmusicMotion.spatialSmooth()) + fadeOut(tween(110)),
            ) {
              Column {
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
              }
            }

            if (orderedApis.isNotEmpty()) {
              Spacer(Modifier.height(XmusicSpacing.xs))
              Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                orderedApis.forEachIndexed { idx, api ->
                  val isSelected = settings.apiSource == api.id
                  val slotStatus = apiStatusesById[api.id]
                  val health = apiHealthSnapshots[api.id]
                  val isCooled = health?.isGloballyCooledDown() == true
                  val isFallbackDisabled = !isSelected && api.id in disabledFallbackSet
                  val badgeText = when {
                    isSelected -> stringResource(R.string.settings_source_badge_primary)
                    isFallbackDisabled -> stringResource(R.string.settings_source_badge_fallback_off)
                    isCooled -> stringResource(R.string.settings_source_badge_cooldown)
                    slotStatus is UserApiStatus.Failed -> stringResource(R.string.settings_source_badge_failed)
                    else -> null
                  }
                  val badgeColor = when {
                    isSelected -> scheme.primary
                    isCooled || slotStatus is UserApiStatus.Failed -> scheme.error
                    else -> scheme.onSurfaceVariant
                  }
                  Row(
                    modifier = Modifier
                      .fillMaxWidth()
                      .testTag("settings_api_item_${api.id}")
                      .clip(RoundedCornerShape(XmusicRadius.sm))
                      .background(
                        if (isSelected) scheme.primaryContainer.copy(alpha = 0.62f)
                        else scheme.surfaceContainerHigh.copy(alpha = 0.56f),
                      )
                      .clickable {
                        haptics.perform(HapticType.TICK)
                        AppGraph.userApiRepository.activateApi(api.id)
                      }
                      .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                  ) {
                    if (isSelected) {
                      Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = scheme.primary,
                        modifier = Modifier.size(15.dp),
                      )
                      Spacer(Modifier.width(6.dp))
                    } else if (orderedApis.size > 1) {
                      Text(
                        text = "#${idx + 1}",
                        color = scheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(end = 6.dp),
                      )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                      Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                      ) {
                        Text(
                          text = "${api.name} ${api.version}".trim(),
                          color = if (isFallbackDisabled) scheme.onSurfaceVariant else scheme.onSurface,
                          fontSize = 13.5.sp,
                          fontWeight = FontWeight.Medium,
                          maxLines = 1,
                          overflow = TextOverflow.Ellipsis,
                          modifier = Modifier.weight(1f, fill = false),
                        )
                        if (badgeText != null) {
                          Text(
                            text = badgeText,
                            color = badgeColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                              .clip(CircleShape)
                              .background(badgeColor.copy(alpha = 0.14f))
                              .padding(horizontal = 6.dp, vertical = 1.dp),
                          )
                        }
                      }
                      if (api.description.isNotBlank()) {
                        Text(
                          text = api.description,
                          color = scheme.onSurfaceVariant,
                          fontSize = 11.5.sp,
                          fontWeight = XmusicSecondaryWeight,
                          maxLines = 1,
                          overflow = TextOverflow.Ellipsis,
                        )
                      }
                    }
                    if (orderedApis.size > 1) {
                      if (idx > 0) {
                        IconButton(
                          onClick = {
                            haptics.perform(HapticType.TICK)
                            val ids = orderedApis.map { it.id }.toMutableList()
                            val moved = ids.removeAt(idx)
                            ids.add(idx - 1, moved)
                            AppGraph.userApiRepository.reorderApis(ids)
                          },
                          modifier = Modifier
                            .size(28.dp)
                            .testTag("settings_api_up_${api.id}"),
                        ) {
                          Icon(
                            imageVector = Icons.Rounded.KeyboardArrowUp,
                            contentDescription = null,
                            tint = scheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                          )
                        }
                      }
                      if (idx < orderedApis.lastIndex) {
                        IconButton(
                          onClick = {
                            haptics.perform(HapticType.TICK)
                            val ids = orderedApis.map { it.id }.toMutableList()
                            val moved = ids.removeAt(idx)
                            ids.add(idx + 1, moved)
                            AppGraph.userApiRepository.reorderApis(ids)
                          },
                          modifier = Modifier
                            .size(28.dp)
                            .testTag("settings_api_down_${api.id}"),
                        ) {
                          Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = null,
                            tint = scheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                          )
                        }
                      }
                      if (!isSelected) {
                        IconButton(
                          onClick = {
                            haptics.perform(HapticType.TICK)
                            AppGraph.userApiRepository.setFallbackEnabled(api.id, isFallbackDisabled)
                          },
                          modifier = Modifier
                            .size(28.dp)
                            .testTag("settings_api_fallback_toggle_${api.id}"),
                        ) {
                          Icon(
                            imageVector = if (isFallbackDisabled) Icons.Rounded.SyncDisabled else Icons.Rounded.Sync,
                            contentDescription = null,
                            tint = if (isFallbackDisabled) scheme.onSurfaceVariant else scheme.primary,
                            modifier = Modifier.size(15.dp),
                          )
                        }
                      }
                    }
                    IconButton(
                      onClick = { AppGraph.userApiRepository.removeApi(api.id) },
                      modifier = Modifier
                        .size(28.dp)
                        .testTag("settings_api_delete_${api.id}"),
                    ) {
                      Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        tint = scheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                      )
                    }
                  }
                }
              }
            }
          }
        }
      }

      item(key = "playback_auto_switch_api") {
        SegmentedCardItem(index = 1, count = 8, modifier = Modifier.fillMaxWidth()) {
          SettingsSwitchRow(
            title = stringResource(R.string.settings_auto_switch_api_title),
            subtitle = stringResource(R.string.settings_auto_switch_api_desc),
            checked = settings.autoSwitchApiSource,
            onCheckedChange = { enabled ->
              AppGraph.settingsRepository.update { it.copy(autoSwitchApiSource = enabled) }
            },
            switchTestTag = "settings_auto_switch_api_switch",
          )
        }
      }

      item(key = "playback_auto_switch_quality") {
        SegmentedCardItem(index = 2, count = 8, modifier = Modifier.fillMaxWidth()) {
          SettingsSwitchRow(
            title = stringResource(R.string.settings_auto_switch_quality_title),
            subtitle = stringResource(R.string.settings_auto_switch_quality_desc),
            checked = settings.autoSwitchQuality,
            onCheckedChange = { enabled ->
              AppGraph.settingsRepository.update { it.copy(autoSwitchQuality = enabled) }
            },
            switchTestTag = "settings_auto_switch_quality_switch",
          )
        }
      }

      item(key = "playback_auto_switch_platform") {
        SegmentedCardItem(index = 3, count = 8, modifier = Modifier.fillMaxWidth()) {
          SettingsSwitchRow(
            title = stringResource(R.string.settings_auto_switch_platform_title),
            subtitle = stringResource(R.string.settings_auto_switch_platform_desc),
            checked = settings.autoSwitchPlatform,
            onCheckedChange = { enabled ->
              AppGraph.settingsRepository.update { it.copy(autoSwitchPlatform = enabled) }
            },
            switchTestTag = "settings_auto_switch_platform_switch",
          )
        }
      }

      item(key = "playback_quality") {
        SegmentedCardItem(index = 4, count = 8, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(XmusicSpacing.md)) {
            Text(
              text = stringResource(R.string.setting_play_play_quality),
              color = scheme.onSurface,
              fontSize = 15.sp,
              fontWeight = FontWeight.Medium,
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

      item(key = "playback_eq") {
        SegmentedCardItem(index = 5, count = 8, modifier = Modifier.fillMaxWidth()) {
          SettingsNavRow(
            icon = Icons.Rounded.Tune,
            title = stringResource(R.string.eq_title),
            trailingValue = stringResource(if (settings.eqEnabled) R.string.eq_on else R.string.eq_off),
            trailingHighlight = settings.eqEnabled,
            onClick = {
              haptics.perform(HapticType.TICK)
              onOpenEqualizer()
            },
            testTag = "settings_open_eq_btn",
          )
        }
      }

      item(key = "playback_crossfade") {
        SegmentedCardItem(index = 6, count = 8, modifier = Modifier.fillMaxWidth()) {
          SettingsSwitchRow(
            title = stringResource(R.string.setting_play_crossfade),
            subtitle = if (settings.crossfadeDurationSec > 0) "2s" else stringResource(R.string.setting_storage_cache_off),
            subtitleHighlight = settings.crossfadeDurationSec > 0,
            checked = settings.crossfadeDurationSec > 0,
            onCheckedChange = { enabled ->
              AppGraph.settingsRepository.update { it.copy(crossfadeDurationSec = if (enabled) 2 else 0) }
            },
            switchTestTag = "settings_crossfade_switch",
          )
        }
      }

      item(key = "playback_save_time") {
        SegmentedCardItem(index = 7, count = 8, modifier = Modifier.fillMaxWidth()) {
          SettingsSwitchRow(
            title = stringResource(R.string.setting_player_save_play_time),
            checked = settings.savePlayTime,
            onCheckedChange = { enabled ->
              AppGraph.settingsRepository.update { it.copy(savePlayTime = enabled) }
            },
            switchTestTag = "settings_save_play_time_switch",
          )
        }
      }

      // ================================================================
      // Section 2: Lyrics (歌词显示)
      // ================================================================
      item(key = "hdr_lyrics") {
        SettingsSectionLabel(title = stringResource(R.string.settings_section_lyrics))
      }

      item(key = "lyric_trans") {
        SegmentedCardItem(index = 0, count = 4, modifier = Modifier.fillMaxWidth()) {
          SettingsSwitchRow(
            title = stringResource(R.string.setting_play_show_translation),
            checked = settings.showLyricTranslation,
            onCheckedChange = { enabled ->
              AppGraph.settingsRepository.update { it.copy(showLyricTranslation = enabled) }
            },
          )
        }
      }

      item(key = "lyric_roma") {
        SegmentedCardItem(index = 1, count = 4, modifier = Modifier.fillMaxWidth()) {
          SettingsSwitchRow(
            title = stringResource(R.string.setting_play_show_roma),
            checked = settings.showLyricRoma,
            onCheckedChange = { enabled ->
              AppGraph.settingsRepository.update { it.copy(showLyricRoma = enabled) }
            },
          )
        }
      }

      item(key = "lyric_bluetooth") {
        SegmentedCardItem(index = 2, count = 4, modifier = Modifier.fillMaxWidth()) {
          SettingsSwitchRow(
            title = stringResource(R.string.setting_play_show_bluetooth_lyric),
            checked = settings.showBluetoothLyric,
            onCheckedChange = { enabled ->
              AppGraph.settingsRepository.update { it.copy(showBluetoothLyric = enabled) }
            },
            switchTestTag = "settings_bluetooth_lyric_switch",
          )
        }
      }

      item(key = "lyric_desktop") {
        SegmentedCardItem(index = 3, count = 4, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(horizontal = XmusicSpacing.md, vertical = 11.dp)) {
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
                  fontSize = 12.sp,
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
            AnimatedVisibility(
              visible = settings.desktopLyricEnabled,
              enter = expandVertically(XmusicMotion.spatialSmooth()) + fadeIn(tween(140)),
              exit = shrinkVertically(XmusicMotion.spatialSmooth()) + fadeOut(tween(100)),
            ) {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(top = 8.dp),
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

      // ================================================================
      // Section 3: Appearance (外观与界面)
      // ================================================================
      item(key = "hdr_appearance") {
        SettingsSectionLabel(title = stringResource(R.string.settings_section_appearance))
      }

      item(key = "theme_mode") {
        SegmentedCardItem(index = 0, count = 6, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(XmusicSpacing.md)) {
            Text(
              text = stringResource(R.string.setting_basic_theme_mode),
              color = scheme.onSurface,
              fontSize = 15.sp,
              fontWeight = FontWeight.Medium,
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
        SegmentedCardItem(index = 1, count = 6, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(XmusicSpacing.md)) {
            Text(
              text = stringResource(R.string.setting_basic_theme_seed),
              color = scheme.onSurface,
              fontSize = 15.sp,
              fontWeight = FontWeight.Medium,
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
        SegmentedCardItem(index = 2, count = 6, modifier = Modifier.fillMaxWidth()) {
          SettingsSwitchRow(
            title = stringResource(R.string.setting_basic_theme_dynamic_cover_color),
            checked = settings.dynamicCoverColor,
            onCheckedChange = { enabled ->
              AppGraph.settingsRepository.update { it.copy(dynamicCoverColor = enabled) }
            },
            switchTestTag = "settings_dynamic_cover_color_switch",
          )
        }
      }

      item(key = "theme_dynamic_bg") {
        SegmentedCardItem(index = 3, count = 6, modifier = Modifier.fillMaxWidth()) {
          SettingsSwitchRow(
            title = stringResource(R.string.setting_basic_theme_dynamic_bg),
            checked = settings.dynamicBg,
            onCheckedChange = { enabled ->
              AppGraph.settingsRepository.update { it.copy(dynamicBg = enabled) }
            },
          )
        }
      }

      item(key = "theme_visualizer") {
        SegmentedCardItem(index = 4, count = 6, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(XmusicSpacing.md)) {
            Text(
              text = stringResource(R.string.play_detail_setting_visualizer),
              color = scheme.onSurface,
              fontSize = 15.sp,
              fontWeight = FontWeight.Medium,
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

      item(key = "theme_show_album") {
        SegmentedCardItem(index = 5, count = 6, modifier = Modifier.fillMaxWidth()) {
          SettingsSwitchRow(
            title = stringResource(R.string.setting_list_show_album_name),
            checked = settings.showAlbumName,
            onCheckedChange = { enabled ->
              AppGraph.settingsRepository.update { it.copy(showAlbumName = enabled) }
            },
            switchTestTag = "settings_show_album_name_switch",
          )
        }
      }

      // ================================================================
      // Section 3.5: Car Display (车机适配)
      // ================================================================
      item(key = "hdr_car") {
        SettingsSectionLabel(title = stringResource(R.string.settings_section_car))
      }

      item(key = "car_mode_card") {
        val cfg = LocalConfiguration.current
        val dm = context.resources.displayMetrics
        val scalePresets = listOf(100, 115, 125, 140, 155)
        SegmentedCardItem(
          index = 0,
          count = 1,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_car_section"),
        ) {
          Column(modifier = Modifier.fillMaxWidth()) {
            SettingsSwitchRow(
              title = stringResource(R.string.settings_car_mode),
              subtitle = stringResource(R.string.settings_car_mode_desc),
              checked = settings.carMode,
              onCheckedChange = { enabled ->
                lastKnownCarCardIndex = listState.layoutInfo.visibleItemsInfo
                  .firstOrNull { it.key == "car_mode_card" }?.index
                AppGraph.settingsRepository.update { it.copy(carMode = enabled) }
              },
              switchTestTag = "settings_car_mode_switch",
            )
            AnimatedVisibility(
              visible = settings.carMode,
              enter = expandVertically(tween(200, easing = FastOutSlowInEasing)) + fadeIn(tween(150)),
              exit = shrinkVertically(tween(160, easing = FastOutSlowInEasing)) + fadeOut(tween(110)),
            ) {
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(start = XmusicSpacing.md, end = XmusicSpacing.md, bottom = XmusicSpacing.md),
                verticalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Box(
                  modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(scheme.outlineVariant.copy(alpha = 0.35f)),
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                  Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                  ) {
                    Text(
                      text = stringResource(R.string.settings_car_ui_scale),
                      color = scheme.onSurface,
                      fontSize = 14.5.sp,
                      fontWeight = FontWeight.Medium,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                      modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    Row(
                      verticalAlignment = Alignment.CenterVertically,
                      horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                      ExpressiveIconButton(
                        onClick = {
                          haptics.perform(HapticType.TICK)
                          AppGraph.settingsRepository.update { cur ->
                            cur.copy(
                              carUiScalePercent = (cur.carUiScalePercent - SettingsRepository.CAR_UI_SCALE_STEP_PERCENT)
                                .coerceIn(
                                  SettingsRepository.CAR_UI_SCALE_MIN_PERCENT,
                                  SettingsRepository.CAR_UI_SCALE_MAX_PERCENT,
                                ),
                            )
                          }
                        },
                        enabled = settings.carUiScalePercent > SettingsRepository.CAR_UI_SCALE_MIN_PERCENT,
                        size = 32.dp,
                        backgroundColor = scheme.surfaceContainerHighest.copy(alpha = 0.72f),
                        contentColor = scheme.onSurface,
                        icon = Icons.Rounded.Remove,
                        iconSize = 16.dp,
                        modifier = Modifier.testTag("settings_car_scale_minus"),
                      )
                      Text(
                        text = "${settings.carUiScalePercent}%",
                        color = scheme.primary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier.testTag("settings_car_scale_value"),
                      )
                      ExpressiveIconButton(
                        onClick = {
                          haptics.perform(HapticType.TICK)
                          AppGraph.settingsRepository.update { cur ->
                            cur.copy(
                              carUiScalePercent = (cur.carUiScalePercent + SettingsRepository.CAR_UI_SCALE_STEP_PERCENT)
                                .coerceIn(
                                  SettingsRepository.CAR_UI_SCALE_MIN_PERCENT,
                                  SettingsRepository.CAR_UI_SCALE_MAX_PERCENT,
                                ),
                            )
                          }
                        },
                        enabled = settings.carUiScalePercent < SettingsRepository.CAR_UI_SCALE_MAX_PERCENT,
                        size = 32.dp,
                        backgroundColor = scheme.surfaceContainerHighest.copy(alpha = 0.72f),
                        contentColor = scheme.onSurface,
                        icon = Icons.Rounded.Add,
                        iconSize = 16.dp,
                        modifier = Modifier.testTag("settings_car_scale_plus"),
                      )
                    }
                  }
                  ExpressiveButtonGroup(
                    options = scalePresets.map { pct ->
                      ExpressiveGroupOption(pct, "$pct%", testTag = "car_scale_$pct")
                    },
                    selectedId = settings.carUiScalePercent,
                    onSelect = { pct ->
                      AppGraph.settingsRepository.update { it.copy(carUiScalePercent = pct) }
                    },
                    modifier = Modifier.fillMaxWidth(),
                  )
                }

                Row(
                  modifier = Modifier.fillMaxWidth(),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                  Column(modifier = Modifier.weight(1f).padding(end = XmusicSpacing.sm)) {
                    Text(
                      text = stringResource(R.string.settings_car_keep_screen_on),
                      color = scheme.onSurface,
                      fontSize = 14.5.sp,
                      fontWeight = FontWeight.Medium,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                      text = stringResource(R.string.settings_car_keep_screen_on_desc),
                      color = scheme.onSurfaceVariant,
                      fontSize = 12.sp,
                      fontWeight = XmusicSecondaryWeight,
                      maxLines = 2,
                      overflow = TextOverflow.Ellipsis,
                    )
                  }
                  ExpressiveSwitch(
                    checked = settings.carKeepScreenOn,
                    onCheckedChange = { keep ->
                      AppGraph.settingsRepository.update { it.copy(carKeepScreenOn = keep) }
                    },
                    modifier = Modifier.testTag("settings_car_keep_screen_on_switch"),
                  )
                }

                Row(
                  modifier = Modifier.fillMaxWidth(),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                  Column(modifier = Modifier.weight(1f).padding(end = XmusicSpacing.sm)) {
                    Text(
                      text = stringResource(R.string.settings_car_ignore_audio_focus),
                      color = scheme.onSurface,
                      fontSize = 14.5.sp,
                      fontWeight = FontWeight.Medium,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                      text = stringResource(R.string.settings_car_ignore_audio_focus_desc),
                      color = scheme.onSurfaceVariant,
                      fontSize = 12.sp,
                      fontWeight = XmusicSecondaryWeight,
                      maxLines = 2,
                      overflow = TextOverflow.Ellipsis,
                    )
                  }
                  ExpressiveSwitch(
                    checked = settings.carIgnoreAudioFocus,
                    onCheckedChange = { ignore ->
                      AppGraph.settingsRepository.update { it.copy(carIgnoreAudioFocus = ignore) }
                    },
                    modifier = Modifier.testTag("settings_car_ignore_audio_focus_switch"),
                  )
                }

                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(XmusicRadius.sm))
                    .background(scheme.surfaceContainerHigh.copy(alpha = 0.52f))
                    .padding(horizontal = 10.dp, vertical = 7.dp)
                    .testTag("settings_car_display_diag"),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  Icon(
                    imageVector = Icons.Rounded.DirectionsCar,
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(16.dp),
                  )
                  Text(
                    text = stringResource(
                      R.string.settings_car_display_diag,
                      dm.widthPixels,
                      dm.heightPixels,
                      cfg.screenWidthDp,
                      cfg.screenHeightDp,
                      dm.densityDpi,
                      settings.carUiScalePercent,
                    ),
                    color = scheme.onSurfaceVariant,
                    fontSize = 11.5.sp,
                    fontWeight = XmusicSecondaryWeight,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                  )
                }
              }
            }
          }
        }
      }

      // ================================================================
      // Section 4: Storage & Data (存储与数据)
      // ================================================================
      item(key = "hdr_storage") {
        SettingsSectionLabel(title = stringResource(R.string.settings_section_storage))
      }

      item(key = "storage_overview") {
        SegmentedCardItem(
          index = 0,
          count = 3,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_storage_cache_section"),
        ) {
          Column(modifier = Modifier.padding(XmusicSpacing.md)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                  text = stringResource(R.string.setting_storage_cache),
                  color = scheme.onSurface,
                  fontSize = 15.sp,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = CacheManagerRepository.formatBytes(cacheStats.totalCacheBytes),
                  color = scheme.primary,
                  fontSize = 12.5.sp,
                  fontWeight = FontWeight.SemiBold,
                  modifier = Modifier.testTag("settings_cache_total_text"),
                )
              }
              ExpressiveButton(
                text = if (cacheStats.isClearing) "..." else stringResource(R.string.settings_cache_clear_short),
                icon = Icons.Rounded.DeleteOutline,
                iconMotion = ExpressiveIconMotion.Shake,
                variant = ExpressiveButtonVariant.Tonal,
                size = ExpressiveButtonSize.Sm,
                enabled = !cacheStats.isClearing,
                onClick = { AppGraph.cacheManagerRepository.clearAllCaches() },
                modifier = Modifier.testTag("settings_clear_cache_btn"),
              )
            }
            Spacer(Modifier.height(6.dp))
            Text(
              text = "${stringResource(R.string.settings_cache_media)}: ${CacheManagerRepository.formatBytes(cacheStats.mediaCacheBytes)} · " +
                "${stringResource(R.string.settings_cache_app)}: ${CacheManagerRepository.formatBytes(cacheStats.appCacheBytes)}",
              color = scheme.onSurfaceVariant,
              fontSize = 12.sp,
              fontWeight = XmusicSecondaryWeight,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Text(
              text = "${stringResource(R.string.settings_cache_downloads)}: ${CacheManagerRepository.formatBytes(cacheStats.downloadsBytes)} (${cacheStats.downloadsCount})",
              color = scheme.onSurfaceVariant,
              fontSize = 12.sp,
              fontWeight = XmusicSecondaryWeight,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            val downloadDirPath = remember {
              TrackDownloadManager.resolveDisplayDownloadPath()
            }
            var openFolderFailed by remember { mutableStateOf(false) }
            LaunchedEffect(openFolderFailed) {
              if (openFolderFailed) {
                delay(2400L)
                openFolderFailed = false
              }
            }
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(XmusicRadius.sm))
                .background(scheme.surfaceContainerHigh.copy(alpha = 0.52f))
                .clickable {
                  haptics.perform(HapticType.TICK)
                  val opened = TrackDownloadManager.openDownloadsFolder(context)
                  openFolderFailed = !opened
                }
                .padding(horizontal = 10.dp, vertical = 7.dp)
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
                  text = if (openFolderFailed) {
                    stringResource(R.string.settings_download_path_open_failed)
                  } else {
                    stringResource(R.string.settings_download_path)
                  },
                  color = if (openFolderFailed) scheme.error else scheme.onSurfaceVariant,
                  fontSize = 11.5.sp,
                  fontWeight = FontWeight.Medium,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = downloadDirPath,
                  color = scheme.onSurface.copy(alpha = 0.88f),
                  fontSize = 12.sp,
                  lineHeight = 15.5.sp,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.testTag("settings_download_path_text"),
                )
              }
              Row(
                modifier = Modifier
                  .clip(RoundedCornerShape(XmusicRadius.full))
                  .background(scheme.primaryContainer.copy(alpha = 0.72f))
                  .padding(horizontal = 9.dp, vertical = 4.dp)
                  .testTag("settings_download_path_open_btn"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
              ) {
                Text(
                  text = stringResource(R.string.settings_download_path_open),
                  color = scheme.onPrimaryContainer,
                  fontSize = 11.5.sp,
                  fontWeight = FontWeight.Medium,
                  maxLines = 1,
                )
                Icon(
                  imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                  contentDescription = stringResource(R.string.settings_download_path_open),
                  tint = scheme.onPrimaryContainer,
                  modifier = Modifier.size(13.dp),
                )
              }
            }
          }
        }
      }

      item(key = "storage_cache_limit") {
        SegmentedCardItem(index = 1, count = 3, modifier = Modifier.fillMaxWidth()) {
          SettingsNavRow(
            icon = Icons.Rounded.DataUsage,
            title = stringResource(R.string.setting_storage_cache_limit),
            trailingValue = "$storedCacheGb GB · ${stringResource(R.string.settings_cache_custom)}",
            trailingHighlight = true,
            onClick = {
              haptics.perform(HapticType.TICK)
              cacheGbInput = storedCacheGb.toString()
              showCacheLimitDialog = true
            },
            testTag = "settings_cache_limit_row",
          )
        }
      }

      item(key = "storage_backup") {
        SegmentedCardItem(
          index = 2,
          count = 3,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_m4_backup_sync_section"),
        ) {
          SettingsNavRow(
            icon = Icons.Rounded.Backup,
            title = stringResource(R.string.setting_backup),
            subtitle = "${stringResource(R.string.setting_webdav_title)} · ${stringResource(R.string.setting_sync)}",
            onClick = {
              haptics.perform(HapticType.TICK)
              onOpenBackupSync()
            },
            testTag = "settings_open_backup_sync_btn",
          )
        }
      }

      // ================================================================
      // Section 5: General & About (通用与关于)
      // ================================================================
      item(key = "hdr_general") {
        SettingsSectionLabel(title = stringResource(R.string.settings_section_general))
      }

      item(key = "general_lang") {
        SegmentedCardItem(index = 0, count = 6, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(XmusicSpacing.md)) {
            Text(
              text = stringResource(R.string.setting_basic_lang),
              color = scheme.onSurface,
              fontSize = 15.sp,
              fontWeight = FontWeight.Medium,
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

      item(key = "general_haptics") {
        SegmentedCardItem(index = 1, count = 6, modifier = Modifier.fillMaxWidth()) {
          SettingsSwitchRow(
            title = stringResource(R.string.setting_common_enable_haptics),
            checked = settings.enableHaptics,
            onCheckedChange = { enabled ->
              AppGraph.settingsRepository.update { it.copy(enableHaptics = enabled) }
            },
          )
        }
      }

      item(key = "general_widgets") {
        SegmentedCardItem(
          index = 2,
          count = 6,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_widgets_section"),
        ) {
          Column(modifier = Modifier.padding(XmusicSpacing.md)) {
            Text(
              text = stringResource(R.string.settings_widgets_title),
              color = scheme.onSurface,
              fontSize = 15.sp,
              fontWeight = FontWeight.Medium,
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

      item(key = "general_permissions") {
        SegmentedCardItem(
          index = 3,
          count = 6,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_m4_permissions_update_section"),
        ) {
          Column(modifier = Modifier.fillMaxWidth()) {
            SettingsNavRow(
              icon = Icons.Rounded.Security,
              title = stringResource(R.string.settings_perm_group_title),
              trailingValue = if (grantedPermCount == 3) {
                stringResource(R.string.settings_perm_all_ready)
              } else {
                stringResource(R.string.settings_perm_summary, grantedPermCount)
              },
              trailingHighlight = grantedPermCount == 3,
              expandableExpanded = permissionsExpanded,
              onClick = {
                haptics.perform(HapticType.TICK)
                permissionsExpanded = !permissionsExpanded
              },
              testTag = "settings_perm_group_row",
            )
            AnimatedVisibility(
              visible = permissionsExpanded,
              enter = expandVertically(XmusicMotion.spatialSmooth()) + fadeIn(tween(140)),
              exit = shrinkVertically(XmusicMotion.spatialSmooth()) + fadeOut(tween(100)),
            ) {
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(start = XmusicSpacing.md, end = XmusicSpacing.md, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                SettingsPermissionSubRow(
                  icon = Icons.Rounded.BatteryChargingFull,
                  title = stringResource(R.string.settings_perm_battery),
                  status = stringResource(
                    if (batteryUnrestricted) R.string.settings_perm_battery_unrestricted
                    else R.string.settings_perm_battery_restricted,
                  ),
                  granted = batteryUnrestricted,
                  testTag = "settings_perm_battery_row",
                  onClick = {
                    BatteryOptimizationUtil.requestIgnoreBatteryOptimization(context, context.packageName)
                    batteryUnrestricted = BatteryOptimizationUtil.isIgnoringBatteryOptimization(context, context.packageName)
                  },
                )
                SettingsPermissionSubRow(
                  icon = Icons.Rounded.Notifications,
                  title = stringResource(R.string.settings_perm_notification),
                  status = stringResource(
                    if (notificationsGranted) R.string.settings_perm_granted
                    else R.string.settings_perm_not_granted,
                  ),
                  granted = notificationsGranted,
                  testTag = "settings_perm_notif_row",
                  onClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationsGranted) {
                      notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                      scope.launch {
                        AppGraph.permissionHelper.openNotificationPermissionActivity()
                        notificationsGranted = AppGraph.permissionHelper.isNotificationsEnabled()
                      }
                    }
                  },
                )
                SettingsPermissionSubRow(
                  icon = Icons.Rounded.PictureInPictureAlt,
                  title = stringResource(R.string.settings_perm_overlay),
                  status = stringResource(
                    if (overlayGranted) R.string.settings_perm_granted
                    else R.string.settings_perm_not_granted,
                  ),
                  granted = overlayGranted,
                  testTag = "settings_perm_overlay_row",
                  onClick = {
                    runCatching {
                      context.startActivity(
                        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                          .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                      )
                    }
                    overlayGranted = AppGraph.desktopLyricOverlay.hasOverlayPermission()
                  },
                )
              }
            }
          }
        }
      }

      item(key = "general_update") {
        SegmentedCardItem(index = 4, count = 6, modifier = Modifier.fillMaxWidth()) {
          val updateLabel = if (updateState.hasUpdate && updateState.latestVersion.isNotBlank()) {
            "v${updateState.latestVersion}"
          } else {
            stringResource(R.string.version_check_btn)
          }
          SettingsNavRow(
            icon = Icons.Rounded.SystemUpdate,
            title = stringResource(R.string.setting_version),
            subtitle = stringResource(
              if (settings.updateChannel == "dev") R.string.setting_version_channel_dev
              else R.string.setting_version_channel_stable,
            ),
            trailingValue = updateLabel,
            trailingHighlight = updateState.hasUpdate,
            showBadgeDot = updateState.hasUpdate,
            badgeTestTag = "settings_update_row_dot",
            onClick = {
              haptics.perform(HapticType.TICK)
              onOpenUpdate()
            },
            testTag = "settings_open_update_btn",
          )
        }
      }

      item(key = "general_log") {
        SegmentedCardItem(index = 5, count = 6, modifier = Modifier.fillMaxWidth()) {
          RuntimeLogSettingsRow(
            onOpenRuntimeLog = {
              haptics.perform(HapticType.TICK)
              onOpenRuntimeLog()
            },
          )
        }
      }
    }
  }

  if (showCacheLimitDialog) {
    val parsedGb = parsePositiveCacheGb(cacheGbInput)
    val isInvalid = cacheGbInput.isNotEmpty() && parsedGb == null
    fun commitCustomCacheLimit() {
      val validGb = parsePositiveCacheGb(cacheGbInput) ?: return
      AppGraph.settingsRepository.update { it.copy(cacheMaxSizeMb = validGb * 1024) }
      showCacheLimitDialog = false
    }
    XmusicDialog(
      onDismissRequest = { showCacheLimitDialog = false },
      title = stringResource(R.string.setting_storage_cache_limit),
      icon = Icons.Rounded.DataUsage,
      confirmText = stringResource(R.string.common_confirm),
      onConfirm = ::commitCustomCacheLimit,
      confirmEnabled = parsedGb != null,
      confirmTestTag = "settings_cache_gb_save_btn",
      dismissText = stringResource(R.string.common_cancel),
      modifier = Modifier.testTag("settings_cache_limit_dialog"),
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        XmusicFilledTextField(
          value = cacheGbInput,
          onValueChange = { raw ->
            cacheGbInput = sanitizePositiveCacheGbInput(raw)
          },
          singleLine = true,
          placeholder = { Text(CACHE_LIMIT_DEFAULT_GB.toString()) },
          suffix = { Text("GB", fontWeight = FontWeight.SemiBold) },
          isError = isInvalid,
          keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Number,
            imeAction = ImeAction.Done,
          ),
          keyboardActions = KeyboardActions(onDone = { commitCustomCacheLimit() }),
          modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_cache_gb_input"),
        )
        Text(
          text = stringResource(
            if (isInvalid) R.string.settings_cache_limit_invalid
            else R.string.settings_cache_limit_hint,
          ),
          color = if (isInvalid) scheme.error else scheme.onSurfaceVariant,
          fontSize = 12.sp,
          lineHeight = 16.sp,
        )
      }
    }
  }
}

@Composable
private fun SettingsSectionLabel(
  title: String,
  topPadding: androidx.compose.ui.unit.Dp = 14.dp,
) {
  val scheme = MaterialTheme.colorScheme
  Text(
    text = title,
    color = scheme.onSurfaceVariant.copy(alpha = 0.88f),
    fontSize = 12.5.sp,
    fontWeight = FontWeight.SemiBold,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    modifier = Modifier.padding(start = 6.dp, top = topPadding, bottom = 5.dp),
  )
}

@Composable
private fun SettingsSwitchRow(
  title: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  subtitle: String? = null,
  subtitleHighlight: Boolean = false,
  switchTestTag: String? = null,
) {
  val scheme = MaterialTheme.colorScheme
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = XmusicSpacing.md, vertical = 11.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Column(modifier = Modifier.weight(1f).padding(end = XmusicSpacing.sm)) {
      Text(
        text = title,
        color = scheme.onSurface,
        fontSize = 15.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      if (!subtitle.isNullOrBlank()) {
        Text(
          text = subtitle,
          color = if (subtitleHighlight) scheme.primary else scheme.onSurfaceVariant,
          fontSize = 12.sp,
          fontWeight = XmusicSecondaryWeight,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
    ExpressiveSwitch(
      checked = checked,
      onCheckedChange = onCheckedChange,
      modifier = if (switchTestTag != null) Modifier.testTag(switchTestTag) else Modifier,
    )
  }
}

@Composable
private fun SettingsNavRow(
  icon: ImageVector,
  title: String,
  onClick: () -> Unit,
  subtitle: String? = null,
  trailingValue: String? = null,
  trailingHighlight: Boolean = false,
  showBadgeDot: Boolean = false,
  badgeTestTag: String? = null,
  expandableExpanded: Boolean? = null,
  testTag: String? = null,
) {
  val scheme = MaterialTheme.colorScheme
  val extra = LocalXmusicExtraColors.current
  val context = LocalContext.current
  val haptics = LocalXmusicHaptics.current
  val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode()
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  val isExpandable = expandableExpanded != null
  val rowBouncy = rememberBouncyClickState(
    dipScale = if (isExpandable) 0.975f else 0.96f,
    dipMs = 55,
    dampingRatio = 0.40f,
    stiffness = 450f,
  )
  val latestOnClick by rememberUpdatedState(onClick)
  val actionDelayMs = if (isExpandable) 0L else 120L
  val pressScale by animateFloatAsState(
    targetValue = if (pressed && !reducedMotion) 0.985f else 1f,
    animationSpec = if (pressed) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
    label = "settingsNavPress",
  )
  val chevronRotation by animateFloatAsState(
    targetValue = if (expandableExpanded == true) 180f else 0f,
    animationSpec = XmusicMotion.spatialSmooth(),
    label = "settingsExpandChevron",
  )

  Row(
    modifier = Modifier
      .fillMaxWidth()
      .graphicsLayer {
        val s = pressScale * rowBouncy.scale
        scaleX = s
        scaleY = s
      }
      .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
      .clickable(
        interactionSource = interactionSource,
        indication = null,
      ) {
        if (actionDelayMs > 0L && rowBouncy.isPending) return@clickable
        haptics.perform(HapticType.TICK)
        rowBouncy.trigger(actionDelayMs) { latestOnClick() }
      }
      .padding(horizontal = XmusicSpacing.md, vertical = 11.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(11.dp),
  ) {
    Box(
      modifier = Modifier
        .size(32.dp)
        .clip(RoundedCornerShape(10.dp))
        .background(scheme.primaryContainer.copy(alpha = 0.56f)),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = scheme.primary,
        modifier = Modifier.size(17.dp),
      )
    }

    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = title,
        color = scheme.onSurface,
        fontSize = 15.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      if (!subtitle.isNullOrBlank()) {
        Text(
          text = subtitle,
          color = scheme.onSurfaceVariant,
          fontSize = 12.sp,
          fontWeight = XmusicSecondaryWeight,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }

    if (showBadgeDot) {
      Box(
        modifier = Modifier
          .size(8.dp)
          .clip(CircleShape)
          .background(extra.updateDot)
          .then(if (badgeTestTag != null) Modifier.testTag(badgeTestTag) else Modifier),
      )
    }

    if (!trailingValue.isNullOrBlank()) {
      Text(
        text = trailingValue,
        color = if (trailingHighlight) scheme.primary else scheme.onSurfaceVariant,
        fontSize = 12.5.sp,
        fontWeight = if (trailingHighlight) FontWeight.SemiBold else FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }

    Icon(
      imageVector = if (expandableExpanded != null) Icons.Rounded.ExpandMore else Icons.Rounded.ChevronRight,
      contentDescription = null,
      tint = scheme.onSurfaceVariant.copy(alpha = 0.72f),
      modifier = Modifier
        .size(18.dp)
        .graphicsLayer {
          if (expandableExpanded != null) rotationZ = chevronRotation
        },
    )
  }
}

@Composable
private fun SettingsPermissionSubRow(
  icon: ImageVector,
  title: String,
  status: String,
  granted: Boolean,
  testTag: String,
  onClick: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(XmusicRadius.sm))
      .background(XmusicGlass.cardContainerHigh())
      .clickable(onClick = onClick)
      .padding(horizontal = 10.dp, vertical = 8.dp)
      .testTag(testTag),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(9.dp),
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = if (granted) scheme.primary else scheme.onSurfaceVariant,
      modifier = Modifier.size(17.dp),
    )
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = title,
        color = scheme.onSurface,
        fontSize = 13.5.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = status,
        color = if (granted) scheme.primary else scheme.onSurfaceVariant,
        fontSize = 11.5.sp,
        fontWeight = XmusicSecondaryWeight,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    Icon(
      imageVector = if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.ChevronRight,
      contentDescription = null,
      tint = if (granted) scheme.primary else scheme.onSurfaceVariant.copy(alpha = 0.65f),
      modifier = Modifier.size(16.dp),
    )
  }
}

@Composable
private fun TriToneSwatchItem(
  label: String,
  topColor: Color,
  bottomLeftColor: Color,
  bottomRightColor: Color,
  selected: Boolean,
  testTag: String,
  onClick: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val haptics = LocalXmusicHaptics.current
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  val swatchBouncy = rememberBouncyClickState(dipScale = 0.84f, dipMs = 55, dampingRatio = 0.35f, stiffness = 440f)
  val latestOnClick by rememberUpdatedState(onClick)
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
      ) {
        haptics.perform(HapticType.TICK)
        swatchBouncy.trigger(0L) { latestOnClick() }
      }
      .padding(vertical = 6.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Box(
      modifier = Modifier
        .size(34.dp)
        .graphicsLayer {
          val s = scale * swatchBouncy.scale
          scaleX = s
          scaleY = s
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
        drawArc(
          color = topColor,
          startAngle = 180f,
          sweepAngle = 180f,
          useCenter = true,
          topLeft = topLeft,
          size = arcSize,
        )
        drawArc(
          color = bottomLeftColor,
          startAngle = 90f,
          sweepAngle = 90f,
          useCenter = true,
          topLeft = topLeft,
          size = arcSize,
        )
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
        enter = scaleIn(
          initialScale = 0.4f,
          animationSpec = XmusicMotion.expressiveBounce(),
        ) + fadeIn(tween(120)),
        exit = scaleOut(
          targetScale = 0.5f,
          animationSpec = tween(90),
        ) + fadeOut(tween(90)),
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

@Composable
private fun RuntimeLogSettingsRow(
  onOpenRuntimeLog: () -> Unit,
) {
  val logFileSizeBytes by AppGraph.appLogRepository.logFileSizeBytes.collectAsStateWithLifecycle()
  val logEntries by AppGraph.appLogRepository.entries.collectAsStateWithLifecycle()
  SettingsNavRow(
    icon = Icons.Rounded.Description,
    title = stringResource(R.string.runtime_log_title),
    subtitle = "${AppLogRepository.formatByteSize(logFileSizeBytes)} / 5 MB · ${logEntries.size}",
    onClick = onOpenRuntimeLog,
    testTag = "settings_runtime_log_row",
  )
}
