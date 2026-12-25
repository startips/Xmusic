package com.startips.xmusic.ui.dialog

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import com.startips.xmusic.ui.components.m3e.XmusicFilledTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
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
import com.startips.xmusic.data.local.LocalAudioTagEditor
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.ui.components.m3e.ExpressiveButton
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonSize
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonVariant
import com.startips.xmusic.ui.components.m3e.XmusicBottomSheet
import kotlinx.coroutines.CancellationException
import com.startips.xmusic.ui.components.m3e.XmusicLoadingIndicator
import com.startips.xmusic.ui.theme.SyncDialogSystemBars
import com.startips.xmusic.ui.theme.XmusicRadius
import com.startips.xmusic.ui.theme.XmusicSpacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun LocalTagEditorSheet(
  track: MusicTrack,
  onSaved: () -> Unit,
  onDismiss: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val context = LocalContext.current
  val resources = LocalResources.current
  val scope = rememberCoroutineScope()

  var name by remember(track.id) { mutableStateOf(track.name) }
  var singer by remember(track.id) { mutableStateOf(track.singer) }
  var album by remember(track.id) { mutableStateOf(track.albumName) }
  var lyric by remember(track.id) { mutableStateOf(track.localLyric.orEmpty()) }
  var matchingLyric by remember(track.id) { mutableStateOf(false) }
  var saving by remember(track.id) { mutableStateOf(false) }
  var feedbackText by remember(track.id) { mutableStateOf<String?>(null) }

  val downloadRef = remember(track.id, track.localFilePath) {
    AppGraph.trackDownloadManager.findLocalDownloadRefForTrack(track)
  }

  val effectiveTrack = remember(track.id, track.localFilePath, downloadRef) {
    if (!track.localFilePath.isNullOrBlank()) {
      track
    } else if (downloadRef != null) {
      track.copy(
        localFilePath = downloadRef.playablePathOrUri,
        localExt = downloadRef.ext,
      )
    } else {
      track
    }
  }

  val fileName = remember(effectiveTrack.id, effectiveTrack.localFilePath, downloadRef) {
    downloadRef?.displayName?.takeIf { it.isNotBlank() }
      ?: effectiveTrack.localFilePath
        ?.takeIf { !it.startsWith("content://") }
        ?.substringAfterLast('/')
        ?.substringAfterLast('\\')
      ?: "${effectiveTrack.name}.${effectiveTrack.localExt ?: "mp3"}"
  }

  LaunchedEffect(effectiveTrack.id, effectiveTrack.localFilePath) {
    if (lyric.isBlank() && !effectiveTrack.localFilePath.isNullOrBlank()) {
      val loaded = withContext(Dispatchers.IO) {
        LocalAudioTagEditor.readMetadata(context, effectiveTrack.localFilePath).lyric
      }
      if (loaded.isNotBlank() && lyric.isBlank()) {
        lyric = loaded
      }
    }
  }

  XmusicBottomSheet(
    onDismissRequest = onDismiss,
  ) { sheetScope ->
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(max = 620.dp)
        .verticalScroll(rememberScrollState())
        .semantics { testTagsAsResourceId = true }
        .testTag("tag_editor_sheet")
        .padding(horizontal = XmusicSpacing.md)
        .padding(bottom = XmusicSpacing.lg),
    ) {
      Text(
        text = stringResource(R.string.metadata_edit_modal_title),
        color = scheme.onSurface,
        fontSize = 17.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Spacer(Modifier.height(4.dp))
      Text(
        text = fileName,
        color = scheme.onSurfaceVariant,
        fontSize = 12.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )

      Spacer(Modifier.height(XmusicSpacing.sm))

      Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        ParseChip(
          label = stringResource(R.string.metadata_edit_modal_form_parse_name_singer),
          tag = "tag_parse_name_singer",
          onClick = {
            val (parsedName, parsedSinger) = LocalAudioTagEditor.parseFilename(fileName, artistFirst = false)
            if (parsedName.isNotBlank()) name = parsedName
            if (parsedSinger.isNotBlank()) singer = parsedSinger
          },
          modifier = Modifier.weight(1f),
        )
        ParseChip(
          label = stringResource(R.string.metadata_edit_modal_form_parse_singer_name),
          tag = "tag_parse_singer_name",
          onClick = {
            val (parsedName, parsedSinger) = LocalAudioTagEditor.parseFilename(fileName, artistFirst = true)
            if (parsedName.isNotBlank()) name = parsedName
            if (parsedSinger.isNotBlank()) singer = parsedSinger
          },
          modifier = Modifier.weight(1f),
        )
      }

      Spacer(Modifier.height(XmusicSpacing.sm))

      XmusicFilledTextField(
        value = name,
        onValueChange = { name = it },
        singleLine = true,
        label = { Text(stringResource(R.string.metadata_edit_modal_form_name)) },
        modifier = Modifier
          .fillMaxWidth()
          .testTag("tag_input_name"),
      )
      Spacer(Modifier.height(8.dp))

      XmusicFilledTextField(
        value = singer,
        onValueChange = { singer = it },
        singleLine = true,
        label = { Text(stringResource(R.string.metadata_edit_modal_form_singer)) },
        modifier = Modifier
          .fillMaxWidth()
          .testTag("tag_input_singer"),
      )
      Spacer(Modifier.height(8.dp))

      XmusicFilledTextField(
        value = album,
        onValueChange = { album = it },
        singleLine = true,
        label = { Text(stringResource(R.string.metadata_edit_modal_form_album_name)) },
        modifier = Modifier
          .fillMaxWidth()
          .testTag("tag_input_album"),
      )
      Spacer(Modifier.height(8.dp))

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = stringResource(R.string.metadata_edit_modal_form_lyric),
          color = scheme.onSurfaceVariant,
          fontSize = 12.5.sp,
          fontWeight = FontWeight.Medium,
        )
        ExpressiveButton(
          text = if (matchingLyric) "..." else stringResource(R.string.metadata_edit_modal_form_match_lyric),
          icon = Icons.Rounded.AutoFixHigh,
          variant = ExpressiveButtonVariant.Tonal,
          size = ExpressiveButtonSize.Sm,
          enabled = !matchingLyric && name.isNotBlank(),
          onClick = {
            val queryName = name.trim()
            val querySinger = singer.trim()
            val queryAlbum = album.trim()
            val targetTrackId = track.id
            matchingLyric = true
            feedbackText = null
            scope.launch {
              try {
                val matched = withContext(Dispatchers.IO) {
                  val probe = track.copy(name = queryName, singer = querySinger, albumName = queryAlbum)
                  val alts = if (probe.source != "local") {
                    listOf(probe) + AppGraph.musicSdkRegistry.findOtherSources(probe, limit = 10)
                  } else {
                    AppGraph.musicSdkRegistry.findOtherSources(probe, limit = 10)
                  }
                  var foundLrc: String? = null
                  for (alt in alts) {
                    val sdk = AppGraph.musicSdkRegistry.get(alt.source) ?: continue
                    val info = try {
                      sdk.getLyric(alt)
                    } catch (ce: CancellationException) {
                      throw ce
                    } catch (_: Exception) {
                      null
                    }
                    if (info != null && info.lyric.isNotBlank()) {
                      foundLrc = info.lyric
                      break
                    }
                  }
                  foundLrc
                }
                if (track.id == targetTrackId) {
                  if (!matched.isNullOrBlank()) {
                    lyric = matched
                    feedbackText = resources.getString(R.string.metadata_edit_modal_form_match_lyric_success)
                  } else {
                    feedbackText = resources.getString(R.string.metadata_edit_modal_form_match_lyric_failed)
                  }
                }
              } catch (ce: CancellationException) {
                throw ce
              } catch (e: Exception) {
                if (track.id == targetTrackId) {
                  feedbackText = e.message?.takeIf { it.isNotBlank() }
                    ?: resources.getString(R.string.metadata_edit_modal_form_match_lyric_failed)
                }
              } finally {
                matchingLyric = false
              }
            }
          },
          modifier = Modifier.testTag("tag_match_lyric_btn"),
        )
      }

      Spacer(Modifier.height(6.dp))

      XmusicFilledTextField(
        value = lyric,
        onValueChange = { lyric = it },
        singleLine = false,
        minLines = 3,
        maxLines = 6,
        modifier = Modifier
          .fillMaxWidth()
          .testTag("tag_input_lyric"),
      )

      if (feedbackText != null) {
        Spacer(Modifier.height(8.dp))
        Text(
          text = feedbackText.orEmpty(),
          color = scheme.primary,
          fontSize = 12.5.sp,
          modifier = Modifier.testTag("tag_feedback_text"),
        )
      }

      Spacer(Modifier.height(XmusicSpacing.md))

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        ExpressiveButton(
          text = stringResource(R.string.common_cancel),
          variant = ExpressiveButtonVariant.Tonal,
          size = ExpressiveButtonSize.Md,
          onClick = { sheetScope.dismiss() },
          modifier = Modifier.weight(1f),
        )
        ExpressiveButton(
          text = if (saving) "..." else stringResource(R.string.metadata_edit_modal_confirm),
          icon = Icons.Rounded.Save,
          variant = ExpressiveButtonVariant.Filled,
          size = ExpressiveButtonSize.Md,
          enabled = !saving && name.isNotBlank(),
          onClick = {
            val saveTrack = effectiveTrack
            val saveTitle = name
            val saveArtist = singer
            val saveAlbum = album
            val saveLyric = lyric
            saving = true
            scope.launch {
              try {
                val res = AppGraph.localMusicRepository.saveTrackTags(
                  track = saveTrack,
                  title = saveTitle,
                  artist = saveArtist,
                  album = saveAlbum,
                  lyric = saveLyric,
                )
                feedbackText = resources.getString(
                  if (res.fileUpdated) R.string.library_tag_file_updated else R.string.library_tag_meta_only,
                )
                onSaved()
              } catch (ce: CancellationException) {
                throw ce
              } catch (e: Exception) {
                feedbackText = e.message?.takeIf { it.isNotBlank() }
                  ?: resources.getString(R.string.library_tag_meta_only)
              } finally {
                saving = false
              }
            }
          },
          modifier = Modifier
            .weight(1f)
            .testTag("tag_save_btn"),
        )
      }

      if (saving || matchingLyric) {
        Spacer(Modifier.height(6.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.Center,
        ) {
          XmusicLoadingIndicator(size = 24.dp, contained = false)
        }
      }
    }
  }
}

@Composable
private fun ParseChip(
  label: String,
  tag: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  Row(
    modifier = modifier
      .testTag(tag)
      .clip(RoundedCornerShape(XmusicRadius.full))
      .background(scheme.surfaceContainerHigh)
      .clickable(onClick = onClick)
      .padding(horizontal = 10.dp, vertical = 7.dp),
    horizontalArrangement = Arrangement.Center,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = label,
      color = scheme.onSurfaceVariant,
      fontSize = 11.5.sp,
      fontWeight = FontWeight.Medium,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}
