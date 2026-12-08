package cn.toside.music.mobile.ui.dialog

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.toside.music.mobile.R
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButton
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonSize
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonVariant
import cn.toside.music.mobile.ui.components.m3e.ExpressiveSwitch
import cn.toside.music.mobile.ui.components.m3e.SegmentedCardGroup
import cn.toside.music.mobile.ui.components.m3e.SegmentedCardItem
import cn.toside.music.mobile.ui.theme.SyncDialogSystemBars
import cn.toside.music.mobile.ui.theme.XmusicRadius
import cn.toside.music.mobile.ui.theme.XmusicSpacing

private val SLEEP_PRESETS_MIN = listOf(15, 30, 45, 60, 90)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalComposeUiApi::class)
@Composable
fun SleepTimerSheet(
  remainingSec: Int?,
  selectedPresetMinutes: Int? = null,
  waitTrackEnd: Boolean,
  onStartTimer: (minutes: Int, waitTrackEnd: Boolean) -> Unit,
  onToggleWaitTrackEnd: (Boolean) -> Unit = {},
  onCancelTimer: () -> Unit,
  onDismiss: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var waitFinishToggle by remember(waitTrackEnd) { mutableStateOf(waitTrackEnd) }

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
        .testTag("sleep_timer_sheet")
        .padding(horizontal = XmusicSpacing.md)
        .padding(bottom = XmusicSpacing.lg),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = stringResource(R.string.play_detail_setting_timeout_exit),
          color = scheme.onSurface,
          fontSize = 18.sp,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        IconButton(
          onClick = onDismiss,
          modifier = Modifier.testTag("sleep_timer_close"),
        ) {
          Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = stringResource(R.string.close),
            tint = scheme.onSurfaceVariant,
          )
        }
      }

      Spacer(Modifier.height(XmusicSpacing.xs))

      val statusText = when {
        remainingSec == null -> stringResource(R.string.timeout_exit_tip_off)
        remainingSec == 0 && waitTrackEnd -> stringResource(R.string.timeout_exit_btn_wait_tip)
        else -> {
          val mins = remainingSec / 60
          val secs = remainingSec % 60
          val formatted = String.format("%02d:%02d", mins, secs)
          stringResource(R.string.timeout_exit_tip_on).replace("{time}", formatted)
        }
      }

      Box(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(XmusicRadius.md))
          .background(if (remainingSec != null) scheme.primaryContainer else scheme.surfaceContainer)
          .padding(horizontal = XmusicSpacing.md, vertical = XmusicSpacing.sm),
      ) {
        Text(
          text = statusText,
          color = if (remainingSec != null) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
          fontSize = 14.sp,
          fontWeight = FontWeight.SemiBold,
        )
      }

      Spacer(Modifier.height(XmusicSpacing.md))

      val minSuffix = stringResource(R.string.timeout_exit_min)
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        SLEEP_PRESETS_MIN.forEach { minutes ->
          val approxActive = remainingSec != null && selectedPresetMinutes == minutes
          Box(
            modifier = Modifier
              .testTag("sleep_preset_$minutes")
              .clip(RoundedCornerShape(XmusicRadius.full))
              .background(if (approxActive) scheme.secondaryContainer else scheme.surfaceContainerHigh)
              .clickable { onStartTimer(minutes, waitFinishToggle) }
              .padding(horizontal = 14.dp, vertical = 9.dp),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = "$minutes $minSuffix",
              color = if (approxActive) scheme.onSecondaryContainer else scheme.onSurface,
              fontSize = 13.5.sp,
              fontWeight = if (approxActive) FontWeight.Bold else FontWeight.SemiBold,
              maxLines = 1,
            )
          }
        }
      }

      Spacer(Modifier.height(XmusicSpacing.md))

      SegmentedCardGroup(modifier = Modifier.fillMaxWidth()) {
        SegmentedCardItem(index = 0, count = 1, modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = XmusicSpacing.md, vertical = XmusicSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = stringResource(R.string.timeout_exit_label_isplayed),
              color = scheme.onSurface,
              fontSize = 13.5.sp,
              fontWeight = FontWeight.Medium,
              modifier = Modifier
                .weight(1f)
                .padding(end = XmusicSpacing.sm),
            )
            ExpressiveSwitch(
              checked = waitFinishToggle,
              onCheckedChange = {
                waitFinishToggle = it
                onToggleWaitTrackEnd(it)
              },
            )
          }
        }
      }

      if (remainingSec != null) {
        Spacer(Modifier.height(XmusicSpacing.md))
        ExpressiveButton(
          text = stringResource(R.string.timeout_exit_btn_cancel),
          onClick = onCancelTimer,
          variant = ExpressiveButtonVariant.Tonal,
          size = ExpressiveButtonSize.Md,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("sleep_timer_cancel"),
        )
      }
    }
  }
}
