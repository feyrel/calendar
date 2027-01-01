package org.feyrel.calendar.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import org.feyrel.calendar.BuildConfig
import org.feyrel.calendar.R
import org.feyrel.calendar.crypto.CryptoException
import org.feyrel.calendar.crypto.KeyDerivation
import org.feyrel.calendar.crypto.Namespaces
import org.feyrel.calendar.crypto.VaultCrypto
import org.feyrel.calendar.data.CalendarRepository
import org.feyrel.calendar.data.local.CalendarDatabase
import org.feyrel.calendar.data.local.SyncStateRow
import org.feyrel.calendar.data.prefs.AppSettingsStore
import org.feyrel.calendar.data.prefs.SyncSchedule
import org.feyrel.calendar.data.prefs.SyncScheduleMode
import org.feyrel.calendar.wrapContextForLocale
import java.time.Clock
import java.time.Duration
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

sealed interface SyncTarget {
    data class WebDav(
        val serverUrl: String,
        val username: String,
        val password: String,
        val remotePath: String,
        val allowInsecureHttp: Boolean,
    ) : SyncTarget

    data class Nextcloud(
        val serverUrl: String,
        val username: String,
        val appPassword: String,
        val remotePath: String = "feyrel-calendar",
        val allowInsecureHttp: Boolean = false,
    ) : SyncTarget

    data class Dropbox(
        val appKey: String,
        val code: String,
        val verifier: String,
        val redirectUri: String? = null,
        val remotePath: String = "",
    ) : SyncTarget
}

data class PreparedSyncConnection(
    val providerKind: SyncProviderKind,
    val displayLocation: String,
    val vaultExists: Boolean,
)

