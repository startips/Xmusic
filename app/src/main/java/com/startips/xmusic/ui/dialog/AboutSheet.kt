package com.startips.xmusic.ui.dialog

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Gavel
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.startips.xmusic.BuildConfig
import com.startips.xmusic.R
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.core.util.HapticType
import com.startips.xmusic.data.log.AppLogRepository
import com.startips.xmusic.data.update.AppUpdateRepository
import com.startips.xmusic.data.update.UpdateCheckResult
import com.startips.xmusic.sdk.sdkCoreVersion
import com.startips.xmusic.ui.components.m3e.ExpressiveButton
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonGroup
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonSize
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonVariant
import com.startips.xmusic.ui.components.m3e.ExpressiveGroupOption
import com.startips.xmusic.ui.components.m3e.SegmentedCardItem
import com.startips.xmusic.ui.components.m3e.XmusicBottomSheet
import com.startips.xmusic.ui.components.m3e.XmusicLoadingIndicator
import com.startips.xmusic.ui.components.m3e.XmusicSheetHeader
import com.startips.xmusic.ui.components.m3e.XmusicWavyLinearProgress
import com.startips.xmusic.ui.theme.LocalXmusicHaptics
import com.startips.xmusic.ui.theme.XmusicMotion
import com.startips.xmusic.ui.theme.XmusicRadius
import com.startips.xmusic.ui.theme.XmusicSecondaryWeight
import com.startips.xmusic.ui.theme.XmusicSpacing

