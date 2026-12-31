package net.dexxicon.reader.core.data.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import net.dexxicon.reader.core.datastore.PrefValue

/**
 * issue #628 — one backup of the app's own data, as it's written to Google Drive, OneDrive,
 * iCloud or a WebDAV folder: a small JSON file (about 200 KB).
 *
 * What's in it: settings, reading places and Read status for every server, highlights,
 * bookmarks and notes, the server list (addresses and user names) and the sync servers, and
 * the pairing and other local stores. What's never in it: passwords, tokens, cookies, sign-ins
 * to reading sites, and downloaded books (see [BackupSecrets]).
 *
 * [format] is the version of this layout. A newer app reads every older format ([BackupCodec]
 * upgrades it first); an older app refuses a newer one rather than half-read it. Fields only
 * ever get added with defaults, so a backup that lacks one still reads.
 */
@Serializable
data class BackupFile(
    val kind: String = KIND,
    val format: Int = BackupCodec.CURRENT_FORMAT,
    /** The app version that made it ("2.2.0"). */
    val app: String = "",
    /** "android" or "ios". */
    val platform: String = "",
    /** The device it was made on, as shown in the restore list ("Pixel 9"). */
    val device: String = "",
    val createdAt: Long = 0L,
    /** What the user chose to include ([BackupPart] names). A backup without this has everything. */
    val parts: List<String> = BackupPart.entries.map { it.name },
    /** Settings files by name ("app", "reader", "player"…), each a list of its values. */
    val settings: Map<String, List<BackupPref>> = emptyMap(),
    val servers: List<BackupServer> = emptyList(),
    val syncServers: List<BackupSyncServer> = emptyList(),
    val progress: List<BackupProgress> = emptyList(),
    val highlights: List<BackupHighlight> = emptyList(),
    val bookmarks: List<BackupBookmark> = emptyList(),
    /** issue #619 — words saved from the reader's dictionary; part of [BackupPart.HIGHLIGHTS]. */
    val savedWords: List<BackupSavedWord> = emptyList(),
) {
    companion object {
        const val KIND = "dexxicon-reader-backup"
    }
}

/** The four switches under "Included in the backup". */
enum class BackupPart(val title: String, val subtitle: String) {
    SETTINGS("Settings", "Themes, reading settings and the Home screen layout"),
    READING("Reading progress and status", "For books on all of your servers"),
    HIGHLIGHTS("Highlights and bookmarks", "Including your notes and saved words"),
    SERVERS("Servers", "Server addresses and user names"),
    ;

    companion object {
        fun of(names: Collection<String>): Set<BackupPart> = entries.filter { it.name in names }.toSet()
    }
}

/** One setting, with its type, so it comes back as the same kind of value. */
@Serializable
data class BackupPref(val key: String, val type: String, val value: JsonElement)

/** A server, without anything secret: its address and user name only. */
@Serializable
data class BackupServer(
    val id: String,
    val displayName: String,
    val baseUrl: String,
    val type: String,
    val authMode: String,
    val username: String = "",
    val opdsPath: String = "",
    val koSyncPath: String? = null,
    val koSyncUrl: String? = null,
    val koSyncUsername: String? = null,
    val enabledProviders: List<String> = emptyList(),
    val createdAt: Long = 0L,
    val sortOrder: Int = 0,
    val enabled: Boolean = true,
    val syncServerId: String? = null,
    /** Fields only some kinds of server have, by name (a WebDAV server's library folders…). */
    val extra: Map<String, String> = emptyMap(),
)

@Serializable
data class BackupSyncServer(
    val id: String,
    val displayName: String,
    val url: String,
    val username: String = "",
    val createdAt: Long = 0L,
)

/** A book's reading place and Read status on one server. */
@Serializable
data class BackupProgress(
    val serverId: String,
    val bookId: String,
    val percent: Double? = null,
    val locator: String? = null,
    val updatedAt: Long = 0L,
    val title: String? = null,
    val author: String? = null,
    val coverUrl: String? = null,
    val format: String? = null,
    val digestUrl: String? = null,
    val dirty: Boolean = false,
    val series: String? = null,
    val seriesIndex: Double? = null,
    val hiddenAtPercent: Double? = null,
    val epubCfi: String? = null,
    val syncFromPercent: Double? = null,
) {
    val key: String get() = "$serverId::$bookId"
}

@Serializable
data class BackupHighlight(
    val id: String,
    val serverId: String,
    val bookId: String,
    val locatorJson: String,
    val progression: Double = 0.0,
    val text: String = "",
    val note: String? = null,
    val color: String = "YELLOW",
    val chapterTitle: String? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val remoteId: String? = null,
    val dirty: Boolean = false,
    val cfi: String? = null,
    val pageNumber: Int? = null,
    val pendingNote: Boolean = false,
    val pendingColor: Boolean = false,
    val pendingUnclassified: Boolean = false,
    val bookOrbitFileId: Long? = null,
    val bookOrbitCreatePending: Boolean = false,
    val bookOrbitUploadUnavailable: Boolean = false,
    val style: String = "highlight",
    val pendingStyle: Boolean = false,
)

@Serializable
data class BackupBookmark(
    val id: String,
    val serverId: String,
    val bookId: String,
    val locatorJson: String,
    val progression: Double = 0.0,
    val title: String = "",
    val foreignCfi: String? = null,
    val createdAt: Long = 0L,
    val remoteId: String? = null,
    val dirty: Boolean = false,
)

@Serializable
data class BackupSavedWord(
    val serverId: String,
    val bookId: String,
    val word: String,
    val language: String = "",
    val meaning: String = "",
    val sentence: String = "",
    val bookTitle: String = "",
    val createdAt: Long = 0L,
) {
    val key: String get() = "$serverId::$bookId::$language::$word"
}

