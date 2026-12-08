package cn.toside.music.mobile.ui.dialog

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
import cn.toside.music.mobile.ui.components.m3e.XmusicFilledTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import cn.toside.music.mobile.R
import cn.toside.music.mobile.core.AppGraph
import cn.toside.music.mobile.data.backup.WebDavSnapshot
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButton
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonSize
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonVariant
import cn.toside.music.mobile.ui.components.m3e.ExpressiveSwitch
import cn.toside.music.mobile.ui.components.m3e.XmusicBottomSheet
import cn.toside.music.mobile.ui.theme.SyncDialogSystemBars
import cn.toside.music.mobile.ui.theme.XmusicRadius
import cn.toside.music.mobile.ui.theme.XmusicSpacing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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

  val davConfig by AppGraph.webDavRepository.config.collectAsState()
  val davSnapshots by AppGraph.webDavRepository.snapshots.collectAsState()
  val syncState by AppGraph.lxSyncClient.state.collectAsState()

  var davUrl by remember(davConfig.url) { mutableStateOf(davConfig.url) }
  var davUser by remember(davConfig.username) { mutableStateOf(davConfig.username) }
  var davPass by remember(davConfig.password) { mutableStateOf(davConfig.password) }
  var davDir by remember(davConfig.remoteDir) { mutableStateOf(davConfig.remoteDir) }

  var syncHost by remember(syncState.host) { mutableStateOf(syncState.host) }
  var syncCode by remember { mutableStateOf("") }

  var statusMsg by remember { mutableStateOf<String?>(null) }
  var busy by remember { mutableStateOf(false) }
  var showSnapshotDialog by remember { mutableStateOf(false) }
  var pendingRestoreSnapshot by remember { mutableStateOf<WebDavSnapshot?>(null) }
  var contentReady by remember { mutableStateOf(false) }

  LaunchedEffect(Unit) {
    withFrameNanos {}
    contentReady = true
  }

  val importLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument(),
  ) { uri ->
    if (uri != null) {
      AppGraph.appScope.launch(Dispatchers.Main) {
        busy = true
        try {
          AppGraph.backupRepository.importBackupFromUri(uri)
          statusMsg = resources.getString(R.string.settings_backup_full_restored)
        } catch (ce: CancellationException) {
          throw ce
        } catch (err: Exception) {
          statusMsg = resources.getString(R.string.settings_backup_failed, err.message ?: "Error")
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
      AppGraph.appScope.launch(Dispatchers.Main) {
        busy = true
        try {
          AppGraph.backupRepository.exportAllToUri(uri)
          val displayName = uri.lastPathSegment?.substringAfterLast('/') ?: "xmusic-backup.json"
          statusMsg = resources.getString(R.string.settings_backup_full_saved, displayName)
        } catch (ce: CancellationException) {
          throw ce
        } catch (err: Exception) {
          statusMsg = resources.getString(R.string.settings_backup_failed, err.message ?: "Error")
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
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = stringResource(R.string.setting_backup),
            color = scheme.onSurface,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
          )
          IconButton(onClick = { sheetScope.dismiss() }) {
            Icon(Icons.Rounded.Close, contentDescription = null, tint = scheme.onSurfaceVariant)
          }
        }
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
                  AppGraph.appScope.launch(Dispatchers.Main) {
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
                  AppGraph.appScope.launch(Dispatchers.Main) {
                    busy = true
                    try {
                      AppGraph.webDavRepository.uploadBackup()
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
                AppGraph.appScope.launch(Dispatchers.Main) {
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

      // 3. LX Music Sync Client v4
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
                text = stringResource(R.string.setting_sync),
                color = scheme.onSurface,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
              )
              Text(
                text = if (syncState.isConnected) {
                  stringResource(R.string.settings_sync_connected)
                } else if (syncState.isConnecting) {
                  stringResource(R.string.settings_sync_connecting)
                } else {
                  stringResource(R.string.sync_status_disabled)
                },
                color = if (syncState.isConnected) scheme.primary else scheme.onSurfaceVariant,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("sync_status_badge"),
              )
            }
            XmusicFilledTextField(
              value = syncHost,
              onValueChange = { syncHost = it },
              label = { Text(stringResource(R.string.setting_sync_host_label)) },
              placeholder = { Text(stringResource(R.string.setting_sync_host_value_tip)) },
              singleLine = true,
              modifier = Modifier
                .fillMaxWidth()
                .testTag("sync_host_input"),
            )
            XmusicFilledTextField(
              value = syncCode,
              onValueChange = { syncCode = it },
              label = { Text(stringResource(R.string.setting_sync_code_label)) },
              placeholder = { Text(stringResource(R.string.setting_sync_code_input_tip)) },
              singleLine = true,
              modifier = Modifier
                .fillMaxWidth()
                .testTag("sync_code_input"),
            )
            if (syncState.lastError != null) {
              Text(
                text = syncState.lastError.orEmpty(),
                color = scheme.error,
                fontSize = 12.sp,
              )
            }
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              if (!syncState.isConnected) {
                ExpressiveButton(
                  text = stringResource(R.string.settings_sync_connect),
                  icon = Icons.Rounded.Sync,
                  variant = ExpressiveButtonVariant.Filled,
                  size = ExpressiveButtonSize.Sm,
                  enabled = !syncState.isConnecting && syncHost.isNotBlank(),
                  onClick = { AppGraph.lxSyncClient.connect(syncHost, syncCode) },
                  modifier = Modifier.fillMaxWidth().testTag("sync_connect_btn"),
                )
              } else {
                ExpressiveButton(
                  text = stringResource(R.string.settings_sync_now),
                  icon = Icons.Rounded.Sync,
                  variant = ExpressiveButtonVariant.Filled,
                  size = ExpressiveButtonSize.Sm,
                  onClick = { AppGraph.lxSyncClient.requestSyncNow() },
                  modifier = Modifier.weight(1f).testTag("sync_now_btn"),
                )
                ExpressiveButton(
                  text = stringResource(R.string.settings_sync_disconnect),
                  variant = ExpressiveButtonVariant.Tonal,
                  size = ExpressiveButtonSize.Sm,
                  onClick = { AppGraph.lxSyncClient.disconnect() },
                  modifier = Modifier.weight(1f).testTag("sync_disconnect_btn"),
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
    AlertDialog(
      onDismissRequest = { showSnapshotDialog = false },
      modifier = Modifier.semantics { testTagsAsResourceId = true },
      title = { Text(stringResource(R.string.settings_webdav_pick_snapshot)) },
      text = {
        if (davSnapshots.isEmpty()) {
          Text(stringResource(R.string.setting_webdav_empty_snapshots))
        } else {
          Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            davSnapshots.take(8).forEach { snap ->
              Surface(
                shape = RoundedCornerShape(XmusicRadius.sm),
                color = scheme.surfaceContainerHigh,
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
      },
      confirmButton = {
        TextButton(onClick = { showSnapshotDialog = false }) {
          Text(stringResource(R.string.common_cancel))
        }
      },
    )
  }

  val restoreTarget = pendingRestoreSnapshot
  if (restoreTarget != null) {
    AlertDialog(
      onDismissRequest = { pendingRestoreSnapshot = null },
      modifier = Modifier.semantics { testTagsAsResourceId = true },
      title = { Text(stringResource(R.string.setting_webdav_restore_btn)) },
      text = {
        Text(
          stringResource(R.string.setting_webdav_restore_confirm)
            .replace("{name}", restoreTarget.name),
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            pendingRestoreSnapshot = null
            AppGraph.appScope.launch(Dispatchers.Main) {
              busy = true
              try {
                AppGraph.webDavRepository.restoreSnapshot(restoreTarget)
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
        ) {
          Text(stringResource(R.string.common_confirm))
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingRestoreSnapshot = null }) {
          Text(stringResource(R.string.common_cancel))
        }
      },
    )
  }
}
