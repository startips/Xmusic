package com.startips.xmusic.ui.screen.detail

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import coil3.compose.AsyncImage
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import coil3.request.crossfade
import coil3.request.ImageRequest
import coil3.memory.MemoryCache
import androidx.compose.runtime.DisposableEffect
import android.content.Context

private const val MORPH_SETTLED = 0.999f

internal fun morphRamp(progress: Float, start: Float, end: Float): Float {
  val t = ((progress - start) / (end - start)).coerceIn(0f, 1f)
  return t * t * (3f - 2f * t)
}

private const val HANDOFF_PROGRESS = 0.08f
private const val TRAVEL_DEAD_ZONE = 0.10f

/**
 * Travel of the container and cover. It eases into the mini player slightly before [progress]
 * reaches `0`, so the cross-fade between both happens while they overlap exactly.
 */
internal fun morphTravel(progress: Float): Float {
  val p = progress.coerceIn(0f, 1f)
  val a = TRAVEL_DEAD_ZONE
  val raw = if (p < 2f * a) p * p / (4f * a) else p - a
  return raw / (1f - a)
}

/** Resting place of the big cover inside the player page. */
internal data class ArtworkTarget(
  val bounds: Rect,
  val cornerRadius: Dp,
  val feathered: Boolean,
)

/**
 * Drives the container transform between the mini player bar (`0`) and the full player page (`1`).
 * Everything derived from [progress] is read in the layout/draw phase.
 */
@Stable
class PlayerMorphState internal constructor(initiallyOpen: Boolean) {
  internal val progress = Animatable(if (initiallyOpen) 1f else 0f, visibilityThreshold = 0.0005f)
  internal var rootCoords: LayoutCoordinates? = null
  internal var barCoords: LayoutCoordinates? = null
  internal var coverCoords: LayoutCoordinates? = null
  internal var releaseVelocity = 0f
  internal var barBounds by mutableStateOf(Rect.Zero)
  internal var coverBounds by mutableStateOf(Rect.Zero)
  internal var heroReady by mutableStateOf(false)
  internal var reducedMotion by mutableStateOf(false)

  /** Whether the player page needs to exist at all. */
  val isPresent: Boolean by derivedStateOf { progress.value > 0f || progress.targetValue > 0f }

  internal val fraction: Float get() = progress.value.coerceIn(0f, 1f)
  internal val isFlying: Boolean get() = !reducedMotion && progress.value < MORPH_SETTLED

  /** The flying cover stands in for the page's own cover until the page has settled. */
  internal val isCoverInFlight: Boolean get() = heroReady && isFlying && !coverBounds.isEmpty

  /** The mini cover hides once the flying cover has fully taken over its spot. */
  fun miniCoverAlpha(): Float = if (isCoverInFlight && progress.value > HANDOFF_PROGRESS) 0f else 1f

  private fun captureMiniPlayer() {
    val root = rootCoords?.takeIf { it.isAttached } ?: return
    barCoords?.takeIf { it.isAttached }?.let { barBounds = root.localBoundingBoxOf(it, clipBounds = false) }
    coverCoords?.takeIf { it.isAttached }?.let { coverBounds = root.localBoundingBoxOf(it, clipBounds = false) }
  }

  internal suspend fun animate(open: Boolean) {
    captureMiniPlayer()
    if (open) {
      if (progress.value == 0f) {
        // Let the page compose, measure and decode behind the bar before any motion starts.
        repeat(3) { withFrameNanos {} }
      }
      progress.animateTo(1f, if (reducedMotion) tween(150) else spring(dampingRatio = 0.90f, stiffness = 290f))
    } else {
      val velocity = releaseVelocity
      releaseVelocity = 0f
      progress.animateTo(
        targetValue = 0f,
        animationSpec = if (reducedMotion) tween(120) else spring(dampingRatio = 1f, stiffness = 340f),
        initialVelocity = velocity,
      )
    }
  }
}

@Composable
fun rememberPlayerMorphState(initiallyOpen: Boolean, reducedMotion: Boolean): PlayerMorphState {
  val state = remember { PlayerMorphState(initiallyOpen) }
  state.reducedMotion = reducedMotion
  return state
}

private class RoundRectShape(private val rect: Rect, private val radius: Float) : Shape {
  override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
    Outline.Rounded(RoundRect(rect, CornerRadius(radius, radius)))
}

private fun pageScale(dragPx: Float, shapeRangePx: Float): Float =
  1f - 0.055f * (dragPx / shapeRangePx).coerceIn(0f, 1f)

/** Maps home-root coordinates into the dragged and scaled player page. */
private fun toPage(rect: Rect, pageSize: Size, dragPx: Float, scale: Float): Rect {
  val cx = pageSize.width / 2f
  val cy = pageSize.height / 2f
  return Rect(
    left = (rect.left - cx) / scale + cx,
    top = (rect.top - cy - dragPx) / scale + cy,
    right = (rect.right - cx) / scale + cx,
    bottom = (rect.bottom - cy - dragPx) / scale + cy,
  )
}

