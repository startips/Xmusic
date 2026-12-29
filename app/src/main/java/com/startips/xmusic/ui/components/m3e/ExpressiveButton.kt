package com.startips.xmusic.ui.components.m3e

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.startips.xmusic.ui.theme.LocalXmusicHaptics
import com.startips.xmusic.ui.theme.XmusicMotion
import com.startips.xmusic.core.util.HapticType
import com.startips.xmusic.core.util.PowerSaveMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Reusable Q弹 (bouncy spring) click kick + optional delayed action execution with
 * double-tap debounce and automatic reduced-motion degradation.
 */
@Stable
class BouncyClickState internal constructor(
  private val scaleAnim: Animatable<Float, *>,
  private val reducedMotion: Boolean,
  private val dipScale: Float,
  private val dipMs: Int,
  private val dampingRatio: Float,
  private val stiffness: Float,
  private val scope: CoroutineScope,
  private val pendingState: MutableState<Boolean>,
) {
  val scale: Float
    get() = scaleAnim.value

  val isPending: Boolean
    get() = pendingState.value

  fun trigger(
    actionDelayMs: Long = 0L,
    onAction: () -> Unit,
  ) {
    if (reducedMotion) {
      onAction()
      return
    }
    if (actionDelayMs > 0L) {
      if (pendingState.value) return
      pendingState.value = true
      scope.launch {
        try {
          launch {
            scaleAnim.stop()
            scaleAnim.snapTo(1f)
            scaleAnim.animateTo(dipScale, tween(durationMillis = dipMs, easing = FastOutSlowInEasing))
            scaleAnim.animateTo(1f, spring(dampingRatio = dampingRatio, stiffness = stiffness))
          }
          delay(actionDelayMs)
          onAction()
        } finally {
          pendingState.value = false
        }
      }
    } else {
      scope.launch {
        scaleAnim.stop()
        scaleAnim.animateTo(dipScale, tween(durationMillis = dipMs, easing = FastOutSlowInEasing))
        scaleAnim.animateTo(1f, spring(dampingRatio = dampingRatio, stiffness = stiffness))
      }
      onAction()
    }
  }
}

@Composable
fun rememberBouncyClickState(
  dipScale: Float = 0.86f,
  dipMs: Int = 62,
  dampingRatio: Float = 0.36f,
  stiffness: Float = 420f,
): BouncyClickState {
  val context = LocalContext.current
  val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode()
  val scope = rememberCoroutineScope()
  val scaleAnim = remember { Animatable(1f) }
  val pendingState = remember { mutableStateOf(false) }
  return remember(reducedMotion, dipScale, dipMs, dampingRatio, stiffness, scope) {
    BouncyClickState(
      scaleAnim = scaleAnim,
      reducedMotion = reducedMotion,
      dipScale = dipScale,
      dipMs = dipMs,
      dampingRatio = dampingRatio,
      stiffness = stiffness,
      scope = scope,
      pendingState = pendingState,
    )
  }
}

enum class ExpressiveButtonVariant {
  Filled,
  Tonal,
  Secondary,
  Surface,
  Destructive,
}

