package net.dexxicon.reader.shared.settings

import net.dexxicon.reader.core.data.sync.KoSyncAccount
import net.dexxicon.reader.core.data.sync.hasOwnProgressSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.datastore.AppPreferences
import net.dexxicon.reader.core.datastore.AppTheme
import net.dexxicon.reader.core.datastore.CoverTapAction
import net.dexxicon.reader.core.datastore.PlayerPreferences
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.BookViewMode
import net.dexxicon.reader.core.model.HomeLayout
import net.dexxicon.reader.core.model.PlayerSlider
import net.dexxicon.reader.shared.di.AppContainer

/** One library in Settings' Reading sync section: where its position is shared. */
data class SyncServerRow(
    val serverId: String,
    val name: String,
    /** issue #542 — e.g. "Syncs with the library · also KOReader sync". */
    val syncsWith: String,
    /** Epoch millis of the last successful progress sync, or null. */
    val lastSyncedAt: Long? = null,
)

/** issue #542 — one sync server in that section, with its last sign-in check. */
data class SyncAccountRow(
    val id: String,
    val name: String,
    val host: String,
    /** null = not checked, true/false = last verify result. */
    val verified: Boolean? = null,
    val verifying: Boolean = false,
    val lastSyncedAt: Long? = null,
)

/** issue #542 — a library's line in Settings' Reading sync section. */
internal fun syncsWithLine(ownSync: Boolean, syncName: String?): String = when {
    ownSync && syncName != null -> "Syncs with the library · also $syncName"
    ownSync -> "Syncs with the library"
    syncName != null -> "Syncs with $syncName"
    else -> "Reading position stays on this device"
}

/**
 * Phase 4 Stage E1 (issue #136) built out the fully-portable slice of `:shared`'s Settings
 * screen; Stage H (issue #145) filled in the rest once its data layer went commonMain too:
 * Book Defaults ([readerPreferences]/[playerPreferences], backed by
 * [AppContainer.readerPreferences]/[AppContainer.playerPreferences]) and Reading sync
 * ([syncRows], backed by [AppContainer.koSyncRepository]/[AppContainer.syncStateStore]).
 * Report-a-problem stays out of this class — no cross-platform diagnostics story has ever
 * been designed (Android's version emails a zip of Android-only log files); see
 * [net.dexxicon.reader.shared.settings.SettingsScreen]'s doc comment for how that's threaded
 * through as an optional platform callback instead.
 */
