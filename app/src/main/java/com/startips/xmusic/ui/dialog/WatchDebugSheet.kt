package com.startips.xmusic.ui.dialog

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.startips.xmusic.R
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.core.util.HapticType
import com.startips.xmusic.ui.components.m3e.ExpressiveButton
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonGroup
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonSize
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonVariant
import com.startips.xmusic.ui.components.m3e.ExpressiveGroupOption
import com.startips.xmusic.ui.components.m3e.ExpressiveSwitch
import com.startips.xmusic.ui.components.m3e.SegmentedCardItem
import com.startips.xmusic.ui.components.m3e.XmusicBottomSheet
import com.startips.xmusic.ui.components.m3e.XmusicSheetHeader
import com.startips.xmusic.ui.theme.LocalXmusicHaptics
import com.startips.xmusic.ui.theme.XmusicRadius
import com.startips.xmusic.ui.theme.XmusicSecondaryWeight
import com.startips.xmusic.ui.theme.XmusicSpacing
import com.startips.xmusic.watch.WatchTraceEntry
import org.zxor.oronbox.xms.WearableBackend
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun WatchDebugSheet(
  onDismiss: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val context = LocalContext.current
  val haptics = LocalXmusicHaptics.current
  val bridge = AppGraph.watchBridgeManager
  val state by bridge.state.collectAsState()

  var feedbackMsg by remember { mutableStateOf<String?>(null) }
  val copiedTip = stringResource(R.string.watch_debug_copied_tip)

  LaunchedEffect(Unit) {
    bridge.refreshInstalledCompanions()
  }

  XmusicBottomSheet(onDismissRequest = onDismiss) { sheetScope ->
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .fillMaxHeight(0.88f)
        .semantics { testTagsAsResourceId = true }
        .testTag("watch_debug_sheet"),
    ) {
      XmusicSheetHeader(
        title = stringResource(R.string.watch_debug_title),
        subtitle = stringResource(R.string.watch_debug_subtitle),
        onClose = {
          haptics.perform(HapticType.TICK)
          sheetScope.dismiss()
        },
        closeTestTag = "watch_debug_close_btn",
        modifier = Modifier.padding(horizontal = XmusicSpacing.md, vertical = 4.dp),
      )

      LazyColumn(
        modifier = Modifier
          .fillMaxWidth()
          .weight(1f),
        contentPadding = PaddingValues(
          start = XmusicSpacing.md,
          end = XmusicSpacing.md,
          top = 4.dp,
          bottom = 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(XmusicSpacing.sm),
      ) {
        // 1. Backend selector & companion status
        item(key = "watch_backend") {
          SegmentedCardItem(index = 0, count = 3, modifier = Modifier.fillMaxWidth()) {
            Column(
              modifier = Modifier.padding(XmusicSpacing.md),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Text(
                text = stringResource(R.string.watch_debug_backend_label),
                color = scheme.onSurface,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
              )
              ExpressiveButtonGroup(
                options = listOf(
                  ExpressiveGroupOption(WearableBackend.AUTO, "AUTO", testTag = "watch_backend_auto"),
                  ExpressiveGroupOption(WearableBackend.XIAOMI, stringResource(R.string.watch_debug_backend_xiaomi), testTag = "watch_backend_xiaomi"),
                  ExpressiveGroupOption(WearableBackend.ORONBOX, "OronBox", testTag = "watch_backend_oronbox"),
                ),
                selectedId = state.backend,
                onSelect = { backend ->
                  haptics.perform(HapticType.TICK)
                  bridge.setBackend(backend)
                },
                modifier = Modifier.fillMaxWidth(),
              )
              Text(
                text = stringResource(
                  R.string.watch_debug_companions_summary,
                  if (state.miHealthInstalled) "OK" else "No",
                  if (state.miWearInstalled) "OK" else "No",
                  if (state.oronBoxInstalled) "OK" else "No",
                ),
                color = scheme.onSurfaceVariant,
                fontSize = 11.5.sp,
                fontWeight = XmusicSecondaryWeight,
              )
            }
          }
        }

        // 1b. Auto-connect on launch toggle
        item(key = "watch_auto_connect") {
          SegmentedCardItem(index = 1, count = 3, modifier = Modifier.fillMaxWidth()) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = XmusicSpacing.md, vertical = 12.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
              ) {
                Text(
                  text = stringResource(R.string.watch_debug_auto_connect_title),
                  color = scheme.onSurface,
                  fontSize = 14.sp,
                  fontWeight = FontWeight.Medium,
                )
                Text(
                  text = stringResource(R.string.watch_debug_auto_connect_desc),
                  color = scheme.onSurfaceVariant,
                  fontSize = 11.5.sp,
                  fontWeight = XmusicSecondaryWeight,
                )
              }
              ExpressiveSwitch(
                checked = state.autoConnect,
                onCheckedChange = { enabled ->
                  haptics.perform(HapticType.TICK)
                  bridge.setAutoConnect(enabled)
                },
                modifier = Modifier.testTag("watch_auto_connect_switch"),
              )
            }
          }
        }

        // 2. Node status & Ping-Pong telemetry
        item(key = "watch_status") {
          val selectedNode = state.nodes.firstOrNull { it.id == state.selectedNodeId }
          SegmentedCardItem(index = 2, count = 3, modifier = Modifier.fillMaxWidth()) {
            Column(
              modifier = Modifier.padding(XmusicSpacing.md),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Box(
                  modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(
                      if (state.listenerRegistered) scheme.primaryContainer
                      else scheme.surfaceContainerHigh,
                    ),
                  contentAlignment = Alignment.Center,
                ) {
                  Icon(
                    imageVector = Icons.Rounded.Watch,
                    contentDescription = null,
                    tint = if (state.listenerRegistered) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                  )
                }
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = selectedNode?.name ?: stringResource(R.string.watch_debug_no_node),
                    color = scheme.onSurface,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                  Text(
                    text = state.statusText.ifBlank { stringResource(R.string.watch_debug_idle_hint) },
                    color = scheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
              }

              val details = buildList {
                add("API: ${state.serviceApiLevel ?: "-"}")
                selectedNode?.let { n ->
                  add("Conn: ${n.isConnected ?: "?"}")
                  n.battery?.let { add("Bat: $it%") }
                  add("RPK: ${n.isWearAppInstalled ?: "?"}")
                }
                add("Perm: ${state.permissionGranted ?: "?"}")
                add("Listen: ${if (state.listenerRegistered) "ON" else "OFF"}")
              }.joinToString(" · ")

              Text(
                text = details,
                color = scheme.onSurfaceVariant,
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
              )

              val statsLine = stringResource(
                R.string.watch_debug_ping_stats,
                state.statePushedCount,
                state.watchCmdReceivedCount,
                state.pongReceivedCount,
                state.pingSentCount,
                state.lastRttMs?.let { "${it} ms" } ?: "--",
              )
              Text(
                text = statsLine,
                color = scheme.primary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
              )

              if (state.nodes.size > 1) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                  state.nodes.forEach { node ->
                    val active = node.id == state.selectedNodeId
                    Row(
                      modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(XmusicRadius.sm))
                        .background(if (active) scheme.primaryContainer.copy(alpha = 0.45f) else scheme.surfaceContainer)
                        .clickable {
                          haptics.perform(HapticType.TICK)
                          bridge.selectNode(node.id)
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                      verticalAlignment = Alignment.CenterVertically,
                    ) {
                      Text(
                        text = "${node.name} (${node.id})",
                        color = scheme.onSurface,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                      )
                    }
                  }
                }
              }
            }
          }
        }

        // 3. Action controls
        item(key = "watch_actions") {
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              ExpressiveButton(
                text = stringResource(R.string.watch_debug_connect_btn),
                variant = ExpressiveButtonVariant.Filled,
                size = ExpressiveButtonSize.Sm,
                enabled = !state.isBusy,
                onClick = {
                  haptics.perform(HapticType.TICK)
                  bridge.connectAndListen()
                },
                modifier = Modifier
                  .weight(1f)
                  .testTag("watch_debug_connect_btn"),
              )
              ExpressiveButton(
                text = stringResource(R.string.watch_debug_sync_btn),
                variant = ExpressiveButtonVariant.Tonal,
                size = ExpressiveButtonSize.Sm,
                enabled = state.selectedNodeId != null,
                onClick = {
                  haptics.perform(HapticType.TICK)
                  bridge.pushSyncNow()
                },
                modifier = Modifier
                  .weight(1f)
                  .testTag("watch_debug_sync_btn"),
              )
            }
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              ExpressiveButton(
                text = stringResource(R.string.watch_debug_ping_btn),
                variant = ExpressiveButtonVariant.Tonal,
                size = ExpressiveButtonSize.Sm,
                enabled = state.selectedNodeId != null,
                onClick = {
                  haptics.perform(HapticType.TICK)
                  bridge.sendPingToWatch()
                },
                modifier = Modifier
                  .weight(0.95f)
                  .testTag("watch_debug_ping_btn"),
              )
              ExpressiveButton(
                text = stringResource(R.string.watch_debug_launch_btn),
                variant = ExpressiveButtonVariant.Tonal,
                size = ExpressiveButtonSize.Sm,
                enabled = state.selectedNodeId != null,
                onClick = {
                  haptics.perform(HapticType.TICK)
                  bridge.launchWatchApp()
                },
                modifier = Modifier
                  .weight(1.1f)
                  .testTag("watch_debug_launch_btn"),
              )
              ExpressiveButton(
                text = stringResource(R.string.watch_debug_disconnect_btn),
                variant = ExpressiveButtonVariant.Surface,
                size = ExpressiveButtonSize.Sm,
                enabled = state.listenerRegistered || state.serviceConnected,
                onClick = {
                  haptics.perform(HapticType.TICK)
                  bridge.disconnect()
                },
                modifier = Modifier
                  .weight(0.85f)
                  .testTag("watch_debug_disconnect_btn"),
              )
            }
          }
        }

        // 4. Trace console header
        item(key = "watch_trace_header") {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = stringResource(R.string.watch_debug_trace_title, state.logs.size),
              color = scheme.onSurfaceVariant,
              fontSize = 12.5.sp,
              fontWeight = FontWeight.Medium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
              IconButton(
                onClick = {
                  haptics.perform(HapticType.TICK)
                  val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                  clipboard?.setPrimaryClip(ClipData.newPlainText("XmusicWatchTrace", bridge.exportLogsText()))
                  feedbackMsg = copiedTip
                },
                modifier = Modifier.size(32.dp),
              ) {
                Icon(
                  imageVector = Icons.Rounded.ContentCopy,
                  contentDescription = "Copy",
                  tint = scheme.onSurfaceVariant,
                  modifier = Modifier.size(18.dp),
                )
              }
              IconButton(
                onClick = {
                  haptics.perform(HapticType.TICK)
                  bridge.clearLogs()
                  feedbackMsg = null
                },
                modifier = Modifier.size(32.dp),
              ) {
                Icon(
                  imageVector = Icons.Rounded.DeleteOutline,
                  contentDescription = "Clear",
                  tint = scheme.onSurfaceVariant,
                  modifier = Modifier.size(18.dp),
                )
              }
            }
          }
          if (feedbackMsg != null) {
            Text(
              text = feedbackMsg.orEmpty(),
              color = scheme.primary,
              fontSize = 11.5.sp,
            )
          }
        }

        if (state.logs.isEmpty()) {
          item(key = "watch_trace_empty") {
            Box(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(XmusicRadius.md))
                .background(scheme.surfaceContainerLow)
                .padding(XmusicSpacing.md),
            ) {
              Text(
                text = stringResource(R.string.watch_debug_trace_empty),
                color = scheme.onSurfaceVariant,
                fontSize = 12.sp,
                lineHeight = 18.sp,
              )
            }
          }
        } else {
          items(
            items = state.logs.asReversed(),
            key = { it.id },
          ) { entry ->
            WatchTraceRow(entry = entry)
          }
        }
      }
    }
  }
}

@Composable
private fun WatchTraceRow(entry: WatchTraceEntry) {
  val scheme = MaterialTheme.colorScheme
  val timeText = remember(entry.timestampMs) {
    SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT).format(Date(entry.timestampMs))
  }
  val tagColor = when (entry.direction) {
    "RX" -> scheme.primary
    "TX" -> scheme.tertiary
    "ERR" -> scheme.error
    else -> scheme.onSurfaceVariant
  }
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(XmusicRadius.sm))
      .background(scheme.surfaceContainerLow)
      .padding(horizontal = 10.dp, vertical = 7.dp),
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    Row(
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = entry.direction,
        color = tagColor,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        fontFamily = FontFamily.Monospace,
      )
      Text(
        text = timeText,
        color = scheme.onSurfaceVariant,
        fontSize = 10.5.sp,
        fontFamily = FontFamily.Monospace,
      )
    }
    Text(
      text = entry.message,
      color = scheme.onSurface,
      fontSize = 11.5.sp,
      lineHeight = 16.sp,
      fontFamily = FontFamily.Monospace,
    )
  }
}