/** The backup can't be read: not a backup, damaged, or made by a newer version of the app. */
class BackupFormatException(message: String) : Exception(message)

object BackupCodec {
    /** The layout written today. Raise it, and add a step to [upgrades], when a change isn't just a new field. */
    const val CURRENT_FORMAT = 1

    /**
     * Steps from one format to the next, run in order on an older backup's JSON before it's
     * read: `upgrades[n]` turns format n into n + 1. Empty while there's only format 1.
     */
    internal val upgrades: Map<Int, (JsonObject) -> JsonObject> = emptyMap()

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        coerceInputValues = true
    }

    fun encode(file: BackupFile): ByteArray = json.encodeToString(BackupFile.serializer(), file).encodeToByteArray()

    fun decode(bytes: ByteArray): BackupFile {
        val root = runCatching { json.parseToJsonElement(bytes.decodeToString()).jsonObject }
            .getOrElse { throw BackupFormatException("This file isn't a Dexxicon Reader backup, or it's damaged.") }
        if ((root["kind"] as? JsonPrimitive)?.content != BackupFile.KIND) {
            throw BackupFormatException("This file isn't a Dexxicon Reader backup.")
        }
        val format = runCatching { root["format"]?.jsonPrimitive?.int }.getOrNull()
            ?: throw BackupFormatException("This backup has no format version.")
        if (format > CURRENT_FORMAT) {
            throw BackupFormatException("This backup was made by a newer version of Dexxicon Reader. Update the app to restore it.")
        }
        var upgraded = root
        for (from in format until CURRENT_FORMAT) {
            val step = upgrades[from] ?: throw BackupFormatException("This backup's format ($from) can't be read.")
            upgraded = step(upgraded)
        }
        upgraded = JsonObject(upgraded + ("format" to JsonPrimitive(CURRENT_FORMAT)))
        return runCatching { json.decodeFromJsonElement(BackupFile.serializer(), upgraded) }
            .getOrElse { throw BackupFormatException("This backup is damaged and can't be read.") }
    }
}

/** Settings values to and from the backup's typed JSON. */
object BackupPrefs {
    fun encode(values: Map<String, PrefValue>): List<BackupPref> = values.entries.sortedBy { it.key }.map { (key, v) ->
        when (v) {
            is PrefValue.Bool -> BackupPref(key, "bool", JsonPrimitive(v.value))
            is PrefValue.IntValue -> BackupPref(key, "int", JsonPrimitive(v.value))
            is PrefValue.LongValue -> BackupPref(key, "long", JsonPrimitive(v.value))
            is PrefValue.FloatValue -> BackupPref(key, "float", JsonPrimitive(v.value))
            is PrefValue.DoubleValue -> BackupPref(key, "double", JsonPrimitive(v.value))
            is PrefValue.Text -> BackupPref(key, "string", JsonPrimitive(v.value))
            is PrefValue.TextSet -> BackupPref(key, "stringSet", JsonArray(v.value.sorted().map { JsonPrimitive(it) }))
        }
    }

    /** Values of a type this version doesn't know are skipped, not failed on. */
    fun decode(prefs: List<BackupPref>): Map<String, PrefValue> = prefs.mapNotNull { p ->
        val prim = p.value as? JsonPrimitive
        val value: PrefValue? = when (p.type) {
            "bool" -> prim?.booleanOrNull?.let { PrefValue.Bool(it) }
            "int" -> prim?.intOrNull?.let { PrefValue.IntValue(it) }
            "long" -> prim?.longOrNull?.let { PrefValue.LongValue(it) }
            "float" -> prim?.doubleOrNull?.let { PrefValue.FloatValue(it.toFloat()) }
            "double" -> prim?.doubleOrNull?.let { PrefValue.DoubleValue(it) }
            "string" -> prim?.takeIf { it.isString }?.content?.let { PrefValue.Text(it) }
            "stringSet" -> runCatching { p.value.jsonArray.map { it.jsonPrimitive.content }.toSet() }.getOrNull()
                ?.let { PrefValue.TextSet(it) }
            else -> null
        }
        value?.let { p.key to it }
    }.toMap()
}

/**
 * Backup file names carry what the restore list shows without opening each one: when it was
 * made and on which device. `dexxicon-backup-1765271520000-Pixel_9.json`. A profile other than
 * the first adds its name and its id (issue #937): `…-Pixel_9_Emma.p1a2b3c4d.json`.
 */
object BackupNames {
    private const val PREFIX = "dexxicon-backup-"
    private val pattern = Regex("""^dexxicon-backup-(\d{10,})-(.*?)(?:\.p([0-9a-f]{8}))?\.json$""")

    fun fileName(createdAt: Long, device: String, profile: String = ""): String {
        val safe = device.trim().replace(Regex("[^A-Za-z0-9]+"), "_").trim('_').take(40).ifEmpty { "device" }
        val mark = if (profile.isEmpty()) "" else ".p$profile"
        return "$PREFIX$createdAt-$safe$mark.json"
    }

    /** (createdAt, device) for one of the app's backups; null for any other file. */
    fun parse(name: String): Pair<Long, String>? {
        val m = pattern.matchEntire(name) ?: return null
        val at = m.groupValues[1].toLongOrNull() ?: return null
        return at to m.groupValues[2].replace('_', ' ')
    }

    /** issue #937 — the id of the profile a backup is of; empty for the first, and before profiles. */
    fun profileOf(name: String): String = pattern.matchEntire(name)?.groupValues?.get(3).orEmpty()
}
