package com.startips.xmusic.ui.components.player

import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.startips.xmusic.ui.theme.LocalCarMode
import com.startips.xmusic.ui.theme.LocalXmusicHaptics
import com.startips.xmusic.core.util.HapticType
import com.startips.xmusic.core.util.PowerSaveMonitor
import com.startips.xmusic.ui.theme.XmusicMotion
import com.startips.xmusic.ui.view.WavyProgressView

@Composable
private fun rememberTrackColor(target: Color): State<Color> {
  val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode()
  return animateColorAsState(
    targetValue = target,
    animationSpec = tween(durationMillis = if (reducedMotion) 0 else XmusicMotion.TRACK_COLOR_MS),
    label = "progressTrackColor",
  )
}

@Composable
fun WavyProgressBar(
  progress: Float,
  buffered: Float,
  playing: Boolean,
  onSeekFraction: (Float) -> Unit,
  modifier: Modifier = Modifier,
  onScrubbingFraction: ((Float?) -> Unit)? = null,
  visualizerMode: String = "off",
  coverPaletteColors: List<Int>? = null,
  trackKey: Any? = null,
) {
  val scheme = MaterialTheme.colorScheme
  val carMode = LocalCarMode.current
  val activeColor = rememberTrackColor(scheme.primary)
  val trackArgb = scheme.onSurface.copy(alpha = 0.16f).toArgb()
  val resolvedSecondary = coverPaletteColors?.getOrNull(1)?.let { lerp(scheme.primary, Color(it), 0.78f) }
    ?: scheme.secondary
  val resolvedTertiary = coverPaletteColors?.getOrNull(2)?.let { lerp(scheme.primary, Color(it), 0.78f) }
    ?: scheme.tertiary
  val secondaryColor = rememberTrackColor(resolvedSecondary)
  val tertiaryColor = rememberTrackColor(resolvedTertiary)
  val isFusedSpectrum = visualizerMode == "bars" || visualizerMode == "ribbon"

  var widthPx by remember { mutableIntStateOf(1) }
  var isDragging by remember(trackKey) { mutableStateOf(false) }
  var dragFraction by remember(trackKey) { mutableFloatStateOf(0f) }
  val latestOnSeek by rememberUpdatedState(onSeekFraction)
  val latestOnScrubbing by rememberUpdatedState(onScrubbingFraction)
  val latestHaptics by rememberUpdatedState(LocalXmusicHaptics.current)

  LaunchedEffect(trackKey) {
    isDragging = false
    latestOnScrubbing?.invoke(null)
  }

  val displayProgress = (if (isDragging) dragFraction else progress).coerceIn(0f, 1f)
  val safeBuffered = buffered.coerceIn(0f, 1f)

  Box(
    modifier = modifier
      .height(
        when {
          carMode && isFusedSpectrum -> 50.dp
          carMode -> 44.dp
          isFusedSpectrum -> 42.dp
          else -> 32.dp
        },
      )
      .testTag("play_detail_progress_bar")
      .onSizeChanged { widthPx = it.width.coerceAtLeast(1) }
      .pointerInput(trackKey) {
        detectTapGestures { offset ->
          val f = (offset.x / widthPx.toFloat()).coerceIn(0f, 1f)
          latestHaptics.perform(HapticType.LIGHT)
          latestOnSeek(f)
        }
      }
      .pointerInput(trackKey) {
        var lastHapticStep = -1
        var lastHapticTimeMs = 0L
        try {
          detectHorizontalDragGestures(
            onDragStart = { offset ->
              isDragging = true
              dragFraction = (offset.x / widthPx.toFloat()).coerceIn(0f, 1f)
              lastHapticStep = (dragFraction * 50f).toInt().coerceIn(0, 50)
              lastHapticTimeMs = SystemClock.uptimeMillis()
              latestHaptics.perform(HapticType.LIGHT)
              latestOnScrubbing?.invoke(dragFraction)
            },
            onHorizontalDrag = { change, _ ->
              change.consume()
              dragFraction = (change.position.x / widthPx.toFloat()).coerceIn(0f, 1f)
              val newStep = (dragFraction * 50f).toInt().coerceIn(0, 50)
              val now = SystemClock.uptimeMillis()
              if ((newStep == 0 || newStep == 50) && newStep != lastHapticStep) {
                latestHaptics.perform(HapticType.LIGHT)
                lastHapticStep = newStep
                lastHapticTimeMs = now
              } else if (newStep != lastHapticStep && (now - lastHapticTimeMs) >= 28L) {
                latestHaptics.perform(HapticType.SCRUB_TICK)
                lastHapticStep = newStep
                lastHapticTimeMs = now
              }
              latestOnScrubbing?.invoke(dragFraction)
            },
            onDragEnd = {
              val finalFraction = dragFraction
              isDragging = false
              lastHapticStep = -1
              latestHaptics.perform(HapticType.LIGHT)
              latestOnScrubbing?.invoke(null)
              latestOnSeek(finalFraction)
            },
            onDragCancel = {
              isDragging = false
              lastHapticStep = -1
              latestOnScrubbing?.invoke(null)
            },
          )
        } finally {
          if (isDragging) {
            isDragging = false
            latestOnScrubbing?.invoke(null)
          }
        }
      },
  ) {
    AndroidView(
      factory = { context ->
        WavyProgressView(context).apply {
          setAmplitude(2.3f)
          setWavelength(34f)
          setWaveSpeed(1.8f)
          setStrokeWidthDp(3.4f)
          setInactiveStrokeWidthDp(3f)
          setShowThumb(true)
          setThumbGapDp(5.5f)
          setThumbWidthDp(4.5f)
          setThumbHeightDp(17f)
        }
      },
      update = { view ->
        view.setProgress(displayProgress)
        view.setBuffered(safeBuffered)
        view.setPlaying(playing)
        view.setDragging(isDragging)
        view.setActiveColor(activeColor.value.toArgb())
        view.setBufferedColor(activeColor.value.copy(alpha = 0.28f).toArgb())
        view.setTrackColor(trackArgb)
        view.setSecondaryColor(secondaryColor.value.toArgb())
        view.setTertiaryColor(tertiaryColor.value.toArgb())
        view.setVisualizerMode(visualizerMode)
      },
      modifier = Modifier.fillMaxSize(),
    )
  }
}

