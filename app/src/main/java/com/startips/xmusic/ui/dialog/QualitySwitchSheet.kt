package com.startips.xmusic.ui.dialog

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.startips.xmusic.R
import com.startips.xmusic.playback.PlaybackUiState
import com.startips.xmusic.data.script.UserApiStatus
import com.startips.xmusic.ui.components.m3e.SegmentedCardGroup
import com.startips.xmusic.ui.components.m3e.SegmentedCardItem
import com.startips.xmusic.ui.components.m3e.XmusicBottomSheet
import com.startips.xmusic.ui.components.m3e.XmusicLoadingIndicator
import com.startips.xmusic.ui.components.m3e.XmusicSheetHeader
import com.startips.xmusic.ui.theme.LocalXmusicHaptics
import com.startips.xmusic.ui.theme.XmusicRadius
import com.startips.xmusic.ui.theme.XmusicSecondaryWeight
import com.startips.xmusic.ui.theme.XmusicSpacing
import com.startips.xmusic.core.util.HapticType
import java.util.Locale

private val LOSSLESS_CODECS = setOf("FLAC", "WAV", "APE", "ALAC", "PCM", "DSD")

internal enum class AudioQualityTier(
  val id: String,
  val badge: String,
  val rank: Int,
) {
  HR("flac24bit", "HR", 3),
  SQ("flac", "SQ", 2),
  HQ("320k", "HQ", 1),
  SD("128k", "SD", 0);

  val isLossless: Boolean
    get() = rank >= SQ.rank

  companion object {
    fun fromQualityId(id: String?): AudioQualityTier? = when (id?.trim()?.lowercase(Locale.ROOT)) {
      "flac24bit", "flac32bit" -> HR
      "flac", "ape", "wav", "alac" -> SQ
      "320k" -> HQ
      "128k" -> SD
      else -> null
    }
  }
}

internal enum class QualityMismatchReason {
  NONE,
  FAKE_LOSSLESS,
  DOWNGRADED,
}

internal enum class QualityCardNotice {
  NONE,
  FAKE_LOSSLESS,
  DOWNGRADED,
  SOURCE_UNDECLARED,
}

internal data class QualityOptionRowState(
  val isSupported: Boolean,
  val showSourceUndeclaredTip: Boolean,
  val showTrackUnsupportedTip: Boolean,
)

internal fun resolveQualityCardNotice(
  effective: EffectivePlaybackQuality,
  isLocal: Boolean,
  preferredQuality: String,
  apiQualities: Set<String>?,
): QualityCardNotice {
  if (isLocal) return QualityCardNotice.NONE
  if (effective.mismatchReason == QualityMismatchReason.FAKE_LOSSLESS) {
    return QualityCardNotice.FAKE_LOSSLESS
  }
  if (effective.mismatchReason == QualityMismatchReason.DOWNGRADED) {
    return QualityCardNotice.DOWNGRADED
  }
  val reachedPreferred = effective.isActualFromDecoder &&
    effective.actualTier != null &&
    effective.actualTier.rank >= effective.preferredTier.rank
  if (reachedPreferred) return QualityCardNotice.NONE
  val sourceLacksPreferred = apiQualities != null && apiQualities.isNotEmpty() && preferredQuality !in apiQualities
  return if (sourceLacksPreferred) QualityCardNotice.SOURCE_UNDECLARED else QualityCardNotice.NONE
}

internal fun resolveQualityOptionRowState(
  isLocal: Boolean,
  isActualPlaying: Boolean,
  trackHasQuality: Boolean,
  apiHasQuality: Boolean,
): QualityOptionRowState {
  if (isLocal || isActualPlaying) {
    return QualityOptionRowState(
      isSupported = true,
      showSourceUndeclaredTip = false,
      showTrackUnsupportedTip = false,
    )
  }
  val showSourceUndeclared = !apiHasQuality
  val showTrackUnsupported = apiHasQuality && !trackHasQuality
  return QualityOptionRowState(
    isSupported = apiHasQuality && trackHasQuality,
    showSourceUndeclaredTip = showSourceUndeclared,
    showTrackUnsupportedTip = showTrackUnsupported,
  )
}