enum class ExpressiveButtonSize(
  val minHeight: Dp,
  val paddingHorizontal: Dp,
  val paddingVertical: Dp,
  val textSize: TextUnit,
  val iconSize: Dp,
  val defaultPressRadius: Dp,
  val maxRestingRadius: Dp,
) {
  Sm(32.dp, 12.dp, 5.dp, 13.sp, 15.dp, 8.dp, 16.dp),
  Md(38.dp, 16.dp, 8.dp, 14.sp, 16.dp, 11.dp, 19.dp),
  Lg(44.dp, 20.dp, 10.dp, 15.sp, 18.dp, 13.dp, 22.dp),
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ExpressiveButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  onLongClick: (() -> Unit)? = null,
  enabled: Boolean = true,
  variant: ExpressiveButtonVariant = ExpressiveButtonVariant.Tonal,
  size: ExpressiveButtonSize = ExpressiveButtonSize.Md,
  icon: ImageVector? = null,
  iconMotion: ExpressiveIconMotion = ExpressiveIconMotion.None,
  actionDelayMs: Long = 0L,
  leftRadius: Dp? = null,
  rightRadius: Dp? = null,
  pressRadius: Dp? = null,
) {
  val haptics = LocalXmusicHaptics.current
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  val bouncy = rememberBouncyClickState(dipScale = 0.88f, dipMs = 60, dampingRatio = 0.36f, stiffness = 430f)
  val latestOnClick by rememberUpdatedState(onClick)
  var motionTrigger by remember { mutableIntStateOf(0) }
  val iconMotionModifier = rememberIconMotionModifier(iconMotion, motionTrigger)

  val scheme = MaterialTheme.colorScheme
  val (bgColor, fgColor) = when (variant) {
    ExpressiveButtonVariant.Filled -> scheme.primary to scheme.onPrimary
    ExpressiveButtonVariant.Secondary -> scheme.secondaryContainer to scheme.onSecondaryContainer
    ExpressiveButtonVariant.Surface -> scheme.surfaceContainerHighest to scheme.onSurface
    ExpressiveButtonVariant.Tonal -> scheme.primaryContainer to scheme.onPrimaryContainer
    ExpressiveButtonVariant.Destructive -> scheme.error to scheme.onError
  }

  val restLeft = minOf(leftRadius ?: size.maxRestingRadius, size.maxRestingRadius)
  val restRight = minOf(rightRadius ?: size.maxRestingRadius, size.maxRestingRadius)
  val targetPressRadius = pressRadius ?: size.defaultPressRadius
  val visualPressed = (pressed || bouncy.isPending) && enabled

  val animLeftRadius by animateDpAsState(
    targetValue = if (visualPressed) targetPressRadius else restLeft,
    animationSpec = XmusicMotion.shapeMorph(),
    label = "btnLeftRadius",
  )
  val animRightRadius by animateDpAsState(
    targetValue = if (visualPressed) targetPressRadius else restRight,
    animationSpec = XmusicMotion.shapeMorph(),
    label = "btnRightRadius",
  )
  val animScale by animateFloatAsState(
    targetValue = if (pressed && enabled) 0.94f else 1f,
    animationSpec = if (pressed) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
    label = "btnScale",
  )

  val safeLeftRadius = animLeftRadius.coerceAtLeast(0.dp)
  val safeRightRadius = animRightRadius.coerceAtLeast(0.dp)
  val shape = RoundedCornerShape(
    topStart = safeLeftRadius,
    bottomStart = safeLeftRadius,
    topEnd = safeRightRadius,
    bottomEnd = safeRightRadius,
  )

  Box(
    modifier = modifier
      .alpha(if (enabled) 1f else 0.42f)
      .graphicsLayer {
        val s = animScale * bouncy.scale
        scaleX = s
        scaleY = s
      }
      .clip(shape)
      .background(bgColor)
      .combinedClickable(
        enabled = enabled,
        interactionSource = interactionSource,
        indication = null,
        role = Role.Button,
        onClick = {
          if (actionDelayMs > 0L && bouncy.isPending) return@combinedClickable
          motionTrigger++
          haptics.perform(HapticType.LIGHT)
          bouncy.trigger(actionDelayMs) { latestOnClick() }
        },
        onLongClick = onLongClick?.let { longAction ->
          {
            haptics.perform(HapticType.CONFIRM)
            longAction()
          }
        },
      )
      .defaultMinSize(minHeight = size.minHeight)
      .padding(PaddingValues(horizontal = size.paddingHorizontal, vertical = size.paddingVertical)),
    contentAlignment = Alignment.Center,
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      if (icon != null) {
        Icon(
          imageVector = icon,
          contentDescription = null,
          tint = fgColor,
          modifier = Modifier
            .size(size.iconSize)
            .then(iconMotionModifier),
        )
      }
      Text(
        text = text,
        color = fgColor,
        fontSize = size.textSize,
        fontWeight = if (variant == ExpressiveButtonVariant.Filled || variant == ExpressiveButtonVariant.Destructive) FontWeight.SemiBold else FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ExpressiveIconButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  onLongClick: (() -> Unit)? = null,
  enabled: Boolean = true,
  active: Boolean = false,
  size: Dp = 40.dp,
  minTouchSize: Dp = 44.dp,
  backgroundColor: Color = MaterialTheme.colorScheme.surfaceContainer,
  contentColor: Color = MaterialTheme.colorScheme.onSurface,
  icon: ImageVector? = null,
  iconSize: Dp = 18.dp,
  iconMotion: ExpressiveIconMotion = ExpressiveIconMotion.None,
  actionDelayMs: Long = 0L,
  contentDescription: String? = null,
  clickHaptic: HapticType = HapticType.LIGHT,
  animatedBackground: State<Color>? = null,
  content: (@Composable BoxScope.() -> Unit)? = null,
) {
  val haptics = LocalXmusicHaptics.current
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  val bouncy = rememberBouncyClickState(dipScale = 0.85f, dipMs = 65, dampingRatio = 0.35f, stiffness = 420f)
  val latestOnClick by rememberUpdatedState(onClick)
  var motionTrigger by remember { mutableIntStateOf(0) }
  val iconMotionModifier = rememberIconMotionModifier(iconMotion, motionTrigger)

  val circleRadius = size / 2f
  val squircleRadius = max(8, (size.value * 0.36f).roundToInt()).dp

  val animRadius by animateDpAsState(
    targetValue = if ((active || pressed || bouncy.isPending) && enabled) squircleRadius else circleRadius,
    animationSpec = XmusicMotion.shapeMorph(),
    label = "iconBtnRadius",
  )
  val animScale by animateFloatAsState(
    targetValue = if (pressed && enabled) 0.92f else 1f,
    animationSpec = if (pressed) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
    label = "iconBtnScale",
  )

  val shape = RoundedCornerShape(animRadius)
  Box(
    modifier = modifier
      .size(maxOf(size, minTouchSize))
      .alpha(if (enabled) 1f else 0.42f)
      .combinedClickable(
        enabled = enabled,
        interactionSource = interactionSource,
        indication = null,
        role = Role.Button,
        onClickLabel = contentDescription,
        onClick = {
          if (actionDelayMs > 0L && bouncy.isPending) return@combinedClickable
          motionTrigger++
          haptics.perform(clickHaptic)
          bouncy.trigger(actionDelayMs) { latestOnClick() }
        },
        onLongClick = onLongClick?.let { longAction ->
          {
            haptics.perform(HapticType.CONFIRM)
            longAction()
          }
        },
      ),
    contentAlignment = Alignment.Center,
  ) {
    Box(
      modifier = Modifier
        .size(size)
        .graphicsLayer {
          val s = animScale * bouncy.scale
          scaleX = s
          scaleY = s
        }
        .clip(shape)
        .then(
          if (animatedBackground != null) {
            Modifier.drawBehind { drawRect(animatedBackground.value) }
          } else {
            Modifier.background(backgroundColor)
          },
        ),
      contentAlignment = Alignment.Center,
    ) {
      CompositionLocalProvider(LocalContentColor provides contentColor) {
        if (content != null) {
          content()
        } else if (icon != null) {
          Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = contentColor,
            modifier = Modifier
              .size(iconSize)
              .then(iconMotionModifier),
          )
        }
      }
    }
  }
}
