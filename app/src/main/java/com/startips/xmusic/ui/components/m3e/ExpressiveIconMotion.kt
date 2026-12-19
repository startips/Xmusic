package com.startips.xmusic.ui.components.m3e

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.startips.xmusic.core.util.PowerSaveMonitor
import com.startips.xmusic.ui.theme.XmusicMotion
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Semantic Material 3 Expressive icon micro-animations triggered on user click.
 * All transforms run purely on GPU [graphicsLayer] properties (zero relayout, zero GC).
 */
enum class ExpressiveIconMotion {
  None,
  SpinGear,
  SpinFull,
  TwistClose,
  TwistAdd,
  NudgeRight,
  NudgeLeft,
  NudgeDown,
  FlipVertical,
  Wiggle,
  Shake,
  Pop,
}

@Composable
fun rememberIconMotionModifier(
  motion: ExpressiveIconMotion,
  triggerKey: Int,
): Modifier {
  if (motion == ExpressiveIconMotion.None) return Modifier
  val context = LocalContext.current
  val reducedMotion = PowerSaveMonitor.isPowerSaveMode(context)
  if (reducedMotion) return Modifier

  val density = LocalDensity.current
  val rotation = remember(motion) { Animatable(0f) }
  val scale = remember(motion) { Animatable(1f) }
  val tx = remember(motion) { Animatable(0f) }
  val ty = remember(motion) { Animatable(0f) }

  LaunchedEffect(triggerKey, motion) {
    if (triggerKey <= 0) return@LaunchedEffect
    when (motion) {
      ExpressiveIconMotion.None -> Unit
      ExpressiveIconMotion.SpinGear -> {
        val target = rotation.value + 120f
        rotation.animateTo(
          targetValue = target,
          animationSpec = spring(dampingRatio = 0.45f, stiffness = 340f),
        )
      }
      ExpressiveIconMotion.SpinFull -> {
        val target = rotation.value + 360f
        rotation.animateTo(
          targetValue = target,
          animationSpec = spring(dampingRatio = 0.62f, stiffness = 240f),
        )
      }
      ExpressiveIconMotion.TwistClose -> {
        launch {
          rotation.animateTo(
            targetValue = rotation.value + 90f,
            animationSpec = spring(dampingRatio = 0.58f, stiffness = 360f),
          )
        }
        scale.snapTo(0.86f)
        scale.animateTo(1f, animationSpec = XmusicMotion.expressiveBounce())
      }
      ExpressiveIconMotion.TwistAdd -> {
        val target = rotation.value + 90f
        rotation.animateTo(
          targetValue = target,
          animationSpec = spring(dampingRatio = 0.50f, stiffness = 310f),
        )
      }
      ExpressiveIconMotion.NudgeRight -> {
        val px = with(density) { 5.dp.toPx() }
        tx.animateTo(px, animationSpec = tween(durationMillis = 85, easing = FastOutSlowInEasing))
        tx.animateTo(0f, animationSpec = XmusicMotion.expressiveBounce())
      }
      ExpressiveIconMotion.NudgeLeft -> {
        val px = with(density) { -5.dp.toPx() }
        tx.animateTo(px, animationSpec = tween(durationMillis = 85, easing = FastOutSlowInEasing))
        tx.animateTo(0f, animationSpec = XmusicMotion.expressiveBounce())
      }
      ExpressiveIconMotion.NudgeDown -> {
        val px = with(density) { 4.dp.toPx() }
        ty.animateTo(px, animationSpec = tween(durationMillis = 85, easing = FastOutSlowInEasing))
        ty.animateTo(0f, animationSpec = XmusicMotion.expressiveBounce())
      }
      ExpressiveIconMotion.FlipVertical -> {
        val target = rotation.value + 180f
        rotation.animateTo(
          targetValue = target,
          animationSpec = XmusicMotion.expressiveBounce(),
        )
      }
      ExpressiveIconMotion.Wiggle -> {
        rotation.animateTo(
          targetValue = 0f,
          animationSpec = keyframes {
            durationMillis = 340
            0f at 0
            -14f at 75
            12f at 165
            -5f at 255
            0f at 340
          },
        )
      }
      ExpressiveIconMotion.Shake -> {
        val p1 = with(density) { 3.5.dp.toPx() }
        val p2 = with(density) { 2.dp.toPx() }
        tx.animateTo(
          targetValue = 0f,
          animationSpec = keyframes {
            durationMillis = 260
            0f at 0
            -p1 at 55
            p1 at 125
            -p2 at 195
            0f at 260
          },
        )
      }
      ExpressiveIconMotion.Pop -> {
        scale.animateTo(1.22f, animationSpec = tween(durationMillis = 85, easing = FastOutSlowInEasing))
        scale.animateTo(1f, animationSpec = spring(dampingRatio = 0.38f, stiffness = 420f))
      }
    }
  }

  return Modifier.graphicsLayer {
    rotationZ = rotation.value
    scaleX = scale.value
    scaleY = scale.value
    translationX = tx.value
    translationY = ty.value
  }
}

private val FAVORITE_BURST_COS = FloatArray(6) { i ->
  cos((i * 60.0 - 90.0) * PI / 180.0).toFloat()
}
private val FAVORITE_BURST_SIN = FloatArray(6) { i ->
  sin((i * 60.0 - 90.0) * PI / 180.0).toFloat()
}

/**
 * Heart favorite icon with spring heartbeat + 6-spark radial burst on false -> true transition.
 * Never bursts on initial composition and degrades cleanly under reduced motion.
 */
