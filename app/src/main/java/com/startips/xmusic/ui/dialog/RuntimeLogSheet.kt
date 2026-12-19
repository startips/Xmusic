package com.startips.xmusic.ui.dialog

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.startips.xmusic.R
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.core.util.HapticType
import com.startips.xmusic.data.log.AppLogRepository
import com.startips.xmusic.data.log.LogCategory
import com.startips.xmusic.data.log.LogEntry
import com.startips.xmusic.data.log.LogLevel
import com.startips.xmusic.data.storage.AppSettings
import com.startips.xmusic.ui.components.m3e.ExpressiveButton
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonSize
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonVariant
import com.startips.xmusic.ui.components.m3e.ExpressiveSwitch
import com.startips.xmusic.ui.components.m3e.SegmentedCardGroup
import com.startips.xmusic.ui.components.m3e.SegmentedCardItem
import com.startips.xmusic.ui.components.m3e.XmusicBottomSheet
import com.startips.xmusic.ui.components.m3e.XmusicFilledTextField
import com.startips.xmusic.ui.components.m3e.XmusicSheetHeader
import com.startips.xmusic.ui.theme.LocalXmusicHaptics
import com.startips.xmusic.ui.theme.XmusicRadius
import com.startips.xmusic.ui.theme.XmusicSecondaryWeight
import com.startips.xmusic.ui.theme.XmusicSpacing
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class LogFilterKey(val id: String) {
  ALL("all"),
  ERROR("error"),
  PLAYBACK("playback"),
  SDK("sdk"),
  USER_API("user_api"),
  RADIO("radio"),
  DATA("data"),
  SYNC("sync"),
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun RuntimeLogSheet(
  settings: AppSettings,
  onDismiss: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val context = LocalContext.current
  val haptics = LocalXmusicHaptics.current

  val entries by AppGraph.appLogRepository.entries.collectAsState()
  val fileSizeBytes by AppGraph.appLogRepository.logFileSizeBytes.collectAsState()
  val userApis by AppGraph.userApiRepository.apis.collectAsState()
  val userApiStatus by AppGraph.userApiRepository.status.collectAsState()

  var selectedFilter by remember { mutableStateOf(LogFilterKey.ALL) }
  var searchQuery by remember { mutableStateOf("") }
  var feedbackMsg by remember { mutableStateOf<String?>(null) }

  LaunchedEffect(Unit) {
    AppGraph.appLogRepository.refreshFromDisk()
  }

  val activeApiSummary = remember(userApis, userApiStatus, settings.apiSource) {
    val active = userApis.firstOrNull { it.id == settings.apiSource }
    when (val st = userApiStatus) {
      is com.startips.xmusic.data.script.UserApiStatus.Ready ->
        "${active?.name ?: st.name} (Ready: ${st.sources.keys.joinToString(",")})"
      is com.startips.xmusic.data.script.UserApiStatus.Failed ->
        "${active?.name ?: st.name} (Failed: ${st.error})"
      is com.startips.xmusic.data.script.UserApiStatus.Initializing ->
        "${active?.name ?: st.name} (Initializing)"
      else -> active?.let { "${it.name} (Idle)" } ?: "none"
    }
  }

  val filteredEntries = remember(entries, selectedFilter, searchQuery) {
    val byCat = when (selectedFilter) {
      LogFilterKey.ALL -> entries
      LogFilterKey.ERROR -> entries.filter {
        it.level == LogLevel.ERROR || it.level == LogLevel.WARN || it.category == LogCategory.CRASH
      }
      LogFilterKey.PLAYBACK -> entries.filter { it.category == LogCategory.PLAYBACK }
      LogFilterKey.SDK -> entries.filter { it.category == LogCategory.SDK }
      LogFilterKey.USER_API -> entries.filter { it.category == LogCategory.USER_API }
      LogFilterKey.RADIO -> entries.filter { it.category == LogCategory.RADIO }
      LogFilterKey.DATA -> entries.filter { it.category == LogCategory.DATA }
      LogFilterKey.SYNC -> entries.filter { it.category == LogCategory.SYNC }
    }
    val q = searchQuery.trim()
    val byQuery = if (q.isEmpty()) {
      byCat
    } else {
      byCat.filter { e ->
        e.tag.contains(q, ignoreCase = true) ||
          e.category.id.contains(q, ignoreCase = true) ||
          e.message.contains(q, ignoreCase = true)
      }
    }
    byQuery.asReversed()
  }

  val copiedTip = stringResource(R.string.runtime_log_copied_tip)
  val clearedTip = stringResource(R.string.setting_other_log_tip_clean_success)
  val shareTitle = stringResource(R.string.runtime_log_title)

  val timeFmt = remember { SimpleDateFormat("MM-dd HH:mm:ss", Locale.US) }

  XmusicBottomSheet(
    onDismissRequest = onDismiss,
  ) { sheetScope ->
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .fillMaxHeight(0.86f)
        .semantics { testTagsAsResourceId = true }
        .testTag("runtime_log_sheet")
        .padding(horizontal = XmusicSpacing.md),
    ) {
      // Header
      val countSuffix = if (filteredEntries.size != entries.size) {
        "${filteredEntries.size}/${entries.size}"
      } else {
        "${entries.size}"
      }
      XmusicSheetHeader(
        title = stringResource(R.string.runtime_log_title),
        subtitle = "${AppLogRepository.formatByteSize(fileSizeBytes)} / 5 MB · $countSuffix",
        subtitleTnum = true,
        onClose = { sheetScope.dismiss() },
        modifier = Modifier.padding(bottom = 10.dp),
      )

      // Logging switches
      SegmentedCardGroup(modifier = Modifier.fillMaxWidth()) {
        SegmentedCardItem(index = 0, count = 2, modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = XmusicSpacing.md, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = stringResource(R.string.setting_other_log_user_api_log),
              color = scheme.onSurface,
              fontSize = 14.5.sp,
              fontWeight = FontWeight.Medium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f).padding(end = 10.dp),
            )
            ExpressiveSwitch(
              checked = settings.enableUserApiLog,
              onCheckedChange = { enabled ->
                AppGraph.settingsRepository.update { it.copy(enableUserApiLog = enabled) }
              },
            )
          }
        }
        SegmentedCardItem(index = 1, count = 2, modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = XmusicSpacing.md, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = stringResource(R.string.setting_other_log_sync_log),
              color = scheme.onSurface,
              fontSize = 14.5.sp,
              fontWeight = FontWeight.Medium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f).padding(end = 10.dp),
            )
            ExpressiveSwitch(
              checked = settings.enableSyncLog,
              onCheckedChange = { enabled ->
                AppGraph.settingsRepository.update { it.copy(enableSyncLog = enabled) }
              },
            )
          }
        }
      }

      Spacer(Modifier.height(10.dp))

      // Filter pills (borderless M3E tonal)
      val filters = listOf(
        LogFilterKey.ALL to stringResource(R.string.runtime_log_filter_all),
        LogFilterKey.ERROR to stringResource(R.string.runtime_log_filter_error),
        LogFilterKey.PLAYBACK to stringResource(R.string.runtime_log_filter_playback),
        LogFilterKey.SDK to stringResource(R.string.runtime_log_filter_sdk),
        LogFilterKey.USER_API to stringResource(R.string.runtime_log_filter_source),
        LogFilterKey.RADIO to stringResource(R.string.runtime_log_filter_radio),
        LogFilterKey.DATA to stringResource(R.string.runtime_log_filter_data),
        LogFilterKey.SYNC to stringResource(R.string.runtime_log_filter_sync),
      )
      LazyRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        items(filters, key = { it.first.id }) { (key, label) ->
          val active = selectedFilter == key
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(XmusicRadius.full))
              .background(if (active) scheme.primaryContainer else scheme.surfaceContainerHigh)
              .clickable {
                haptics.perform(HapticType.TICK)
                selectedFilter = key
              }
              .padding(horizontal = 12.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = label,
              color = if (active) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
              fontSize = 12.5.sp,
              fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
              maxLines = 1,
              softWrap = false,
            )
          }
        }
      }

      Spacer(Modifier.height(8.dp))

      // Quick keyword search
      XmusicFilledTextField(
        value = searchQuery,
        onValueChange = { searchQuery = it },
        placeholder = {
          Text(
            text = stringResource(R.string.runtime_log_search_hint),
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        },
        leadingIcon = {
          Icon(
            imageVector = Icons.Rounded.Search,
            contentDescription = null,
            tint = scheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
          )
        },
        trailingIcon = if (searchQuery.isNotEmpty()) {
          {
            IconButton(onClick = { searchQuery = "" }) {
              Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = null,
                tint = scheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
              )
            }
          }
        } else null,
        singleLine = true,
        textStyle = LocalTextStyle.current.copy(fontSize = 13.sp),
        modifier = Modifier
          .fillMaxWidth()
          .testTag("runtime_log_search"),
      )

      Spacer(Modifier.height(10.dp))

      // Actions
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        ExpressiveButton(
          text = stringResource(R.string.runtime_log_copy_btn),
          icon = Icons.Rounded.ContentCopy,
          variant = ExpressiveButtonVariant.Tonal,
          size = ExpressiveButtonSize.Sm,
          enabled = filteredEntries.isNotEmpty(),
          onClick = {
            val text = AppGraph.appLogRepository.buildExportText(
              items = filteredEntries.asReversed(),
              includeHeader = true,
              activeApiSummary = activeApiSummary,
            )
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("Xmusic Logs", text))
            feedbackMsg = copiedTip
          },
          modifier = Modifier.weight(1f).testTag("runtime_log_copy_btn"),
        )
        ExpressiveButton(
          text = stringResource(R.string.runtime_log_export_btn),
          icon = Icons.Rounded.Share,
          variant = ExpressiveButtonVariant.Tonal,
          size = ExpressiveButtonSize.Sm,
          enabled = entries.isNotEmpty(),
          onClick = {
            AppGraph.appLogRepository.shareLogFile(context, shareTitle, activeApiSummary)
          },
          modifier = Modifier.weight(1f).testTag("runtime_log_share_btn"),
        )
        ExpressiveButton(
          text = stringResource(R.string.setting_other_log_btn_clean),
          icon = Icons.Rounded.DeleteOutline,
          variant = ExpressiveButtonVariant.Surface,
          size = ExpressiveButtonSize.Sm,
          enabled = entries.isNotEmpty(),
          onClick = {
            AppGraph.appLogRepository.clearLogs()
            feedbackMsg = clearedTip
          },
          modifier = Modifier.weight(1f).testTag("runtime_log_clear_btn"),
        )
      }

      if (feedbackMsg != null) {
        Spacer(Modifier.height(6.dp))
        Text(
          text = feedbackMsg.orEmpty(),
          color = scheme.primary,
          fontSize = 12.sp,
          fontWeight = FontWeight.SemiBold,
        )
      }

      Spacer(Modifier.height(10.dp))

      // Log list
      Surface(
        shape = RoundedCornerShape(XmusicRadius.md),
        color = scheme.surfaceContainerLow,
        modifier = Modifier
          .fillMaxWidth()
          .weight(1f)
          .padding(bottom = XmusicSpacing.lg),
      ) {
        if (filteredEntries.isEmpty()) {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .padding(XmusicSpacing.xl),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = stringResource(R.string.setting_other_log_tip_null),
              color = scheme.onSurfaceVariant,
              fontSize = 13.sp,
              fontWeight = XmusicSecondaryWeight,
            )
          }
        } else {
          LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(XmusicSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            items(filteredEntries, key = { it.id }) { entry ->
              RuntimeLogRow(entry = entry, timeText = timeFmt.format(Date(entry.timestampMs)))
            }
          }
        }
      }
    }
  }
}

