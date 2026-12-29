package com.startips.xmusic.ui.dialog

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Gavel
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.startips.xmusic.BuildConfig
import com.startips.xmusic.R
import com.startips.xmusic.core.util.HapticType
import com.startips.xmusic.sdk.sdkCoreVersion
import com.startips.xmusic.ui.components.m3e.SegmentedCardItem
import com.startips.xmusic.ui.components.m3e.XmusicBottomSheet
import com.startips.xmusic.ui.components.m3e.XmusicSheetHeader
import com.startips.xmusic.ui.theme.LocalXmusicHaptics
import com.startips.xmusic.ui.theme.XmusicRadius
import com.startips.xmusic.ui.theme.XmusicSecondaryWeight
import com.startips.xmusic.ui.theme.XmusicSpacing

private const val URL_MAIN_REPO = "https://github.com/startips/Xmusic"
private const val URL_SDK_REPO = "https://github.com/startips/xmusic-sdk"
private const val URL_ISSUES = "https://github.com/startips/Xmusic/issues"
private const val URL_LICENSE = "https://github.com/startips/Xmusic/blob/dev/LICENSE"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun AboutSheet(
  onDismiss: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val context = LocalContext.current
  val haptics = LocalXmusicHaptics.current
  val sdkVersion = remember {
    runCatching { sdkCoreVersion() }.getOrDefault("0.3.0")
  }

  XmusicBottomSheet(
    onDismissRequest = onDismiss,
  ) { sheetScope ->
    LazyColumn(
      modifier = Modifier
        .fillMaxWidth()
        .fillMaxHeight(0.86f)
        .semantics { testTagsAsResourceId = true }
        .testTag("about_sheet"),
      contentPadding = PaddingValues(
        start = XmusicSpacing.md,
        end = XmusicSpacing.md,
        bottom = XmusicSpacing.xl,
      ),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      item(key = "header") {
        XmusicSheetHeader(
          title = stringResource(R.string.settings_about_title),
          onClose = { sheetScope.dismiss() },
          closeTestTag = "about_close",
          modifier = Modifier.padding(bottom = 4.dp),
        )
      }

      item(key = "brand_card") {
        SegmentedCardItem(index = 0, count = 1, modifier = Modifier.fillMaxWidth()) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = XmusicSpacing.md, vertical = XmusicSpacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            Box(
              modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(XmusicRadius.lg))
                .background(scheme.primaryContainer),
              contentAlignment = Alignment.Center,
            ) {
              Icon(
                imageVector = Icons.Rounded.GraphicEq,
                contentDescription = null,
                tint = scheme.onPrimaryContainer,
                modifier = Modifier.size(32.dp),
              )
            }
            Spacer(Modifier.height(10.dp))
            Text(
              text = stringResource(R.string.app_name),
              color = scheme.onSurface,
              fontSize = 20.sp,
              fontWeight = FontWeight.Bold,
              maxLines = 1,
            )
            Spacer(Modifier.height(3.dp))
            Text(
              text = stringResource(R.string.about_version_line, BuildConfig.VERSION_NAME, sdkVersion),
              color = scheme.primary,
              fontSize = 12.5.sp,
              fontWeight = FontWeight.SemiBold,
              style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.testTag("about_version_text"),
            )
            Spacer(Modifier.height(6.dp))
            Text(
              text = stringResource(R.string.about_tagline),
              color = scheme.onSurfaceVariant,
              fontSize = 12.5.sp,
              fontWeight = XmusicSecondaryWeight,
              lineHeight = 18.sp,
              textAlign = TextAlign.Center,
            )
          }
        }
      }

      item(key = "hdr_repos") {
        AboutSectionLabel(title = stringResource(R.string.about_section_repos))
      }

      item(key = "repo_main") {
        SegmentedCardItem(index = 0, count = 3, modifier = Modifier.fillMaxWidth()) {
          AboutLinkRow(
            icon = Icons.Rounded.Code,
            title = stringResource(R.string.about_repo_main_title),
            subtitle = stringResource(R.string.about_repo_main_desc),
            onClick = {
              haptics.perform(HapticType.TICK)
              openExternalUrl(context, URL_MAIN_REPO)
            },
            testTag = "about_repo_main_row",
          )
        }
      }

      item(key = "repo_sdk") {
        SegmentedCardItem(index = 1, count = 3, modifier = Modifier.fillMaxWidth()) {
          AboutLinkRow(
            icon = Icons.Rounded.Memory,
            title = stringResource(R.string.about_repo_sdk_title),
            subtitle = stringResource(R.string.about_repo_sdk_desc),
            onClick = {
              haptics.perform(HapticType.TICK)
              openExternalUrl(context, URL_SDK_REPO)
            },
            testTag = "about_repo_sdk_row",
          )
        }
      }

      item(key = "repo_issues") {
        SegmentedCardItem(index = 2, count = 3, modifier = Modifier.fillMaxWidth()) {
          AboutLinkRow(
            icon = Icons.Rounded.BugReport,
            title = stringResource(R.string.about_repo_issues_title),
            subtitle = stringResource(R.string.about_repo_issues_desc),
            onClick = {
              haptics.perform(HapticType.TICK)
              openExternalUrl(context, URL_ISSUES)
            },
            testTag = "about_repo_issues_row",
          )
        }
      }

      item(key = "hdr_license") {
        AboutSectionLabel(title = stringResource(R.string.about_section_license))
      }

      item(key = "license_row") {
        SegmentedCardItem(index = 0, count = 2, modifier = Modifier.fillMaxWidth()) {
          AboutLinkRow(
            icon = Icons.Rounded.Gavel,
            title = stringResource(R.string.about_license_title),
            subtitle = stringResource(R.string.about_license_desc),
            onClick = {
              haptics.perform(HapticType.TICK)
              openExternalUrl(context, URL_LICENSE)
            },
            testTag = "about_license_row",
          )
        }
      }

      item(key = "credits_row") {
        SegmentedCardItem(index = 1, count = 2, modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = XmusicSpacing.md, vertical = 12.dp),
            verticalAlignment = Alignment.Top,
          ) {
            Icon(
              imageVector = Icons.Rounded.FavoriteBorder,
              contentDescription = null,
              tint = scheme.primary,
              modifier = Modifier
                .padding(top = 2.dp)
                .size(20.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = stringResource(R.string.about_credits_title),
                color = scheme.onSurface,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Spacer(Modifier.height(2.dp))
              Text(
                text = stringResource(R.string.about_credits_desc),
                color = scheme.onSurfaceVariant,
                fontSize = 12.sp,
                fontWeight = XmusicSecondaryWeight,
                lineHeight = 17.5.sp,
              )
            }
          }
        }
      }

      item(key = "hdr_disclaimer") {
        AboutSectionLabel(title = stringResource(R.string.about_section_disclaimer))
      }

      item(key = "disclaimer_card") {
        SegmentedCardItem(index = 0, count = 1, modifier = Modifier.fillMaxWidth()) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(XmusicSpacing.md),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            val items = listOf(
              stringResource(R.string.about_disclaimer_1),
              stringResource(R.string.about_disclaimer_2),
              stringResource(R.string.about_disclaimer_3),
              stringResource(R.string.about_disclaimer_4),
            )
            items.forEach { text ->
              Text(
                text = text,
                color = scheme.onSurfaceVariant,
                fontSize = 12.sp,
                fontWeight = XmusicSecondaryWeight,
                lineHeight = 18.sp,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun AboutSectionLabel(title: String) {
  Text(
    text = title,
    color = MaterialTheme.colorScheme.primary,
    fontSize = 13.5.sp,
    fontWeight = FontWeight.SemiBold,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    modifier = Modifier.padding(start = 6.dp, top = 14.dp, bottom = 6.dp),
  )
}

@Composable
private fun AboutLinkRow(
  icon: ImageVector,
  title: String,
  subtitle: String,
  onClick: () -> Unit,
  testTag: String,
) {
  val scheme = MaterialTheme.colorScheme
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClick = onClick)
      .padding(horizontal = XmusicSpacing.md, vertical = 12.dp)
      .testTag(testTag),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = scheme.primary,
      modifier = Modifier.size(20.dp),
    )
    Spacer(Modifier.width(12.dp))
    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
      Text(
        text = title,
        color = scheme.onSurface,
        fontSize = 14.5.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = subtitle,
        color = scheme.onSurfaceVariant,
        fontSize = 12.sp,
        fontWeight = XmusicSecondaryWeight,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
    }
    Icon(
      imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
      contentDescription = null,
      tint = scheme.onSurfaceVariant,
      modifier = Modifier.size(16.dp),
    )
  }
}

private fun openExternalUrl(context: Context, url: String) {
  runCatching {
    context.startActivity(
      Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
  }
}