@Composable
fun AnimatedFavoriteIcon(
  isFavorite: Boolean,
  tint: Color,
  modifier: Modifier = Modifier,
  iconSize: Dp = 18.dp,
  burstColor: Color = tint,
  contentDescription: String? = null,
) {
  val context = LocalContext.current
  val reducedMotion = PowerSaveMonitor.isPowerSaveMode(context)
  var prevFavorite by remember { mutableStateOf(isFavorite) }
  val heartScale = remember { Animatable(1f) }
  val burstProgress = remember { Animatable(0f) }

  LaunchedEffect(isFavorite, reducedMotion) {
    val wasFavorite = prevFavorite
    prevFavorite = isFavorite
    if (reducedMotion || wasFavorite == isFavorite) return@LaunchedEffect

    if (isFavorite) {
      launch {
        burstProgress.snapTo(0.01f)
        burstProgress.animateTo(
          targetValue = 1f,
          animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
        )
        burstProgress.snapTo(0f)
      }
      heartScale.snapTo(0.72f)
      heartScale.animateTo(
        targetValue = 1f,
        animationSpec = spring(dampingRatio = 0.36f, stiffness = 460f),
      )
    } else {
      heartScale.snapTo(0.84f)
      heartScale.animateTo(
        targetValue = 1f,
        animationSpec = XmusicMotion.spatialFast(),
      )
    }
  }

  val burst = burstProgress.value
  Box(
    modifier = modifier.size(iconSize * 1.45f),
    contentAlignment = Alignment.Center,
  ) {
    if (burst > 0f && burst < 1f) {
      Canvas(modifier = Modifier.matchParentSize()) {
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        val maxR = size.minDimension * 0.48f
        val radius = maxR * (0.45f + 0.55f * burst)
        val dotRadius = (size.minDimension * 0.085f) * (1f - burst * 0.72f)
        val alpha = ((1f - burst) * 0.92f).coerceIn(0f, 1f)
        val drawColor = burstColor.copy(alpha = alpha)
        for (i in 0 until 6) {
          drawCircle(
            color = drawColor,
            radius = dotRadius,
            center = Offset(
              x = cx + FAVORITE_BURST_COS[i] * radius,
              y = cy + FAVORITE_BURST_SIN[i] * radius,
            ),
          )
        }
      }
    }
    Icon(
      imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
      contentDescription = contentDescription,
      tint = tint,
      modifier = Modifier
        .size(iconSize)
        .graphicsLayer {
          scaleX = heartScale.value
          scaleY = heartScale.value
        },
    )
  }
}

/**
 * Pure Canvas Material-Rounded Play <-> Pause continuous path-morphing icon.
 * Pre-allocates [Path] via remember for zero per-frame GC.
 */
@Composable
fun AnimatedPlayPauseIcon(
  isPlaying: Boolean,
  tint: Color,
  modifier: Modifier = Modifier,
  iconSize: Dp = 24.dp,
) {
  val context = LocalContext.current
  val reducedMotion = PowerSaveMonitor.isPowerSaveMode(context)
  val progress by animateFloatAsState(
    targetValue = if (isPlaying) 1f else 0f,
    animationSpec = if (reducedMotion) tween(0) else XmusicMotion.spatialFast(),
    label = "playPauseMorph",
  )
  val leftPath = remember { Path() }
  val rightPath = remember { Path() }

  Canvas(modifier = modifier.size(iconSize)) {
    val w = size.width
    val h = size.height
    val t = progress.coerceIn(0f, 1f)
    val strokeW = (size.minDimension * 0.095f).coerceAtLeast(1.5f)
    val strokeStyle = Stroke(width = strokeW, join = StrokeJoin.Round, cap = StrokeCap.Round)

    fun lerpF(a: Float, b: Float): Float = a + (b - a) * t

    // Left half: left trapezoid of Play triangle -> left Pause bar
    val lTlX = lerpF(0.28f, 0.24f) * w
    val lTlY = lerpF(0.20f, 0.21f) * h
    val lTrX = lerpF(0.55f, 0.42f) * w
    val lTrY = lerpF(0.35f, 0.21f) * h
    val lBrX = lerpF(0.55f, 0.42f) * w
    val lBrY = lerpF(0.65f, 0.79f) * h
    val lBlX = lerpF(0.28f, 0.24f) * w
    val lBlY = lerpF(0.80f, 0.79f) * h

    leftPath.reset()
    leftPath.moveTo(lTlX, lTlY)
    leftPath.lineTo(lTrX, lTrY)
    leftPath.lineTo(lBrX, lBrY)
    leftPath.lineTo(lBlX, lBlY)
    leftPath.close()

    // Right half: right tip of Play triangle -> right Pause bar
    val rTlX = lerpF(0.54f, 0.58f) * w
    val rTlY = lerpF(0.345f, 0.21f) * h
    val rTrX = lerpF(0.81f, 0.76f) * w
    val rTrY = lerpF(0.50f, 0.21f) * h
    val rBrX = lerpF(0.81f, 0.76f) * w
    val rBrY = lerpF(0.50f, 0.79f) * h
    val rBlX = lerpF(0.54f, 0.58f) * w
    val rBlY = lerpF(0.655f, 0.79f) * h

    rightPath.reset()
    rightPath.moveTo(rTlX, rTlY)
    rightPath.lineTo(rTrX, rTrY)
    rightPath.lineTo(rBrX, rBrY)
    rightPath.lineTo(rBlX, rBlY)
    rightPath.close()

    drawPath(path = leftPath, color = tint, style = Fill)
    drawPath(path = leftPath, color = tint, style = strokeStyle)
    drawPath(path = rightPath, color = tint, style = Fill)
    drawPath(path = rightPath, color = tint, style = strokeStyle)
  }
}