class SettingsState(
    private val container: AppContainer,
    private val scope: CoroutineScope,
) {
    val preferences: StateFlow<AppPreferences> =
        container.appPreferences.preferences.stateIn(scope, SharingStarted.WhileSubscribed(5_000), AppPreferences())

    /** Bytes currently held by downloaded media. */
    val downloadUsedBytes: StateFlow<Long> =
        container.downloadRepository.usedBytes.stateIn(scope, SharingStarted.WhileSubscribed(5_000), 0L)

    val versionName: String get() = container.appVersionName

    /** issue #613 — E-ink also switches the reader's page theme; see [applyAppTheme]. */
    fun setTheme(theme: AppTheme) {
        scope.launch { applyAppTheme(container.appPreferences, container.readerPreferences, theme) }
    }

    fun setBookViewDefault(mode: BookViewMode) {
        scope.launch { container.appPreferences.setBookViewDefault(mode) }
    }

    fun setBookSortDefault(sort: BookSort) {
        scope.launch { container.appPreferences.setBookSortDefault(sort) }
    }

    fun setCoverTapAction(action: CoverTapAction) {
        scope.launch { container.appPreferences.setCoverTapAction(action) }
    }

    fun setShowFormatBadges(show: Boolean) {
        scope.launch { container.appPreferences.setShowFormatBadges(show) }
    }

    fun setShowSeriesNumbers(show: Boolean) {
        scope.launch { container.appPreferences.setShowSeriesNumbers(show) }
    }

    /** issue #534 — off also discards the sessions still waiting to be sent. */
    fun setSendReadingTime(enabled: Boolean) {
        scope.launch { container.appPreferences.setSendReadingTime(enabled) }
    }

    fun setHomeLayout(layout: HomeLayout) {
        scope.launch { container.appPreferences.setHomeLayout(layout) }
    }

    /** issue #259 — whether this device has Book Detail's "save a copy" button at all. */
    val canSaveCopies: Boolean get() = container.bookFileWriter != null

    /** issue #259 — back to saving copies in the Downloads folder. */
    fun useDownloadsForCopies() {
        scope.launch { container.appPreferences.setSaveCopiesFolder(null, null) }
    }

    fun setDownloadsWifiOnly(enabled: Boolean) {
        scope.launch { container.appPreferences.setDownloadsWifiOnly(enabled) }
    }

    /** issue #616 */
    fun setBookDetailsOnMobileData(enabled: Boolean) {
        scope.launch { container.appPreferences.setBookDetailsOnMobileData(enabled) }
    }


    /** [bytes] null = no limit. */
    fun setDownloadLimit(bytes: Long?) {
        scope.launch { container.appPreferences.setDownloadLimit(bytes) }
    }

    // --- Book Defaults: Audiobooks -----------------------------------------------------

    val playerPreferences: StateFlow<PlayerPreferences> = container.playerPreferences.preferences
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), PlayerPreferences())

    fun setSkipSilence(enabled: Boolean) {
        scope.launch { container.playerPreferences.setSkipSilence(enabled) }
    }

    fun setDefaultSpeed(speed: Float) {
        scope.launch { container.playerPreferences.setDefaultSpeed(speed) }
    }

    fun setSkipForwardSeconds(seconds: Int) {
        scope.launch { container.playerPreferences.setSkipForwardSeconds(seconds) }
    }

    fun setSkipBackSeconds(seconds: Int) {
        scope.launch { container.playerPreferences.setSkipBackSeconds(seconds) }
    }

    fun setSmartRewindSeconds(seconds: Int) {
        scope.launch { container.playerPreferences.setSmartRewindSeconds(seconds) }
    }

    /** issue #821 — "Player slider": the same setting the player's swap chip changes. */
    fun setPlayerSlider(slider: PlayerSlider) {
        scope.launch { container.playerPreferences.setPlayerSlider(slider) }
    }

    // --- Book Defaults: Books (EPUB, comics, PDF) --------------------------------------

    val readerPreferences: StateFlow<ReaderDisplayPreferences> = container.readerPreferences.preferences
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), ReaderDisplayPreferences())

    fun updateReaderPreferences(transform: (ReaderDisplayPreferences) -> ReaderDisplayPreferences) {
        scope.launch { container.readerPreferences.update(transform) }
    }

    // --- Reading sync --------------------------------------------------------------------

    private val verifyState = MutableStateFlow<Map<String, Pair<Boolean?, Boolean>>>(emptyMap())

    private val _syncRefreshing = MutableStateFlow(false)
    val syncRefreshing: StateFlow<Boolean> = _syncRefreshing

    val syncRows: StateFlow<List<SyncServerRow>> = combine(
        container.serverRepository.servers,
        container.syncServerRepository.syncServers,
        container.syncStateStore.lastSyncedAt,
    ) { servers, syncs, lastSynced ->
        servers.map { s ->
            SyncServerRow(
                serverId = s.id,
                name = s.displayName,
                syncsWith = syncsWithLine(hasOwnProgressSync(s), syncs.firstOrNull { it.id == s.syncServerId }?.displayName),
                lastSyncedAt = lastSynced[s.id],
            )
        }
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val syncServerRows: StateFlow<List<SyncAccountRow>> = combine(
        container.syncServerRepository.syncServers,
        verifyState,
        container.syncStateStore.lastSyncedAt,
    ) { syncs, verify, lastSynced ->
        syncs.map { sync ->
            val (verified, verifying) = verify[sync.id] ?: (null to false)
            SyncAccountRow(sync.id, sync.displayName, sync.url.substringAfter("://").substringBefore('/'), verified, verifying, lastSynced[sync.id])
        }
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * Pull-to-refresh on Settings: reconcile reading progress with every server (native or
     * kosync, both directions) and re-check every sync server's sign-in.
     */
    fun refreshAllSync() {
        if (_syncRefreshing.value) return
        scope.launch {
            _syncRefreshing.value = true
            runCatching { container.progressRepository.syncProgress() }
            container.syncServerRepository.getAll().forEach { sync ->
                setVerify(sync.id, null, true)
                val ok = runCatching {
                    container.koSyncRepository.verify(KoSyncAccount(sync.id, sync.normalizedUrl, sync.username))
                }.getOrDefault(false)
                setVerify(sync.id, ok, false)
            }
            _syncRefreshing.value = false
        }
    }

    private fun setVerify(serverId: String, verified: Boolean?, verifying: Boolean) {
        verifyState.value = verifyState.value.toMutableMap().apply {
            put(serverId, verified to verifying)
        }
    }
}
