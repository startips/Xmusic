package cn.toside.music.mobile.ui.dialog

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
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
import cn.toside.music.mobile.data.player.PlaybackUiState
import cn.toside.music.mobile.data.userapi.UserApiStatus
import cn.toside.music.mobile.ui.components.m3e.SegmentedCardGroup
import cn.toside.music.mobile.ui.components.m3e.SegmentedCardItem
import cn.toside.music.mobile.ui.theme.LocalXmusicHaptics
import cn.toside.music.mobile.ui.theme.SyncDialogSystemBars
import cn.toside.music.mobile.ui.theme.XmusicRadius
import cn.toside.music.mobile.ui.theme.XmusicSecondaryWeight
import cn.toside.music.mobile.ui.theme.XmusicSpacing
import cn.toside.music.mobile.utils.HapticType
import java.util.Locale

private val LOSSLESS_CODECS = setOf("FLAC", "WAV", "APE", "ALAC", "PCM", "DSD")

/**
 * Concise quality tier label for PlayDetail pill (no sample rate / bitrate suffixes).
 * Strictly reflects the actual decoded audio stream when available.
 */
internal fun resolveSimpleQualityBadge(state: PlaybackUiState): String {
  val fmt = state.audioFormat
  if (fmt != null && fmt.codec.isNotBlank()) {
    val codec = fmt.codec.uppercase(Locale.ROOT)
    if (codec in LOSSLESS_CODECS) {
      return if (fmt.bitDepth >= 24 || fmt.sampleRate > 48_000) "HR" else "SQ"
    }
    if (fmt.bitrate >= 256_000 || (fmt.bitrate <= 0 && state.activeQuality.equals("320k", ignoreCase = true))) {
      return "HQ"
    }
    if (state.currentTrack?.isLocal == true && fmt.bitrate <= 0) {
      return codec
    }
    return "SD"
  }
  return when (state.activeQuality?.lowercase(Locale.ROOT)) {
    "flac24bit", "flac32bit" -> "HR"
    "flac", "ape", "wav", "alac" -> "SQ"
    "320k" -> "HQ"
    "128k" -> "SD"
    else -> state.currentTrack?.localExt?.uppercase(Locale.ROOT)?.takeIf { it.isNotBlank() } ?: "HQ"
  }
}

/**
 * Detailed decoder format summary shown inside QualitySwitchSheet's top info card.
 */
internal fun resolveDetailedFormatSummary(
  state: PlaybackUiState,
  fallbackSourceLabel: String? = null,
): String {
  val parts = ArrayList<String>(4)
  val fmt = state.audioFormat
  if (fmt != null && fmt.codec.isNotBlank()) {
    val codec = fmt.codec.uppercase(Locale.ROOT)
    parts.add(codec)
    if (fmt.sampleRate > 0) {
      val khz = fmt.sampleRate / 1000.0
      val khzStr = if (khz == khz.toInt().toDouble()) "${khz.toInt()} kHz" else String.format(Locale.US, "%.1f kHz", khz)
      parts.add(khzStr)
    }
    if (codec in LOSSLESS_CODECS && fmt.bitDepth > 0) {
      parts.add("${fmt.bitDepth}-bit")
    } else if (codec !in LOSSLESS_CODECS && fmt.bitrate > 0) {
      parts.add("${fmt.bitrate / 1000} kbps")
    }
  } else {
    parts.add(resolveSimpleQualityBadge(state))
  }
  if (!fallbackSourceLabel.isNullOrBlank()) {
    parts.add(fallbackSourceLabel)
  }
  return parts.joinToString(" · ")
}

private fun qualityIdToTierLabel(qualityId: String): String = when (qualityId.lowercase(Locale.ROOT)) {
  "flac24bit", "flac32bit" -> "HR"
  "flac", "ape" -> "SQ"
  "320k" -> "HQ"
  else -> "SD"
}

private fun qualityTierRank(tier: String): Int = when (tier.uppercase(Locale.ROOT)) {
  "HR" -> 3
  "SQ" -> 2
  "HQ" -> 1
  else -> 0
}

