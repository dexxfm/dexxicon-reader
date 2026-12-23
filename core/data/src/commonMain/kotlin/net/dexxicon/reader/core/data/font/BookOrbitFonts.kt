package net.dexxicon.reader.core.data.font

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.ResponseException
import io.ktor.client.request.get
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentLength
import io.ktor.utils.io.readAvailable
import kotlinx.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.common.alphabetically
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.buffer
import okio.use
import kotlin.random.Random

@Serializable
enum class FontScope(val endpoint: String) {
    SERVER("server-fonts"),
    USER("fonts"),
}

@Serializable
data class BookOrbitFont(
    val id: Long,
    val familyName: String,
    val format: String,
    val weight: Int,
    val style: String,
    val weightMin: Int? = null,
    val weightMax: Int? = null,
    val fileSize: Long,
)

/** Why one of a server's two font collections didn't come back (PR #374). */
sealed interface FontFetchFailure {
    /** The server answered with an error status, e.g. 403 for personal fonts it won't share. */
    data class Refused(val status: Int) : FontFetchFailure
    /** No answer at all: offline, DNS, TLS, timeout. */
    data object Unreachable : FontFetchFailure
    /** An answer this app couldn't parse as a font list. */
    data object Unreadable : FontFetchFailure
}

/**
 * The families a server offered, from whichever collections came back, and why any other
 * collection didn't — one collection failing no longer hides the other.
 */
data class FontDiscovery(
    val serverName: String,
    val families: List<AvailableFontFamily>,
    val failures: Map<FontScope, FontFetchFailure> = emptyMap(),
) {
    /** A sentence for the reader, or null when both collections came back. */
    val problem: String? get() = fontDiscoveryProblem(serverName, failures, families.map { it.scope }.toSet())
}

internal fun fontDiscoveryProblem(
    serverName: String,
    failures: Map<FontScope, FontFetchFailure>,
    listed: Set<FontScope> = emptySet(),
): String? {
    if (failures.isEmpty()) return null
    if (failures.size == FontScope.entries.size && failures.values.all { it == FontFetchFailure.Unreachable }) {
        return "Couldn't reach $serverName for its fonts. Check the connection and try again."
    }
    return FontScope.entries.mapNotNull { scope ->
        val what = when (scope) {
            FontScope.SERVER -> "its server fonts"
            FontScope.USER -> "your personal fonts"
        }
        when (val failure = failures[scope]) {
            null -> null
            is FontFetchFailure.Refused -> "$serverName didn't send $what (${statusText(failure.status)})."
            FontFetchFailure.Unreachable -> "Couldn't reach $serverName for $what."
            FontFetchFailure.Unreadable -> "$serverName sent $what in a form this app can't read."
        }
    }.joinToString(" ") + when {
        FontScope.SERVER in listed -> " The server collection is listed above."
        FontScope.USER in listed -> " Your personal collection is listed above."
        else -> ""
    }
}

/** "403 Forbidden" — from the code alone, since HTTP/2 responses carry no reason phrase. */
internal fun statusText(status: Int): String =
    HttpStatusCode.allStatusCodes.firstOrNull { it.value == status }?.let { "$status ${it.description}" } ?: "$status"

/** Classifies a font request's failure without exposing the request URL (PR #374). */
fun fontFetchFailure(e: Throwable): FontFetchFailure = when (e) {
    is ResponseException -> FontFetchFailure.Refused(e.response.status.value)
    // Every engine's connection failures and timeouts are IOExceptions; anything else came
    // from reading the answer (JSON conversion).
    is IOException -> FontFetchFailure.Unreachable
    else -> FontFetchFailure.Unreadable
}

/** The end of "Couldn't download <family>: …" — our own checks speak for themselves. */
fun fontFailureReason(e: Throwable): String = when {
    // Ktor's ResponseException is an IllegalStateException too, and its message holds the URL.
    e !is ResponseException && (e is IllegalArgumentException || e is IllegalStateException) ->
        e.message ?: "something went wrong."
    else -> when (val failure = fontFetchFailure(e)) {
        is FontFetchFailure.Refused -> "the server answered ${statusText(failure.status)}."
        FontFetchFailure.Unreachable -> "the server couldn't be reached."
        FontFetchFailure.Unreadable -> "the server sent something this app can't read."
    }
}

data class AvailableFontFamily(
    val serverId: String,
    val serverName: String,
    val scope: FontScope,
    val name: String,
    val faces: List<BookOrbitFont>,
)

