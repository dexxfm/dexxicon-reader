package net.dexxicon.reader.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import okio.Path.Companion.toPath

/**
 * issue #617 — moving between a book and its audiobook when the one you're going to is further
 * on than the one you're leaving. [ASK] is only the starting point: the first answer is kept
 * (owner, 2026-12-08).
 */
enum class PairSwitch(val key: String) {
    ASK("ask"),

    /** Go to the chapter you're on, in the one you're leaving. */
    CURRENT("current"),

    /** Go to whichever place is further on. */
    FURTHER("further"),
    ;

    companion object {
        fun fromKey(key: String?): PairSwitch = entries.firstOrNull { it.key == key } ?: ASK
    }
}

/** issue #617 — how a book's audiobook is recognised on your servers. */
enum class PairMatchBy(val key: String) {
    ISBN_ONLY("isbn"),

    /** The same ISBN, else the same title and author. Never the title alone. */
    ISBN_THEN_TITLE("isbn_title"),
    ;

    companion object {
        fun fromKey(key: String?): PairMatchBy = entries.firstOrNull { it.key == key } ?: ISBN_THEN_TITLE
    }
}

/**
 * issue #617 — whether making a paired book available offline also keeps its audiobook, or
 * (issue #931) a paired audiobook its book. [ASK] is only the starting point: the first answer
 * is kept (owner, 2026-12-08).
 */
enum class PairDownload(val key: String) {
    ASK("ask"),
    BOTH("both"),
    /** Only the one picked. Stored as "book" from when only books asked. */
    ONE_ONLY("book"),
    ;

    companion object {
        fun fromKey(key: String?): PairDownload = entries.firstOrNull { it.key == key } ?: ASK
    }
}

/** issue #617 — Settings › Audiobooks › Books and their audiobooks. */
data class PairingSettings(
    val autoPair: Boolean = true,
    val onSwitch: PairSwitch = PairSwitch.ASK,
    val matchBy: PairMatchBy = PairMatchBy.ISBN_THEN_TITLE,
    /** A paired audiobook also shows in Library on its own (owner: on by default). */
    val audiobooksOnTheirOwn: Boolean = true,
    val download: PairDownload = PairDownload.ASK,
    /**
     * issue #870 — Read Along (AI) in the Listen menu inside a book whose audiobook is paired: the
     * phone matches the narration to the text as it plays (owner: on by default).
     */
    val readAlongAi: Boolean = true,
    /**
     * Pairs made or undone by hand, by the book's "serverId::bookId": the audiobook's
     * "serverId::bookId", or [UNPAIRED] for a book whose audiobook was taken away.
     */
    val byHand: Map<String, String> = emptyMap(),
    /** Every pair found so far (automatically or by hand), for Settings' Paired books. */
    val known: List<KnownPair> = emptyList(),
) {
    /** The pairs in use: found, and not taken apart by hand since. */
    val pairs: List<KnownPair>
        get() = known.filter { byHand[it.bookKey].let { hand -> hand == null || hand == it.audioKey } }

    /** How many of [pairs] were made by hand. */
    val pairedByHand: Int
        get() = pairs.count { byHand[it.bookKey] == it.audioKey }

    companion object {
        const val UNPAIRED = "-"
    }
}

/** issue #617 — a book and its audiobook, as Settings lists them. Keys are "serverId::bookId". */
data class KnownPair(
    val bookKey: String,
    val audioKey: String,
    val bookTitle: String,
    val audioTitle: String,
)

/** issue #617 — the pairing settings and the pairs made by hand, in a file of their own. */
class PairingStore(context: PlatformStorageContext) : BackupPrefsSection {
    private val dataStore: DataStore<Preferences> = dataStoreFor(pairingFilePath(context))

    /** issue #628 — this file's part of a backup. */
    override val backupName: String = "pairing"

    private fun deviceOnly(name: String): Boolean = false

    override suspend fun exportForBackup(): Map<String, PrefValue> = dataStore.exportPrefs(::deviceOnly)

    override suspend fun importFromBackup(values: Map<String, PrefValue>, replace: Boolean) =
        dataStore.importPrefs(values, replace, ::deviceOnly)

    val settings: Flow<PairingSettings> = dataStore.data.map { p ->
        PairingSettings(
            autoPair = p[AUTO_PAIR] ?: true,
            onSwitch = PairSwitch.fromKey(p[ON_SWITCH]),
            matchBy = PairMatchBy.fromKey(p[MATCH_BY]),
            audiobooksOnTheirOwn = p[ON_THEIR_OWN] ?: true,
            download = PairDownload.fromKey(p[DOWNLOAD]),
            readAlongAi = p[READ_ALONG_AI] ?: true,
            byHand = decodePairs(p[BY_HAND]),
            known = decodeKnown(p[KNOWN]),
        )
    }.distinctUntilChanged()

    suspend fun setAutoPair(on: Boolean) {
        dataStore.edit { it[AUTO_PAIR] = on }
    }

