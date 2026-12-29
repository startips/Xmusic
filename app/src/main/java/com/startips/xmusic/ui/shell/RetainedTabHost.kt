package com.startips.xmusic.ui.shell

import android.content.ComponentCallbacks2
import android.content.res.Configuration
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.startips.xmusic.ui.components.m3e.LocalContentActive
import com.startips.xmusic.ui.theme.HomeHeaderMetrics
import com.startips.xmusic.ui.theme.XmusicMotion
import kotlinx.coroutines.launch

/** Returns the live [value] while [active], otherwise the last one seen, so hidden pages stay idle. */
@Composable
internal fun <T> rememberWhileActive(active: Boolean, value: T): T {
  val holder = remember { arrayOf<Any?>(value) }
  if (active) holder[0] = value
  @Suppress("UNCHECKED_CAST")
  return holder[0] as T
}

private class PausableLifecycleOwner(private val parent: Lifecycle) : LifecycleOwner {
  private val registry = LifecycleRegistry(this)
  private var active = true
  override val lifecycle: Lifecycle get() = registry

  fun update(active: Boolean = this.active) {
    this.active = active
    if (registry.currentState == Lifecycle.State.DESTROYED) return
    val cap = if (active) Lifecycle.State.RESUMED else Lifecycle.State.CREATED
    val target = minOf(parent.currentState, cap)
    if (target == Lifecycle.State.DESTROYED && registry.currentState == Lifecycle.State.INITIALIZED) return
    registry.currentState = target
  }
}

/**
 * Drops [content] to `CREATED` while inactive: lifecycle-aware flow collection and back handlers
 * stop, and looping animations pause through [LocalContentActive].
 */
@Composable
private fun PausableContent(active: Boolean, content: @Composable () -> Unit) {
  val parent = LocalLifecycleOwner.current.lifecycle
  val owner = remember(parent) { PausableLifecycleOwner(parent).apply { update(active) } }
  DisposableEffect(parent, owner) {
    val observer = LifecycleEventObserver { _, _ -> owner.update() }
    parent.addObserver(observer)
    onDispose { parent.removeObserver(observer) }
  }
  LaunchedEffect(owner, active) { owner.update(active) }
  CompositionLocalProvider(
    LocalLifecycleOwner provides owner,
    LocalContentActive provides active,
    content = content,
  )
}

private class TabDirection(var tab: HomeTab) {
  var sign = 1
}

/**
 * Keeps visited tabs composed so returning to one costs no first-frame rebuild. Hidden tabs are not
 * placed or drawn. They are released (scroll and saveable state survive) when the color scheme
 * changes, because that would recompose every retained page at once, or when memory runs low.
 */
@Composable
internal fun RetainedTabHost(
  activeTab: HomeTab,
  isHorizontal: Boolean,
  reducedMotion: Boolean,
  modifier: Modifier = Modifier,
  content: @Composable (tab: HomeTab, active: Boolean) -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val saveableHolder = rememberSaveableStateHolder()
  val direction = remember { TabDirection(activeTab) }
  val firstPass = remember { booleanArrayOf(true) }
  if (direction.tab != activeTab) {
    direction.sign = if (activeTab.ordinal >= direction.tab.ordinal) 1 else -1
    direction.tab = activeTab
  }

  var retained by remember { mutableStateOf(setOf(activeTab)) }
  var retainedScheme by remember { mutableStateOf(scheme) }
  val outgoing = remember { arrayOf<HomeTab?>(null) }
  val shown = if (retainedScheme !== scheme) setOfNotNull(activeTab, outgoing[0]) else retained + activeTab
  SideEffect {
    retained = shown
    retainedScheme = scheme
  }

  val context = LocalContext.current
  val latestActive = remember { mutableStateOf(activeTab) }
  SideEffect { latestActive.value = activeTab }
  DisposableEffect(context) {
    val callbacks = object : ComponentCallbacks2 {
      override fun onConfigurationChanged(newConfig: Configuration) = Unit
      @Deprecated("Deprecated in Java")
      override fun onLowMemory() {
        retained = setOf(latestActive.value)
      }
      override fun onTrimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) onLowMemory()
      }
    }
    context.applicationContext.registerComponentCallbacks(callbacks)
    onDispose { context.applicationContext.unregisterComponentCallbacks(callbacks) }
  }

  val focusManager = LocalFocusManager.current
  LaunchedEffect(activeTab) {
    if (!firstPass[0]) focusManager.clearFocus()
    firstPass[0] = false
  }

  Box(modifier = modifier.clipToBounds()) {
    for (tab in HomeTab.entries) {
      if (tab !in shown) continue
      key(tab) {
        val active = tab == activeTab
        TabLayer(
          active = active,
          startVisible = firstPass[0],
          directionSign = direction.sign,
          isHorizontal = isHorizontal,
          reducedMotion = reducedMotion,
          onExitStateChange = { exiting ->
            if (exiting) outgoing[0] = tab else if (outgoing[0] == tab) outgoing[0] = null
          },
        ) {
          saveableHolder.SaveableStateProvider(tab.name) {
            PausableContent(active = active) { content(tab, active) }
          }
        }
      }
    }
  }
}