internal data class EffectivePlaybackQuality(
  val badgeLabel: String,
  val actualTier: AudioQualityTier?,
  val requestedTier: AudioQualityTier?,
  val preferredTier: AudioQualityTier,
  val isActualFromDecoder: Boolean,
  val isDowngradedFromPreferred: Boolean,
  val mismatchReason: QualityMismatchReason,
)

/**
 * Single source of truth for playback audio quality shared by PlayDetail's pill badge
 * and QualitySwitchSheet's top info card + tier list.
 */
internal fun resolveEffectivePlaybackQuality(
  state: PlaybackUiState,
  preferredQuality: String = "320k",
): EffectivePlaybackQuality {
  val isLocal = state.currentTrack?.isLocal == true || state.resolvedSource == "local"
  val preferredTier = AudioQualityTier.fromQualityId(preferredQuality) ?: AudioQualityTier.HQ
  val requestedTier = AudioQualityTier.fromQualityId(state.activeQuality)
  val fmt = state.audioFormat

  if (fmt != null && fmt.codec.isNotBlank()) {
    val codec = fmt.codec.uppercase(Locale.ROOT)
    val isLosslessCodec = codec in LOSSLESS_CODECS
    val actualTier: AudioQualityTier?
    val badgeLabel: String
    if (isLosslessCodec) {
      actualTier = if (fmt.bitDepth >= 24 || fmt.sampleRate > 48_000) AudioQualityTier.HR else AudioQualityTier.SQ
      badgeLabel = actualTier.badge
    } else {
      actualTier = when {
        fmt.bitrate >= 256_000 -> AudioQualityTier.HQ
        fmt.bitrate in 1..255_999 -> AudioQualityTier.SD
        isLocal -> null
        requestedTier != null && requestedTier.rank >= AudioQualityTier.HQ.rank -> AudioQualityTier.HQ
        else -> AudioQualityTier.SD
      }
      badgeLabel = actualTier?.badge ?: codec
    }
    val isDowngraded = !isLocal && actualTier != null && actualTier.rank < preferredTier.rank
    val mismatch = when {
      isLocal -> QualityMismatchReason.NONE
      !isLosslessCodec && (requestedTier?.rank ?: -1) >= AudioQualityTier.SQ.rank -> QualityMismatchReason.FAKE_LOSSLESS
      isDowngraded -> QualityMismatchReason.DOWNGRADED
      else -> QualityMismatchReason.NONE
    }
    return EffectivePlaybackQuality(
      badgeLabel = badgeLabel,
      actualTier = actualTier,
      requestedTier = requestedTier,
      preferredTier = preferredTier,
      isActualFromDecoder = true,
      isDowngradedFromPreferred = isDowngraded,
      mismatchReason = mismatch,
    )
  }

  if (requestedTier != null) {
    val isDowngraded = !isLocal && requestedTier.rank < preferredTier.rank
    return EffectivePlaybackQuality(
      badgeLabel = requestedTier.badge,
      actualTier = requestedTier,
      requestedTier = requestedTier,
      preferredTier = preferredTier,
      isActualFromDecoder = false,
      isDowngradedFromPreferred = isDowngraded,
      mismatchReason = if (isDowngraded) QualityMismatchReason.DOWNGRADED else QualityMismatchReason.NONE,
    )
  }

  if (isLocal) {
    val ext = state.currentTrack?.localExt?.uppercase(Locale.ROOT)?.takeIf { it.isNotBlank() }
    val inferred = AudioQualityTier.fromQualityId(ext)
    return EffectivePlaybackQuality(
      badgeLabel = inferred?.badge ?: ext ?: "LOCAL",
      actualTier = inferred,
      requestedTier = null,
      preferredTier = preferredTier,
      isActualFromDecoder = false,
      isDowngradedFromPreferred = false,
      mismatchReason = QualityMismatchReason.NONE,
    )
  }

  return EffectivePlaybackQuality(
    badgeLabel = preferredTier.badge,
    actualTier = preferredTier,
    requestedTier = null,
    preferredTier = preferredTier,
    isActualFromDecoder = false,
    isDowngradedFromPreferred = false,
    mismatchReason = QualityMismatchReason.NONE,
  )
}