/** Grows the page out of the mini player bar and applies the pull-to-dismiss drag. */
internal fun Modifier.playerPageMorph(
  morph: PlayerMorphState,
  dragPx: () -> Float,
  shapeRangePx: Float,
): Modifier = graphicsLayer {
  val drag = dragPx()
  val p = morph.fraction
  val s = pageScale(drag, shapeRangePx)
  translationY = drag
  scaleX = s
  scaleY = s
  if (morph.reducedMotion) {
    alpha = p
    return@graphicsLayer
  }
  if (p >= MORPH_SETTLED && drag <= 0.5f) return@graphicsLayer
  alpha = morphRamp(p, 0f, HANDOFF_PROGRESS)
  val full = Rect(Offset.Zero, size)
  val bar = if (morph.barBounds.isEmpty) {
    Rect(0f, size.height * 0.8f, size.width, size.height)
  } else {
    toPage(morph.barBounds, size, drag, s)
  }
  val dragRadius = 28.dp.toPx() * (drag / shapeRangePx).coerceIn(0f, 1f)
  val t = morphTravel(p)
  clip = true
  shape = RoundRectShape(
    rect = lerp(bar, full, t),
    radius = lerp(22.dp.toPx(), max(dragRadius, 30.dp.toPx() * (1f - t)), t),
  )
}

/** Fades page controls in once the container has opened far enough to hold them. */
internal fun Modifier.playerPageChrome(morph: PlayerMorphState): Modifier = graphicsLayer {
  if (morph.isFlying) {
    alpha = morphRamp(morph.fraction, 0.55f, 0.95f)
    compositingStrategy = CompositingStrategy.ModulateAlpha
  }
}

private val FEATHER_STOPS = floatArrayOf(
  0.00f, 0.02f, 0.045f, 0.07f, 0.095f, 0.12f, 0.145f, 0.175f, 0.20f,
  0.84f, 0.86f, 0.885f, 0.905f, 0.925f, 0.945f, 0.965f, 0.985f, 1.00f,
)
private val FEATHER_ALPHAS = floatArrayOf(
  0f, 0f, 0.024f, 0.094f, 0.243f, 0.463f, 0.706f, 0.902f, 1f,
  1f, 0.902f, 0.706f, 0.463f, 0.243f, 0.094f, 0.024f, 0f, 0f,
)

/** Smoothstep feathering of the cover's top and bottom edge; [strength] `0` leaves it untouched. */
internal fun coverFeatherBrush(strength: Float): Brush = Brush.verticalGradient(
  *Array(FEATHER_STOPS.size) { i ->
    FEATHER_STOPS[i] to Color.Black.copy(alpha = lerp(1f, FEATHER_ALPHAS[i], strength))
  },
)

/** Full-size cover request that shows an already cached thumbnail while the original decodes. */
internal fun detailCoverRequest(context: Context, imgUrl: String, crossfadeMs: Int): ImageRequest =
  ImageRequest.Builder(context)
    .data(imgUrl)
    .placeholderMemoryCacheKey(MemoryCache.Key(imgUrl))
    .crossfade(crossfadeMs)
    .build()

/**
 * The cover in flight between the mini player and its resting place. It is laid out at the resting
 * bounds and only transformed, so the last frame matches the real cover that takes over.
 */
@Composable
internal fun BoxScope.FlyingCover(
  morph: PlayerMorphState,
  target: ArtworkTarget,
  imgUrl: String,
  dragPx: () -> Float,
  shapeRangePx: Float,
  pageSize: Size,
  restScale: Float,
  imageRestScale: Float,
) {
  val context = LocalContext.current
  val density = LocalDensity.current
  val to = target.bounds
  val coverSidePx = max(to.width, to.height)
  val visibleSide = min(to.width, to.height)
  val request = remember(imgUrl, coverSidePx) { detailCoverRequest(context, imgUrl, crossfadeMs = 0) }
  val coverSide = with(density) { coverSidePx.toDp() }

  DisposableEffect(morph) { onDispose { morph.heroReady = false } }

  Box(
    contentAlignment = Alignment.Center,
    modifier = Modifier
      .align(Alignment.TopStart)
      .layout { measurable, _ ->
        val placeable = measurable.measure(Constraints.fixed(to.width.roundToInt(), to.height.roundToInt()))
        layout(0, 0) { placeable.place(to.left.roundToInt(), to.top.roundToInt()) }
      }
      .graphicsLayer {
        if (!morph.isCoverInFlight) {
          alpha = 0f
          return@graphicsLayer
        }
        val p = morphTravel(morph.fraction)
        val drag = dragPx()
        val from = toPage(morph.coverBounds, pageSize, drag, pageScale(drag, shapeRangePx))
        val startScale = from.width / visibleSide
        val s = lerp(startScale, restScale, p)
        val center = lerp(from.center, to.center, p)
        scaleX = s
        scaleY = s
        translationX = center.x - to.center.x
        translationY = center.y - to.center.y
        val w = lerp(visibleSide, to.width, p)
        val h = lerp(visibleSide, to.height, p)
        clip = true
        shape = RoundRectShape(
          rect = Rect(Offset((to.width - w) / 2f, (to.height - h) / 2f), Size(w, h)),
          radius = lerp(14.dp.toPx() / startScale, target.cornerRadius.toPx(), p),
        )
        compositingStrategy = CompositingStrategy.Offscreen
      }
      .drawWithContent {
        drawContent()
        if (target.feathered) {
          val strength = morphRamp(morph.fraction, 0.30f, 1f)
          if (strength > 0f) drawRect(brush = coverFeatherBrush(strength), blendMode = BlendMode.DstIn)
        }
      },
  ) {
    AsyncImage(
      model = request,
      contentDescription = null,
      contentScale = ContentScale.Crop,
      onSuccess = { morph.heroReady = true },
      onError = { morph.heroReady = false },
      modifier = Modifier
        .requiredSize(coverSide)
        .graphicsLayer {
          val s = lerp(visibleSide / coverSidePx, imageRestScale, morphTravel(morph.fraction))
          scaleX = s
          scaleY = s
        },
    )
  }
}
