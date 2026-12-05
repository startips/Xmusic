package cn.toside.music.mobile.ui.components.player

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import cn.toside.music.mobile.view.WavyProgressView

@Composable
fun WavyProgressBar(
  progress: Float,
  buffered: Float,
  playing: Boolean,
  onSeekFraction: (Float) -> Unit,
  modifier: Modifier = Modifier,
  visualizerMode: String = "off",
) {
  val scheme = MaterialTheme.colorScheme
  val activeArgb = scheme.primary.toArgb()
  val bufferedArgb = scheme.primary.copy(alpha = 0.28f).toArgb()
  val trackArgb = scheme.onSurface.copy(alpha = 0.16f).toArgb()
  val secondaryArgb = scheme.secondary.toArgb()
  val tertiaryArgb = scheme.tertiary.toArgb()

  var widthPx by remember { mutableIntStateOf(1) }
  var isDragging by remember { mutableStateOf(false) }
  var dragFraction by remember { mutableFloatStateOf(0f) }

  val displayProgress = (if (isDragging) dragFraction else progress).coerceIn(0f, 1f)
  val safeBuffered = buffered.coerceIn(0f, 1f)

  Box(
    modifier = modifier
      .height(34.dp)
      .onSizeChanged { widthPx = it.width.coerceAtLeast(1) }
      .pointerInput(Unit) {
        detectTapGestures { offset ->
          val f = (offset.x / widthPx.toFloat()).coerceIn(0f, 1f)
          onSeekFraction(f)
        }
      }
      .pointerInput(Unit) {
        detectHorizontalDragGestures(
          onDragStart = { offset ->
            isDragging = true
            dragFraction = (offset.x / widthPx.toFloat()).coerceIn(0f, 1f)
          },
          onHorizontalDrag = { change, _ ->
            change.consume()
            dragFraction = (change.position.x / widthPx.toFloat()).coerceIn(0f, 1f)
          },
          onDragEnd = {
            val finalFraction = dragFraction
            isDragging = false
            onSeekFraction(finalFraction)
          },
          onDragCancel = {
            isDragging = false
          },
        )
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
        view.setActiveColor(activeArgb)
        view.setBufferedColor(bufferedArgb)
        view.setTrackColor(trackArgb)
        view.setSecondaryColor(secondaryArgb)
        view.setTertiaryColor(tertiaryArgb)
        view.setVisualizerMode(visualizerMode)
      },
      modifier = Modifier.fillMaxSize(),
    )
  }
}