private const val URL_MAIN_REPO = "https://github.com/startips/Xmusic"
private const val URL_SDK_REPO = "https://github.com/startips/xmusic-sdk"
private const val URL_ISSUES = "https://github.com/startips/Xmusic/issues"
private const val URL_LICENSE = "https://github.com/startips/Xmusic/blob/dev/LICENSE"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun AboutSheet(
  onOpenRuntimeLog: () -> Unit,
  onDismiss: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val context = LocalContext.current
  val haptics = LocalXmusicHaptics.current
  val sdkVersion = remember {
    runCatching { sdkCoreVersion() }.getOrDefault("0.3.0")
  }

  val settings by AppGraph.settingsRepository.settings.collectAsStateWithLifecycle()
  val updateState by AppGraph.appUpdateRepository.state.collectAsStateWithLifecycle()
  val sourcesInfo by AppGraph.sourcesBundleInfo.collectAsStateWithLifecycle()
  val logFileSizeBytes by AppGraph.appLogRepository.logFileSizeBytes.collectAsStateWithLifecycle()
  val logEntries by AppGraph.appLogRepository.entries.collectAsStateWithLifecycle()
  var disclaimerExpanded by rememberSaveable { mutableStateOf(false) }

  LaunchedEffect(Unit) {
    AppGraph.appUpdateRepository.startCheckForUpdatesIfStale(
      channel = settings.updateChannel,
      minIntervalMs = AppUpdateRepository.SHEET_OPEN_STALE_INTERVAL_MS,
      failureCooldownMs = 0L,
      silent = false,
    )
  }

  XmusicBottomSheet(
    onDismissRequest = onDismiss,
  ) { sheetScope ->
    LazyColumn(
      modifier = Modifier
        .fillMaxWidth()
        .fillMaxHeight(0.86f)
        .semantics { testTagsAsResourceId = true }
        .testTag("about_sheet"),
      contentPadding = PaddingValues(
        start = XmusicSpacing.md,
        end = XmusicSpacing.md,
        bottom = XmusicSpacing.xl,
      ),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      item(key = "header") {
        XmusicSheetHeader(
          title = stringResource(R.string.settings_about_title),
          onClose = { sheetScope.dismiss() },
          closeTestTag = "about_close",
          modifier = Modifier.padding(bottom = 4.dp),
        )
      }

      item(key = "brand_card") {
        SegmentedCardItem(index = 0, count = 2, modifier = Modifier.fillMaxWidth()) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = XmusicSpacing.md, vertical = XmusicSpacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            val logoShape = RoundedCornerShape(16.dp)
            Box(
              modifier = Modifier
                .size(64.dp)
                .clip(logoShape)
                .border(0.75.dp, scheme.outlineVariant.copy(alpha = 0.45f), logoShape),
              contentAlignment = Alignment.Center,
            ) {
              Image(
                painter = painterResource(R.drawable.ic_launcher_background),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
              )
              Image(
                painter = painterResource(R.drawable.ic_launcher_foreground),
                contentDescription = stringResource(R.string.app_name),
                contentScale = ContentScale.Fit,
                modifier = Modifier
                  .fillMaxSize()
                  .scale(1.5f),
              )
            }
            Spacer(Modifier.height(10.dp))
            Text(
              text = stringResource(R.string.app_name),
              color = scheme.onSurface,
              fontSize = 20.sp,
              fontWeight = FontWeight.Bold,
              maxLines = 1,
            )
            Spacer(Modifier.height(3.dp))
            Text(
              text = stringResource(R.string.about_version_line, BuildConfig.VERSION_NAME, sdkVersion),
              color = scheme.primary,
              fontSize = 12.5.sp,
              fontWeight = FontWeight.SemiBold,
              style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.testTag("about_version_text"),
            )
            Spacer(Modifier.height(6.dp))
            Text(
              text = stringResource(R.string.about_tagline),
              color = scheme.onSurfaceVariant,
              fontSize = 12.5.sp,
              fontWeight = XmusicSecondaryWeight,
              lineHeight = 18.sp,
              textAlign = TextAlign.Center,
            )
          }
        }
      }

      item(key = "update_card") {
        SegmentedCardItem(
          index = 1,
          count = 2,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("update_sheet"),
        ) {
          AboutUpdateCard(
            updateState = updateState,
            channel = settings.updateChannel,
            onSelectChannel = { ch ->
              AppGraph.settingsRepository.update { it.copy(updateChannel = ch) }
              AppGraph.appUpdateRepository.startCheckForUpdates(ch)
            },
            onCheck = { AppGraph.appUpdateRepository.startCheckForUpdates(settings.updateChannel) },
            onInstall = { AppGraph.appUpdateRepository.startDownloadAndInstall() },
          )
        }
      }

      item(key = "hdr_repos") {
        AboutSectionLabel(title = stringResource(R.string.about_section_repos))
      }

      item(key = "repo_main") {
        SegmentedCardItem(index = 0, count = 4, modifier = Modifier.fillMaxWidth()) {
          AboutLinkRow(
            icon = Icons.Rounded.Code,
            title = stringResource(R.string.about_repo_main_title),
            subtitle = stringResource(R.string.about_repo_main_desc),
            onClick = {
              haptics.perform(HapticType.TICK)
              openExternalUrl(context, URL_MAIN_REPO)
            },
            testTag = "about_repo_main_row",
          )
        }
      }

      item(key = "repo_sdk") {
        val sourcesBadge = sourcesInfo?.let { info ->
          val ver = if (info.version.startsWith("v", ignoreCase = true)) info.version else "v${info.version}"
          val origin = stringResource(
            if (info.isBuiltin) R.string.about_sdk_sources_builtin else R.string.about_sdk_sources_hot_updated,
          )
          stringResource(R.string.about_sdk_sources_line, ver, origin)
        }
        SegmentedCardItem(index = 1, count = 4, modifier = Modifier.fillMaxWidth()) {
          AboutLinkRow(
            icon = Icons.Rounded.Memory,
            title = stringResource(R.string.about_repo_sdk_title),
            subtitle = stringResource(R.string.about_repo_sdk_desc),
            badge = sourcesBadge,
            badgeTestTag = "about_sdk_sources_version",
            onClick = {
              haptics.perform(HapticType.TICK)
              openExternalUrl(context, URL_SDK_REPO)
            },
            testTag = "about_repo_sdk_row",
          )
        }
      }

      item(key = "repo_issues") {
        SegmentedCardItem(index = 2, count = 4, modifier = Modifier.fillMaxWidth()) {
          AboutLinkRow(
            icon = Icons.Rounded.BugReport,
            title = stringResource(R.string.about_repo_issues_title),
            subtitle = stringResource(R.string.about_repo_issues_desc),
            onClick = {
              haptics.perform(HapticType.TICK)
              openExternalUrl(context, URL_ISSUES)
            },
            testTag = "about_repo_issues_row",
          )
        }
      }

      item(key = "runtime_log") {
        SegmentedCardItem(index = 3, count = 4, modifier = Modifier.fillMaxWidth()) {
          AboutLinkRow(
            icon = Icons.Rounded.Description,
            title = stringResource(R.string.runtime_log_title),
            subtitle = "${AppLogRepository.formatByteSize(logFileSizeBytes)} / 5 MB · ${logEntries.size}",
            trailingIcon = Icons.Rounded.ChevronRight,
            onClick = {
              haptics.perform(HapticType.TICK)
              onOpenRuntimeLog()
            },
            testTag = "settings_runtime_log_row",
          )
        }
      }

      item(key = "hdr_license") {
        AboutSectionLabel(title = stringResource(R.string.about_section_license))
      }

      item(key = "license_row") {
        SegmentedCardItem(index = 0, count = 3, modifier = Modifier.fillMaxWidth()) {
          AboutLinkRow(
            icon = Icons.Rounded.Gavel,
            title = stringResource(R.string.about_license_title),
            subtitle = stringResource(R.string.about_license_desc),
            onClick = {
              haptics.perform(HapticType.TICK)
              openExternalUrl(context, URL_LICENSE)
            },
            testTag = "about_license_row",
          )
        }
      }

      item(key = "credits_row") {
        SegmentedCardItem(index = 1, count = 3, modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = XmusicSpacing.md, vertical = 12.dp),
            verticalAlignment = Alignment.Top,
          ) {
            Icon(
              imageVector = Icons.Rounded.FavoriteBorder,
              contentDescription = null,
              tint = scheme.primary,
              modifier = Modifier
                .padding(top = 2.dp)
                .size(20.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = stringResource(R.string.about_credits_title),
                color = scheme.onSurface,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Spacer(Modifier.height(2.dp))
              Text(
                text = stringResource(R.string.about_credits_desc),
                color = scheme.onSurfaceVariant,
                fontSize = 12.sp,
                fontWeight = XmusicSecondaryWeight,
                lineHeight = 17.5.sp,
              )
            }
          }
        }
      }

      item(key = "disclaimer_card") {
        SegmentedCardItem(index = 2, count = 3, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.fillMaxWidth()) {
            AboutLinkRow(
              icon = Icons.Rounded.Info,
              title = stringResource(R.string.about_section_disclaimer),
              subtitle = null,
              trailingIcon = if (disclaimerExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
              onClick = {
                haptics.perform(HapticType.TICK)
                disclaimerExpanded = !disclaimerExpanded
              },
              testTag = "about_disclaimer_row",
            )
            AnimatedVisibility(
              visible = disclaimerExpanded,
              enter = expandVertically(XmusicMotion.spatialSmooth()) + fadeIn(tween(140)),
              exit = shrinkVertically(XmusicMotion.spatialSmooth()) + fadeOut(tween(100)),
            ) {
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(start = XmusicSpacing.md, end = XmusicSpacing.md, bottom = XmusicSpacing.md),
                verticalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                listOf(
                  R.string.about_disclaimer_1,
                  R.string.about_disclaimer_2,
                  R.string.about_disclaimer_3,
                  R.string.about_disclaimer_4,
                ).forEach { res ->
                  Text(
                    text = stringResource(res),
                    color = scheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    fontWeight = XmusicSecondaryWeight,
                    lineHeight = 18.sp,
                  )
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun AboutUpdateCard(
  updateState: UpdateCheckResult,
  channel: String,
  onSelectChannel: (String) -> Unit,
  onCheck: () -> Unit,
  onInstall: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val (statusRes, statusIcon, statusColor) = when {
    updateState.isChecking -> Triple(R.string.version_title_checking, null, scheme.onSurfaceVariant)
    updateState.errorMessage != null ->
      Triple(R.string.version_title_unknown, Icons.Rounded.ErrorOutline, scheme.error)
    updateState.hasUpdate -> Triple(R.string.version_title_new, Icons.Rounded.NewReleases, scheme.primary)
    else -> Triple(R.string.version_title_latest, Icons.Rounded.CheckCircle, scheme.primary)
  }
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .padding(XmusicSpacing.md),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
      if (statusIcon != null) {
        Icon(
          imageVector = statusIcon,
          contentDescription = null,
          tint = statusColor,
          modifier = Modifier.size(18.dp),
        )
      } else {
        XmusicLoadingIndicator(size = 18.dp, color = statusColor)
      }
      Text(
        text = stringResource(statusRes),
        color = scheme.onSurface,
        fontSize = 14.5.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
          .weight(1f, fill = false)
          .testTag("update_status_text"),
      )
    }
    ExpressiveButtonGroup(
      options = listOf(
        ExpressiveGroupOption("stable", stringResource(R.string.setting_version_channel_stable), testTag = "update_channel_stable"),
        ExpressiveGroupOption("dev", stringResource(R.string.setting_version_channel_dev), testTag = "update_channel_dev"),
      ),
      selectedId = channel,
      onSelect = onSelectChannel,
      modifier = Modifier.fillMaxWidth(),
    )
    updateState.errorMessage?.let { message ->
      Text(text = message, color = scheme.error, fontSize = 12.sp, lineHeight = 17.sp)
    }
    AnimatedVisibility(
      visible = updateState.hasUpdate,
      enter = expandVertically(XmusicMotion.spatialSmooth()) + fadeIn(tween(160)),
      exit = shrinkVertically(XmusicMotion.spatialSmooth()) + fadeOut(tween(100)),
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
          text = "${stringResource(R.string.version_label_latest_ver)} ${updateState.latestVersion}",
          color = scheme.primary,
          fontSize = 13.5.sp,
          fontWeight = FontWeight.Bold,
        )
        if (updateState.releaseNotes.isNotBlank()) {
          Text(
            text = updateState.releaseNotes,
            color = scheme.onSurfaceVariant,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
          )
        }
      }
    }
    if (updateState.isDownloading) {
      XmusicWavyLinearProgress(
        progress = { updateState.downloadProgress.coerceIn(0f, 1f) },
        modifier = Modifier.fillMaxWidth(),
      )
    }
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      ExpressiveButton(
        text = stringResource(R.string.version_check_btn),
        variant = ExpressiveButtonVariant.Tonal,
        size = ExpressiveButtonSize.Md,
        enabled = !updateState.isChecking && !updateState.isDownloading,
        onClick = onCheck,
        modifier = Modifier
          .weight(1f)
          .testTag("update_recheck_btn"),
      )
      if (updateState.hasUpdate && updateState.downloadUrl != null) {
        ExpressiveButton(
          text = stringResource(R.string.version_download_apk, updateState.latestVersion),
          icon = Icons.Rounded.SystemUpdate,
          variant = ExpressiveButtonVariant.Filled,
          size = ExpressiveButtonSize.Md,
          enabled = !updateState.isDownloading,
          onClick = onInstall,
          modifier = Modifier
            .weight(1f)
            .testTag("update_install_btn"),
        )
      }
    }
  }
}

