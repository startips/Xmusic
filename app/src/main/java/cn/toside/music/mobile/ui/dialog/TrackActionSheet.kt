package cn.toside.music.mobile.ui.dialog

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import cn.toside.music.mobile.data.musicsdk.common.MusicTrack
import cn.toside.music.mobile.ui.components.list.QualityTagBadge
import cn.toside.music.mobile.ui.components.list.SourceTagBadge
import cn.toside.music.mobile.ui.components.m3e.SegmentedCardGroup
import cn.toside.music.mobile.ui.components.m3e.SegmentedCardItem
import cn.toside.music.mobile.ui.theme.XmusicRadius
import cn.toside.music.mobile.ui.theme.XmusicSpacing
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun TrackActionSheet(
  track: MusicTrack,
  isFavorite: Boolean,
  onPlayNext: (MusicTrack) -> Unit,
  onToggleFavorite: (MusicTrack) -> Unit,
  onOpenComments: (MusicTrack) -> Unit,
  onSwitchSource: (original: MusicTrack, target: MusicTrack) -> Unit,
  onDismiss: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

  var showSourcePanel by remember(track.id) { mutableStateOf(false) }
  var loadingSources by remember(track.id) { mutableStateOf(false) }
  var otherSources by remember(track.id) { mutableStateOf<List<MusicTrack>?>(null) }
  var copied by remember(track.id) { mutableStateOf(false) }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = scheme.surfaceContainerLow,
    scrimColor = scheme.scrim,
    shape = RoundedCornerShape(topStart = XmusicRadius.xl, topEnd = XmusicRadius.xl),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(max = 580.dp)
        .verticalScroll(rememberScrollState())
        .semantics { testTagsAsResourceId = true }
        .testTag("track_action_sheet")
        .padding(horizontal = XmusicSpacing.md)
        .padding(bottom = XmusicSpacing.lg),
    ) {
      // Track Header
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Box(
          modifier = Modifier
            .size(52.dp)
            .clip(RoundedCornerShape(XmusicRadius.sm))
            .background(scheme.surfaceContainerHigh),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.MusicNote,
            contentDescription = null,
            tint = scheme.onSurfaceVariant.copy(alpha = 0.5f),
            modifier = Modifier.size(24.dp),
          )
          if (!track.img.isNullOrBlank()) {
            AsyncImage(
              model = track.img,
              contentDescription = track.name,
              contentScale = ContentScale.Crop,
              modifier = Modifier.matchParentSize(),
            )
          }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = track.name,
            color = scheme.onSurface,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Spacer(Modifier.height(3.dp))
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
          ) {
            SourceTagBadge(track.source)
            track.bestQualityBadge()?.let { QualityTagBadge(it) }
            val sub = buildString {
              append(track.singer)
              if (track.albumName.isNotBlank()) {
                append(" · ")
                append(track.albumName)
              }
            }
            Text(
              text = sub,
              color = scheme.onSurfaceVariant,
              fontSize = 12.5.sp,
              fontWeight = FontWeight.Medium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f, fill = false),
            )
          }
        }
      }

      Spacer(Modifier.height(XmusicSpacing.md))

      val favLabel = if (isFavorite) {
        "${stringResource(R.string.delete)} · ${stringResource(R.string.list_name_love)}"
      } else {
        "${stringResource(R.string.collect_songlist)} · ${stringResource(R.string.list_name_love)}"
      }

      SegmentedCardGroup(modifier = Modifier.fillMaxWidth()) {
        SegmentedCardItem(index = 0, count = 5, modifier = Modifier.fillMaxWidth()) {
          ActionSheetRow(
            icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
            label = stringResource(R.string.play_later),
            testTag = "action_play_next",
            onClick = {
              onPlayNext(track)
              onDismiss()
            },
          )
        }
        SegmentedCardItem(index = 1, count = 5, modifier = Modifier.fillMaxWidth()) {
          ActionSheetRow(
            icon = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
            label = favLabel,
            testTag = "action_toggle_fav",
            tintPrimary = isFavorite,
            onClick = {
              onToggleFavorite(track)
              onDismiss()
            },
          )
        }
        SegmentedCardItem(index = 2, count = 5, modifier = Modifier.fillMaxWidth()) {
          ActionSheetRow(
            icon = Icons.AutoMirrored.Rounded.Chat,
            label = stringResource(R.string.comment_title).replace("{name}", track.name),
            testTag = "action_comments",
            onClick = { onOpenComments(track) },
          )
        }
        SegmentedCardItem(index = 3, count = 5, modifier = Modifier.fillMaxWidth()) {
          ActionSheetRow(
            icon = Icons.Rounded.SwapHoriz,
            label = stringResource(R.string.toggle_source),
            testTag = "action_toggle_source",
            onClick = {
              showSourcePanel = !showSourcePanel
              if (showSourcePanel && otherSources == null && !loadingSources) {
                loadingSources = true
                scope.launch {
                  otherSources = try {
                    AppGraph.musicSdkRegistry.findOtherSources(track)
                  } catch (_: Exception) {
                    emptyList()
                  } finally {
                    loadingSources = false
                  }
                }
              }
            },
          )
        }
        SegmentedCardItem(index = 4, count = 5, modifier = Modifier.fillMaxWidth()) {
          ActionSheetRow(
            icon = Icons.Rounded.ContentCopy,
            label = if (copied) stringResource(R.string.copy_name_tip) else stringResource(R.string.copy_name),
            testTag = "action_copy_name",
            onClick = {
              val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
              cm?.setPrimaryClip(ClipData.newPlainText("track", "${track.name} - ${track.singer}"))
              copied = true
            },
          )
        }
      }

      AnimatedVisibility(visible = showSourcePanel) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(top = XmusicSpacing.sm)
            .clip(RoundedCornerShape(XmusicRadius.md))
            .background(scheme.surfaceContainer)
            .padding(XmusicSpacing.sm),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          when {
            loadingSources -> {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                CircularProgressIndicator(
                  color = scheme.primary,
                  modifier = Modifier.size(16.dp),
                  strokeWidth = 2.dp,
                )
                Text(
                  text = stringResource(R.string.toggle_source_try),
                  color = scheme.onSurfaceVariant,
                  fontSize = 12.5.sp,
                )
              }
            }

            otherSources.isNullOrEmpty() -> {
              Text(
                text = stringResource(R.string.toggle_source_failed),
                color = scheme.onSurfaceVariant,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
              )
            }

            else -> {
              otherSources.orEmpty().forEach { alt ->
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(XmusicRadius.sm))
                    .background(scheme.surfaceContainerHigh)
                    .clickable {
                      onSwitchSource(track, alt)
                      onDismiss()
                    }
                    .padding(horizontal = 10.dp, vertical = 9.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  SourceTagBadge(alt.source)
                  Text(
                    text = "${alt.name} · ${alt.singer}",
                    color = scheme.onSurface,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                  )
                  alt.bestQualityBadge()?.let { QualityTagBadge(it) }
                  if (alt.interval.isNotBlank()) {
                    Text(
                      text = alt.interval,
                      color = scheme.onSurfaceVariant,
                      fontSize = 11.sp,
                      maxLines = 1,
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
}

@Composable
private fun ActionSheetRow(
  icon: ImageVector,
  label: String,
  testTag: String,
  tintPrimary: Boolean = false,
  onClick: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .testTag(testTag)
      .clickable(onClick = onClick)
      .padding(horizontal = XmusicSpacing.md, vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = if (tintPrimary) scheme.primary else scheme.onSurfaceVariant,
      modifier = Modifier.size(20.dp),
    )
    Spacer(Modifier.width(12.dp))
    Text(
      text = label,
      color = scheme.onSurface,
      fontSize = 14.5.sp,
      fontWeight = FontWeight.Medium,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
  }
}
