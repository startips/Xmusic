package com.startips.xmusic.ui.components.m3e

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

@Composable
fun SegmentedCardGroup(
  modifier: Modifier = Modifier,
  content: @Composable ColumnScope.() -> Unit,
) {
  Column(
    modifier = modifier,
    verticalArrangement = Arrangement.spacedBy(2.dp),
    content = content,
  )
}

@Composable
fun SegmentedCardItem(
  index: Int,
  count: Int,
  modifier: Modifier = Modifier,
  backgroundColor: Color = XmusicGlass.sheetCard(),
  border: BorderStroke? = null,
  content: @Composable BoxScope.() -> Unit,
) {
  val topRadius = if (index == 0) 20.dp else 6.dp
  val bottomRadius = if (index == count - 1) 20.dp else 6.dp
  val shape = RoundedCornerShape(
    topStart = topRadius,
    topEnd = topRadius,
    bottomStart = bottomRadius,
    bottomEnd = bottomRadius,
  )
  SegmentedCardItem(
    shape = shape,
    modifier = modifier,
    backgroundColor = backgroundColor,
    border = border,
    content = content,
  )
}

@Composable
fun SegmentedCardItem(
  shape: Shape,
  modifier: Modifier = Modifier,
  backgroundColor: Color = XmusicGlass.sheetCard(),
  border: BorderStroke? = null,
  content: @Composable BoxScope.() -> Unit,
) {
  Box(
    modifier = modifier
      .clip(shape)
      .background(backgroundColor)
      .then(if (border != null) Modifier.border(border, shape) else Modifier),
    content = content,
  )
}