class AppSyncManager(
    private val context: Context,
    private val repository: CalendarRepository,
    private val settingsStore: AppSettingsStore,
    private val secretStore: KeystoreSecretStore,
    private val database: CalendarDatabase? = null,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val zoneProvider: () -> ZoneId = ZoneId::systemDefault,
) {
    private val mutex = Mutex()
    private val engine = EncryptedSyncEngine(namespace = Namespaces.CALENDAR)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val sharedHttpClient: OkHttpClient by lazy { WebDavStorageProvider.defaultClient() }

    private data class Connection(
        val providerKind: SyncProviderKind,
        val state: SyncStateRow,
        val provider: RemoteStorageProvider,
        val secret: String?,
        val displayLocation: String,
    )

    private data class StagedConnection(
        val summary: PreparedSyncConnection,
        val connection: Connection,
    )

    private data class PendingDropboxToken(
        val appKey: String,
        val code: String,
        val verifier: String,
        val redirectUri: String?,
        val refreshToken: String,
    )

    @Volatile
    private var stagedConnection: StagedConnection? = null

    @Volatile
    private var pendingDropboxToken: PendingDropboxToken? = null

    private fun lContext(): Context = wrapContextForLocale(context)

    fun nextcloudLoginFlow(allowInsecureHttp: Boolean = false): NextcloudLoginFlow =
        NextcloudLoginFlow(sharedHttpClient, BuildConfig.DEV_BUILD && allowInsecureHttp)

    suspend fun prepareConnection(target: SyncTarget): Result<PreparedSyncConnection> = mutex.withLock {
        withContext(Dispatchers.IO) {
            val lCtx = lContext()
            val current = repository.getSyncState()
            if (current.enabled) {
                return@withContext Result.failure(
                    IllegalStateException(lCtx.getString(R.string.sync_err_disconnect_first)),
                )
            }
            try {
                val connection = connect(target, lCtx)
                val caps = connection.provider.probeCapabilities()
                if (!caps.supportsStrongEtag || !caps.supportsConditionalPut) {
                    throw SyncException.WeakEtagUnsupported(caps.details)
                }
                val vaultExists = connection.provider.get(EncryptedSyncEngine.VAULT_FILE) != null
                val summary = PreparedSyncConnection(
                    providerKind = connection.providerKind,
                    displayLocation = connection.displayLocation,
                    vaultExists = vaultExists,
                )
                stagedConnection = StagedConnection(summary, connection)
                Result.success(summary)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                stagedConnection = null
                val msg = actionableError(e, lCtx)
                Result.failure(Exception(msg, e))
            }
        }
    }

    suspend fun completeSetupWithPassphrase(passphrase: String): Result<String> = mutex.withLock {
        withContext(Dispatchers.IO) {
            val lCtx = lContext()
            val staged = stagedConnection ?: return@withContext Result.failure(
                IllegalStateException(lCtx.getString(R.string.sync_err_not_configured)),
            )
            val current = repository.getSyncState()
            if (current.enabled) {
                return@withContext Result.failure(
                    IllegalStateException(lCtx.getString(R.string.sync_err_disconnect_first)),
                )
            }
            val passChars = passphrase.toCharArray()
            var configured = false
            try {
                require(passphrase.length >= 8) { lCtx.getString(R.string.sync_err_passphrase_min) }
                val connection = staged.connection
                val init = engine.initializeOrJoinVault(connection.provider, passChars, KeyDerivation.DEFAULT_PROFILE)
                try {
                    val staging = connection.state.copy(
                        enabled = false,
                        vaultId = init.vault.vaultId,
                        lastStatus = if (init.createdNewVault) {
                            lCtx.getString(R.string.sync_state_vault_created)
                        } else {
                            lCtx.getString(R.string.sync_state_vault_joined)
                        },
                    )
                    // Data marked clean by a previous provider still needs to reach this vault.
                    repository.beginSyncWithVault(staging)
                    val syncStore = RoomLocalSyncStore(repository, database, deferReminderReschedule = true)
                    val outcome = try {
                        engine.sync(
                            provider = connection.provider,
                            vault = init.vault,
                            store = syncStore,
                            deviceId = settingsStore.deviceId,
                            localState = SyncLocalState(vaultId = init.vault.vaultId),
                            requireStrongEtag = true,
                        )
                    } finally {
                        syncStore.flushPendingReminders()
                    }
                    val dek = init.vault.exportDekCopy()
                    try {
                        secretStore.saveSecrets(connection.secret, dek)
                    } finally {
                        dek.fill(0)
                    }
                    persistSuccess(staging.copy(enabled = true), outcome, lCtx)
                    configured = true
                    scheduleBackgroundSync(settingsStore.settings.value.syncSchedule, fromWorker = false)
                    stagedConnection = null
                    pendingDropboxToken = null
                    Result.success(buildSummary(outcome, init.createdNewVault, lCtx))
                } finally {
                    init.vault.destroy()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!configured) {
                    secretStore.clearAll()
                }
                val msg = actionableError(e, lCtx)
                val cur = repository.getSyncState()
                repository.saveSyncState(
                    cur.copy(
                        enabled = configured,
                        lastStatus = lCtx.getString(R.string.status_sync_setup_failed),
                        lastError = msg,
                    )
                )
                Result.failure(Exception(msg, e))
            } finally {
                passChars.fill('\u0000')
            }
        }
    }

    fun cancelPendingConnection() {
        stagedConnection = null
        pendingDropboxToken = null
    }

    suspend fun configureAndSync(target: SyncTarget, passphrase: String): Result<String> {
        val prepared = prepareConnection(target)
        if (prepared.isFailure) {
            val err = prepared.exceptionOrNull()
            return Result.failure(err ?: IllegalStateException("Sync setup failed"))
        }
        return completeSetupWithPassphrase(passphrase)
    }

    private fun connect(target: SyncTarget, lCtx: Context): Connection = when (target) {
        is SyncTarget.WebDav -> {
            val rawUrl = target.serverUrl.trim()
            require(rawUrl.isNotBlank()) { lCtx.getString(R.string.sync_err_webdav_url) }
            val normalizedUrl = if (rawUrl.contains("://")) rawUrl else "https://$rawUrl"
            require(target.username.isNotBlank()) { lCtx.getString(R.string.sync_err_webdav_user) }
            require(target.password.isNotBlank()) { lCtx.getString(R.string.sync_err_webdav_pass) }
            val state = SyncStateRow(
                providerType = SyncProviderKind.WEBDAV.name,
                serverUrl = normalizedUrl,
                username = target.username.trim(),
                remotePath = target.remotePath.trim().ifEmpty { "feyrel-calendar" },
                allowInsecureHttpDebug = BuildConfig.DEV_BUILD && target.allowInsecureHttp,
            )
            Connection(
                providerKind = SyncProviderKind.WEBDAV,
                state = state,
                provider = providerFor(state, target.password, lCtx),
                secret = target.password,
                displayLocation = "${state.serverUrl.trimEnd('/')}/${state.remotePath}",
            )
        }
        is SyncTarget.Nextcloud -> {
            require(target.serverUrl.isNotBlank()) { lCtx.getString(R.string.sync_err_webdav_url) }
            require(target.username.isNotBlank()) { lCtx.getString(R.string.sync_err_webdav_user) }
            require(target.appPassword.isNotBlank()) { lCtx.getString(R.string.sync_err_webdav_pass) }
            val cleanUrl = target.serverUrl.trim()
            val state = SyncStateRow(
                providerType = SyncProviderKind.NEXTCLOUD.name,
                serverUrl = cleanUrl,
                username = target.username.trim(),
                remotePath = target.remotePath.trim().ifEmpty { "feyrel-calendar" },
                allowInsecureHttpDebug = BuildConfig.DEV_BUILD && target.allowInsecureHttp,
            )
            val host = cleanUrl.toHttpUrlOrNull()?.host ?: cleanUrl
            Connection(
                providerKind = SyncProviderKind.NEXTCLOUD,
                state = state,
                provider = providerFor(state, target.appPassword, lCtx),
                secret = target.appPassword,
                displayLocation = host,
            )
        }
        is SyncTarget.Dropbox -> {
            val cleanKey = target.appKey.trim()
            val cleanCode = target.code.trim()
            val cleanPath = target.remotePath.trim()
            require(cleanKey.isNotBlank() && cleanCode.isNotBlank()) { lCtx.getString(R.string.sync_err_dropbox_auth) }
            val state = SyncStateRow(
                providerType = SyncProviderKind.DROPBOX.name,
                dropboxAppKey = cleanKey,
                remotePath = cleanPath,
            )
            val cached = pendingDropboxToken?.takeIf {
                it.appKey == cleanKey &&
                    it.code == cleanCode &&
                    it.verifier == target.verifier &&
                    it.redirectUri == target.redirectUri
            }
            val provider: DropboxStorageProvider
            val refreshToken: String
            if (cached != null) {
                refreshToken = cached.refreshToken
                provider = DropboxStorageProvider(
                    requireNotNull(state.dropboxAppKey), state.remotePath, refreshToken, client = sharedHttpClient,
                )
            } else {
                provider = DropboxStorageProvider(
                    requireNotNull(state.dropboxAppKey), state.remotePath, client = sharedHttpClient,
                )
                refreshToken = provider.exchangeCode(cleanCode, target.verifier, target.redirectUri)
                pendingDropboxToken = PendingDropboxToken(
                    cleanKey, cleanCode, target.verifier, target.redirectUri, refreshToken,
                )
            }
            val displayLocation = if (cleanPath.isBlank()) {
                "/Apps/Feyrel Calendar"
            } else {
                "/Apps/Feyrel Calendar/$cleanPath"
            }
            Connection(
                providerKind = SyncProviderKind.DROPBOX,
                state = state,
                provider = provider,
                secret = refreshToken,
                displayLocation = displayLocation,
            )
        }
    }

    private fun providerFor(state: SyncStateRow, credential: String?, lCtx: Context): RemoteStorageProvider =
        when (SyncProviderKind.fromName(state.providerType)) {
            SyncProviderKind.WEBDAV,
            SyncProviderKind.NEXTCLOUD -> WebDavStorageProvider(
                WebDavConfig(
                    baseUrl = state.serverUrl,
                    username = state.username,
                    password = requiredCredential(credential, lCtx),
                    remoteNamespacePath = state.remotePath,
                    allowInsecureHttpForTests = BuildConfig.DEV_BUILD && state.allowInsecureHttpDebug,
                ),
                client = sharedHttpClient,
            )
            SyncProviderKind.DROPBOX -> DropboxStorageProvider(
                requireNotNull(state.dropboxAppKey), state.remotePath, requiredCredential(credential, lCtx), client = sharedHttpClient,
            )
            null -> throw SyncException.AuthenticationFailed(lCtx.getString(R.string.sync_err_creds_missing))
        }

    private fun requiredCredential(value: String?, lCtx: Context): String =
        value ?: throw SyncException.AuthenticationFailed(lCtx.getString(R.string.sync_err_creds_missing))

    suspend fun syncNow(): Result<String> = mutex.withLock {
        withContext(Dispatchers.IO) {
            val lCtx = lContext()
            val stateRow = repository.getSyncState()
            if (!stateRow.enabled) {
                return@withContext Result.failure(IllegalStateException(lCtx.getString(R.string.sync_err_not_configured)))
            }
            if (SyncProviderKind.fromName(stateRow.providerType) == null) {
                cancelBackgroundSync()
                repository.saveSyncState(
                    SyncStateRow(id = 1, enabled = false, lastStatus = lCtx.getString(R.string.sync_state_disconnected)),
                )
                secretStore.clearAll()
                return@withContext Result.failure(IllegalStateException(lCtx.getString(R.string.sync_err_not_configured)))
            }
            val dek = secretStore.loadVaultDek()
            if (dek == null) {
                val err = lCtx.getString(R.string.sync_err_keystore_unavailable)
                repository.saveSyncState(stateRow.copy(lastStatus = lCtx.getString(R.string.sync_state_creds_missing), lastError = err))
                return@withContext Result.failure(IllegalStateException(err))
            }

            try {
                val provider = providerFor(stateRow, secretStore.loadConnectionSecret(), lCtx)

                val vaultObj = provider.get(EncryptedSyncEngine.VAULT_FILE)
                    ?: throw SyncException.RollbackDetected(lCtx.getString(R.string.sync_err_vault_missing))
                val descriptor = VaultCrypto.parseDescriptor(
                    vaultObj.bytes.toString(Charsets.UTF_8),
                    Namespaces.CALENDAR,
                )
                val vault = VaultCrypto.fromDek(descriptor, dek)
                try {
                    val heads = runCatching {
                        json.decodeFromString<Map<String, Long>>(stateRow.deviceHeadsJson)
                    }.getOrDefault(emptyMap())

                    val syncStore = RoomLocalSyncStore(repository, database, deferReminderReschedule = true)
                    val outcome = try {
                        engine.sync(
                            provider = provider,
                            vault = vault,
                            store = syncStore,
                            deviceId = settingsStore.deviceId,
                            localState = SyncLocalState(
                                vaultId = stateRow.vaultId,
                                maxEpoch = stateRow.maxEpoch,
                                lastIndexEtag = stateRow.lastIndexEtag,
                                deviceHeads = heads,
                                localBatchSeq = stateRow.localBatchSeq,
                            ),
                            requireStrongEtag = true,
                        )
                    } finally {
                        syncStore.flushPendingReminders()
                    }
                    persistSuccess(stateRow, outcome, lCtx)
                    Result.success(buildSummary(outcome, createdNew = false, lCtx))
                } finally {
                    vault.destroy()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = actionableError(e, lCtx)
                repository.saveSyncState(stateRow.copy(lastStatus = lCtx.getString(R.string.status_sync_failed), lastError = msg))
                Result.failure(Exception(msg, e))
            } finally {
                java.util.Arrays.fill(dek, 0)
            }
        }
    }

    suspend fun disconnectSync() = mutex.withLock {
        val lCtx = lContext()
        stagedConnection = null
        pendingDropboxToken = null
        cancelBackgroundSync()
        repository.saveSyncState(SyncStateRow(id = 1, enabled = false, lastStatus = lCtx.getString(R.string.sync_state_disconnected)))
        secretStore.clearAll()
    }

    suspend fun rescheduleSyncIfEnabled() = mutex.withLock {
        withContext(Dispatchers.IO) {
            val stateRow = repository.getSyncState()
            if (stateRow.enabled && SyncProviderKind.fromName(stateRow.providerType) != null) {
                scheduleBackgroundSync(settingsStore.settings.value.syncSchedule, fromWorker = false)
            } else {
                cancelBackgroundSync()
            }
        }
    }

    suspend fun rescheduleDailySyncIfEnabled() = mutex.withLock {
        withContext(Dispatchers.IO) {
            val stateRow = repository.getSyncState()
            val schedule = settingsStore.settings.value.syncSchedule
            if (stateRow.enabled &&
                SyncProviderKind.fromName(stateRow.providerType) != null &&
                schedule.mode == SyncScheduleMode.DAILY
            ) {
                scheduleBackgroundSync(schedule, fromWorker = false)
            }
        }
    }

    suspend fun scheduleNextAfterWorkerSuccess() = mutex.withLock {
        withContext(Dispatchers.IO) {
            val stateRow = repository.getSyncState()
            if (!stateRow.enabled || SyncProviderKind.fromName(stateRow.providerType) == null) {
                cancelBackgroundSync()
                return@withContext
            }
            val schedule = settingsStore.settings.value.syncSchedule
            val needsChain = schedule.mode == SyncScheduleMode.DAILY ||
                (schedule.mode == SyncScheduleMode.INTERVAL &&
                    schedule.intervalMinutes < MIN_WORKMANAGER_PERIODIC_MINUTES)
            if (needsChain) {
                enqueueScheduledOneTimeSync(schedule, fromWorker = true)
            }
        }
    }

    private fun cancelBackgroundSync() {
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork(PERIODIC_SYNC_WORK)
        wm.cancelUniqueWork(SCHEDULED_SYNC_WORK)
    }

    private fun scheduleBackgroundSync(schedule: SyncSchedule, fromWorker: Boolean) {
        val wm = WorkManager.getInstance(context)
        when (schedule.mode) {
            SyncScheduleMode.MANUAL -> cancelBackgroundSync()
            SyncScheduleMode.INTERVAL -> {
                val minutes = schedule.intervalMinutes
                    .coerceIn(SyncSchedule.MIN_INTERVAL_MINUTES, SyncSchedule.MAX_INTERVAL_MINUTES)
                if (minutes >= MIN_WORKMANAGER_PERIODIC_MINUTES) {
                    wm.cancelUniqueWork(SCHEDULED_SYNC_WORK)
                    val constraints = Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                    val req = PeriodicWorkRequestBuilder<SyncWorker>(minutes.toLong(), TimeUnit.MINUTES)
                        .setInitialDelay(minutes.toLong(), TimeUnit.MINUTES)
                        .setConstraints(constraints)
                        .build()
                    wm.enqueueUniquePeriodicWork(
                        PERIODIC_SYNC_WORK,
                        ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE,
                        req,
                    )
                } else {
                    wm.cancelUniqueWork(PERIODIC_SYNC_WORK)
                    enqueueScheduledOneTimeSync(schedule.copy(intervalMinutes = minutes), fromWorker)
                }
            }
            SyncScheduleMode.DAILY -> {
                wm.cancelUniqueWork(PERIODIC_SYNC_WORK)
                enqueueScheduledOneTimeSync(schedule, fromWorker)
            }
        }
    }

    private fun enqueueScheduledOneTimeSync(schedule: SyncSchedule, fromWorker: Boolean) {
        val delayMillis = when (schedule.mode) {
            SyncScheduleMode.INTERVAL -> {
                val minutes = schedule.intervalMinutes
                    .coerceIn(SyncSchedule.MIN_INTERVAL_MINUTES, SyncSchedule.MAX_INTERVAL_MINUTES)
                TimeUnit.MINUTES.toMillis(minutes.toLong())
            }
            SyncScheduleMode.DAILY -> {
                val now = ZonedDateTime.now(clock.withZone(zoneProvider()))
                nextDailySyncDelayMillis(
                    now = now,
                    hour = schedule.dailyHour,
                    minute = schedule.dailyMinute,
                    minAdvance = if (fromWorker) DAILY_WORKER_MIN_ADVANCE else Duration.ZERO,
                )
            }
            SyncScheduleMode.MANUAL -> return
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val req = OneTimeWorkRequestBuilder<SyncWorker>()
            .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
            .setConstraints(constraints)
            .build()
        val policy = if (fromWorker) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE
        WorkManager.getInstance(context).enqueueUniqueWork(SCHEDULED_SYNC_WORK, policy, req)
    }

    private suspend fun persistSuccess(base: SyncStateRow, outcome: SyncOutcome, lCtx: Context) {
        val statusText = buildString {
            append(lCtx.getString(R.string.sync_state_synced_epoch, outcome.epoch))
            if (outcome.conflictsDetected > 0) {
                append(" · ")
                append(
                    lCtx.resources.getQuantityString(
                        R.plurals.sync_state_conflicts_suffix,
                        outcome.conflictsDetected,
                        outcome.conflictsDetected,
                    )
                )
            }
        }
        repository.saveSyncState(
            base.copy(
                lastSyncedAtUtc = System.currentTimeMillis(),
                lastStatus = statusText,
                lastError = null,
                maxEpoch = outcome.newState.maxEpoch,
                lastIndexEtag = outcome.newState.lastIndexEtag,
                deviceHeadsJson = json.encodeToString(outcome.newState.deviceHeads),
                localBatchSeq = outcome.newState.localBatchSeq,
            )
        )
    }

    private fun buildSummary(outcome: SyncOutcome, createdNew: Boolean, lCtx: Context): String {
        val pushed = lCtx.resources.getQuantityString(R.plurals.count_events, outcome.pushedEvents, outcome.pushedEvents)
        val pulled = lCtx.resources.getQuantityString(R.plurals.count_events, outcome.pulledEvents, outcome.pulledEvents)
        val base = lCtx.getString(R.string.sync_summary_pushed_pulled, pushed, pulled)
        val withVault = if (createdNew) lCtx.getString(R.string.sync_summary_vault_created, base) else base
        return if (outcome.conflictsDetected > 0) {
            val conflicts = lCtx.resources.getQuantityString(
                R.plurals.sync_summary_conflicts_preserved,
                outcome.conflictsDetected,
                outcome.conflictsDetected,
            )
            "$withVault $conflicts"
        } else {
            withVault
        }
    }

    private fun actionableError(e: Throwable, lCtx: Context): String = when (e) {
        is CryptoException.WrongPassphrase -> lCtx.getString(R.string.sync_err_wrong_passphrase)
        is CryptoException.AuthenticationFailed -> lCtx.getString(R.string.sync_err_auth_failed_crypto)
        is CryptoException.UnsupportedVersion -> lCtx.getString(R.string.sync_err_unsupported_version, e.message.orEmpty())
        is SyncException.AuthenticationFailed -> e.message ?: lCtx.getString(R.string.sync_err_storage_auth)
        is SecurityException -> lCtx.getString(R.string.sync_err_folder_inaccessible)
        is SyncException.InsecureTransport -> e.message ?: lCtx.getString(R.string.sync_err_https_required)
        is SyncException.WeakEtagUnsupported -> lCtx.getString(R.string.sync_err_weak_etag, e.message.orEmpty())
        is SyncException.RollbackDetected -> lCtx.getString(R.string.sync_err_security_alert, e.message.orEmpty())
        is SyncException.NetworkFailure -> lCtx.getString(R.string.sync_err_network)
        else -> e.message ?: lCtx.getString(R.string.status_sync_failed)
    }

    companion object {
        internal const val PERIODIC_SYNC_WORK = "feyrel_calendar_periodic_sync"
        internal const val SCHEDULED_SYNC_WORK = "feyrel_calendar_scheduled_sync"
        internal const val MIN_WORKMANAGER_PERIODIC_MINUTES = 15
        private val DAILY_WORKER_MIN_ADVANCE: Duration = Duration.ofMinutes(15)
    }
}

internal fun nextDailySyncDelayMillis(
    now: ZonedDateTime,
    hour: Int,
    minute: Int,
    minAdvance: Duration = Duration.ZERO,
): Long {
    val targetTime = LocalTime.of(hour.coerceIn(0, 23), minute.coerceIn(0, 59))
    val threshold = now.toInstant().plus(minAdvance)
    var candidate = now.toLocalDate().atTime(targetTime).atZone(now.zone)
    if (!candidate.toInstant().isAfter(threshold)) {
        candidate = now.toLocalDate().plusDays(1).atTime(targetTime).atZone(now.zone)
    }
    return Duration.between(now.toInstant(), candidate.toInstant()).toMillis().coerceAtLeast(1_000L)
}
