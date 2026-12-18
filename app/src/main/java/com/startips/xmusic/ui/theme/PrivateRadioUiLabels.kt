package com.startips.xmusic.ui.theme

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.ui.graphics.vector.ImageVector
import com.startips.xmusic.R
import com.startips.xmusic.data.radio.RadioVibeMode

@StringRes
fun radioVibeLabelRes(mode: RadioVibeMode): Int = when (mode) {
  RadioVibeMode.DEFAULT -> R.string.radio_vibe_default
  RadioVibeMode.DISCOVER -> R.string.radio_vibe_discover
  RadioVibeMode.FAMILIAR -> R.string.radio_vibe_familiar
  RadioVibeMode.LATE_NIGHT -> R.string.radio_vibe_late_night
}

fun radioVibeIcon(mode: RadioVibeMode): ImageVector = when (mode) {
  RadioVibeMode.DEFAULT -> Icons.Rounded.Radio
  RadioVibeMode.DISCOVER -> Icons.Rounded.Explore
  RadioVibeMode.FAMILIAR -> Icons.Rounded.Favorite
  RadioVibeMode.LATE_NIGHT -> Icons.Rounded.Bedtime
}
