package net.dexxicon.reader.core.data.webdav

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

/**
 * issue #616 — details read from inside a WebDAV server's book files, kept on the device so each
 * file is read once: a JSON index per server, and the covers beside it. An entry is keyed by the
 * book's path and stamped with the file's [signature][WebDavDetailsStore.signature]: when the
 * file changes on the server, its details are read again.
 */
class WebDavDetailsStore(
    directory: String,
    private val fs: FileSystem = FileSystem.SYSTEM,
) {
    @Serializable
    data class Stored(
        val signature: String,
        val title: String? = null,
        val authors: List<String> = emptyList(),
        val series: String? = null,
        val seriesIndex: Double? = null,
        val language: String? = null,
        val description: String? = null,
        val publisher: String? = null,
        /**
         * The cover's file name in this server's covers folder ([coverFile] gives its path). Not
         * the whole path: iOS moves the app's folder when the app is updated.
         */
        val cover: String? = null,
        /** issue #642 — an audio file's album: a book made of several files is named by it. */
        val album: String? = null,
        val narrators: List<String> = emptyList(),
        /** issue #642 — an audio file's length; a book of several files needs each to play. */
        val durationMs: Long? = null,
        val chapters: List<StoredChapter> = emptyList(),
        val track: Int? = null,
        val disc: Int? = null,
        /**
         * issue #642 — read without its cover (off Wi-Fi, to play it): read again for the cover
         * once details may be read.
         */
        val coverSkipped: Boolean = false,
    )

    @Serializable
    data class StoredChapter(val title: String, val startMs: Long)

    private val root: Path = directory.toPath()
    private val mutex = Mutex()
    private val loaded = mutableMapOf<String, MutableMap<String, Stored>>()
    private val dirty = mutableSetOf<String>()

    /** What's known about [path], if it was read while the file looked like [signature]. */
    suspend fun get(serverId: String, path: String, signature: String): Stored? = mutex.withLock {
        index(serverId)[path]?.takeIf { it.signature == signature }
    }

    /** Keeps [details] (null: the file had nothing to read) for [path]; [flush] saves the index. */
    suspend fun put(serverId: String, path: String, signature: String, details: BookFileDetails?) {
        val coverPath = saveCover(serverId, path, signature, details?.cover, details?.coverExtension)
        val info = details?.info
        val stored = Stored(
            signature = signature,
            title = info?.title,
            authors = info?.authors.orEmpty(),
            series = info?.series,
            seriesIndex = info?.seriesIndex,
            language = info?.language,
            description = info?.description,
            publisher = info?.publisher,
            cover = coverPath,
        )
        mutex.withLock {
            index(serverId)[path] = stored
            dirty += serverId
        }
    }

    /**
     * issue #642 — keeps what an audio file says about itself (null: nothing could be read), its
     * cover saved beside the others. Returns what was kept.
     */
    suspend fun putAudio(serverId: String, path: String, signature: String, details: AudioFileDetails?, coverSkipped: Boolean = false): Stored {
        val stored = audioStored(signature, details, saveCover(serverId, path, signature, details?.cover, details?.coverExtension))
            .copy(coverSkipped = coverSkipped)
        mutex.withLock {
            index(serverId)[path] = stored
            dirty += serverId
        }
        return stored
    }

    private fun saveCover(serverId: String, path: String, signature: String, bytes: ByteArray?, extension: String?): String? {
        bytes ?: return null
        val file = serverDir(serverId) / "covers" / "${hash("$path|$signature")}.${extension ?: "img"}"
        return runCatching {
            fs.createDirectories(file.parent!!)
            fs.write(file) { write(bytes) }
            file.name
        }.getOrNull()
    }

    /** Where [stored]'s cover is on the device now, if it's still there. */
    fun coverFile(serverId: String, stored: Stored): String? {
        val name = stored.cover?.substringAfterLast('/')?.takeIf { it.isNotEmpty() } ?: return null
        val file = serverDir(serverId) / "covers" / name
        return file.toString().takeIf { runCatching { fs.exists(file) }.getOrDefault(false) }
    }

    suspend fun flush(serverId: String) = mutex.withLock {
        if (serverId !in dirty) return@withLock
        dirty -= serverId
        val file = serverDir(serverId) / INDEX
        runCatching {
            fs.createDirectories(file.parent!!)
            fs.write(file) { writeUtf8(json.encodeToString(SERIALIZER, index(serverId))) }
        }
    }

    /** Forgets a removed server's details and covers. */
    suspend fun clear(serverId: String) = mutex.withLock {
        loaded.remove(serverId)
        dirty -= serverId
        runCatching { fs.deleteRecursively(serverDir(serverId)) }
    }

    private fun index(serverId: String): MutableMap<String, Stored> = loaded.getOrPut(serverId) {
        val file = serverDir(serverId) / INDEX
        runCatching { json.decodeFromString(SERIALIZER, fs.read(file) { readUtf8() }).toMutableMap() }
            .getOrElse { mutableMapOf() }
    }

    private fun serverDir(serverId: String): Path = root / serverId.filter { it.isLetterOrDigit() || it == '-' }.ifEmpty { "server" }

    companion object {
        private const val INDEX = "details.json"
        private val SERIALIZER = MapSerializer(String.serializer(), Stored.serializer())
        private val json = Json { ignoreUnknownKeys = true }

        /** issue #642 — an audio file's details as kept, with [cover] its cover's file name. */
        fun audioStored(signature: String, details: AudioFileDetails?, cover: String? = null) = Stored(
            signature = signature,
            title = details?.title,
            authors = details?.authors.orEmpty(),
            description = details?.description,
            cover = cover,
            album = details?.album,
            narrators = details?.narrators.orEmpty(),
            durationMs = details?.durationMs,
            chapters = details?.chapters.orEmpty().map { StoredChapter(it.title, it.startMs) },
            track = details?.trackNumber,
            disc = details?.discNumber,
        )

        /** What identifies one version of a file: its ETag, else its size and date. */
        fun signature(etag: String?, size: Long?, modifiedMillis: Long?): String =
            etag?.trim('"', ' ')?.takeIf { it.isNotEmpty() } ?: "${size ?: -1}-${modifiedMillis ?: -1}"

        /** FNV-1a, 64-bit, in hex: a short, stable file name for a cover. */
        internal fun hash(text: String): String {
            var h = -0x340d631b7bdddcdbL
            for (b in text.encodeToByteArray()) {
                h = h xor (b.toLong() and 0xFF)
                h *= 0x100000001b3L
            }
            return h.toULong().toString(16)
        }
    }
}
