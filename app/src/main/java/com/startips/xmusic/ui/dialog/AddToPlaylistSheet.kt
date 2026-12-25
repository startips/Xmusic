package com.startips.xmusic.ui.dialog

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import com.startips.xmusic.ui.components.m3e.XmusicFilledTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.startips.xmusic.R
import com.startips.xmusic.data.storage.PlaylistRepository
import com.startips.xmusic.data.storage.UserPlaylistInfo
import com.startips.xmusic.ui.components.m3e.XmusicBottomSheet
import com.startips.xmusic.ui.components.m3e.XmusicDialog
import com.startips.xmusic.ui.theme.SyncDialogSystemBars
import com.startips.xmusic.ui.theme.XmusicMotion
import com.startips.xmusic.ui.theme.XmusicRadius
import com.startips.xmusic.ui.theme.XmusicSpacing

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun AddToPlaylistSheet(
  trackCount: Int,
  isMoveMode: Boolean,
  excludePlaylistId: String?,
  userPlaylists: List<UserPlaylistInfo>,
  playlistCounts: Map<String, Int>,
  onCreatePlaylistAndSelect: (String) -> Unit,
  onSelectPlaylist: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  var showCreateDialog by remember { mutableStateOf(false) }
  var newName by remember { mutableStateOf("") }

  XmusicBottomSheet(
    onDismissRequest = onDismiss,
  ) { sheetScope ->
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(max = 520.dp)
        .verticalScroll(rememberScrollState())
        .semantics { testTagsAsResourceId = true }
        .testTag("add_to_playlist_sheet")
        .padding(horizontal = XmusicSpacing.md)
        .padding(bottom = XmusicSpacing.lg),
    ) {
      val headerTitle = if (isMoveMode) {
        "${stringResource(R.string.library_move_to_playlist)} ($trackCount)"
      } else {
        "${stringResource(R.string.library_add_to_playlist)} ($trackCount)"
      }
      Text(
        text = headerTitle,
        color = scheme.onSurface,
        fontSize = 17.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )

      Spacer(Modifier.height(XmusicSpacing.sm))

      val createInteraction = remember { MutableInteractionSource() }
      val createPressed by createInteraction.collectIsPressedAsState()
      val createScale by animateFloatAsState(
        targetValue = if (createPressed) 0.98f else 1f,
        animationSpec = if (createPressed) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
        label = "addPlaylistCreateScale",
      )
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .testTag("add_to_playlist_create_btn")
          .graphicsLayer {
            scaleX = createScale
            scaleY = createScale
          }
          .clip(RoundedCornerShape(XmusicRadius.md))
          .background(scheme.primaryContainer)
          .clickable(
            interactionSource = createInteraction,
            indication = null,
          ) {
            newName = ""
            showCreateDialog = true
          }
          .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Icon(
          imageVector = Icons.Rounded.Add,
          contentDescription = null,
          tint = scheme.onPrimaryContainer,
          modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(
          text = stringResource(R.string.list_create),
          color = scheme.onPrimaryContainer,
          fontSize = 14.5.sp,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }

      Spacer(Modifier.height(XmusicSpacing.sm))

      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (excludePlaylistId != PlaylistRepository.LIST_ID_LOVE) {
          TargetPlaylistRow(
            listId = PlaylistRepository.LIST_ID_LOVE,
            name = stringResource(R.string.list_name_love),
            count = playlistCounts[PlaylistRepository.LIST_ID_LOVE] ?: 0,
            icon = Icons.Rounded.Favorite,
            onClick = { sheetScope.dismissThen { onSelectPlaylist(PlaylistRepository.LIST_ID_LOVE) } },
          )
        }
        if (excludePlaylistId != PlaylistRepository.LIST_ID_DEFAULT) {
          TargetPlaylistRow(
            listId = PlaylistRepository.LIST_ID_DEFAULT,
            name = stringResource(R.string.list_name_default),
            count = playlistCounts[PlaylistRepository.LIST_ID_DEFAULT] ?: 0,
            icon = Icons.AutoMirrored.Rounded.PlaylistPlay,
            onClick = { sheetScope.dismissThen { onSelectPlaylist(PlaylistRepository.LIST_ID_DEFAULT) } },
          )
        }
        userPlaylists.forEach { pl ->
          if (pl.id != excludePlaylistId) {
            TargetPlaylistRow(
              listId = pl.id,
              name = pl.name,
              count = playlistCounts[pl.id] ?: 0,
              icon = Icons.AutoMirrored.Rounded.QueueMusic,
              onClick = { sheetScope.dismissThen { onSelectPlaylist(pl.id) } },
            )
          }
        }
      }
    }
  }

  if (showCreateDialog) {
    XmusicDialog(
      onDismissRequest = { showCreateDialog = false },
      title = stringResource(R.string.list_create),
      icon = Icons.Rounded.Add,
      confirmText = stringResource(R.string.common_confirm),
      confirmTestTag = "add_playlist_name_confirm",
      onConfirm = {
        val clean = newName.trim()
        if (clean.isNotEmpty()) {
          showCreateDialog = false
          onCreatePlaylistAndSelect(clean)
        }
      },
      dismissText = stringResource(R.string.common_cancel),
    ) {
      XmusicFilledTextField(
        value = newName,
        onValueChange = { newName = it },
        singleLine = true,
        placeholder = { Text(stringResource(R.string.list_create_input_placeholder)) },
        modifier = Modifier
          .fillMaxWidth()
          .semantics { testTagsAsResourceId = true }
          .testTag("add_playlist_name_input"),
      )
    }
  }
}

@Composable
private fun TargetPlaylistRow(
  listId: String,
  name: String,
  count: Int,
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  onClick: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val interactionSource = remember(listId) { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  val rowScale by animateFloatAsState(
    targetValue = if (pressed) 0.98f else 1f,
    animationSpec = if (pressed) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
    label = "targetPlaylistRowScale",
  )
  val rowBg by animateColorAsState(
    targetValue = if (pressed) scheme.surfaceContainerHigh else scheme.surfaceContainer,
    label = "targetPlaylistRowBg",
  )
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .testTag("playlist_target_$listId")
      .graphicsLayer {
        scaleX = rowScale
        scaleY = rowScale
      }
      .clip(RoundedCornerShape(XmusicRadius.sm))
      .background(rowBg)
      .clickable(
        interactionSource = interactionSource,
        indication = null,
        onClick = onClick,
      )
      .padding(horizontal = 14.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = scheme.primary,
      modifier = Modifier.size(19.dp),
    )
    Spacer(Modifier.width(12.dp))
    Text(
      text = name,
      color = scheme.onSurface,
      fontSize = 14.5.sp,
      fontWeight = FontWeight.Medium,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    Text(
      text = "$count",
      color = scheme.onSurfaceVariant,
      fontSize = 12.sp,
      fontWeight = FontWeight.Medium,
    )
  }
}