    suspend fun setOnSwitch(value: PairSwitch) {
        dataStore.edit { it[ON_SWITCH] = value.key }
    }

    suspend fun setMatchBy(value: PairMatchBy) {
        dataStore.edit { it[MATCH_BY] = value.key }
    }

    suspend fun setAudiobooksOnTheirOwn(on: Boolean) {
        dataStore.edit { it[ON_THEIR_OWN] = on }
    }

    suspend fun setDownload(value: PairDownload) {
        dataStore.edit { it[DOWNLOAD] = value.key }
    }

    suspend fun setReadAlongAi(on: Boolean) {
        dataStore.edit { it[READ_ALONG_AI] = on }
    }

    /** Pairs [bookKey] with [audioKey] by hand; null takes its audiobook away. */
    suspend fun pairByHand(bookKey: String, audioKey: String?) {
        dataStore.edit {
            val pairs = decodePairs(it[BY_HAND]) + (bookKey to (audioKey ?: PairingSettings.UNPAIRED))
            it[BY_HAND] = encodePairs(pairs)
        }
    }

    /** Back to whatever automatic pairing finds for [bookKey]. */
    suspend fun forgetByHand(bookKey: String) {
        dataStore.edit {
            it[BY_HAND] = encodePairs(decodePairs(it[BY_HAND]) - bookKey)
        }
    }

    /** Keeps [pair] for Settings' list, in place of any other for its book. */
    suspend fun rememberPair(pair: KnownPair) {
        dataStore.edit {
            val known = decodeKnown(it[KNOWN])
            val old = known.firstOrNull { k -> k.bookKey == pair.bookKey }
            val kept = pair.copy(
                bookTitle = pair.bookTitle.ifBlank { old?.bookTitle.orEmpty() },
                audioTitle = pair.audioTitle.ifBlank { old?.takeIf { k -> k.audioKey == pair.audioKey }?.audioTitle.orEmpty() },
            )
            if (kept != old) it[KNOWN] = encodeKnown(known.filter { k -> k.bookKey != pair.bookKey } + kept)
        }
    }

    /** Drops the pairs [bookKey] or [audioKey] is in from Settings' list (no longer paired). */
    suspend fun forgetPair(bookKey: String? = null, audioKey: String? = null) {
        dataStore.edit {
            val known = decodeKnown(it[KNOWN])
            val left = known.filter { k -> k.bookKey != bookKey && k.audioKey != audioKey }
            if (left.size != known.size) it[KNOWN] = encodeKnown(left)
        }
    }

    private companion object {
        val AUTO_PAIR = booleanPreferencesKey("auto_pair")
        val ON_SWITCH = stringPreferencesKey("on_switch")
        val MATCH_BY = stringPreferencesKey("match_by")
        val ON_THEIR_OWN = booleanPreferencesKey("audiobooks_on_their_own")
        val DOWNLOAD = stringPreferencesKey("download_both")
        val READ_ALONG_AI = booleanPreferencesKey("read_along_ai")
        val BY_HAND = stringPreferencesKey("pairs_by_hand")
        val KNOWN = stringPreferencesKey("known_pairs")

        /** One DataStore per file per process — see [SyncStateStore]'s doc comment. */
        private val dataStores = mutableMapOf<String, DataStore<Preferences>>()

        private fun dataStoreFor(path: String): DataStore<Preferences> =
            dataStores.getOrPut(path) {
                PreferenceDataStoreFactory.createWithPath(produceFile = { path.toPath() })
            }
    }
}

/** One pair a line, "book\taudio". Keys are "serverId::bookId", which never hold a tab or newline. */
internal fun encodePairs(pairs: Map<String, String>): String =
    pairs.entries.joinToString("\n") { (book, audio) -> "$book\t$audio" }

internal fun decodePairs(text: String?): Map<String, String> =
    text.orEmpty().lineSequence()
        .mapNotNull { line ->
            val book = line.substringBefore('\t', "")
            val audio = line.substringAfter('\t', "")
            if (book.isBlank() || audio.isBlank()) null else book to audio
        }
        .toMap()

/** One pair a line, "book\taudio\tbook title\taudio title"; tabs and line breaks in titles become spaces. */
internal fun encodeKnown(pairs: List<KnownPair>): String =
    pairs.joinToString("\n") { p ->
        listOf(p.bookKey, p.audioKey, p.bookTitle, p.audioTitle).joinToString("\t") { it.replace(Regex("[\t\r\n]"), " ") }
    }

internal fun decodeKnown(text: String?): List<KnownPair> =
    text.orEmpty().lineSequence()
        .mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size < 4 || parts[0].isBlank() || parts[1].isBlank()) null
            else KnownPair(parts[0], parts[1], parts[2], parts[3])
        }
        .distinctBy { it.bookKey }
        .toList()

/** Beside Hardcover's file, in the same folder on each platform. */
internal fun pairingFilePath(context: PlatformStorageContext): String =
    hardcoverFilePath(context).replace("hardcover.preferences_pb", "pairing.preferences_pb")
