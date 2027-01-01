package org.feyrel.calendar.ui.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.feyrel.calendar.BuildConfig
import org.feyrel.calendar.R
import org.feyrel.calendar.data.local.SyncStateRow
import org.feyrel.calendar.data.prefs.SyncSchedule
import org.feyrel.calendar.data.prefs.SyncScheduleMode
import org.feyrel.calendar.model.SyncConflict
import org.feyrel.calendar.rememberActiveLocale
import org.feyrel.calendar.sync.AppSyncManager
import org.feyrel.calendar.sync.SyncProviderKind
import org.feyrel.calendar.sync.SyncTarget
import org.feyrel.calendar.ui.SyncSetupStep
import org.feyrel.calendar.ui.SyncSetupUiState
import org.feyrel.calendar.ui.formatSyncTimestamp
import org.feyrel.calendar.ui.formatTime
import org.feyrel.calendar.ui.icons.ExpandLess
import org.feyrel.calendar.ui.icons.ExpandMore
import org.feyrel.calendar.ui.icons.Icons
import org.feyrel.calendar.ui.icons.Schedule
import org.feyrel.calendar.ui.sheets.formatEventDuration
import org.feyrel.calendar.ui.theme.AppAlertDialog
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SyncSettingsContent(
    syncState: SyncStateRow?,
    syncSetupState: SyncSetupUiState = SyncSetupUiState(),
    conflicts: List<SyncConflict>,
    isSyncing: Boolean,
    onStartDropboxSignIn: (appKey: String) -> String?,
    onStartNextcloudSignIn: (serverAddress: String, allowInsecureHttp: Boolean, onOpenBrowser: (String) -> Unit) -> Unit,
    onCancelNextcloudSignIn: () -> Unit,
    onConnectWebDav: (SyncTarget) -> Unit,
    onCompletePassphrase: (String) -> Unit,
    onBackToStorageSelection: () -> Unit,
    onClearSetupError: () -> Unit = {},
    onSyncNow: () -> Unit,
    onDisconnect: () -> Unit,
    onResolveKeepLocal: (String) -> Unit,
    onResolveKeepRemote: (String) -> Unit,
    onResolveKeepBoth: (String) -> Unit,
    syncSchedule: SyncSchedule = SyncSchedule.Default,
    onSyncScheduleChange: (SyncSchedule) -> Unit = {},
    use24HourTime: Boolean = true,
) {
    val activeProvider = SyncProviderKind.fromName(syncState?.providerType)
    val enabled = syncState?.enabled == true && activeProvider != null

    var initializedFromState by rememberSaveable { mutableStateOf(syncState != null) }
    var selectedProvider by rememberSaveable {
        mutableStateOf(activeProvider ?: SyncProviderKind.DROPBOX)
    }
    var customDropboxAppKey by rememberSaveable { mutableStateOf(syncState?.dropboxAppKey.orEmpty()) }
    var nextcloudServer by rememberSaveable { mutableStateOf("") }
    var serverUrl by rememberSaveable { mutableStateOf(syncState?.serverUrl.orEmpty()) }
    var username by rememberSaveable { mutableStateOf(syncState?.username.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var remotePath by rememberSaveable { mutableStateOf(syncState?.remotePath?.ifBlank { "feyrel-calendar" } ?: "feyrel-calendar") }
    var allowHttpDebug by rememberSaveable { mutableStateOf(syncState?.allowInsecureHttpDebug ?: false) }
    var webDavAdvancedExpanded by rememberSaveable { mutableStateOf(false) }
    var detailsExpanded by rememberSaveable { mutableStateOf(false) }

    var passphrase by remember { mutableStateOf("") }
    var confirmPassphrase by remember { mutableStateOf("") }
    var localBrowserError by remember { mutableStateOf<String?>(null) }

    val context = LocalContext.current
    val locale = rememberActiveLocale()

    LaunchedEffect(syncState) {
        val state = syncState ?: return@LaunchedEffect
        if (!initializedFromState) {
            initializedFromState = true
            SyncProviderKind.fromName(state.providerType)?.let { kind ->
                selectedProvider = kind
            }
            if (state.serverUrl.isNotBlank()) serverUrl = state.serverUrl
            if (state.username.isNotBlank()) username = state.username
            if (state.remotePath.isNotBlank()) remotePath = state.remotePath
            allowHttpDebug = state.allowInsecureHttpDebug
            state.dropboxAppKey?.takeIf { it.isNotBlank() }?.let { key ->
                customDropboxAppKey = key
            }
        }
    }

    LaunchedEffect(enabled) {
        if (enabled) {
            password = ""
            passphrase = ""
            confirmPassphrase = ""
            localBrowserError = null
        }
    }

    LaunchedEffect(syncSetupState.step) {
        if (syncSetupState.step is SyncSetupStep.ConnectStorage) {
            passphrase = ""
            confirmPassphrase = ""
        }
    }

    fun openBrowser(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            localBrowserError = null
        } catch (_: ActivityNotFoundException) {
            localBrowserError = context.getString(R.string.sync_dropbox_no_browser)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (enabled) {
            val provider = checkNotNull(activeProvider)
            // Connected status card
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val primaryStatus = when {
                        isSyncing -> stringResource(R.string.sync_status_syncing)
                        syncState?.lastSyncedAtUtc != null -> {
                            val ts = formatSyncTimestamp(
                                Instant.ofEpochMilli(syncState.lastSyncedAtUtc).atZone(ZoneId.systemDefault()),
                                use24HourTime,
                                locale,
                            )
                            stringResource(R.string.sync_status_synced, ts)
                        }
                        else -> syncState?.lastStatus ?: stringResource(R.string.sync_not_configured)
                    }
                    Text(
                        text = primaryStatus,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )

                    val locationDetail = when (provider) {
                        SyncProviderKind.DROPBOX -> {
                            val sub = syncState?.remotePath.orEmpty()
                            if (sub.isBlank()) stringResource(R.string.sync_dropbox_location)
                            else stringResource(R.string.sync_dropbox_location_sub, sub)
                        }
                        SyncProviderKind.NEXTCLOUD -> {
                            val raw = syncState?.serverUrl.orEmpty()
                            raw.toHttpUrlOrNull()?.host ?: raw
                        }
                        SyncProviderKind.WEBDAV -> {
                            "${syncState?.serverUrl?.trimEnd('/')}/${syncState?.remotePath}"
                        }
                    }
                    Text(
                        text = "${provider.localizedLabel()} · $locationDetail",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    syncState?.lastError?.let { err ->
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }

                    if (!syncState?.vaultId.isNullOrBlank()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { detailsExpanded = !detailsExpanded }
                                .padding(top = 2.dp, bottom = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (detailsExpanded) {
                                    stringResource(R.string.sync_details_hide)
                                } else {
                                    stringResource(R.string.sync_details_show)
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Icon(
                                imageVector = if (detailsExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        AnimatedVisibility(visible = detailsExpanded) {
                            Text(
                                text = stringResource(
                                    R.string.sync_vault_epoch,
                                    syncState?.vaultId.orEmpty(),
                                    syncState?.maxEpoch ?: 0,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // Unresolved conflicts section (never silently discarded)
            if (conflicts.isNotEmpty()) {
                ConflictsSection(
                    conflicts = conflicts,
                    onResolveKeepLocal = onResolveKeepLocal,
                    onResolveKeepRemote = onResolveKeepRemote,
                    onResolveKeepBoth = onResolveKeepBoth,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                SyncActionButton(
                    text = stringResource(R.string.sync_now),
                    loadingText = stringResource(R.string.sync_status_syncing),
                    loading = isSyncing,
                    enabled = !isSyncing,
                    onClick = onSyncNow,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    onClick = onDisconnect,
                    enabled = !isSyncing,
                    modifier = Modifier.height(48.dp),
                ) {
                    Text(stringResource(R.string.sync_disconnect))
                }
            }

            SyncScheduleCard(
                schedule = syncSchedule,
                use24HourTime = use24HourTime,
                locale = locale,
                onScheduleChange = onSyncScheduleChange,
            )

            val schedulePrefix = when (syncSchedule.mode) {
                SyncScheduleMode.MANUAL -> stringResource(R.string.sync_summary_schedule_manual)
                SyncScheduleMode.INTERVAL -> stringResource(
                    R.string.sync_summary_schedule_interval,
                    formatEventDuration(context, syncSchedule.intervalMinutes),
                )
                SyncScheduleMode.DAILY -> stringResource(
                    R.string.sync_summary_schedule_daily,
                    formatTime(LocalTime.of(syncSchedule.dailyHour, syncSchedule.dailyMinute), use24HourTime, locale),
                )
            }
            val folderName = syncState?.remotePath?.ifBlank { "feyrel-calendar" } ?: "feyrel-calendar"
            val summary = when (provider) {
                SyncProviderKind.DROPBOX -> stringResource(R.string.sync_summary_dropbox, schedulePrefix)
                SyncProviderKind.NEXTCLOUD -> stringResource(R.string.sync_summary_nextcloud, schedulePrefix)
                SyncProviderKind.WEBDAV -> stringResource(R.string.sync_summary_webdav, schedulePrefix, folderName)
            }
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            // Disconnected: 2-step setup
            if (conflicts.isNotEmpty()) {
                ConflictsSection(
                    conflicts = conflicts,
                    onResolveKeepLocal = onResolveKeepLocal,
                    onResolveKeepRemote = onResolveKeepRemote,
                    onResolveKeepBoth = onResolveKeepBoth,
                )
            }

            when (val step = syncSetupState.step) {
                is SyncSetupStep.EnterPassphrase -> {
                    val prepared = step.prepared
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = prepared.providerKind.localizedLabel(),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = prepared.displayLocation,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(
                                enabled = !isSyncing,
                                onClick = {
                                    passphrase = ""
                                    confirmPassphrase = ""
                                    localBrowserError = null
                                    onBackToStorageSelection()
                                },
                            ) {
                                Text(stringResource(R.string.sync_step2_change))
                            }
                        }
                    }

                    SettingsSectionCard {
                        Text(
                            text = if (prepared.vaultExists) {
                                stringResource(R.string.sync_step2_unlock_title)
                            } else {
                                stringResource(R.string.sync_step2_create_title)
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (prepared.vaultExists) {
                                stringResource(R.string.sync_step2_unlock_body)
                            } else {
                                stringResource(R.string.sync_step2_create_body)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        SyncField(
                            label = stringResource(R.string.sync_passphrase_label),
                            value = passphrase,
                            secret = true,
                            hint = stringResource(R.string.sync_passphrase_hint),
                        ) {
                            passphrase = it
                            onClearSetupError()
                        }
                        if (!prepared.vaultExists) {
                            SyncField(
                                label = stringResource(R.string.sync_passphrase_confirm_label),
                                value = confirmPassphrase,
                                secret = true,
                            ) {
                                confirmPassphrase = it
                                onClearSetupError()
                            }
                        }
                    }

                    val mismatch = !prepared.vaultExists &&
                        confirmPassphrase.isNotEmpty() &&
                        passphrase != confirmPassphrase
                    val errorText = syncSetupState.setupError
                        ?: if (mismatch) stringResource(R.string.sync_passphrase_mismatch) else null
                    errorText?.let { err ->
                        Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    if (errorText == null && passphrase.length < 8) {
                        Text(
                            text = stringResource(R.string.sync_missing_passphrase),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    val canComplete = !isSyncing &&
                        passphrase.length >= 8 &&
                        (prepared.vaultExists || passphrase == confirmPassphrase)
                    SyncActionButton(
                        text = if (prepared.vaultExists) {
                            stringResource(R.string.sync_unlock_button)
                        } else {
                            stringResource(R.string.sync_create_vault_button)
                        },
                        loadingText = if (prepared.vaultExists) {
                            stringResource(R.string.sync_unlocking)
                        } else {
                            stringResource(R.string.sync_creating_vault)
                        },
                        loading = isSyncing,
                        enabled = canComplete,
                        onClick = { onCompletePassphrase(passphrase) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                SyncSetupStep.ConnectStorage -> {
                    Text(
                        text = stringResource(R.string.sync_e2ee_intro),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Text(stringResource(R.string.sync_method_label), style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SyncProviderKind.entries.forEach { kind ->
                            FilterChip(
                                selected = kind == selectedProvider,
                                enabled = !syncSetupState.isConnecting && !syncSetupState.waitingForNextcloudApproval,
                                onClick = {
                                    selectedProvider = kind
                                    localBrowserError = null
                                    onClearSetupError()
                                },
                                label = { Text(kind.localizedLabel()) },
                            )
                        }
                    }

                    when (selectedProvider) {
                        SyncProviderKind.DROPBOX -> {
                            val embeddedKey = BuildConfig.DROPBOX_APP_KEY
                            val effectiveKey = embeddedKey.ifBlank { customDropboxAppKey.trim() }
                            SettingsSectionCard {
                                Text(
                                    text = stringResource(R.string.sync_dropbox_intro),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (embeddedKey.isBlank()) {
                                    Text(
                                        text = stringResource(R.string.sync_dropbox_no_key_note),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    SyncField(
                                        label = stringResource(R.string.sync_dropbox_app_key_label),
                                        value = customDropboxAppKey,
                                    ) {
                                        customDropboxAppKey = it
                                        localBrowserError = null
                                        onClearSetupError()
                                    }
                                }
                                SyncActionButton(
                                    text = stringResource(R.string.sync_dropbox_signin),
                                    loadingText = stringResource(R.string.sync_dropbox_connecting),
                                    loading = syncSetupState.isConnecting,
                                    enabled = !syncSetupState.isConnecting && effectiveKey.isNotBlank(),
                                    onClick = {
                                        localBrowserError = null
                                        onStartDropboxSignIn(effectiveKey)?.let(::openBrowser)
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }

                        SyncProviderKind.NEXTCLOUD -> {
                            SettingsSectionCard {
                                Text(
                                    text = stringResource(R.string.sync_nextcloud_intro),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                SyncField(
                                    label = stringResource(R.string.sync_nextcloud_server_label),
                                    value = nextcloudServer,
                                    hint = stringResource(R.string.sync_nextcloud_server_hint),
                                ) {
                                    nextcloudServer = it
                                    localBrowserError = null
                                    onClearSetupError()
                                }
                                if (BuildConfig.DEV_BUILD) {
                                    DebugHttpSwitch(allowHttpDebug) { allowHttpDebug = it }
                                }
                                if (syncSetupState.waitingForNextcloudApproval) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        SyncSpinner(
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp),
                                            strokeWidth = 2.dp,
                                        )
                                        Text(
                                            text = stringResource(R.string.sync_nextcloud_waiting),
                                            style = MaterialTheme.typography.bodySmall,
                                            modifier = Modifier.weight(1f),
                                        )
                                        OutlinedButton(onClick = onCancelNextcloudSignIn) {
                                            Text(stringResource(R.string.sync_nextcloud_cancel))
                                        }
                                    }
                                } else {
                                    SyncActionButton(
                                        text = stringResource(R.string.sync_nextcloud_signin),
                                        loadingText = stringResource(R.string.sync_connecting_storage),
                                        loading = syncSetupState.isConnecting,
                                        enabled = !syncSetupState.isConnecting && nextcloudServer.isNotBlank(),
                                        onClick = {
                                            localBrowserError = null
                                            onStartNextcloudSignIn(nextcloudServer, allowHttpDebug, ::openBrowser)
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }

                        SyncProviderKind.WEBDAV -> {
                            SettingsSectionCard {
                                Text(
                                    text = stringResource(R.string.sync_webdav_intro),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                SyncField(
                                    label = stringResource(R.string.sync_webdav_url_label),
                                    value = serverUrl,
                                    hint = stringResource(R.string.sync_webdav_url_hint),
                                ) {
                                    serverUrl = it
                                    onClearSetupError()
                                }
                                SyncField(
                                    label = stringResource(R.string.sync_webdav_user_label),
                                    value = username,
                                ) {
                                    username = it
                                    onClearSetupError()
                                }
                                SyncField(
                                    label = stringResource(R.string.sync_webdav_pass_label),
                                    value = password,
                                    secret = true,
                                    hint = stringResource(R.string.sync_webdav_pass_hint),
                                ) {
                                    password = it
                                    onClearSetupError()
                                }

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { webDavAdvancedExpanded = !webDavAdvancedExpanded }
                                        .padding(vertical = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = stringResource(R.string.sync_advanced_options),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Icon(
                                        imageVector = if (webDavAdvancedExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                AnimatedVisibility(visible = webDavAdvancedExpanded) {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        SyncField(
                                            label = stringResource(R.string.sync_remote_folder_label),
                                            value = remotePath,
                                            hint = stringResource(R.string.sync_remote_folder_hint),
                                        ) { remotePath = it }
                                        if (BuildConfig.DEV_BUILD) {
                                            DebugHttpSwitch(allowHttpDebug) { allowHttpDebug = it }
                                        }
                                    }
                                }

                                SyncActionButton(
                                    text = stringResource(R.string.sync_connect_storage_button),
                                    loadingText = stringResource(R.string.sync_connecting_storage),
                                    loading = syncSetupState.isConnecting,
                                    enabled = !syncSetupState.isConnecting &&
                                        serverUrl.isNotBlank() &&
                                        username.isNotBlank() &&
                                        password.isNotBlank(),
                                    onClick = {
                                        onConnectWebDav(
                                            SyncTarget.WebDav(
                                                serverUrl = serverUrl,
                                                username = username,
                                                password = password,
                                                remotePath = remotePath,
                                                allowInsecureHttp = allowHttpDebug,
                                            ),
                                        )
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }

                    val errorText = localBrowserError ?: syncSetupState.setupError
                    errorText?.let { err ->
                        Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }

                    SyncScheduleCard(
                        schedule = syncSchedule,
                        use24HourTime = use24HourTime,
                        locale = locale,
                        onScheduleChange = onSyncScheduleChange,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun SyncScheduleCard(
    schedule: SyncSchedule,
    use24HourTime: Boolean,
    locale: Locale,
    onScheduleChange: (SyncSchedule) -> Unit,
) {
    val context = LocalContext.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    var customExpanded by rememberSaveable { mutableStateOf(false) }
    var customInput by remember(schedule.intervalMinutes) { mutableStateOf(schedule.intervalMinutes.toString()) }
    var showTimePicker by remember { mutableStateOf(false) }

    val dailyTime = LocalTime.of(schedule.dailyHour.coerceIn(0, 23), schedule.dailyMinute.coerceIn(0, 59))
    val formattedDailyTime = formatTime(dailyTime, use24HourTime, locale)
    val badgeText = when (schedule.mode) {
        SyncScheduleMode.MANUAL -> stringResource(R.string.sync_schedule_badge_manual)
        SyncScheduleMode.INTERVAL -> stringResource(
            R.string.sync_schedule_badge_interval,
            formatEventDuration(context, schedule.intervalMinutes),
        )
        SyncScheduleMode.DAILY -> stringResource(R.string.sync_schedule_badge_daily, formattedDailyTime)
    }

    SettingsSectionCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(role = Role.Button) { expanded = !expanded }
                .padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                Icon(
                    imageVector = Icons.Default.Schedule,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.sync_schedule_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier.padding(top = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        SyncScheduleMode.INTERVAL to R.string.sync_schedule_mode_interval,
                        SyncScheduleMode.DAILY to R.string.sync_schedule_mode_daily,
                        SyncScheduleMode.MANUAL to R.string.sync_schedule_mode_manual,
                    ).forEach { (mode, labelRes) ->
                        FilterChip(
                            selected = schedule.mode == mode,
                            onClick = {
                                if (mode != SyncScheduleMode.INTERVAL) customExpanded = false
                                onScheduleChange(schedule.copy(mode = mode))
                            },
                            label = { Text(stringResource(labelRes)) },
                        )
                    }
                }

                when (schedule.mode) {
                    SyncScheduleMode.INTERVAL -> {
                        val isPreset = schedule.intervalMinutes in SyncSchedule.PresetIntervalMinutes
                        val parsedCustom = customInput.trim().toIntOrNull()?.takeIf {
                            it in SyncSchedule.MIN_INTERVAL_MINUTES..SyncSchedule.MAX_INTERVAL_MINUTES
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            SyncSchedule.PresetIntervalMinutes.forEach { mins ->
                                FilterChip(
                                    selected = schedule.intervalMinutes == mins && !customExpanded,
                                    onClick = {
                                        customExpanded = false
                                        onScheduleChange(
                                            schedule.copy(mode = SyncScheduleMode.INTERVAL, intervalMinutes = mins),
                                        )
                                    },
                                    label = { Text(formatEventDuration(context, mins)) },
                                )
                            }
                            val customCd = stringResource(R.string.sync_schedule_custom_cd)
                            FilterChip(
                                selected = !isPreset || customExpanded,
                                onClick = {
                                    customInput = schedule.intervalMinutes.toString()
                                    customExpanded = !customExpanded
                                },
                                label = {
                                    Text(
                                        if (!isPreset) {
                                            stringResource(
                                                R.string.sync_schedule_custom_with_value,
                                                formatEventDuration(context, schedule.intervalMinutes),
                                            )
                                        } else {
                                            stringResource(R.string.sync_schedule_custom)
                                        },
                                    )
                                },
                                modifier = Modifier.semantics { contentDescription = customCd },
                            )
                        }

                        if (customExpanded) {
                            val minutesInputCd = stringResource(R.string.sync_schedule_minutes_cd)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedTextField(
                                    value = customInput,
                                    onValueChange = { customInput = it },
                                    label = { Text(stringResource(R.string.duration_minutes_label)) },
                                    singleLine = true,
                                    isError = customInput.isNotBlank() && parsedCustom == null,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier
                                        .weight(1f)
                                        .semantics { contentDescription = minutesInputCd },
                                )
                                Button(
                                    enabled = parsedCustom != null,
                                    onClick = {
                                        parsedCustom?.let { mins ->
                                            onScheduleChange(
                                                schedule.copy(mode = SyncScheduleMode.INTERVAL, intervalMinutes = mins),
                                            )
                                            customExpanded = false
                                        }
                                    },
                                    modifier = Modifier.height(48.dp),
                                ) {
                                    Text(stringResource(R.string.action_apply))
                                }
                            }
                            if (customInput.isNotBlank() && parsedCustom == null) {
                                Text(
                                    text = stringResource(R.string.duration_minutes_error),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }

                        if (schedule.intervalMinutes < AppSyncManager.MIN_WORKMANAGER_PERIODIC_MINUTES) {
                            Text(
                                text = stringResource(R.string.sync_schedule_short_interval_note),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    SyncScheduleMode.DAILY -> {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(role = Role.Button) { showTimePicker = true },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.sync_schedule_daily_time_label),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = formattedDailyTime,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Text(
                                        text = stringResource(R.string.sync_step2_change),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        Text(
                            text = stringResource(R.string.sync_schedule_daily_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    SyncScheduleMode.MANUAL -> {
                        Text(
                            text = stringResource(R.string.sync_schedule_manual_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    if (showTimePicker) {
        val timeState = rememberTimePickerState(
            initialHour = dailyTime.hour,
            initialMinute = dailyTime.minute,
            is24Hour = use24HourTime,
        )
        var useKeyboardInput by remember { mutableStateOf(false) }
        AppAlertDialog(
            onDismissRequest = { showTimePicker = false },
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.sync_schedule_daily_pick_time_title),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    TextButton(onClick = { useKeyboardInput = !useKeyboardInput }) {
                        Text(
                            text = if (useKeyboardInput) {
                                stringResource(R.string.editor_time_picker_dial)
                            } else {
                                stringResource(R.string.editor_time_picker_keyboard)
                            },
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            },
            text = {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    if (useKeyboardInput) {
                        TimeInput(state = timeState)
                    } else {
                        TimePicker(state = timeState)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onScheduleChange(
                            schedule.copy(
                                mode = SyncScheduleMode.DAILY,
                                dailyHour = timeState.hour,
                                dailyMinute = timeState.minute,
                            ),
                        )
                        showTimePicker = false
                    },
                ) {
                    Text(stringResource(R.string.editor_ok))
                }
            },
            dismissButton = {
                TextButton(onClick = { showTimePicker = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun ConflictsSection(
    conflicts: List<SyncConflict>,
    onResolveKeepLocal: (String) -> Unit,
    onResolveKeepRemote: (String) -> Unit,
    onResolveKeepBoth: (String) -> Unit,
) {
    Text(
        text = stringResource(R.string.sync_conflicts_header, conflicts.size),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.error,
    )
    conflicts.forEach { conflict ->
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(conflict.summary, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { onResolveKeepLocal(conflict.id) },
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.sync_keep_local)) }
                    OutlinedButton(
                        onClick = { onResolveKeepRemote(conflict.id) },
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.sync_keep_remote)) }
                    if (conflict.entityType == "EVENT") {
                        Button(
                            onClick = { onResolveKeepBoth(conflict.id) },
                            modifier = Modifier.weight(1f),
                        ) { Text(stringResource(R.string.sync_keep_both)) }
                    }
                }
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
}

@Composable
private fun SyncActionButton(
    text: String,
    loadingText: String,
    loading: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Keep primary colors visible while loading instead of dimming to a disabled grey button.
    Button(
        onClick = { if (!loading) onClick() },
        enabled = enabled || loading,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        modifier = modifier.height(48.dp),
    ) {
        if (loading) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SyncSpinner(
                    color = LocalContentColor.current,
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                )
                Text(
                    text = loadingText,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            Text(
                text = text,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SyncSpinner(
    modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current,
    strokeWidth: Dp = 2.dp,
) {
    // Driven by real VSync frame timestamps via withInfiniteAnimationFrameNanos so the wheel
    // keeps spinning even when Android's animator duration scale is 0, while remaining test-safe.
    var angle by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var lastNanos = 0L
        while (true) {
            withInfiniteAnimationFrameNanos { frameNanos ->
                if (lastNanos != 0L) {
                    val deltaSec = ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.1f)
                    angle = (angle + deltaSec * 360f * 1.15f) % 360f
                }
                lastNanos = frameNanos
            }
        }
    }
    Canvas(modifier = modifier) {
        val strokePx = strokeWidth.toPx()
        val inset = strokePx / 2f
        val arcSize = Size(size.width - strokePx, size.height - strokePx)
        drawArc(
            color = color.copy(alpha = 0.24f),
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = strokePx, cap = StrokeCap.Round),
        )
        drawArc(
            color = color,
            startAngle = angle,
            sweepAngle = 110f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = strokePx, cap = StrokeCap.Round),
        )
    }
}

@Composable
private fun DebugHttpSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            ),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.sync_allow_http_debug), modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun SyncProviderKind.localizedLabel(): String = when (this) {
    SyncProviderKind.DROPBOX -> stringResource(R.string.sync_provider_dropbox)
    SyncProviderKind.NEXTCLOUD -> stringResource(R.string.sync_provider_nextcloud)
    SyncProviderKind.WEBDAV -> stringResource(R.string.sync_provider_webdav)
}

@Composable
private fun SyncField(
    label: String,
    value: String,
    secret: Boolean = false,
    hint: String? = null,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        supportingText = hint?.let { { Text(it) } },
        singleLine = true,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        modifier = Modifier.fillMaxWidth(),
    )
}