/**
 * Concise quality tier label for PlayDetail pill (no sample rate / bitrate suffixes).
 * Strictly reflects the actual decoded audio stream when available.
 */
internal fun resolveSimpleQualityBadge(
  state: PlaybackUiState,
  preferredQuality: String = "320k",
): String = resolveEffectivePlaybackQuality(state, preferredQuality).badgeLabel

/**
 * Detailed decoder format summary shown inside QualitySwitchSheet's top info card.
 */
internal fun resolveDetailedFormatSummary(
  state: PlaybackUiState,
  fallbackSourceLabel: String? = null,
  preferredQuality: String = "320k",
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
    parts.add(resolveSimpleQualityBadge(state, preferredQuality))
  }
  if (!fallbackSourceLabel.isNullOrBlank()) {
    parts.add(fallbackSourceLabel)
  }
  return parts.joinToString(" · ")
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
  val track = state.currentTrack
  val isLocal = track?.isLocal == true || state.resolvedSource == "local"
  val trackQualityMap = track?.qualities?.associateBy { it.type }.orEmpty()
  val apiQualities = (userApiStatus as? UserApiStatus.Ready)
    ?.sources
    ?.get(state.resolvedSource ?: track?.source)
    ?.qualities
    ?.toSet()
  val effective = resolveEffectivePlaybackQuality(state, preferredQuality)
  val isLosslessActual = effective.actualTier?.isLossless == true

  XmusicBottomSheet(
    onDismissRequest = onDismiss,
  ) { sheetScope ->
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
      XmusicSheetHeader(
        title = stringResource(R.string.quality_popup_title),
        onClose = { sheetScope.dismiss() },
      )

      // Active Decoding / Current Format Summary Card (unified badge + real decoded details)
      Surface(
        shape = RoundedCornerShape(XmusicRadius.md),
        color = scheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(XmusicSpacing.md),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Box(
            modifier = Modifier
              .widthIn(min = 48.dp)
              .clip(RoundedCornerShape(12.dp))
              .background(if (isLosslessActual) scheme.primaryContainer else scheme.secondaryContainer)
              .padding(horizontal = 12.dp, vertical = 10.dp)
              .testTag("quality_sheet_actual_badge"),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = effective.badgeLabel,
              color = if (isLosslessActual) scheme.onPrimaryContainer else scheme.onSecondaryContainer,
              fontSize = 15.sp,
              fontWeight = FontWeight.Bold,
              maxLines = 1,
              softWrap = false,
            )
          }

          Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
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
                  XmusicLoadingIndicator(size = 18.dp, contained = false)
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
              fontSize = 14.5.sp,
              fontWeight = FontWeight.SemiBold,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
            )
            val resolvedApiLabel = if (!isLocal) {
              state.resolvedApiName?.takeIf { it.isNotBlank() }
                ?: (userApiStatus as? UserApiStatus.Ready)?.name?.takeIf { it.isNotBlank() }
            } else {
              null
            }
            if (!resolvedApiLabel.isNullOrBlank()) {
              Text(
                text = stringResource(R.string.quality_source_subscription, resolvedApiLabel),
                color = scheme.primary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("quality_sheet_source_api"),
              )
            }
            if (isLocal) {
              Text(
                text = stringResource(R.string.quality_local_tip),
                color = scheme.onSurfaceVariant,
                fontSize = 12.sp,
                fontWeight = XmusicSecondaryWeight,
                lineHeight = 16.sp,
              )
            } else {
              val cardNotice = resolveQualityCardNotice(
                effective = effective,
                isLocal = false,
                preferredQuality = preferredQuality,
                apiQualities = apiQualities,
              )
              val targetBadge = effective.preferredTier.badge
              val actualBadge = effective.badgeLabel
              val fmtCodec = state.audioFormat?.codec?.uppercase(Locale.ROOT).orEmpty()
              val downgradeNote = when (cardNotice) {
                QualityCardNotice.FAKE_LOSSLESS ->
                  stringResource(R.string.quality_fake_lossless_tip)
                    .replace("{target}", targetBadge)
                    .replace("{detail}", fmtCodec.ifBlank { actualBadge })
                    .replace("{actual}", actualBadge)
                QualityCardNotice.DOWNGRADED ->
                  stringResource(R.string.quality_downgrade_tip)
                    .replace("{target}", targetBadge)
                    .replace("{actual}", actualBadge)
                QualityCardNotice.SOURCE_UNDECLARED ->
                  stringResource(R.string.quality_unsupported_source)
                QualityCardNotice.NONE -> null
              }
              if (downgradeNote != null) {
                Text(
                  text = downgradeNote,
                  color = scheme.primary,
                  fontSize = 12.sp,
                  fontWeight = FontWeight.Medium,
                  lineHeight = 16.sp,
                )
              }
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
          val sizeLabel = trackQualityMap[opt.id]?.size?.takeIf { it.isNotBlank() }
          val isActualPlaying = !isLocal && effective.actualTier?.id == opt.id
          val isPreferred = effective.preferredTier.id == opt.id
          val rowState = resolveQualityOptionRowState(
            isLocal = isLocal,
            isActualPlaying = isActualPlaying,
            trackHasQuality = trackHasQuality,
            apiHasQuality = apiHasQuality,
          )
          val supported = rowState.isSupported

          SegmentedCardItem(index = idx, count = QUALITY_OPTIONS.size, modifier = Modifier.fillMaxWidth()) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .testTag("quality_sheet_opt_${opt.id}")
                .clickable {
                  haptics.perform(HapticType.TICK)
                  onSelectQuality(opt.id)
                  sheetScope.dismiss()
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
                    color = if (isPreferred) scheme.primary else scheme.onSurface,
                    fontSize = 14.5.sp,
                    fontWeight = if (isPreferred || isActualPlaying) FontWeight.SemiBold else FontWeight.Medium,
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
                  when {
                    isActualPlaying && isPreferred -> {
                      QualityStatusPill(
                        text = stringResource(R.string.quality_badge_playing),
                        containerColor = scheme.primaryContainer,
                        contentColor = scheme.onPrimaryContainer,
                      )
                    }
                    isActualPlaying -> {
                      QualityStatusPill(
                        text = stringResource(R.string.quality_badge_actual),
                        containerColor = scheme.secondaryContainer,
                        contentColor = scheme.onSecondaryContainer,
                      )
                    }
                    isPreferred -> {
                      QualityStatusPill(
                        text = stringResource(R.string.quality_badge_preferred),
                        containerColor = scheme.surfaceContainerHighest,
                        contentColor = scheme.onSurfaceVariant,
                      )
                    }
                  }
                }
                Text(
                  text = when {
                    rowState.showSourceUndeclaredTip -> stringResource(R.string.quality_unsupported_source)
                    rowState.showTrackUnsupportedTip -> stringResource(R.string.quality_unsupported_track)
                    else -> stringResource(opt.descRes)
                  },
                  color = scheme.onSurfaceVariant,
                  fontSize = 12.sp,
                  fontWeight = XmusicSecondaryWeight,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              if (isPreferred) {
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
  containerColor: Color,
  contentColor: Color,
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
      fontSize = 10.5.sp,
      fontWeight = FontWeight.SemiBold,
      maxLines = 1,
    )
  }
}
