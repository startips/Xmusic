package com.startips.xmusic.ui.dialog

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import com.startips.xmusic.ui.components.m3e.XmusicFilledTextField
import com.startips.xmusic.ui.components.m3e.XmusicLoadingIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.startips.xmusic.R
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.data.backup.WebDavSnapshot
import com.startips.xmusic.data.sync.XmusicSyncClient
import com.startips.xmusic.data.sync.XmusicSyncDevice
import com.startips.xmusic.data.sync.XmusicSyncRevisionInfo
import com.startips.xmusic.ui.components.m3e.ExpressiveButton
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonGroup
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonSize
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonVariant
import com.startips.xmusic.ui.components.m3e.ExpressiveGroupOption
import com.startips.xmusic.ui.components.m3e.ExpressiveIconMotion
import com.startips.xmusic.ui.components.m3e.ExpressiveSwitch
import com.startips.xmusic.ui.components.m3e.XmusicBottomSheet
import com.startips.xmusic.ui.components.m3e.XmusicDialog
import com.startips.xmusic.ui.components.m3e.XmusicSheetHeader
import com.startips.xmusic.ui.theme.SyncDialogSystemBars
import com.startips.xmusic.ui.theme.XmusicRadius
import com.startips.xmusic.ui.theme.XmusicSpacing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun BackupSyncSheet(
  onDismiss: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val resources = LocalResources.current
  val scope = rememberCoroutineScope()

  val davConfig by AppGraph.webDavRepository.config.collectAsStateWithLifecycle()
  val davSnapshots by AppGraph.webDavRepository.snapshots.collectAsStateWithLifecycle()
  val syncState by AppGraph.xmusicSyncClient.state.collectAsStateWithLifecycle()

  var davUrl by remember(davConfig.url) { mutableStateOf(davConfig.url) }
  var davUser by remember(davConfig.username) { mutableStateOf(davConfig.username) }
  var davPass by remember(davConfig.password) { mutableStateOf(davConfig.password) }
  var davDir by remember(davConfig.remoteDir) { mutableStateOf(davConfig.remoteDir) }

  var syncHost by remember(syncState.serverUrl) { mutableStateOf(syncState.serverUrl) }
  var syncCode by remember { mutableStateOf("") }
  var syncDeviceName by remember(syncState.deviceName) { mutableStateOf(syncState.deviceName) }

  var statusMsg by remember { mutableStateOf<String?>(null) }
  var busy by remember { mutableStateOf(false) }
  var showSnapshotDialog by remember { mutableStateOf(false) }
  var pendingRestoreSnapshot by remember { mutableStateOf<WebDavSnapshot?>(null) }
  var showUnpairDialog by remember { mutableStateOf(false) }
  var showDevicesDialog by remember { mutableStateOf(false) }
  var syncDevices by remember { mutableStateOf<List<XmusicSyncDevice>>(emptyList()) }
  var showHistoryDialog by remember { mutableStateOf(false) }
  var historyModule by remember { mutableStateOf(XmusicSyncClient.MODULE_PLAYLISTS) }
  var historyList by remember { mutableStateOf<List<XmusicSyncRevisionInfo>>(emptyList()) }
  var historyLoadedModule by remember { mutableStateOf<String?>(null) }
  var historyLoading by remember { mutableStateOf(false) }
  var historyError by remember { mutableStateOf<String?>(null) }
  var historyJob by remember { mutableStateOf<Job?>(null) }
  var contentReady by remember { mutableStateOf(false) }

  LaunchedEffect(Unit) {
    withFrameNanos {}
    contentReady = true
  }

  val importLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument(),
  ) { uri ->
    if (uri != null) {
      scope.launch {
        busy = true
        try {
          val res = AppGraph.appScope.async {
            runCatching { AppGraph.backupRepository.importBackupFromUri(uri) }
          }.await()
          res.onSuccess { statusMsg = resources.getString(R.string.settings_backup_full_restored) }
            .onFailure { err ->
              if (err is CancellationException) throw err
              statusMsg = resources.getString(R.string.settings_backup_failed, err.message ?: "Error")
            }
        } finally {
          busy = false
        }
      }
    }
  }

  val exportLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.CreateDocument("application/json"),
  ) { uri ->
    if (uri != null) {
      scope.launch {
        busy = true
        try {
          val res = AppGraph.appScope.async {
            runCatching { AppGraph.backupRepository.exportAllToUri(uri) }
          }.await()
          res.onSuccess {
            val displayName = uri.lastPathSegment?.substringAfterLast('/') ?: "xmusic-backup.json"
            statusMsg = resources.getString(R.string.settings_backup_full_saved, displayName)
          }.onFailure { err ->
            if (err is CancellationException) throw err
            statusMsg = resources.getString(R.string.settings_backup_failed, err.message ?: "Error")
          }
        } finally {
          busy = false
        }
      }
    }
  }

  fun commitDavInputs() {
    AppGraph.webDavRepository.updateConfig {
      it.copy(url = davUrl, username = davUser, password = davPass, remoteDir = davDir)
    }
  }

  XmusicBottomSheet(
    onDismissRequest = onDismiss,
  ) { sheetScope ->
    LazyColumn(
      modifier = Modifier
        .fillMaxWidth()
        .fillMaxHeight(0.86f)
        .semantics { testTagsAsResourceId = true }
        .testTag("backup_sync_sheet"),
      contentPadding = PaddingValues(
        start = XmusicSpacing.md,
        end = XmusicSpacing.md,
        bottom = XmusicSpacing.xl,
      ),
      verticalArrangement = Arrangement.spacedBy(XmusicSpacing.md),
    ) {
      item(key = "header") {
        XmusicSheetHeader(
          title = stringResource(R.string.setting_backup),
          onClose = { sheetScope.dismiss() },
        )
      }

      if (contentReady) {
      if (statusMsg != null) {
        item {
          Surface(
            shape = RoundedCornerShape(XmusicRadius.sm),
            color = scheme.primaryContainer,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              text = statusMsg.orEmpty(),
              color = scheme.onPrimaryContainer,
              fontSize = 12.5.sp,
              fontWeight = FontWeight.SemiBold,
              modifier = Modifier
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .testTag("backup_sync_feedback"),
            )
          }
        }
      }

      // 1. Local Full Backup & Restore
      item {
        Surface(
          shape = RoundedCornerShape(XmusicRadius.md),
          color = scheme.surfaceContainerHigh,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(XmusicSpacing.md),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
              text = stringResource(R.string.setting_backup_local_title),
              color = scheme.onSurface,
              fontSize = 14.5.sp,
              fontWeight = FontWeight.SemiBold,
            )
            Text(
              text = stringResource(R.string.setting_backup_all_desc),
              color = scheme.onSurfaceVariant,
              fontSize = 12.sp,
            )
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              ExpressiveButton(
                text = stringResource(R.string.setting_backup_all_export_btn),
                icon = Icons.Rounded.UploadFile,
                variant = ExpressiveButtonVariant.Filled,
                size = ExpressiveButtonSize.Sm,
                enabled = !busy,
                onClick = {
                  val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                  exportLauncher.launch("xmusic-backup-$stamp.json")
                },
                modifier = Modifier
                  .weight(1f)
                  .testTag("backup_local_export_btn"),
              )
              ExpressiveButton(
                text = stringResource(R.string.setting_backup_import_btn),
                icon = Icons.Rounded.Download,
                variant = ExpressiveButtonVariant.Tonal,
                size = ExpressiveButtonSize.Sm,
                enabled = !busy,
                onClick = {
                  importLauncher.launch(arrayOf("application/json", "*/*"))
                },
                modifier = Modifier
                  .weight(1f)
                  .testTag("backup_local_import_btn"),
              )
            }
          }
        }
      }

      // 2. WebDAV Cloud Backup & Restore
      item {
        Surface(
          shape = RoundedCornerShape(XmusicRadius.md),
          color = scheme.surfaceContainerHigh,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(XmusicSpacing.md),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
              text = stringResource(R.string.setting_webdav_title),
              color = scheme.onSurface,
              fontSize = 14.5.sp,
              fontWeight = FontWeight.SemiBold,
            )
            XmusicFilledTextField(
              value = davUrl,
              onValueChange = { davUrl = it },
              label = { Text(stringResource(R.string.setting_webdav_url)) },
              singleLine = true,
              modifier = Modifier
                .fillMaxWidth()
                .testTag("webdav_url_input"),
            )
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              XmusicFilledTextField(
                value = davUser,
                onValueChange = { davUser = it },
                label = { Text(stringResource(R.string.setting_webdav_username)) },
                singleLine = true,
                modifier = Modifier
                  .weight(1f)
                  .testTag("webdav_user_input"),
              )
              XmusicFilledTextField(
                value = davPass,
                onValueChange = { davPass = it },
                label = { Text(stringResource(R.string.setting_webdav_password)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier
                  .weight(1f)
                  .testTag("webdav_pass_input"),
              )
            }
            XmusicFilledTextField(
              value = davDir,
              onValueChange = { davDir = it },
              label = { Text(stringResource(R.string.setting_webdav_dir)) },
              singleLine = true,
              modifier = Modifier.fillMaxWidth(),
            )
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(
                text = stringResource(R.string.setting_webdav_auto),
                color = scheme.onSurface,
                fontSize = 13.5.sp,
                modifier = Modifier.weight(1f),
              )
              ExpressiveSwitch(
                checked = davConfig.autoBackup,
                onCheckedChange = { enabled ->
                  commitDavInputs()
                  AppGraph.webDavRepository.updateConfig { it.copy(autoBackup = enabled) }
                },
              )
            }
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              ExpressiveButton(
                text = stringResource(R.string.setting_webdav_test_btn),
                icon = Icons.Rounded.CloudDone,
                variant = ExpressiveButtonVariant.Tonal,
                size = ExpressiveButtonSize.Sm,
                enabled = !busy,
                onClick = {
                  commitDavInputs()
                  if (davUrl.isBlank()) {
                    statusMsg = resources.getString(R.string.settings_webdav_need_url)
                    return@ExpressiveButton
                  }
                  scope.launch {
                    busy = true
                    try {
                      AppGraph.webDavRepository.testConnection()
                        .onSuccess { statusMsg = resources.getString(R.string.setting_webdav_test_ok) }
                        .onFailure {
                          statusMsg = resources.getString(R.string.setting_webdav_action_fail)
                            .replace("{msg}", it.message ?: "Error")
                        }
                    } catch (ce: CancellationException) {
                      throw ce
                    } finally {
                      busy = false
                    }
                  }
                },
                modifier = Modifier.weight(1f).testTag("webdav_test_btn"),
              )
              ExpressiveButton(
                text = stringResource(R.string.setting_webdav_backup_btn),
                icon = Icons.Rounded.CloudUpload,
                variant = ExpressiveButtonVariant.Filled,
                size = ExpressiveButtonSize.Sm,
                enabled = !busy,
                onClick = {
                  commitDavInputs()
                  if (davUrl.isBlank()) {
                    statusMsg = resources.getString(R.string.settings_webdav_need_url)
                    return@ExpressiveButton
                  }
                  scope.launch {
                    busy = true
                    try {
                      AppGraph.appScope.async { AppGraph.webDavRepository.uploadBackup() }.await()
                        .onSuccess { statusMsg = resources.getString(R.string.setting_webdav_backup_ok) }
                        .onFailure {
                          statusMsg = resources.getString(R.string.setting_webdav_action_fail)
                            .replace("{msg}", it.message ?: "Error")
                        }
                    } catch (ce: CancellationException) {
                      throw ce
                    } finally {
                      busy = false
                    }
                  }
                },
                modifier = Modifier.weight(1f).testTag("webdav_backup_btn"),
              )
            }
            ExpressiveButton(
              text = stringResource(R.string.setting_webdav_restore_btn),
              variant = ExpressiveButtonVariant.Tonal,
              size = ExpressiveButtonSize.Sm,
              enabled = !busy,
              onClick = {
                commitDavInputs()
                if (davUrl.isBlank()) {
                  statusMsg = resources.getString(R.string.settings_webdav_need_url)
                  return@ExpressiveButton
                }
                scope.launch {
                  busy = true
                  try {
                    AppGraph.webDavRepository.listSnapshots()
                      .onSuccess { showSnapshotDialog = true }
                      .onFailure {
                        statusMsg = resources.getString(R.string.setting_webdav_action_fail)
                          .replace("{msg}", it.message ?: "Error")
                      }
                  } catch (ce: CancellationException) {
                    throw ce
                  } finally {
                    busy = false
                  }
                }
              },
              modifier = Modifier.fillMaxWidth().testTag("webdav_restore_btn"),
            )
          }
        }
      }

      // 3. Xmusic Cloud Sync (Self-hosted Multi-Device Sync)
      item {
        Surface(
          shape = RoundedCornerShape(XmusicRadius.md),
          color = scheme.surfaceContainerHigh,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(XmusicSpacing.md),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(
                text = stringResource(R.string.settings_cloud_sync_title),
                color = scheme.onSurface,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
              )
              Text(
                text = when {
                  syncState.isSyncing -> stringResource(R.string.settings_cloud_sync_syncing)
                  syncState.isConnected -> stringResource(R.string.settings_sync_connected)
                  syncState.isConnecting -> stringResource(R.string.settings_sync_connecting)
                  syncState.isPaired -> stringResource(R.string.settings_cloud_sync_paired_offline)
                  else -> stringResource(R.string.sync_status_disabled)
                },
                color = if (syncState.isConnected || syncState.isSyncing) scheme.primary else scheme.onSurfaceVariant,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("sync_status_badge"),
              )
            }

            if (!syncState.isPaired) {
              XmusicFilledTextField(
                value = syncHost,
                onValueChange = { syncHost = it },
                label = { Text(stringResource(R.string.setting_sync_host_label)) },
                placeholder = { Text(stringResource(R.string.settings_cloud_sync_url_placeholder)) },
                singleLine = true,
                modifier = Modifier
                  .fillMaxWidth()
                  .testTag("sync_host_input"),
              )
              XmusicFilledTextField(
                value = syncCode,
                onValueChange = { syncCode = it },
                label = { Text(stringResource(R.string.settings_cloud_sync_secret_label)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier
                  .fillMaxWidth()
                  .testTag("sync_code_input"),
              )
              XmusicFilledTextField(
                value = syncDeviceName,
                onValueChange = { syncDeviceName = it },
                label = { Text(stringResource(R.string.settings_cloud_sync_device_name_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
              )
            } else {
              Text(
                text = "${syncState.serverUrl} · ${syncState.deviceName}",
                color = scheme.onSurfaceVariant,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              if (syncState.lastSyncAt > 0L) {
                val formatted = remember(syncState.lastSyncAt) {
                  SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(syncState.lastSyncAt))
                }
                Text(
                  text = stringResource(R.string.settings_cloud_sync_last_sync, formatted),
                  color = scheme.onSurfaceVariant,
                  fontSize = 11.5.sp,
                )
              }
              Text(
                text = stringResource(R.string.settings_cloud_sync_modules_title),
                color = scheme.onSurface,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 4.dp),
              )
              val moduleLabels = listOf(
                XmusicSyncClient.MODULE_PLAYLISTS to R.string.settings_cloud_sync_mod_playlists,
                XmusicSyncClient.MODULE_LISTENING_STATS to R.string.settings_cloud_sync_mod_stats,
                XmusicSyncClient.MODULE_SETTINGS to R.string.settings_cloud_sync_mod_settings,
                XmusicSyncClient.MODULE_EQ_PROFILES to R.string.settings_cloud_sync_mod_eq,
                XmusicSyncClient.MODULE_DISLIKE_RULES to R.string.settings_cloud_sync_mod_dislike,
                XmusicSyncClient.MODULE_USER_APIS to R.string.settings_cloud_sync_mod_user_apis,
              )
              moduleLabels.forEach { (modKey, labelRes) ->
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                  Text(
                    text = stringResource(labelRes),
                    color = scheme.onSurface,
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f),
                  )
                  ExpressiveSwitch(
                    checked = modKey in syncState.enabledModules,
                    onCheckedChange = { enabled ->
                      AppGraph.xmusicSyncClient.setModuleEnabled(modKey, enabled)
                    },
                  )
                }
              }
            }

            if (syncState.lastError != null) {
              Text(
                text = syncState.lastError.orEmpty(),
                color = scheme.error,
                fontSize = 12.sp,
              )
            }

            if (!syncState.isPaired) {
              ExpressiveButton(
                text = stringResource(R.string.settings_sync_connect),
                icon = Icons.Rounded.Sync,
                iconMotion = ExpressiveIconMotion.SpinFull,
                variant = ExpressiveButtonVariant.Filled,
                size = ExpressiveButtonSize.Sm,
                enabled = !syncState.isConnecting && syncHost.isNotBlank() && syncCode.isNotBlank(),
                onClick = {
                  AppGraph.xmusicSyncClient.pair(syncHost, syncCode, syncDeviceName)
                  syncCode = ""
                },
                modifier = Modifier.fillMaxWidth().testTag("sync_connect_btn"),
              )
            } else {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                ExpressiveButton(
                  text = stringResource(R.string.settings_sync_now),
                  icon = Icons.Rounded.Sync,
                  iconMotion = ExpressiveIconMotion.SpinFull,
                  variant = ExpressiveButtonVariant.Filled,
                  size = ExpressiveButtonSize.Sm,
                  enabled = !syncState.isSyncing,
                  onClick = { AppGraph.xmusicSyncClient.syncNow() },
                  modifier = Modifier.weight(1f).testTag("sync_now_btn"),
                )
                ExpressiveButton(
                  text = stringResource(R.string.settings_cloud_sync_unpair_btn),
                  variant = ExpressiveButtonVariant.Tonal,
                  size = ExpressiveButtonSize.Sm,
                  onClick = { showUnpairDialog = true },
                  modifier = Modifier.weight(1f).testTag("sync_disconnect_btn"),
                )
              }
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                ExpressiveButton(
                  text = stringResource(R.string.settings_cloud_sync_devices_btn),
                  variant = ExpressiveButtonVariant.Tonal,
                  size = ExpressiveButtonSize.Sm,
                  enabled = !busy,
                  onClick = {
                    scope.launch {
                      busy = true
                      try {
                        AppGraph.xmusicSyncClient.listDevices()
                          .onSuccess {
                            syncDevices = it
                            showDevicesDialog = true
                          }
                          .onFailure { statusMsg = resources.getString(R.string.settings_sync_failed, it.message ?: "Error") }
                      } finally {
                        busy = false
                      }
                    }
                  },
                  modifier = Modifier.weight(1f),
                )
                ExpressiveButton(
                  text = stringResource(R.string.settings_cloud_sync_history_btn),
                  variant = ExpressiveButtonVariant.Tonal,
                  size = ExpressiveButtonSize.Sm,
                  enabled = !busy,
                  onClick = {
                    val targetMod = XmusicSyncClient.MODULE_PLAYLISTS
                    historyJob?.cancel()
                    historyModule = targetMod
                    historyList = emptyList()
                    historyLoadedModule = null
                    historyError = null
                    historyLoading = true
                    showHistoryDialog = true
                    historyJob = scope.launch {
                      try {
                        AppGraph.xmusicSyncClient.fetchModuleHistory(targetMod)
                          .onSuccess {
                            if (historyModule == targetMod) {
                              historyList = it
                              historyLoadedModule = targetMod
                            }
                          }
                          .onFailure {
                            if (historyModule == targetMod) {
                              historyError = it.message ?: "Error"
                            }
                          }
                      } catch (ce: CancellationException) {
                        throw ce
                      } finally {
                        if (historyModule == targetMod) historyLoading = false
                      }
                    }
                  },
                  modifier = Modifier.weight(1f),
                )
              }
            }
          }
        }
      }
      }
    }
  }

  if (showSnapshotDialog) {
    XmusicDialog(
      onDismissRequest = { showSnapshotDialog = false },
      title = stringResource(R.string.settings_webdav_pick_snapshot),
      confirmText = stringResource(R.string.common_cancel),
      onConfirm = { showSnapshotDialog = false },
    ) {
      if (davSnapshots.isEmpty()) {
        Text(stringResource(R.string.setting_webdav_empty_snapshots))
      } else {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          davSnapshots.take(8).forEach { snap ->
            Surface(
              shape = RoundedCornerShape(XmusicRadius.sm),
              color = scheme.surfaceContainerHighest,
              modifier = Modifier
                .fillMaxWidth()
                .clickable {
                  showSnapshotDialog = false
                  pendingRestoreSnapshot = snap
                },
            ) {
              Text(
                text = snap.name,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(10.dp),
              )
            }
          }
        }
      }
    }
  }

  val restoreTarget = pendingRestoreSnapshot
  if (restoreTarget != null) {
    XmusicDialog(
      onDismissRequest = { pendingRestoreSnapshot = null },
      title = stringResource(R.string.setting_webdav_restore_btn),
      confirmText = stringResource(R.string.common_confirm),
      onConfirm = {
        pendingRestoreSnapshot = null
        scope.launch {
          busy = true
          try {
            AppGraph.appScope.async { AppGraph.webDavRepository.restoreSnapshot(restoreTarget) }.await()
              .onSuccess { statusMsg = resources.getString(R.string.setting_webdav_restore_ok) }
              .onFailure {
                statusMsg = resources.getString(R.string.setting_webdav_action_fail)
                  .replace("{msg}", it.message ?: "Error")
              }
          } catch (ce: CancellationException) {
            throw ce
          } finally {
            busy = false
          }
        }
      },
      dismissText = stringResource(R.string.common_cancel),
    ) {
      Text(
        stringResource(R.string.setting_webdav_restore_confirm)
          .replace("{name}", restoreTarget.name),
      )
    }
  }

  if (showUnpairDialog) {
    XmusicDialog(
      onDismissRequest = { showUnpairDialog = false },
      title = stringResource(R.string.settings_cloud_sync_unpair_btn),
      confirmText = stringResource(R.string.common_confirm),
      isDestructive = true,
      onConfirm = {
        showUnpairDialog = false
        AppGraph.xmusicSyncClient.unpair()
      },
      dismissText = stringResource(R.string.common_cancel),
    ) {
      Text(stringResource(R.string.settings_cloud_sync_unpair_confirm))
    }
  }

  if (showDevicesDialog) {
    XmusicDialog(
      onDismissRequest = { showDevicesDialog = false },
      title = stringResource(R.string.settings_cloud_sync_devices_title),
      confirmText = stringResource(R.string.common_cancel),
      onConfirm = { showDevicesDialog = false },
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        syncDevices.forEach { dev ->
          Surface(
            shape = RoundedCornerShape(XmusicRadius.sm),
            color = scheme.surfaceContainerHighest,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = dev.name + if (dev.online) " · ●" else "",
                  fontSize = 13.sp,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = dev.id,
                  fontSize = 11.sp,
                  color = scheme.onSurfaceVariant,
                )
              }
              ExpressiveButton(
                text = stringResource(R.string.settings_cloud_sync_revoke_btn),
                variant = ExpressiveButtonVariant.Destructive,
                size = ExpressiveButtonSize.Sm,
                onClick = {
                  val devId = dev.id
                  scope.launch {
                    AppGraph.appScope.async {
                      AppGraph.xmusicSyncClient.revokeDevice(devId)
                    }.await()
                    AppGraph.xmusicSyncClient.listDevices().onSuccess { syncDevices = it }
                  }
                },
              )
            }
          }
        }
      }
    }
  }

  if (showHistoryDialog) {
    XmusicDialog(
      onDismissRequest = {
        historyJob?.cancel()
        showHistoryDialog = false
      },
      title = stringResource(R.string.settings_cloud_sync_history_title),
      confirmText = stringResource(R.string.common_cancel),
      onConfirm = {
        historyJob?.cancel()
        showHistoryDialog = false
      },
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ExpressiveButtonGroup(
          options = listOf(
            ExpressiveGroupOption(
              XmusicSyncClient.MODULE_PLAYLISTS,
              stringResource(R.string.settings_cloud_sync_mod_playlists),
            ),
            ExpressiveGroupOption(
              XmusicSyncClient.MODULE_SETTINGS,
              stringResource(R.string.settings_cloud_sync_mod_settings),
            ),
          ),
          selectedId = historyModule,
          onSelect = { modKey ->
            historyJob?.cancel()
            historyModule = modKey
            historyList = emptyList()
            historyLoadedModule = null
            historyError = null
            historyLoading = true
            historyJob = scope.launch {
              try {
                AppGraph.xmusicSyncClient.fetchModuleHistory(modKey)
                  .onSuccess {
                    if (historyModule == modKey) {
                      historyList = it
                      historyLoadedModule = modKey
                    }
                  }
                  .onFailure {
                    if (historyModule == modKey) {
                      historyError = it.message ?: "Error"
                    }
                  }
              } catch (ce: CancellationException) {
                throw ce
              } finally {
                if (historyModule == modKey) historyLoading = false
              }
            }
          },
          containerColor = scheme.surfaceContainerHighest,
          modifier = Modifier.fillMaxWidth(),
        )
        if (historyLoading) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.Center,
          ) {
            XmusicLoadingIndicator(size = 24.dp, contained = false)
          }
        } else if (historyError != null) {
          Text(
            text = resources.getString(R.string.settings_sync_failed, historyError ?: "Error"),
            color = scheme.error,
            fontSize = 12.5.sp,
          )
        } else if (historyList.isEmpty()) {
          Text(stringResource(R.string.settings_cloud_sync_history_empty))
        } else {
          val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
          val canRollback = !historyLoading && historyLoadedModule == historyModule && !busy
          historyList.take(8).forEach { item ->
            Surface(
              shape = RoundedCornerShape(XmusicRadius.sm),
              color = scheme.surfaceContainerHighest,
              modifier = Modifier.fillMaxWidth(),
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = "r${item.revision} · ${fmt.format(Date(item.createdAt))}",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                  )
                  Text(
                    text = "${item.deviceId} (${item.sizeBytes} B)",
                    fontSize = 11.sp,
                    color = scheme.onSurfaceVariant,
                  )
                }
                ExpressiveButton(
                  text = stringResource(R.string.settings_cloud_sync_rollback_btn),
                  variant = ExpressiveButtonVariant.Tonal,
                  size = ExpressiveButtonSize.Sm,
                  enabled = canRollback,
                  onClick = {
                    val targetMod = historyModule
                    historyJob?.cancel()
                    showHistoryDialog = false
                    val rev = item.revision
                    scope.launch {
                      busy = true
                      try {
                        AppGraph.appScope.async {
                          AppGraph.xmusicSyncClient.rollbackModule(targetMod, rev)
                        }.await()
                          .onSuccess { newRev ->
                            statusMsg = resources.getString(R.string.settings_cloud_sync_rollback_ok, newRev)
                          }
                          .onFailure {
                            statusMsg = resources.getString(R.string.settings_sync_failed, it.message ?: "Error")
                          }
                      } finally {
                        busy = false
                      }
                    }
                  },
                )
              }
            }
          }
        }
      }
    }
  }
}
