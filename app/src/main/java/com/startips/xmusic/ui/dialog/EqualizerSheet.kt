package com.startips.xmusic.ui.dialog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Save
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import com.startips.xmusic.ui.components.m3e.XmusicFilledTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.startips.xmusic.R
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.data.dsp.AudioEffectsRepository
import com.startips.xmusic.ui.components.m3e.ExpressiveButton
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonSize
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonVariant
import com.startips.xmusic.ui.components.m3e.ExpressiveSwitch
import com.startips.xmusic.ui.components.m3e.SegmentedCardGroup
import com.startips.xmusic.ui.components.m3e.SegmentedCardItem
import com.startips.xmusic.ui.components.m3e.XmusicBottomSheet
import com.startips.xmusic.ui.components.m3e.XmusicDialog
import com.startips.xmusic.ui.components.m3e.XmusicSheetHeader
import com.startips.xmusic.ui.theme.LocalXmusicHaptics
import com.startips.xmusic.ui.theme.SyncDialogSystemBars
import com.startips.xmusic.ui.theme.XmusicRadius
import com.startips.xmusic.ui.theme.XmusicSpacing
import com.startips.xmusic.core.util.HapticType
import java.util.Locale

private val FREQ_LABELS = listOf("60Hz", "230Hz", "910Hz", "3.6kHz", "14kHz")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun EqualizerSheet(
  onDismiss: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val haptics = LocalXmusicHaptics.current
  val repo = AppGraph.audioEffectsRepository
  val eqState by repo.state.collectAsState()
  val presetListState = rememberLazyListState()

  var showSaveDialog by remember { mutableStateOf(false) }
  var profileNameInput by remember { mutableStateOf("") }

  LaunchedEffect(eqState.customProfiles.firstOrNull()?.id) {
    if (eqState.customProfiles.isNotEmpty()) {
      presetListState.animateScrollToItem(0)
    }
  }

  XmusicBottomSheet(
    onDismissRequest = onDismiss,
  ) { sheetScope ->
    LazyColumn(
      modifier = Modifier
        .fillMaxWidth()
        .fillMaxHeight(0.86f)
        .semantics { testTagsAsResourceId = true }
        .testTag("equalizer_sheet"),
      contentPadding = PaddingValues(
        start = XmusicSpacing.md,
        end = XmusicSpacing.md,
        bottom = XmusicSpacing.xl,
      ),
      verticalArrangement = Arrangement.spacedBy(XmusicSpacing.md),
    ) {
      item(key = "eq_header") {
        XmusicSheetHeader(
          title = stringResource(R.string.eq_title),
          onClose = { sheetScope.dismiss() },
          actions = {
            ExpressiveButton(
              text = stringResource(R.string.eq_save_btn),
              icon = Icons.Rounded.Save,
              variant = ExpressiveButtonVariant.Tonal,
              size = ExpressiveButtonSize.Sm,
              onClick = {
                profileNameInput = ""
                showSaveDialog = true
              },
              modifier = Modifier.testTag("eq_save_profile_btn"),
            )
          },
        )
      }

      // Master Enable + Volume Norm
      item(key = "eq_master_switches") {
        SegmentedCardGroup(modifier = Modifier.fillMaxWidth()) {
          SegmentedCardItem(index = 0, count = 2, modifier = Modifier.fillMaxWidth()) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = XmusicSpacing.md, vertical = XmusicSpacing.sm),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Column(modifier = Modifier.weight(1f).padding(end = XmusicSpacing.sm)) {
                Text(
                  text = stringResource(R.string.eq_enable_label),
                  color = scheme.onSurface,
                  fontSize = 14.5.sp,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = stringResource(R.string.eq_enable_desc),
                  color = scheme.onSurfaceVariant,
                  fontSize = 12.sp,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              ExpressiveSwitch(
                checked = eqState.enabled,
                onCheckedChange = { repo.setEnabled(it) },
                modifier = Modifier.testTag("eq_enable_switch"),
              )
            }
          }
          SegmentedCardItem(index = 1, count = 2, modifier = Modifier.fillMaxWidth()) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = XmusicSpacing.md, vertical = XmusicSpacing.sm),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Column(modifier = Modifier.weight(1f).padding(end = XmusicSpacing.sm)) {
                Text(
                  text = stringResource(R.string.eq_volume_norm_label),
                  color = scheme.onSurface,
                  fontSize = 14.sp,
                  fontWeight = FontWeight.Medium,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = stringResource(R.string.eq_volume_norm_desc),
                  color = scheme.onSurfaceVariant,
                  fontSize = 11.5.sp,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              ExpressiveSwitch(
                checked = eqState.volumeNorm,
                onCheckedChange = { repo.setVolumeNorm(it) },
                modifier = Modifier.testTag("eq_norm_switch"),
              )
            }
          }
        }
      }

      // Preset Chips (Builtin + Custom)
      item(key = "eq_presets") {
        val presetNames = mapOf(
          "flat" to stringResource(R.string.eq_preset_flat),
          "pop" to stringResource(R.string.eq_preset_pop),
          "rock" to stringResource(R.string.eq_preset_rock),
          "classical" to stringResource(R.string.eq_preset_classical),
          "jazz" to stringResource(R.string.eq_preset_jazz),
          "vocal" to stringResource(R.string.eq_preset_vocal),
          "bass" to stringResource(R.string.eq_preset_bass),
        )
        Column(modifier = Modifier.fillMaxWidth()) {
          Text(
            text = stringResource(R.string.eq_presets),
            color = scheme.onSurfaceVariant,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = 6.dp),
          )
          LazyRow(
            state = presetListState,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
          ) {
            items(eqState.customProfiles, key = { it.id }) { custom ->
              val selected = eqState.presetId == custom.id
              FilterChip(
                selected = selected,
                onClick = { repo.selectPreset(custom.id) },
                label = {
                  Text(
                    text = custom.name,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                  )
                },
                trailingIcon = {
                  Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = null,
                    modifier = Modifier
                      .size(16.dp)
                      .clickable { repo.deleteCustomProfile(custom.id) }
                      .testTag("eq_delete_${custom.id}"),
                  )
                },
                colors = FilterChipDefaults.filterChipColors(
                  selectedContainerColor = scheme.secondaryContainer,
                  selectedLabelColor = scheme.onSecondaryContainer,
                ),
                shape = RoundedCornerShape(if (selected) 10.dp else 50.dp),
                modifier = Modifier.testTag("eq_custom_${custom.id}"),
              )
            }
            items(AudioEffectsRepository.BUILTIN_PRESETS.keys.toList(), key = { it }) { pid ->
              val selected = eqState.presetId == pid
              FilterChip(
                selected = selected,
                onClick = { repo.selectPreset(pid) },
                label = {
                  Text(
                    text = presetNames[pid] ?: pid,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                  )
                },
                colors = FilterChipDefaults.filterChipColors(
                  selectedContainerColor = scheme.primaryContainer,
                  selectedLabelColor = scheme.onPrimaryContainer,
                ),
                shape = RoundedCornerShape(if (selected) 10.dp else 50.dp),
                modifier = Modifier.testTag("eq_preset_$pid"),
              )
            }
          }
        }
      }

      // 5-Band Parametric Sliders
      item(key = "eq_bands") {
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
              text = stringResource(R.string.eq_bands_title),
              color = scheme.onSurface,
              fontSize = 14.5.sp,
              fontWeight = FontWeight.SemiBold,
            )
            eqState.bands.forEachIndexed { idx, mb ->
              val db = mb / 100f
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Text(
                  text = FREQ_LABELS.getOrElse(idx) { "" },
                  color = scheme.onSurfaceVariant,
                  fontSize = 12.sp,
                  fontWeight = FontWeight.SemiBold,
                  modifier = Modifier.width(52.dp),
                )
                Slider(
                  value = mb.toFloat(),
                  onValueChange = { raw ->
                    val nextMb = raw.toInt()
                    if ((mb < 0 && nextMb >= 0) || (mb > 0 && nextMb <= 0) || (mb != 0 && nextMb == 0)) {
                      haptics.perform(HapticType.TICK)
                    }
                    repo.updateBand(idx, nextMb)
                  },
                  valueRange = -1500f..1500f,
                  modifier = Modifier
                    .weight(1f)
                    .testTag("eq_band_slider_$idx"),
                )
                Text(
                  text = String.format(Locale.US, "%+.1fdB", db),
                  color = scheme.primary,
                  fontSize = 11.5.sp,
                  fontWeight = FontWeight.Bold,
                  style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                  maxLines = 1,
                  modifier = Modifier.width(54.dp),
                )
              }
            }
          }
        }
      }

      // Dynamic Enhancement: Bass Boost + Loudness Gain
      item(key = "eq_enhance") {
        Surface(
          shape = RoundedCornerShape(XmusicRadius.md),
          color = scheme.surfaceContainerHigh,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(XmusicSpacing.md),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
              text = stringResource(R.string.eq_enhance_title),
              color = scheme.onSurface,
              fontSize = 14.5.sp,
              fontWeight = FontWeight.SemiBold,
            )
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Text(
                text = stringResource(R.string.eq_bass_boost),
                color = scheme.onSurfaceVariant,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.width(72.dp),
              )
              Slider(
                value = eqState.bassBoost.toFloat(),
                onValueChange = { repo.updateBassBoost(it.toInt()) },
                valueRange = 0f..1000f,
                modifier = Modifier
                  .weight(1f)
                  .testTag("eq_bass_slider"),
              )
              Text(
                text = "${eqState.bassBoost / 10}%",
                color = scheme.primary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                maxLines = 1,
                modifier = Modifier.width(42.dp),
              )
            }
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Text(
                text = stringResource(R.string.eq_loudness_gain),
                color = scheme.onSurfaceVariant,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.width(72.dp),
              )
              Slider(
                value = eqState.loudnessGain.toFloat(),
                onValueChange = { repo.updateLoudnessGain(it.toInt()) },
                valueRange = 0f..1200f,
                modifier = Modifier
                  .weight(1f)
                  .testTag("eq_loudness_slider"),
              )
              Text(
                text = String.format(Locale.US, "+%.1fdB", eqState.loudnessGain / 100f),
                color = scheme.primary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                maxLines = 1,
                modifier = Modifier.width(50.dp),
              )
            }
          }
        }
      }
    }
  }

  if (showSaveDialog) {
    XmusicDialog(
      onDismissRequest = { showSaveDialog = false },
      title = stringResource(R.string.eq_save_modal_title),
      icon = Icons.Rounded.Save,
      confirmText = stringResource(R.string.common_confirm),
      confirmTestTag = "eq_save_confirm_btn",
      onConfirm = {
        if (repo.saveCustomProfile(profileNameInput) != null) {
          showSaveDialog = false
        }
      },
      dismissText = stringResource(R.string.common_cancel),
    ) {
      XmusicFilledTextField(
        value = profileNameInput,
        onValueChange = { profileNameInput = it },
        singleLine = true,
        placeholder = { Text(stringResource(R.string.eq_save_placeholder)) },
        modifier = Modifier
          .fillMaxWidth()
          .testTag("eq_save_name_input"),
      )
    }
  }
}