@Serializable
data class DownloadedFontFace(
    val fileName: String,
    val format: String,
    val weight: Int,
    val style: String,
    val weightMin: Int?,
    val weightMax: Int?,
)

@Serializable
data class DownloadedFontFamily(
    val id: String,
    val serverId: String,
    val serverName: String,
    val scope: FontScope,
    val name: String,
    val enabled: Boolean,
    val faces: List<DownloadedFontFace>,
)

/**
 * Downloads and metadata share one private directory. Only a complete family is published in
 * the index; a failed transfer never replaces or exposes an existing family.
 */
class BookOrbitFontLibrary(
    private val client: HttpClient,
    directory: String,
    private val io: CoroutineDispatcher,
) {
    private val fs = FileSystem.SYSTEM
    private val root = directory.toPath()
    private val index = root / "families.json"
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private val _families = MutableStateFlow<List<DownloadedFontFamily>>(emptyList())
    val families: StateFlow<List<DownloadedFontFamily>> = _families.asStateFlow()
    private val _missingFamilies = MutableStateFlow<Set<String>>(emptySet())
    val missingFamilies: StateFlow<Set<String>> = _missingFamilies.asStateFlow()
    /**
     * True when the saved list of downloaded fonts couldn't be read (PR #374). The library then
     * acts empty, so books still open with their own fonts, until [reset] clears it.
     */
    private val _damaged = MutableStateFlow(false)
    val damaged: StateFlow<Boolean> = _damaged.asStateFlow()
    private var loaded = false

    suspend fun load() = withContext(io) {
        mutex.withLock { loadLocked() }
    }

    /**
     * Deletes every downloaded font and the saved list, whatever state they're in — the way out
     * of [damaged], where nothing else can be changed because nothing could be read.
     */
    suspend fun reset() = withContext(io) {
        mutex.withLock {
            if (fs.exists(root)) fs.deleteRecursively(root)
            fs.createDirectories(root)
            _families.value = emptyList()
            _missingFamilies.value = emptySet()
            _damaged.value = false
            loaded = true
        }
    }

    private fun loadLocked() {
        if (loaded) return
        fs.createDirectories(root)
        val saved = try {
            readIndex()
        } catch (e: Exception) {
            // Unparseable or failing validation: don't throw (every EPUB loads this list), and
            // don't guess which families are still good.
            null
        }
        if (saved == null) {
            _families.value = emptyList()
            _missingFamilies.value = emptySet()
            _damaged.value = true
            loaded = true
            return
        }
        _missingFamilies.value = saved.filter { family ->
            family.faces.any { face -> !fs.exists(root / family.id / face.fileName) }
        }.map { it.id }.toSet()
        _families.value = saved
        loaded = true
    }

    private fun readIndex(): List<DownloadedFontFamily> {
        if (!fs.exists(index)) return emptyList()
        val saved = json.decodeFromString<List<DownloadedFontFamily>>(fs.read(index) { readUtf8() })
        require(saved.all { family ->
            isSafeId(family.id) && family.faces.isNotEmpty() && family.faces.all { face ->
                isSafeFileName(face.fileName) && face.format in FORMATS &&
                    face.style in setOf("normal", "italic") && face.weight in 1..1000 &&
                    validWeightRange(face.weightMin, face.weightMax)
            }
        }) { "The downloaded font library metadata is damaged." }
        return saved
    }

    /** Asks for both collections separately, so a refused personal list still shows the server's. */
    suspend fun discover(server: Server): FontDiscovery {
        require(server.type == ServerType.BOOKORBIT) { "Fonts require a BookOrbit server." }
        val failures = mutableMapOf<FontScope, FontFetchFailure>()
        val families = FontScope.entries.flatMap { scope ->
            val faces: List<BookOrbitFont> = try {
                client.get(server.resolve("/api/v1/${scope.endpoint}")).body()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures[scope] = fontFetchFailure(e)
                emptyList()
            }
            faces.groupBy { it.familyName }.map { (name, familyFaces) ->
                AvailableFontFamily(server.id, server.displayName, scope, name, familyFaces)
            }
        }.sortedWith(alphabetically { it.name })
        return FontDiscovery(server.displayName, families, failures)
    }

    suspend fun download(server: Server, family: AvailableFontFamily) = withContext(io) {
        require(server.type == ServerType.BOOKORBIT && server.id == family.serverId)
        require(family.name.isNotBlank() && family.faces.isNotEmpty())
        mutex.withLock {
            loadLocked()
            check(!_damaged.value) { DAMAGED }
            require(_families.value.none {
                it.serverId == family.serverId && it.scope == family.scope && it.name == family.name
            }) { "This font family is already downloaded." }
            val id = generateId()
            val staging = root / "$id.pending"
            val target = root / id
            fs.createDirectories(staging)
            var committed = false
            try {
                val faces = family.faces.mapIndexed { index, face ->
                    validate(face, family.name)
                    val name = "$id-$index.${face.format}"
                    val path = staging / name
                    client.prepareGet(server.resolve("/api/v1/${family.scope.endpoint}/${face.id}/file"))
                        .execute { response ->
                            require(response.contentLength()?.let { it in 1..MAX_FONT_BYTES } != false) {
                                "Font file is too large or empty."
                            }
                            val channel = response.bodyAsChannel()
                            var total = 0L
                            fs.sink(path).buffer().use { sink ->
                                val buffer = ByteArray(64 * 1024)
                                while (!channel.isClosedForRead) {
                                    val read = channel.readAvailable(buffer, 0, buffer.size)
                                    if (read <= 0) continue
                                    total += read
                                    require(total <= MAX_FONT_BYTES) { "Font file is too large." }
                                    sink.write(buffer, 0, read)
                                }
                            }
                            require(total > 0) { "Font file is empty." }
                            require(total == face.fileSize) { "Font file size differs from the server's metadata." }
                        }
                    DownloadedFontFace(name, face.format, face.weight, face.style, face.weightMin, face.weightMax)
                }
                fs.atomicMove(staging, target)
                val saved = DownloadedFontFamily(
                    id, family.serverId, family.serverName, family.scope, family.name, true, faces,
                )
                saveLocked(_families.value + saved)
                committed = true
            } finally {
                if (!committed) {
                    if (fs.exists(staging)) fs.deleteRecursively(staging)
                    if (fs.exists(target)) fs.deleteRecursively(target)
                }
            }
        }
    }

    suspend fun setEnabled(id: String, enabled: Boolean) = withContext(io) {
        mutex.withLock {
            loadLocked()
            require(_families.value.any { it.id == id }) { "Font family not found." }
            require(!enabled || id !in _missingFamilies.value) { "Remove and download this family again; font files are missing." }
            saveLocked(_families.value.map { if (it.id == id) it.copy(enabled = enabled) else it })
        }
    }

    suspend fun remove(id: String) = withContext(io) {
        mutex.withLock {
            loadLocked()
            require(isSafeId(id) && _families.value.any { it.id == id }) { "Font family not found." }
            saveLocked(_families.value.filterNot { it.id == id })
            _missingFamilies.value -= id
            if (fs.exists(root / id)) fs.deleteRecursively(root / id)
        }
    }

    fun filePath(family: DownloadedFontFamily, face: DownloadedFontFace): String {
        require(isSafeId(family.id) && isSafeFileName(face.fileName) && face in family.faces)
        return (root / family.id / face.fileName).toString()
    }

    private fun saveLocked(families: List<DownloadedFontFamily>) {
        val temporary = root / "families.json.pending"
        fs.write(temporary) { writeUtf8(json.encodeToString(families)) }
        fs.atomicMove(temporary, index)
        _families.value = families
    }

    private fun generateId(): String {
        while (true) {
            val id = Random.nextLong().toULong().toString(16) + Random.nextLong().toULong().toString(16)
            if (!fs.exists(root / id) && !fs.exists(root / "$id.pending")) return id
        }
    }

    private fun validate(face: BookOrbitFont, familyName: String) {
        require(face.id > 0 && face.familyName == familyName)
        require(face.format in FORMATS && face.style in setOf("normal", "italic"))
        require(face.weight in 1..1000 && face.fileSize in 1..MAX_FONT_BYTES)
        require(validWeightRange(face.weightMin, face.weightMax))
    }

    private fun validWeightRange(min: Int?, max: Int?): Boolean =
        (min == null && max == null) || (min != null && max != null && min in 1..1000 && max in min..1000)

    private fun isSafeId(id: String): Boolean =
        id.isNotEmpty() && id.length <= 32 && id.all { it in '0'..'9' || it in 'a'..'f' }

    private fun isSafeFileName(name: String): Boolean =
        name.isNotEmpty() && name.all { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '.' } &&
            name != "." && name != ".."

    private companion object {
        const val DAMAGED = "Your downloaded fonts couldn't be read. Reset them, then download again."
        const val MAX_FONT_BYTES = 50L * 1024 * 1024
        val FORMATS = setOf("ttf", "otf", "woff", "woff2")
    }
}