@Composable
private fun RuntimeLogRow(
  entry: LogEntry,
  timeText: String,
) {
  val scheme = MaterialTheme.colorScheme
  val (pillBg, pillFg) = when (entry.level) {
    LogLevel.ERROR -> scheme.errorContainer to scheme.onErrorContainer
    LogLevel.WARN -> scheme.tertiaryContainer to scheme.onTertiaryContainer
    LogLevel.INFO -> scheme.secondaryContainer to scheme.onSecondaryContainer
  }

  Surface(
    shape = RoundedCornerShape(XmusicRadius.sm),
    color = scheme.surfaceContainer,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 10.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(pillBg)
            .padding(horizontal = 5.dp, vertical = 1.dp),
        ) {
          Text(
            text = entry.level.code,
            color = pillFg,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
          )
        }
        Text(
          text = "${entry.category.id}/${entry.tag}",
          color = scheme.primary,
          fontSize = 11.sp,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        Text(
          text = timeText,
          color = scheme.onSurfaceVariant,
          fontSize = 10.5.sp,
          fontFamily = FontFamily.Monospace,
          maxLines = 1,
        )
      }
      Text(
        text = entry.message,
        color = scheme.onSurface,
        fontSize = 11.5.sp,
        lineHeight = 16.sp,
        fontFamily = FontFamily.Monospace,
      )
    }
  }
}
