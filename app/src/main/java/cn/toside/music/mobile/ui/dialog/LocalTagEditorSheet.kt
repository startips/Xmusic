package cn.toside.music.mobile.ui.dialog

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
import cn.toside.music.mobile.ui.components.m3e.XmusicFilledTextField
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
import cn.toside.music.mobile.R
import cn.toside.music.mobile.core.AppGraph
import cn.toside.music.mobile.data.local.LocalAudioTagEditor
import cn.toside.music.mobile.data.musicsdk.common.MusicTrack
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButton
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonSize
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonVariant
import cn.toside.music.mobile.ui.theme.SyncDialogSystemBars
import cn.toside.music.mobile.ui.theme.XmusicRadius
import cn.toside.music.mobile.ui.theme.XmusicSpacing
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
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

  var name by remember(track.id) { mutableStateOf(track.name) }
  var singer by remember(track.id) { mutableStateOf(track.singer) }
  var album by remember(track.id) { mutableStateOf(track.albumName) }
  var lyric by remember(track.id) { mutableStateOf(track.localLyric.orEmpty()) }
  var matchingLyric by remember(track.id) { mutableStateOf(false) }
  var saving by remember(track.id) { mutableStateOf(false) }
  var feedbackText by remember(track.id) { mutableStateOf<String?>(null) }

  val effectiveTrack = remember(track.id, track.localFilePath) {
    if (!track.localFilePath.isNullOrBlank()) {
      track
    } else {
      val localFile = AppGraph.trackDownloadManager.findLocalFileForTrack(track)
      if (localFile != null) {
        track.copy(
          localFilePath = localFile.absolutePath,
          localExt = localFile.extension.lowercase(Locale.ROOT),
        )
      } else {
        track
      }
    }
  }

  val fileName = remember(effectiveTrack.id, effectiveTrack.localFilePath) {
    effectiveTrack.localFilePath?.substringAfterLast('/')?.substringAfterLast('\\')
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
            matchingLyric = true
            feedbackText = null
            scope.launch {
              val matched = withContext(Dispatchers.IO) {
                val probe = track.copy(name = name.trim(), singer = singer.trim(), albumName = album.trim())
                val alts = if (probe.source != "local") {
                  listOf(probe) + AppGraph.musicSdkRegistry.findOtherSources(probe, limit = 10)
                } else {
                  AppGraph.musicSdkRegistry.findOtherSources(probe, limit = 10)
                }
                var foundLrc: String? = null
                for (alt in alts) {
                  val sdk = AppGraph.musicSdkRegistry.get(alt.source) ?: continue
                  val info = runCatching { sdk.getLyric(alt) }.getOrNull()
                  if (info != null && info.lyric.isNotBlank()) {
                    foundLrc = info.lyric
                    break
                  }
                }
                foundLrc
              }
              matchingLyric = false
              if (!matched.isNullOrBlank()) {
                lyric = matched
                feedbackText = resources.getString(R.string.metadata_edit_modal_form_match_lyric_success)
              } else {
                feedbackText = resources.getString(R.string.metadata_edit_modal_form_match_lyric_failed)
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
          onClick = onDismiss,
          modifier = Modifier.weight(1f),
        )
        ExpressiveButton(
          text = if (saving) "..." else stringResource(R.string.metadata_edit_modal_confirm),
          icon = Icons.Rounded.Save,
          variant = ExpressiveButtonVariant.Filled,
          size = ExpressiveButtonSize.Md,
          enabled = !saving && name.isNotBlank(),
          onClick = {
            saving = true
            scope.launch {
              val res = AppGraph.localMusicRepository.saveTrackTags(
                track = effectiveTrack,
                title = name,
                artist = singer,
                album = album,
                lyric = lyric,
              )
              saving = false
              feedbackText = resources.getString(
                if (res.fileUpdated) R.string.library_tag_file_updated else R.string.library_tag_meta_only,
              )
              onSaved()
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
          CircularProgressIndicator(
            color = scheme.primary,
            modifier = Modifier.size(20.dp),
            strokeWidth = 2.dp,
          )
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