@Composable
private fun AboutSectionLabel(title: String) {
  Text(
    text = title,
    color = MaterialTheme.colorScheme.primary,
    fontSize = 13.5.sp,
    fontWeight = FontWeight.SemiBold,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    modifier = Modifier.padding(start = 6.dp, top = 14.dp, bottom = 6.dp),
  )
}

@Composable
private fun AboutLinkRow(
  icon: ImageVector,
  title: String,
  subtitle: String?,
  onClick: () -> Unit,
  testTag: String,
  badge: String? = null,
  badgeTestTag: String? = null,
  trailingIcon: ImageVector = Icons.AutoMirrored.Rounded.OpenInNew,
) {
  val scheme = MaterialTheme.colorScheme
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClick = onClick)
      .padding(horizontal = XmusicSpacing.md, vertical = 12.dp)
      .testTag(testTag),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = scheme.primary,
      modifier = Modifier.size(20.dp),
    )
    Spacer(Modifier.width(12.dp))
    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
      Text(
        text = title,
        color = scheme.onSurface,
        fontSize = 14.5.sp,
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
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
      if (!badge.isNullOrBlank()) {
        Text(
          text = badge,
          color = scheme.primary,
          fontSize = 11.5.sp,
          fontWeight = FontWeight.Medium,
          style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier
            .padding(top = 2.dp)
            .let { if (badgeTestTag != null) it.testTag(badgeTestTag) else it },
        )
      }
    }
    Icon(
      imageVector = trailingIcon,
      contentDescription = null,
      tint = scheme.onSurfaceVariant,
      modifier = Modifier.size(16.dp),
    )
  }
}

private fun openExternalUrl(context: Context, url: String) {
  runCatching {
    context.startActivity(
      Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
  }
}
