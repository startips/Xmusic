package cn.toside.music.mobile.ui.components.list

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.toside.music.mobile.R
import cn.toside.music.mobile.ui.theme.HomeHeaderMetrics
import cn.toside.music.mobile.ui.theme.XmusicRadius

@StringRes
fun sourceDisplayNameRes(sourceId: String): Int = when (sourceId) {
  "all" -> R.string.source_alias_all
  "wy" -> R.string.source_alias_wy
  "kw" -> R.string.source_alias_kw
  "tx" -> R.string.source_alias_tx
  "kg" -> R.string.source_alias_kg
  "mg" -> R.string.source_alias_mg
  "local" -> R.string.source_alias_local
  else -> R.string.source_alias_all
}

@Composable
fun SourceSelectorRow(
  sources: List<String>,
  selectedSource: String,
  onSelect: (String) -> Unit,
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(horizontal = HomeHeaderMetrics.HorizontalPadding),
) {
  val scheme = MaterialTheme.colorScheme
  LazyRow(
    modifier = modifier,
    contentPadding = contentPadding,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    items(sources, key = { it }) { src ->
      val selected = src == selectedSource
      Box(
        modifier = Modifier
          .testTag("source_chip_$src")
          .height(HomeHeaderMetrics.ChipHeight)
          .clip(RoundedCornerShape(XmusicRadius.full))
          .background(if (selected) scheme.secondaryContainer else scheme.surfaceContainer)
          .clickable { onSelect(src) }
          .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = stringResource(sourceDisplayNameRes(src)),
          color = if (selected) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
          fontSize = 14.sp,
          fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
          letterSpacing = 0.sp,
          maxLines = 1,
          softWrap = false,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

@Composable
fun SourceTagBadge(
  sourceId: String,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  Box(
    modifier = modifier
      .clip(RoundedCornerShape(6.dp))
      .background(scheme.secondaryContainer)
      .padding(horizontal = 5.dp, vertical = 1.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = stringResource(sourceDisplayNameRes(sourceId)),
      color = scheme.onSecondaryContainer,
      style = MaterialTheme.typography.labelSmall,
      fontSize = 10.5.sp,
      fontWeight = FontWeight.SemiBold,
      letterSpacing = 0.sp,
      maxLines = 1,
      softWrap = false,
      overflow = TextOverflow.Ellipsis,
    )
  }
}
