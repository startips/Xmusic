package com.startips.xmusic.ui.components.m3e

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.startips.xmusic.R
import com.startips.xmusic.ui.theme.XmusicRadius
import com.startips.xmusic.ui.theme.XmusicSpacing
import com.startips.xmusic.core.util.PowerSaveMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.exp

/**
 * Asymptotic elastic resistance curve for bottom pull-up loading.
 * Starts responsive and smoothly approaches [maxPullPx] without a hard stop.
 */
internal fun computeElasticPullOffset(rawPullPx: Float, maxPullPx: Float): Float {
  if (rawPullPx <= 0f || maxPullPx <= 0f) return 0f
  val factor = maxPullPx * 1.15f
  return maxPullPx * (1f - exp((-rawPullPx / factor).toDouble()).toFloat())
}

@Stable
class PullUpLoadMoreState internal constructor(
  internal val triggerThresholdPx: Float,
  internal val maxPullPx: Float,
  private val scope: CoroutineScope,
  private var onLoadMore: () -> Unit,
  private var onThresholdCrossed: () -> Unit,
  private var reducedMotion: Boolean,
) {
  var rawPullPx by mutableFloatStateOf(0f)
    internal set

  var hasMore by mutableStateOf(false)
    internal set

  var isLoadingMore by mutableStateOf(false)
    internal set

  var loadMoreError by mutableStateOf<String?>(null)
    internal set

  var hasItems by mutableStateOf(false)
    internal set

  var enabled by mutableStateOf(true)
    internal set

  private var settleJob: Job? = null
  private var didCrossThreshold: Boolean = false

  val visualPullPx: Float
    get() = computeElasticPullOffset(rawPullPx, maxPullPx)

  val canPullUp: Boolean
    get() = enabled && !isLoadingMore && (hasMore || loadMoreError != null)

  val isReadyToLoad: Boolean
    get() = canPullUp && visualPullPx >= triggerThresholdPx

  internal fun syncParams(
    hasMore: Boolean,
    isLoadingMore: Boolean,
    loadMoreError: String?,
    hasItems: Boolean,
    enabled: Boolean,
    reducedMotion: Boolean,
    onLoadMore: () -> Unit,
    onThresholdCrossed: () -> Unit,
  ) {
    this.hasMore = hasMore
    this.isLoadingMore = isLoadingMore
    this.loadMoreError = loadMoreError
    this.hasItems = hasItems
    this.enabled = enabled
    this.reducedMotion = reducedMotion
    this.onLoadMore = onLoadMore
    this.onThresholdCrossed = onThresholdCrossed
    if (!canPullUp && rawPullPx > 0f) {
      settleBack()
    }
  }

  fun reset() {
    settleJob?.cancel()
    settleJob = null
    rawPullPx = 0f
    didCrossThreshold = false
  }

  private fun updateThresholdCrossing() {
    val ready = isReadyToLoad
    if (ready && !didCrossThreshold) {
      didCrossThreshold = true
      onThresholdCrossed()
    } else if (!ready) {
      didCrossThreshold = false
    }
  }

  private fun settleBack() {
    settleJob?.cancel()
    val startRaw = rawPullPx
    if (startRaw <= 0f) {
      rawPullPx = 0f
      didCrossThreshold = false
      return
    }
    if (reducedMotion) {
      rawPullPx = 0f
      didCrossThreshold = false
      return
    }
    settleJob = scope.launch {
      try {
        animate(
          initialValue = startRaw,
          targetValue = 0f,
          animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow,
          ),
        ) { value, _ ->
          rawPullPx = value.coerceAtLeast(0f)
        }
      } finally {
        didCrossThreshold = false
      }
    }
  }

  val nestedScrollConnection: NestedScrollConnection = object : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
      if (source != NestedScrollSource.UserInput) return Offset.Zero
      if (rawPullPx <= 0f) return Offset.Zero

      settleJob?.cancel()
      settleJob = null

      if (available.y > 0f) {
        val release = available.y.coerceAtMost(rawPullPx)
        rawPullPx = (rawPullPx - release).coerceAtLeast(0f)
        updateThresholdCrossing()
        return Offset(0f, release)
      }

      if (available.y < 0f && canPullUp) {
        rawPullPx += -available.y
        updateThresholdCrossing()
        return Offset(0f, available.y)
      }

      return Offset.Zero
    }

    override fun onPostScroll(
      consumed: Offset,
      available: Offset,
      source: NestedScrollSource,
    ): Offset {
      if (source != NestedScrollSource.UserInput) return Offset.Zero
      if (available.y < 0f && canPullUp) {
        settleJob?.cancel()
        settleJob = null
        rawPullPx += -available.y
        updateThresholdCrossing()
        return Offset(0f, available.y)
      }
      return Offset.Zero
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
      if (rawPullPx > 0f) {
        val shouldTrigger = isReadyToLoad
        didCrossThreshold = false
        settleBack()
        if (shouldTrigger) {
          onLoadMore()
        }
        return Velocity(0f, available.y)
      }
      return Velocity.Zero
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
      if (rawPullPx > 0f) {
        didCrossThreshold = false
        settleBack()
        return Velocity(0f, available.y)
      }
      return Velocity.Zero
    }
  }
}

