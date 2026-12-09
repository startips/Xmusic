package cn.toside.music.mobile.ui.dialog

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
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
import cn.toside.music.mobile.data.musicsdk.common.CommentItem
import cn.toside.music.mobile.data.musicsdk.common.MusicTrack
import cn.toside.music.mobile.ui.components.list.SourceTagBadge
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButton
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonGroup
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonSize
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonVariant
import cn.toside.music.mobile.ui.components.m3e.ExpressiveGroupOption
import cn.toside.music.mobile.ui.components.m3e.PullUpLoadMoreBox
import cn.toside.music.mobile.ui.components.m3e.PullUpLoadMoreFooter
import cn.toside.music.mobile.ui.components.m3e.rememberPullUpLoadMoreState
import cn.toside.music.mobile.ui.components.m3e.XmusicBottomSheet
import cn.toside.music.mobile.ui.theme.SyncDialogSystemBars
import cn.toside.music.mobile.ui.theme.XmusicRadius
import cn.toside.music.mobile.ui.theme.XmusicSpacing
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private enum class CommentTab { HOT, LATEST }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun CommentsSheet(
  track: MusicTrack,
  onDismiss: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val scope = rememberCoroutineScope()

  var activeTab by remember(track.id) { mutableStateOf(CommentTab.HOT) }
  var comments by remember(track.id) { mutableStateOf<List<CommentItem>>(emptyList()) }
  var total by remember(track.id) { mutableIntStateOf(0) }
  var page by remember(track.id) { mutableIntStateOf(1) }
  var maxPage by remember(track.id) { mutableIntStateOf(1) }
  var hasMore by remember(track.id) { mutableStateOf(false) }
  var isLoading by remember(track.id) { mutableStateOf(true) }
  var isLoadingMore by remember(track.id) { mutableStateOf(false) }
  var errorMsg by remember(track.id) { mutableStateOf<String?>(null) }
  var loadMoreError by remember(track.id) { mutableStateOf<String?>(null) }
  var loadJob by remember(track.id) { mutableStateOf<Job?>(null) }
  var requestSeq by remember(track.id) { mutableIntStateOf(0) }

  fun loadPage(tab: CommentTab, targetPage: Int) {
    if (targetPage > 1 && (isLoading || isLoadingMore)) return
    if (targetPage == 1) {
      loadJob?.cancel()
      isLoading = true
      isLoadingMore = false
      errorMsg = null
      loadMoreError = null
    } else {
      isLoadingMore = true
      loadMoreError = null
    }
    val seq = ++requestSeq
    loadJob = scope.launch {
      try {
        val sdk = AppGraph.musicSdkRegistry.get(track.source)
          ?: throw IllegalStateException("Unsupported source")
        val res = if (tab == CommentTab.HOT) {
          sdk.getHotComments(track, page = targetPage, limit = 30)
        } else {
          sdk.getComments(track, page = targetPage, limit = 20)
        }
        if (seq == requestSeq && tab == activeTab) {
          val (merged, addedCount) = if (targetPage == 1) {
            val seen = HashSet<String>(res.comments.size)
            val unique = res.comments.filter { seen.add(it.id) }
            unique to unique.size
          } else {
            val seen = HashSet<String>(comments.size + res.comments.size)
            val combined = ArrayList<CommentItem>(comments.size + res.comments.size)
            for (c in comments) {
              if (seen.add(c.id)) combined.add(c)
            }
            val base = combined.size
            for (c in res.comments) {
              if (seen.add(c.id)) combined.add(c)
            }
            combined to (combined.size - base)
          }
          comments = merged
          total = res.total
          page = targetPage
          maxPage = res.maxPage
          hasMore = targetPage < res.maxPage && res.comments.isNotEmpty() && (targetPage == 1 || addedCount > 0)
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: Exception) {
        if (seq == requestSeq && tab == activeTab) {
          if (targetPage == 1) {
            errorMsg = e.message ?: "Failed to load comments"
          } else {
            loadMoreError = e.message ?: "Failed to load more"
          }
        }
      } finally {
        if (seq == requestSeq && tab == activeTab) {
          isLoading = false
          isLoadingMore = false
        }
      }
    }
  }

  val pullUpState = rememberPullUpLoadMoreState(
    hasMore = hasMore,
    isLoadingMore = isLoadingMore,
    loadMoreError = loadMoreError,
    hasItems = comments.isNotEmpty(),
    enabled = !isLoading,
    onLoadMore = { loadPage(activeTab, page + 1) },
  )

  LaunchedEffect(track.id, activeTab) {
    pullUpState.reset()
    comments = emptyList()
    total = 0
    page = 1
    maxPage = 1
    hasMore = false
    loadMoreError = null
    loadPage(activeTab, 1)
  }

  XmusicBottomSheet(
    onDismissRequest = onDismiss,
  ) { sheetScope ->
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 300.dp, max = 560.dp)
        .semantics { testTagsAsResourceId = true }
        .testTag("comments_sheet")
        .padding(horizontal = XmusicSpacing.md),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = stringResource(R.string.comment_title).replace("{name}", track.name),
            color = scheme.onSurface,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Spacer(Modifier.height(3.dp))
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            SourceTagBadge(track.source)
            Text(
              text = track.singer,
              color = scheme.onSurfaceVariant,
              fontSize = 12.sp,
              fontWeight = FontWeight.Medium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
        IconButton(
          onClick = { sheetScope.dismiss() },
          modifier = Modifier.testTag("comments_close"),
        ) {
          Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = stringResource(R.string.close),
            tint = scheme.onSurfaceVariant,
          )
        }
      }

      Spacer(Modifier.height(XmusicSpacing.xs))

      val countSuffix = if (total > 0) " ($total)" else ""
      ExpressiveButtonGroup(
        options = listOf(
          ExpressiveGroupOption(
            CommentTab.HOT,
            stringResource(R.string.comment_tab_hot).replace("{total}", "").trim() +
              if (activeTab == CommentTab.HOT) countSuffix else "",
            testTag = "comments_tab_hot",
          ),
          ExpressiveGroupOption(
            CommentTab.LATEST,
            stringResource(R.string.comment_tab_new).replace("{total}", "").trim() +
              if (activeTab == CommentTab.LATEST) countSuffix else "",
            testTag = "comments_tab_latest",
          ),
        ),
        selectedId = activeTab,
        onSelect = { activeTab = it },
        modifier = Modifier.fillMaxWidth(),
      )

      Spacer(Modifier.height(XmusicSpacing.sm))

      when {
        isLoading && comments.isEmpty() -> {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .height(220.dp),
            contentAlignment = Alignment.Center,
          ) {
            CircularProgressIndicator(color = scheme.primary)
          }
        }

        errorMsg != null && comments.isEmpty() -> {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .height(220.dp),
            contentAlignment = Alignment.Center,
          ) {
            Column(
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(XmusicSpacing.xs),
            ) {
              val isUnsupported = track.isLocal || AppGraph.musicSdkRegistry.get(track.source) == null
              Text(
                text = if (isUnsupported) {
                  stringResource(R.string.comment_not_support)
                } else {
                  errorMsg.orEmpty().ifBlank { stringResource(R.string.comment_not_support) }
                },
                color = scheme.onSurfaceVariant,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
              )
              ExpressiveButton(
                text = stringResource(R.string.lyric__retry),
                onClick = { loadPage(activeTab, 1) },
                size = ExpressiveButtonSize.Sm,
              )
            }
          }
        }

        comments.isEmpty() -> {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .height(220.dp),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = stringResource(R.string.no_item),
              color = scheme.onSurfaceVariant,
              fontSize = 14.sp,
            )
          }
        }

        else -> {
          PullUpLoadMoreBox(
            state = pullUpState,
            modifier = Modifier
              .fillMaxWidth()
              .weight(1f, fill = false),
          ) {
            LazyColumn(
              modifier = Modifier
                .fillMaxWidth()
                .testTag("comments_list"),
              contentPadding = PaddingValues(bottom = XmusicSpacing.lg),
              verticalArrangement = Arrangement.spacedBy(XmusicSpacing.sm),
            ) {
              itemsIndexed(
                items = comments,
                key = { idx, item -> "${item.id}_$idx" },
              ) { _, item ->
                CommentRowCard(item)
              }

              if (comments.isNotEmpty()) {
                item(key = "pull_load_more_comments") {
                  PullUpLoadMoreFooter(
                    state = pullUpState,
                    onRetry = { loadPage(activeTab, page + 1) },
                    footerTestTag = "comments_pull_load_more_footer",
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

@Composable
private fun CommentRowCard(item: CommentItem) {
  val scheme = MaterialTheme.colorScheme
  var expanded by remember(item.id) { mutableStateOf(false) }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(XmusicRadius.md))
      .background(scheme.surfaceContainer)
      .padding(horizontal = 12.dp, vertical = 10.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Box(
        modifier = Modifier
          .size(32.dp)
          .clip(CircleShape)
          .background(scheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = Icons.Rounded.Person,
          contentDescription = null,
          tint = scheme.onSurfaceVariant,
          modifier = Modifier.size(18.dp),
        )
        if (!item.avatar.isNullOrBlank()) {
          AsyncImage(
            model = item.avatar,
            contentDescription = item.userName,
            contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize(),
          )
        }
      }
      Spacer(Modifier.width(10.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = item.userName.ifBlank { "Anonymous" },
          color = scheme.onSurface,
          fontSize = 13.sp,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        val meta = buildString {
          if (item.timeStr.isNotBlank()) append(item.timeStr)
          if (!item.location.isNullOrBlank()) {
            if (isNotEmpty()) append(" · ")
            append(item.location)
          }
        }
        if (meta.isNotBlank()) {
          Text(
            text = meta,
            color = scheme.onSurfaceVariant,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
      if ((item.likedCount ?: 0) > 0) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
          Icon(
            imageVector = Icons.Rounded.ThumbUp,
            contentDescription = null,
            tint = scheme.onSurfaceVariant,
            modifier = Modifier.size(13.dp),
          )
          Text(
            text = item.likedCount.toString(),
            color = scheme.onSurfaceVariant,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
          )
        }
      }
    }

    if (item.text.isNotBlank()) {
      Spacer(Modifier.height(6.dp))
      val isLong = item.text.length > 140
      Text(
        text = item.text,
        color = scheme.onSurface,
        fontSize = 13.5.sp,
        lineHeight = 19.sp,
        fontWeight = FontWeight.Medium,
        maxLines = if (!isLong || expanded) Int.MAX_VALUE else 4,
        overflow = TextOverflow.Ellipsis,
      )
      if (isLong) {
        Text(
          text = stringResource(if (expanded) R.string.comment_hide_text else R.string.comment_show_text),
          color = scheme.primary,
          fontSize = 12.sp,
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier
            .padding(top = 4.dp)
            .clickable { expanded = !expanded },
        )
      }
    }

    if (item.reply.isNotEmpty()) {
      Spacer(Modifier.height(6.dp))
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(XmusicRadius.xs))
          .background(scheme.surfaceContainerHigh)
          .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        item.reply.take(3).forEach { rep ->
          Text(
            text = "${rep.userName}: ${rep.text}",
            color = scheme.onSurfaceVariant,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}