@Composable
private fun TabLayer(
  active: Boolean,
  startVisible: Boolean,
  directionSign: Int,
  isHorizontal: Boolean,
  reducedMotion: Boolean,
  onExitStateChange: (Boolean) -> Unit,
  content: @Composable () -> Unit,
) {
  val alpha = remember { Animatable(if (startVisible) 1f else 0f) }
  val shift = remember { Animatable(0f) }
  val scale = remember { Animatable(1f) }
  var placed by remember { mutableStateOf(startVisible) }

  LaunchedEffect(active) {
    if (active) {
      onExitStateChange(false)
      if (!placed) {
        alpha.snapTo(0f)
        val enter = if (isHorizontal) {
          HomeHeaderMetrics.TAB_VERTICAL_ENTER_FRACTION
        } else {
          HomeHeaderMetrics.TAB_ENTER_OFFSET_FRACTION
        }
        shift.snapTo(if (reducedMotion) 0f else enter * directionSign)
        scale.snapTo(if (reducedMotion) 1f else HomeHeaderMetrics.TAB_ENTER_SCALE)
        placed = true
      }
      launch { shift.animateTo(0f, XmusicMotion.spatialSmooth()) }
      launch { scale.animateTo(1f, XmusicMotion.spatialSmooth()) }
      alpha.animateTo(
        1f,
        tween(HomeHeaderMetrics.TAB_FADE_IN_MS, delayMillis = HomeHeaderMetrics.TAB_FADE_DELAY_MS),
      )
    } else if (placed) {
      onExitStateChange(true)
      if (!reducedMotion) {
        val exit = if (isHorizontal) {
          HomeHeaderMetrics.TAB_VERTICAL_EXIT_FRACTION
        } else {
          HomeHeaderMetrics.TAB_EXIT_OFFSET_FRACTION
        }
        launch {
          shift.animateTo(-exit * directionSign, tween(HomeHeaderMetrics.TAB_EXIT_MS, easing = FastOutSlowInEasing))
        }
      }
      alpha.animateTo(0f, tween(HomeHeaderMetrics.TAB_FADE_OUT_MS))
      placed = false
      onExitStateChange(false)
    }
  }

  Box(
    modifier = Modifier.layout { measurable, constraints ->
      val placeable = measurable.measure(constraints)
      layout(placeable.width, placeable.height) {
        if (!placed) return@layout
        placeable.placeWithLayer(0, 0, zIndex = if (active) 1f else 0f) {
          this.alpha = alpha.value
          scaleX = scale.value
          scaleY = scale.value
          if (isHorizontal) {
            translationY = shift.value * placeable.height
          } else {
            translationX = shift.value * placeable.width
          }
        }
      }
    },
    propagateMinConstraints = true,
  ) {
    content()
  }
}