@Composable
fun rememberPullUpLoadMoreState(
  hasMore: Boolean,
  isLoadingMore: Boolean,
  loadMoreError: String?,
  hasItems: Boolean,
  enabled: Boolean = true,
  triggerThreshold: Dp = 48.dp,
  maxPull: Dp = 84.dp,
  onLoadMore: () -> Unit,
): PullUpLoadMoreState {
  val density = LocalDensity.current
  val scope = rememberCoroutineScope()
  val haptic = LocalHapticFeedback.current
  val context = LocalContext.current
  val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode()
  val triggerPx = with(density) { triggerThreshold.toPx() }
  val maxPullPx = with(density) { maxPull.toPx() }
  val onThresholdCrossed = remember(haptic) {
    { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
  }

  val state = remember(triggerPx, maxPullPx, scope) {
    PullUpLoadMoreState(
      triggerThresholdPx = triggerPx,
      maxPullPx = maxPullPx,
      scope = scope,
      onLoadMore = onLoadMore,
      onThresholdCrossed = onThresholdCrossed,
      reducedMotion = reducedMotion,
    ).apply {
      syncParams(
        hasMore = hasMore,
        isLoadingMore = isLoadingMore,
        loadMoreError = loadMoreError,
        hasItems = hasItems,
        enabled = enabled,
        reducedMotion = reducedMotion,
        onLoadMore = onLoadMore,
        onThresholdCrossed = onThresholdCrossed,
      )
    }
  }

  SideEffect {
    state.syncParams(
      hasMore = hasMore,
      isLoadingMore = isLoadingMore,
      loadMoreError = loadMoreError,
      hasItems = hasItems,
      enabled = enabled,
      reducedMotion = reducedMotion,
      onLoadMore = onLoadMore,
      onThresholdCrossed = onThresholdCrossed,
    )
  }

  return state
}

@Composable
fun PullUpLoadMoreBox(
  state: PullUpLoadMoreState,
  modifier: Modifier = Modifier,
  content: @Composable BoxScope.() -> Unit,
) {
  Box(
    modifier = modifier
      .clipToBounds()
      .nestedScroll(state.nestedScrollConnection),
  ) {
    Box(
      modifier = Modifier.graphicsLayer {
        translationY = -state.visualPullPx
      },
      content = content,
    )
  }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun PullUpLoadMoreFooter(
  state: PullUpLoadMoreState,
  onRetry: () -> Unit,
  modifier: Modifier = Modifier,
  footerTestTag: String = "pull_load_more_footer",
) {
  val scheme = MaterialTheme.colorScheme
  Box(
    modifier = modifier
      .fillMaxWidth()
      .padding(vertical = XmusicSpacing.sm)
      .semantics { testTagsAsResourceId = true }
      .testTag(footerTestTag),
    contentAlignment = Alignment.Center,
  ) {
    when {
      state.isLoadingMore -> {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.Center,
        ) {
          XmusicLoadingIndicator(
            size = 20.dp,
            contained = false,
          )
          Spacer(Modifier.width(8.dp))
          Text(
            text = stringResource(R.string.pull_load_more_loading),
            color = scheme.onSurfaceVariant,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
          )
        }
      }

      state.loadMoreError != null -> {
        Row(
          modifier = Modifier
            .clip(RoundedCornerShape(XmusicRadius.full))
            .background(scheme.errorContainer.copy(alpha = 0.72f))
            .clickable(onClick = onRetry)
            .padding(horizontal = 14.dp, vertical = 7.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.Refresh,
            contentDescription = null,
            tint = scheme.onErrorContainer,
            modifier = Modifier.size(16.dp),
          )
          Spacer(Modifier.width(6.dp))
          Text(
            text = stringResource(R.string.pull_load_more_failed),
            color = scheme.onErrorContainer,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
          )
        }
      }

      state.hasMore -> {
        val isReady = state.isReadyToLoad
        val arrowRotation by animateFloatAsState(
          targetValue = if (isReady) 180f else 0f,
          label = "pullUpArrowRotation",
        )
        val containerColor by animateColorAsState(
          targetValue = if (isReady) scheme.primaryContainer.copy(alpha = 0.88f) else Color.Transparent,
          label = "pullUpContainerColor",
        )
        val contentColor by animateColorAsState(
          targetValue = if (isReady) scheme.onPrimaryContainer else scheme.onSurfaceVariant.copy(alpha = 0.78f),
          label = "pullUpContentColor",
        )
        Row(
          modifier = Modifier
            .clip(RoundedCornerShape(XmusicRadius.full))
            .background(containerColor)
            .padding(horizontal = 14.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.ArrowUpward,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier
              .size(16.dp)
              .graphicsLayer { rotationZ = arrowRotation },
          )
          Spacer(Modifier.width(6.dp))
          Text(
            text = stringResource(if (isReady) R.string.pull_load_more_release else R.string.pull_load_more_idle),
            color = contentColor,
            fontSize = 13.sp,
            fontWeight = if (isReady) FontWeight.SemiBold else FontWeight.Medium,
          )
        }
      }

      state.hasItems -> {
        Text(
          text = stringResource(R.string.pull_load_more_no_more),
          color = scheme.onSurfaceVariant.copy(alpha = 0.55f),
          fontSize = 12.sp,
        )
      }
    }
  }
}