/**
 * Compact, display-only progress bar for FloatingPlayerBar that stays visually synced
 * with PlayDetail's visualizerMode ("off"/"ambient" wavy, "bars" spectrum bars, "ribbon" dots).
 */
@Composable
fun MiniWavyProgressBar(
  progress: Float,
  buffered: Float,
  playing: Boolean,
  modifier: Modifier = Modifier,
  visualizerMode: String = "off",
  coverPaletteColors: List<Int>? = null,
) {
  val scheme = MaterialTheme.colorScheme
  val carMode = LocalCarMode.current
  val activeColor = rememberTrackColor(scheme.primary)
  val trackArgb = scheme.onSurface.copy(alpha = 0.14f).toArgb()
  val resolvedSecondary = coverPaletteColors?.getOrNull(1)?.let { lerp(scheme.primary, Color(it), 0.78f) }
    ?: scheme.secondary
  val resolvedTertiary = coverPaletteColors?.getOrNull(2)?.let { lerp(scheme.primary, Color(it), 0.78f) }
    ?: scheme.tertiary
  val secondaryColor = rememberTrackColor(resolvedSecondary)
  val tertiaryColor = rememberTrackColor(resolvedTertiary)
  val effectiveMode = if (visualizerMode == "bars" || visualizerMode == "ribbon") visualizerMode else "off"
  val safeProgress = progress.coerceIn(0f, 1f)
  val safeBuffered = buffered.coerceIn(0f, 1f)

  Box(
    modifier = modifier
      .height(if (effectiveMode == "off") 10.dp else 14.dp)
      .testTag("player_bar_progress"),
  ) {
    AndroidView(
      factory = { context ->
        WavyProgressView(context).apply {
          setAmplitude(1.15f)
          setWavelength(24f)
          setWaveSpeed(1.8f)
          setStrokeWidthDp(2.4f)
          setInactiveStrokeWidthDp(2.2f)
          setShowThumb(false)
        }
      },
      update = { view ->
        view.setProgress(safeProgress)
        view.setBuffered(safeBuffered)
        view.setPlaying(playing)
        view.setDragging(false)
        view.setActiveColor(activeColor.value.toArgb())
        view.setBufferedColor(activeColor.value.copy(alpha = 0.28f).toArgb())
        view.setTrackColor(trackArgb)
        view.setSecondaryColor(secondaryColor.value.toArgb())
        view.setTertiaryColor(tertiaryColor.value.toArgb())
        view.setVisualizerMode(effectiveMode)
      },
      modifier = Modifier.fillMaxSize(),
    )
  }
}
