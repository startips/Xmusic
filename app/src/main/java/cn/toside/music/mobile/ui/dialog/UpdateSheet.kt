package cn.toside.music.mobile.ui.dialog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.toside.music.mobile.R
import cn.toside.music.mobile.core.AppGraph
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButton
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonGroup
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonSize
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonVariant
import cn.toside.music.mobile.ui.components.m3e.ExpressiveGroupOption
import cn.toside.music.mobile.ui.theme.SyncDialogSystemBars
import cn.toside.music.mobile.ui.theme.XmusicRadius
import cn.toside.music.mobile.ui.theme.XmusicSpacing
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun UpdateSheet(
  onDismiss: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val scope = rememberCoroutineScope()
  val settings by AppGraph.settingsRepository.settings.collectAsState()
  val updateState by AppGraph.appUpdateRepository.state.collectAsState()
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

  LaunchedEffect(Unit) {
    AppGraph.appUpdateRepository.checkForUpdates(settings.updateChannel)
  }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = scheme.surfaceContainerLow,
    scrimColor = scheme.scrim,
    shape = RoundedCornerShape(topStart = XmusicRadius.xl, topEnd = XmusicRadius.xl),
  ) {
    SyncDialogSystemBars()
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .semantics { testTagsAsResourceId = true }
        .testTag("update_sheet")
        .padding(horizontal = XmusicSpacing.md)
        .padding(bottom = XmusicSpacing.xl),
      verticalArrangement = Arrangement.spacedBy(XmusicSpacing.md),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        val headerText = when {
          updateState.isChecking -> stringResource(R.string.version_title_checking)
          updateState.errorMessage != null -> stringResource(R.string.version_title_unknown)
          updateState.hasUpdate -> stringResource(R.string.version_title_new)
          else -> stringResource(R.string.version_title_latest)
        }
        Text(
          text = headerText,
          color = scheme.onSurface,
          fontSize = 16.sp,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onDismiss) {
          Icon(Icons.Rounded.Close, contentDescription = null, tint = scheme.onSurfaceVariant)
        }
      }

      // Channel Switcher
      ExpressiveButtonGroup(
        options = listOf(
          ExpressiveGroupOption("stable", stringResource(R.string.setting_version_channel_stable), testTag = "update_channel_stable"),
          ExpressiveGroupOption("dev", stringResource(R.string.setting_version_channel_dev), testTag = "update_channel_dev"),
        ),
        selectedId = settings.updateChannel,
        onSelect = { ch ->
          AppGraph.settingsRepository.update { it.copy(updateChannel = ch) }
          scope.launch { AppGraph.appUpdateRepository.checkForUpdates(ch) }
        },
        modifier = Modifier.fillMaxWidth(),
      )

      Surface(
        shape = RoundedCornerShape(XmusicRadius.md),
        color = scheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(XmusicSpacing.md),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
            text = "${stringResource(R.string.version_label_current_ver)} ${updateState.currentVersion}",
            color = scheme.onSurface,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
          )
          if (updateState.latestVersion.isNotBlank()) {
            Text(
              text = "${stringResource(R.string.version_label_latest_ver)} ${updateState.latestVersion}",
              color = scheme.primary,
              fontSize = 13.5.sp,
              fontWeight = FontWeight.Bold,
            )
          }
          if (updateState.errorMessage != null) {
            Text(
              text = updateState.errorMessage.orEmpty(),
              color = scheme.error,
              fontSize = 12.sp,
            )
          }
          if (updateState.releaseNotes.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
              text = updateState.releaseNotes,
              color = scheme.onSurfaceVariant,
              fontSize = 12.5.sp,
              lineHeight = 18.sp,
              modifier = Modifier
                .fillMaxWidth()
                .height(140.dp)
                .verticalScroll(rememberScrollState()),
            )
          }
        }
      }

      if (updateState.isDownloading) {
        LinearProgressIndicator(
          progress = { updateState.downloadProgress },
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
          onClick = { scope.launch { AppGraph.appUpdateRepository.checkForUpdates(settings.updateChannel) } },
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
            onClick = { scope.launch { AppGraph.appUpdateRepository.downloadAndInstallUpdate() } },
            modifier = Modifier
              .weight(1f)
              .testTag("update_install_btn"),
          )
        }
      }
    }
  }
}
