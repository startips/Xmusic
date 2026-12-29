package com.startips.xmusic.ui.components.m3e

import androidx.compose.runtime.compositionLocalOf

/** `false` inside retained but hidden pages; looping animations must stop there. */
val LocalContentActive = compositionLocalOf { true }
