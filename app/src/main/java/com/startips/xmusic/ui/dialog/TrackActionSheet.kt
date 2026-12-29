package com.startips.xmusic.ui.dialog

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.VerticalAlignTop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.startips.xmusic.R
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.storage.PlaylistRepository
import com.startips.xmusic.ui.components.list.QualityTagBadge
import com.startips.xmusic.ui.components.list.SourceTagBadge
import com.startips.xmusic.ui.components.m3e.SegmentedCardGroup
import com.startips.xmusic.ui.components.m3e.SegmentedCardItem
import com.startips.xmusic.ui.components.m3e.XmusicBottomSheet
import com.startips.xmusic.ui.components.player.AlternativeSourcesPanel
import com.startips.xmusic.ui.components.player.TrackActionRow
import com.startips.xmusic.ui.components.player.rememberAlternativeSourcesState
import com.startips.xmusic.ui.theme.XmusicRadius
import com.startips.xmusic.ui.theme.XmusicSpacing
import coil3.compose.AsyncImage

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun TrackActionSheet(
  track: MusicTrack,
  isFavorite: Boolean,
  isDownloaded: Boolean = false,
  activePlaylistId: String? = null,
  onPlayNext: (MusicTrack) -> Unit,
  onToggleFavorite: (MusicTrack) -> Unit,
  onOpenComments: (MusicTrack) -> Unit,
  onSwitchSource: (original: MusicTrack, target: MusicTrack) -> Unit,
  onAddToPlaylist: ((MusicTrack) -> Unit)? = null,
  onDownload: ((MusicTrack) -> Unit)? = null,
  onEditTags: ((MusicTrack) -> Unit)? = null,
  onMoveTrackOrder: ((track: MusicTrack, delta: Int) -> Unit)? = null,
  onRemoveFromPlaylist: ((MusicTrack) -> Unit)? = null,
  onDismiss: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val context = LocalContext.current
  val alternatives = rememberAlternativeSourcesState(track)
  var copied by remember(track.id) { mutableStateOf(false) }

  XmusicBottomSheet(
    onDismissRequest = onDismiss,
  ) { sheetScope ->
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

      data class ActionEntry(
        val icon: ImageVector,
        val label: String,
        val testTag: String,
        val tintPrimary: Boolean = false,
        val onClick: () -> Unit,
      )

      val entries = ArrayList<ActionEntry>(10)
      entries.add(
        ActionEntry(
          icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
          label = stringResource(R.string.play_later),
          testTag = "action_play_next",
          onClick = {
            onPlayNext(track)
            sheetScope.dismiss()
          },
        ),
      )
      entries.add(
        ActionEntry(
          icon = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
          label = favLabel,
          testTag = "action_toggle_fav",
          tintPrimary = isFavorite,
          onClick = {
            onToggleFavorite(track)
            sheetScope.dismiss()
          },
        ),
      )
      if (onAddToPlaylist != null) {
        entries.add(
          ActionEntry(
            icon = Icons.Rounded.LibraryAdd,
            label = stringResource(R.string.library_add_to_playlist),
            testTag = "action_add_to_playlist",
            onClick = { sheetScope.dismissThen { onAddToPlaylist(track) } },
          ),
        )
      }
      if (!track.isLocal && onDownload != null) {
        entries.add(
          ActionEntry(
            icon = if (isDownloaded) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
            label = stringResource(if (isDownloaded) R.string.library_downloaded_badge else R.string.library_download_track),
            testTag = "action_download_track",
            tintPrimary = isDownloaded,
            onClick = {
              onDownload(track)
              sheetScope.dismiss()
            },
          ),
        )
      }
      if ((track.isLocal || isDownloaded) && onEditTags != null) {
        entries.add(
          ActionEntry(
            icon = Icons.Rounded.Edit,
            label = stringResource(R.string.library_edit_tags),
            testTag = "action_edit_tags",
            onClick = { sheetScope.dismissThen { onEditTags(track) } },
          ),
        )
      }
      if (track.source != "local") {
        entries.add(
          ActionEntry(
            icon = Icons.AutoMirrored.Rounded.Chat,
            label = stringResource(R.string.comment_title).replace("{name}", track.name),
            testTag = "action_comments",
            onClick = { sheetScope.dismissThen { onOpenComments(track) } },
          ),
        )
        entries.add(
          ActionEntry(
            icon = Icons.Rounded.SwapHoriz,
            label = stringResource(R.string.toggle_source),
            testTag = "action_toggle_source",
            onClick = alternatives::toggle,
          ),
        )
      }
      entries.add(
        ActionEntry(
          icon = Icons.Rounded.ContentCopy,
          label = if (copied) stringResource(R.string.copy_name_tip) else stringResource(R.string.copy_name),
          testTag = "action_copy_name",
          onClick = {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("track", "${track.name} - ${track.singer}"))
            copied = true
          },
        ),
      )

      SegmentedCardGroup(modifier = Modifier.fillMaxWidth()) {
        entries.forEachIndexed { idx, entry ->
          SegmentedCardItem(index = idx, count = entries.size, modifier = Modifier.fillMaxWidth()) {
            TrackActionRow(
              icon = entry.icon,
              title = entry.label,
              tintPrimary = entry.tintPrimary,
              trailingIcon = null,
              onClick = entry.onClick,
              modifier = Modifier.testTag(entry.testTag),
            )
          }
        }
      }

      if (activePlaylistId != null && (onMoveTrackOrder != null || onRemoveFromPlaylist != null)) {
        Spacer(Modifier.height(XmusicSpacing.sm))
        val playlistActions = ArrayList<ActionEntry>(4)
        if (onMoveTrackOrder != null) {
          playlistActions.add(
            ActionEntry(
              icon = Icons.Rounded.VerticalAlignTop,
              label = stringResource(R.string.library_playlist_move_top),
              testTag = "action_move_top",
              onClick = {
                onMoveTrackOrder(track, Int.MIN_VALUE)
                sheetScope.dismiss()
              },
            ),
          )
          playlistActions.add(
            ActionEntry(
              icon = Icons.Rounded.ArrowUpward,
              label = stringResource(R.string.library_playlist_move_up),
              testTag = "action_move_up",
              onClick = {
                onMoveTrackOrder(track, -1)
                sheetScope.dismiss()
              },
            ),
          )
          playlistActions.add(
            ActionEntry(
              icon = Icons.Rounded.ArrowDownward,
              label = stringResource(R.string.library_playlist_move_down),
              testTag = "action_move_down",
              onClick = {
                onMoveTrackOrder(track, 1)
                sheetScope.dismiss()
              },
            ),
          )
        }
        if (onRemoveFromPlaylist != null) {
          playlistActions.add(
            ActionEntry(
              icon = Icons.Rounded.DeleteOutline,
              label = stringResource(
                if (activePlaylistId == PlaylistRepository.LIST_ID_DOWNLOAD) {
                  R.string.library_delete_downloaded_file
                } else {
                  R.string.list_remove
                },
              ),
              testTag = "action_remove_from_list",
              onClick = {
                onRemoveFromPlaylist(track)
                sheetScope.dismiss()
              },
            ),
          )
        }
        SegmentedCardGroup(modifier = Modifier.fillMaxWidth()) {
          playlistActions.forEachIndexed { idx, entry ->
            SegmentedCardItem(index = idx, count = playlistActions.size, modifier = Modifier.fillMaxWidth()) {
              TrackActionRow(
                icon = entry.icon,
                title = entry.label,
                tintPrimary = entry.tintPrimary,
                trailingIcon = null,
                onClick = entry.onClick,
                modifier = Modifier.testTag(entry.testTag),
              )
            }
          }
        }
      }

      AlternativeSourcesPanel(
        state = alternatives,
        onSelect = { alt ->
          onSwitchSource(track, alt)
          sheetScope.dismiss()
        },
        modifier = Modifier.padding(top = XmusicSpacing.sm),
      )
    }
  }
}
