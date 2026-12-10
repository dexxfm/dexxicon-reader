package net.dexxicon.reader.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import okio.Path.Companion.toPath

/** issue #612 — where reaching the last page of an issue goes on into the next one. */
enum class StreamScope(val key: String) {
    OFF("off"),

    /** Only in the series you said yes to, asked once per series. */
    THIS_SERIES("series"),
    ALL_SERIES("all"),
    ;

    companion object {
        fun fromKey(key: String?): StreamScope = entries.firstOrNull { it.key == key } ?: ALL_SERIES
    }
}

/** issue #612 — what shows between two issues of a run. */
enum class BetweenIssues(val key: String) {
    /** The short page: Marked as Read with Undo, stars, the reading-site update, Next issue. */
    SUMMARY("summary"),

    /** The next issue opens at once, with a message and Undo. */
    DIRECT("direct"),
    ;

    companion object {
        fun fromKey(key: String?): BetweenIssues = entries.firstOrNull { it.key == key } ?: SUMMARY
    }
}

/**
 * issue #612 — a question asked the first time and kept once answered with "Remember my choice"
 * (owner, 2026-12-08): [ASK] is only the starting point.
 */
enum class StreamAsk(val key: String) {
    ASK("ask"),
    ALWAYS("always"),
    NEVER("never"),
    ;

    companion object {
        fun fromKey(key: String?): StreamAsk = entries.firstOrNull { it.key == key } ?: ASK
    }
}

/** issue #612 — Settings › Book Defaults › Books › Comic and manga series. */
data class SeriesStreamSettings(
    val scope: StreamScope = StreamScope.ALL_SERIES,
    val between: BetweenIssues = BetweenIssues.SUMMARY,
    /** The full review page when you stop reading a run of issues. */
    val reviewPage: StreamAsk = StreamAsk.ASK,
    /** Download the next issue while you read (not on by default). */
    val download: StreamAsk = StreamAsk.ASK,
    /** Go on when the next issue is only on another of your servers. */
    val otherServers: StreamAsk = StreamAsk.ASK,
    /** [StreamScope.THIS_SERIES]: each series' answer, by its normalised name. */
    val seriesChoices: Map<String, Boolean> = emptyMap(),
)

/** issue #612 — the comic and manga series settings, in a file of their own. */
class SeriesStreamStore(context: PlatformStorageContext) : BackupPrefsSection {
    private val dataStore: DataStore<Preferences> = dataStoreFor(seriesStreamFilePath(context))

    /** issue #628 — this file's part of a backup. */
    override val backupName: String = "series_stream"

    private fun deviceOnly(name: String): Boolean = false

    override suspend fun exportForBackup(): Map<String, PrefValue> = dataStore.exportPrefs(::deviceOnly)

    override suspend fun importFromBackup(values: Map<String, PrefValue>, replace: Boolean) =
        dataStore.importPrefs(values, replace, ::deviceOnly)

    val settings: Flow<SeriesStreamSettings> = dataStore.data.map { p ->
        SeriesStreamSettings(
            scope = StreamScope.fromKey(p[SCOPE]),
            between = BetweenIssues.fromKey(p[BETWEEN]),
            reviewPage = StreamAsk.fromKey(p[REVIEW_PAGE]),
            download = StreamAsk.fromKey(p[DOWNLOAD]),
            otherServers = StreamAsk.fromKey(p[OTHER_SERVERS]),
            seriesChoices = decodeChoices(p[SERIES_CHOICES]),
        )
    }.distinctUntilChanged()

    suspend fun setScope(value: StreamScope) {
        dataStore.edit { it[SCOPE] = value.key }
    }

    suspend fun setBetween(value: BetweenIssues) {
        dataStore.edit { it[BETWEEN] = value.key }
    }

    suspend fun setReviewPage(value: StreamAsk) {
        dataStore.edit { it[REVIEW_PAGE] = value.key }
    }

    suspend fun setDownload(value: StreamAsk) {
        dataStore.edit { it[DOWNLOAD] = value.key }
    }

    suspend fun setOtherServers(value: StreamAsk) {
        dataStore.edit { it[OTHER_SERVERS] = value.key }
    }

    suspend fun setSeriesChoice(seriesKey: String, on: Boolean) {
        dataStore.edit { it[SERIES_CHOICES] = encodeChoices(decodeChoices(it[SERIES_CHOICES]) + (seriesKey to on)) }
    }

    private companion object {
        val SCOPE = stringPreferencesKey("scope")
        val BETWEEN = stringPreferencesKey("between")
        val REVIEW_PAGE = stringPreferencesKey("review_page")
        val DOWNLOAD = stringPreferencesKey("download_next")
        val OTHER_SERVERS = stringPreferencesKey("other_servers")
        val SERIES_CHOICES = stringPreferencesKey("series_choices")

        /** One DataStore per file per process — see [SyncStateStore]'s doc comment. */
        private val dataStores = mutableMapOf<String, DataStore<Preferences>>()

        private fun dataStoreFor(path: String): DataStore<Preferences> =
            dataStores.getOrPut(path) {
                PreferenceDataStoreFactory.createWithPath(produceFile = { path.toPath() })
            }
    }
}

/** "key\u001F1\u001Ekey\u001F0": series names can hold any printable character, not these. */
internal fun encodeChoices(choices: Map<String, Boolean>): String =
    choices.entries.joinToString(RECORD) { (key, on) -> key + FIELD + if (on) "1" else "0" }

internal fun decodeChoices(raw: String?): Map<String, Boolean> =
    raw.orEmpty().split(RECORD).mapNotNull { record ->
        val parts = record.split(FIELD)
        if (parts.size == 2 && parts[0].isNotEmpty()) parts[0] to (parts[1] == "1") else null
    }.toMap()

private const val RECORD = "\u001E"
private const val FIELD = "\u001F"

/** Beside Hardcover's file, in the same folder on each platform. */
internal fun seriesStreamFilePath(context: PlatformStorageContext): String =
    hardcoverFilePath(context).replace("hardcover.preferences_pb", "series_stream.preferences_pb")
