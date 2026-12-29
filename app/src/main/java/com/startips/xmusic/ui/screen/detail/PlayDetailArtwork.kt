package com.startips.xmusic.ui.screen.detail

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.startips.xmusic.ui.theme.XmusicMotion
import com.startips.xmusic.core.util.PowerSaveMonitor
import coil3.compose.AsyncImage
import androidx.compose.ui.draw.drawWithCache

internal fun computeFadeArtworkScale(
  isActive: Boolean,
  reducedMotion: Boolean,
): Float = if (isActive && !reducedMotion) 1.035f else 1f

internal fun computeAlbumCardScale(isActive: Boolean, reducedMotion: Boolean): Float =
  if (isActive || reducedMotion) 1f else 0.94f

@Composable
internal fun FadeArtworkStage(
  imgUrl: String?,
  title: String,
  isPlaying: Boolean = true,
  modifier: Modifier = Modifier,
  layerAlpha: () -> Float = { 1f },
) {
  val scheme = MaterialTheme.colorScheme
  val context = LocalContext.current
  val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode()
  var coverLoaded by remember(imgUrl) { mutableStateOf(false) }
  var prevImgUrl by remember { mutableStateOf(imgUrl) }
  val trackChangeBoost = remember { Animatable(1f) }
  LaunchedEffect(imgUrl, reducedMotion) {
    val changed = prevImgUrl != imgUrl
    prevImgUrl = imgUrl
    if (!reducedMotion && changed && !imgUrl.isNullOrBlank()) {
      trackChangeBoost.snapTo(1.04f)
      trackChangeBoost.animateTo(1f, XmusicMotion.spatialSmooth())
    }
  }
  val breathScale by animateFloatAsState(
    targetValue = computeFadeArtworkScale(isActive = isPlaying, reducedMotion = reducedMotion),
    animationSpec = spring(
      dampingRatio = Spring.DampingRatioNoBouncy,
      stiffness = Spring.StiffnessLow,
    ),
    label = "fadeCoverBreath",
  )

  Box(
    modifier = modifier
      .clipToBounds()
      .graphicsLayer {
        alpha = layerAlpha()
        compositingStrategy = CompositingStrategy.Offscreen
      }
      .drawWithCache {
        val feather = coverFeatherBrush(1f)
        onDrawWithContent {
          drawContent()
          drawRect(brush = feather, blendMode = BlendMode.DstIn)
        }
      },
    contentAlignment = Alignment.Center,
  ) {
    if (!coverLoaded || imgUrl.isNullOrBlank()) {
      Box(
        modifier = Modifier
          .fillMaxSize()
          .background(scheme.primaryContainer.copy(alpha = 0.45f)),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = Icons.Rounded.MusicNote,
          contentDescription = null,
          tint = scheme.onPrimaryContainer.copy(alpha = 0.45f),
          modifier = Modifier.size(72.dp),
        )
      }
    }
    if (!imgUrl.isNullOrBlank()) {
      val imageModel = remember(imgUrl, reducedMotion) {
        detailCoverRequest(context, imgUrl, crossfadeMs = if (reducedMotion) 0 else 200)
      }
      AsyncImage(
        model = imageModel,
        contentDescription = title,
        contentScale = ContentScale.Crop,
        onSuccess = { coverLoaded = true },
        onError = { coverLoaded = false },
        modifier = Modifier
          .fillMaxSize()
          .graphicsLayer {
            val safeScale = (breathScale * trackChangeBoost.value).coerceAtLeast(1f)
            scaleX = safeScale
            scaleY = safeScale
          },
      )
    }
  }
}

@Composable
internal fun AlbumArtCard(
  imgUrl: String?,
  title: String,
  isPlaying: Boolean = true,
  modifier: Modifier = Modifier,
  layerAlpha: () -> Float = { 1f },
) {
  val scheme = MaterialTheme.colorScheme
  val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode()
  var prevImgUrl by remember { mutableStateOf(imgUrl) }
  val trackPop = remember { Animatable(1f) }
  LaunchedEffect(imgUrl, reducedMotion) {
    val changed = prevImgUrl != imgUrl
    prevImgUrl = imgUrl
    if (!reducedMotion && changed && !imgUrl.isNullOrBlank()) {
      trackPop.snapTo(0.94f)
      trackPop.animateTo(1f, XmusicMotion.spatialSmooth())
    }
  }
  val coverScale by animateFloatAsState(
    targetValue = computeAlbumCardScale(isPlaying, reducedMotion),
    animationSpec = XmusicMotion.spatialDefault(),
    label = "albumCardBreath",
  )
  Surface(
    shape = RoundedCornerShape(24.dp),
    color = scheme.surfaceContainerHigh,
    shadowElevation = 0.dp,
    modifier = modifier.graphicsLayer {
      alpha = layerAlpha()
      val s = coverScale * trackPop.value
      scaleX = s
      scaleY = s
    },
  ) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
      Icon(
        imageVector = Icons.Rounded.MusicNote,
        contentDescription = null,
        tint = scheme.onSurfaceVariant.copy(alpha = 0.45f),
        modifier = Modifier.size(64.dp),
      )
      if (!imgUrl.isNullOrBlank()) {
        AsyncImage(
          model = imgUrl,
          contentDescription = title,
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize(),
        )
      }
    }
  }
}