private data class QualityOptionSpec(
  val id: String,
  @param:StringRes val titleRes: Int,
  @param:StringRes val descRes: Int,
)

private val QUALITY_OPTIONS = listOf(
  QualityOptionSpec("flac24bit", R.string.quality_option_flac24bit_title, R.string.quality_option_flac24bit_desc),
  QualityOptionSpec("flac", R.string.quality_option_flac_title, R.string.quality_option_flac_desc),
  QualityOptionSpec("320k", R.string.quality_option_320k_title, R.string.quality_option_320k_desc),
  QualityOptionSpec("128k", R.string.quality_option_128k_title, R.string.quality_option_128k_desc),
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun QualitySwitchSheet(
  state: PlaybackUiState,
  preferredQuality: String,
  userApiStatus: UserApiStatus,
  formatSummary: String,
  onSelectQuality: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val haptics = LocalXmusicHaptics.current
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val track = state.currentTrack
  val isLocal = track?.isLocal == true || state.resolvedSource == "local"
  val trackQualityMap = track?.qualities?.associateBy { it.type }.orEmpty()
  val apiQualities = (userApiStatus as? UserApiStatus.Ready)
    ?.sources
    ?.get(state.resolvedSource ?: track?.source)
    ?.qualities
    ?.toSet()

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
        .testTag("play_detail_quality_sheet")
        .verticalScroll(rememberScrollState())
        .padding(horizontal = XmusicSpacing.md)
        .padding(bottom = XmusicSpacing.xl),
      verticalArrangement = Arrangement.spacedBy(XmusicSpacing.sm),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = stringResource(R.string.quality_popup_title),
          color = scheme.onSurface,
          fontSize = 18.sp,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onDismiss) {
          Icon(Icons.Rounded.Close, contentDescription = null, tint = scheme.onSurfaceVariant)
        }
      }

      // Active Decoding / Current Format Summary Card
      Surface(
        shape = RoundedCornerShape(XmusicRadius.md),
        color = scheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(XmusicSpacing.md),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = stringResource(if (isLocal) R.string.quality_local_label else R.string.quality_current_label),
              color = scheme.onSurfaceVariant,
              fontSize = 12.sp,
              fontWeight = XmusicSecondaryWeight,
            )
            if (state.isSwitchingQuality) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                CircularProgressIndicator(
                  color = scheme.primary,
                  modifier = Modifier.size(13.dp),
                  strokeWidth = 2.dp,
                )
                Text(
                  text = stringResource(R.string.quality_switching),
                  color = scheme.primary,
                  fontSize = 11.5.sp,
                  fontWeight = FontWeight.Medium,
                )
              }
            }
          }
          Text(
            text = formatSummary,
            color = scheme.onSurface,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          if (isLocal) {
            Text(
              text = stringResource(R.string.quality_local_tip),
              color = scheme.onSurfaceVariant,
              fontSize = 12.sp,
              fontWeight = XmusicSecondaryWeight,
              lineHeight = 16.sp,
            )
          } else {
            val actualTier = resolveSimpleQualityBadge(state)
            val targetTier = qualityIdToTierLabel(preferredQuality)
            val sourceLacksPreferred = apiQualities != null && apiQualities.isNotEmpty() && preferredQuality !in apiQualities
            val fmt = state.audioFormat
            val isLossyStream = fmt != null && fmt.codec.isNotBlank() && fmt.codec.uppercase(Locale.ROOT) !in LOSSLESS_CODECS
            val downgradeNote = when {
              sourceLacksPreferred -> stringResource(R.string.quality_unsupported_source)
              qualityTierRank(targetTier) >= 2 && isLossyStream ->
                stringResource(R.string.quality_fake_lossless_tip).replace("{detail}", fmt?.codec?.uppercase(Locale.ROOT).orEmpty())
              qualityTierRank(actualTier) < qualityTierRank(targetTier) ->
                stringResource(R.string.quality_downgrade_tip)
                  .replace("{target}", targetTier)
                  .replace("{actual}", actualTier)
              else -> null
            }
            if (downgradeNote != null) {
              Text(
                text = downgradeNote,
                color = scheme.primary,
                fontSize = 12.sp,
                fontWeight = XmusicSecondaryWeight,
                lineHeight = 16.sp,
              )
            }
          }
        }
      }

      Text(
        text = stringResource(R.string.quality_select_title),
        color = scheme.onSurfaceVariant,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(top = 4.dp, start = 2.dp),
      )

      SegmentedCardGroup(modifier = Modifier.fillMaxWidth()) {
        QUALITY_OPTIONS.forEachIndexed { idx, opt ->
          val trackHasQuality = trackQualityMap.isEmpty() ||
            opt.id in trackQualityMap ||
            (opt.id == "flac" && "ape" in trackQualityMap)
          val apiHasQuality = apiQualities == null || apiQualities.isEmpty() || opt.id in apiQualities
          val supported = isLocal || (trackHasQuality && apiHasQuality)
          val sizeLabel = trackQualityMap[opt.id]?.size?.takeIf { it.isNotBlank() }
          val isPlayingNow = !isLocal && state.activeQuality == opt.id
          val isPreferred = preferredQuality == opt.id

          SegmentedCardItem(index = idx, count = QUALITY_OPTIONS.size, modifier = Modifier.fillMaxWidth()) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .testTag("quality_sheet_opt_${opt.id}")
                .clickable {
                  haptics.perform(HapticType.TICK)
                  onSelectQuality(opt.id)
                  onDismiss()
                }
                .padding(horizontal = XmusicSpacing.md, vertical = 12.dp)
                .alpha(if (supported) 1f else 0.62f),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
              ) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  Text(
                    text = stringResource(opt.titleRes),
                    color = if (isPlayingNow || isPreferred) scheme.primary else scheme.onSurface,
                    fontSize = 14.5.sp,
                    fontWeight = if (isPlayingNow || isPreferred) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                  if (sizeLabel != null) {
                    Text(
                      text = sizeLabel,
                      color = scheme.onSurfaceVariant,
                      fontSize = 11.5.sp,
                      fontWeight = XmusicSecondaryWeight,
                      maxLines = 1,
                    )
                  }
                  if (isPlayingNow) {
                    QualityStatusPill(
                      text = stringResource(R.string.quality_badge_playing),
                      containerColor = scheme.primaryContainer,
                      contentColor = scheme.onPrimaryContainer,
                    )
                  } else if (isPreferred) {
                    QualityStatusPill(
                      text = stringResource(R.string.quality_badge_preferred),
                      containerColor = scheme.secondaryContainer,
                      contentColor = scheme.onSecondaryContainer,
                    )
                  }
                }
                Text(
                  text = when {
                    !isLocal && !apiHasQuality -> stringResource(R.string.quality_unsupported_source)
                    !isLocal && !trackHasQuality -> stringResource(R.string.quality_unsupported_track)
                    else -> stringResource(opt.descRes)
                  },
                  color = scheme.onSurfaceVariant,
                  fontSize = 12.sp,
                  fontWeight = XmusicSecondaryWeight,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              if (isPlayingNow || isPreferred) {
                Spacer(Modifier.width(8.dp))
                Icon(
                  imageVector = Icons.Rounded.Check,
                  contentDescription = null,
                  tint = scheme.primary,
                  modifier = Modifier.size(18.dp),
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun QualityStatusPill(
  text: String,
  containerColor: androidx.compose.ui.graphics.Color,
  contentColor: androidx.compose.ui.graphics.Color,
) {
  Box(
    modifier = Modifier
      .clip(RoundedCornerShape(6.dp))
      .background(containerColor)
      .padding(horizontal = 6.dp, vertical = 2.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = text,
      color = contentColor,
      fontSize = 10.sp,
      fontWeight = FontWeight.Medium,
      maxLines = 1,
    )
  }
}
