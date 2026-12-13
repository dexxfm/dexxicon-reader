package net.dexxicon.reader.core.data.download

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.writeFully
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.dexxicon.reader.core.database.dao.DownloadDao
import net.dexxicon.reader.core.database.entity.DownloadEntity
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.DownloadPart
import net.dexxicon.reader.core.model.DownloadStatus
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** issue #719 — iPhone downloads the app was closed in the middle of. */
class IosDownloadRepositoryTest {

    @get:Rule val temp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dao = FakeDownloadDao()
    private val requests = ConcurrentHashMap<String, Int>()
    private val content = "the whole book".toByteArray()

    /** What the server answers; a channel left open is a download still going. */
    private var answer: suspend () -> ByteReadChannel = { ByteReadChannel(content) }

    private val repository by lazy {
        IosDownloadRepository(
            httpClient = HttpClient(
                MockEngine { request ->
                    requests.merge(request.url.encodedPath, 1, Int::plus)
                    respond(answer())
                },
            ),
            dao = dao,
            downloadLimitBytes = { null },
            appScope = scope,
            io = Dispatchers.Default,
            documentsDir = { temp.root.path },
        )
    }

    @After
    fun stop() = scope.cancel()

    @Test
    fun `unfinished downloads carry on when the app opens`() = runBlocking<Unit> {
        dao.upsert(entity("half", DownloadStatus.RUNNING))
        dao.upsert(entity("waiting", DownloadStatus.QUEUED))
        dao.upsert(entity("broken", DownloadStatus.FAILED))
        dao.upsert(entity("kept", DownloadStatus.DONE))
        file("half.epub.part").writeText("the who")

        repository.resumeInterrupted()

        until { dao.status("half") == DownloadStatus.DONE && dao.status("waiting") == DownloadStatus.DONE }
        assertThat(file("half.epub").readBytes()).isEqualTo(content)
        assertThat(file("half.epub.part").exists()).isFalse()
        assertThat(requests.keys).containsExactly("/half", "/waiting")
        assertThat(dao.status("broken")).isEqualTo(DownloadStatus.FAILED)
    }

    @Test
    fun `an audiobook of several files keeps the ones it has`() = runBlocking<Unit> {
        val parts = listOf("one", "two").map { DownloadPart(url = "https://books.test/$it", durationMs = 1_000, fileExtension = "mp3") }
        dao.upsert(entity("audio", DownloadStatus.RUNNING, ContentFormat.AUDIOBOOK, parts))
        val folder = file(downloadPartsFolderName("audio")).apply { mkdirs() }
        File(folder, parts[0].fileName(0)).writeText("first")

        repository.resumeInterrupted()

        until { dao.status("audio") == DownloadStatus.DONE }
        assertThat(File(folder, parts[0].fileName(0)).readText()).isEqualTo("first")
        assertThat(File(folder, parts[1].fileName(1)).readBytes()).isEqualTo(content)
        assertThat(requests.keys).containsExactly("/two")
    }

    @Test
    fun `a download already running isn't started twice`() = runBlocking<Unit> {
        answer = { ByteChannel() }
        dao.upsert(entity("slow", DownloadStatus.QUEUED))
        repository.resumeInterrupted()
        until { requests["/slow"] == 1 }

        repository.resumeInterrupted()
        delay(100)

        assertThat(requests["/slow"]).isEqualTo(1)
    }

    @Test
    fun `cancelling an unfinished download leaves no file behind`() = runBlocking<Unit> {
        answer = { ByteChannel(autoFlush = true).also { it.writeFully(ByteArray(10)) } }
        dao.upsert(entity("slow", DownloadStatus.QUEUED))
        repository.resumeInterrupted()
        until { file("slow.epub.part").exists() }

        repository.remove(SERVER, "slow")

        assertThat(file("slow.epub.part").exists()).isFalse()
        assertThat(dao.status("slow")).isNull()
    }

    @Test
    fun `a server that can't be reached is said in plain words`() = runBlocking<Unit> {
        answer = { throw IOException("Error Domain=NSURLErrorDomain Code=-1004") }
        dao.upsert(entity("lost", DownloadStatus.RUNNING))

        repository.resumeInterrupted()

        until { dao.status("lost") == DownloadStatus.FAILED }
        assertThat(dao.find("server::lost")?.error).isEqualTo("Couldn't reach your server")
    }

    @Test
    fun `an audiobook is saved under the name that fits it`() = runBlocking<Unit> {
        for ((book, start, name) in listOf(
            Triple("tagged", "ID3 and so on", "tagged.mp3"),
            Triple("usual", "\u0000\u0000\u0000 ftypM4B ", "usual.m4b"),
            Triple("unknown", "something else", "unknown.m4b"),
        )) {
            answer = { ByteReadChannel(start.toByteArray()) }
            dao.upsert(entity(book, DownloadStatus.QUEUED, ContentFormat.AUDIOBOOK))

            repository.resumeInterrupted()

            until { dao.status(book) == DownloadStatus.DONE }
            assertThat(repository.localFile(SERVER, book)).isEqualTo(file(name).path)
            assertThat(saved(book)).containsExactly(name)
        }
    }

    @Test
    fun `an audiobook saved under the wrong name before is renamed`() = runBlocking<Unit> {
        file("old.m4b").writeText("ID3 and so on")
        dao.upsert(entity("old", DownloadStatus.DONE, ContentFormat.AUDIOBOOK).copy(localPath = file("old.m4b").path, downloadedBytes = 13))

        val found = List(20) { async(Dispatchers.Default) { repository.localFile(SERVER, "old") } }.awaitAll()

        assertThat(found.toSet()).containsExactly(file("old.mp3").path)

        assertThat(file("old.mp3").readText()).isEqualTo("ID3 and so on")
        assertThat(dao.find("server::old")?.localPath).isEqualTo(file("old.mp3").path)
        assertThat(dao.find("server::old")?.downloadedBytes).isEqualTo(13)

        repository.remove(SERVER, "old")
        assertThat(saved("old")).isEmpty()
    }

    @Test
    fun `an audiobook renamed just before the app closed is found`() = runBlocking<Unit> {
        file("cut.mp3").writeText("ID3 and so on")
        dao.upsert(entity("cut", DownloadStatus.DONE, ContentFormat.AUDIOBOOK).copy(localPath = file("cut.m4b").path))

        assertThat(repository.localFile(SERVER, "cut")).isEqualTo(file("cut.mp3").path)
        assertThat(dao.find("server::cut")?.localPath).isEqualTo(file("cut.mp3").path)
    }

    @Test
    fun `downloading an audiobook again leaves one copy`() = runBlocking<Unit> {
        file("again.mp3").writeText("ID3 the first copy")
        answer = { ByteReadChannel("fLaC the second".toByteArray()) }
        dao.upsert(entity("again", DownloadStatus.QUEUED, ContentFormat.AUDIOBOOK))

        repository.resumeInterrupted()

        until { dao.status("again") == DownloadStatus.DONE }
        assertThat(saved("again")).containsExactly("again.flac")
    }

    @Test
    fun `parts of an unknown type are named once they're looked at`() = runBlocking<Unit> {
        val parts = listOf(
            DownloadPart(url = "https://books.test/one", durationMs = 1_000),
            DownloadPart(url = "https://books.test/two", durationMs = 1_000, fileExtension = "mp3"),
        )
        answer = { ByteReadChannel("ID3 and so on".toByteArray()) }
        dao.upsert(entity("parts", DownloadStatus.QUEUED, ContentFormat.AUDIOBOOK, parts))
        repository.resumeInterrupted()
        until { dao.status("parts") == DownloadStatus.DONE }

        repeat(2) {
            assertThat(repository.localTracks(SERVER, "parts")!!.map { it.url.substringAfterLast('/') })
                .containsExactly("001.mp3", "002.mp3").inOrder()
        }

        assertThat(file(downloadPartsFolderName("parts")).list()).asList().containsExactly("001.mp3", "002.mp3")
    }

    /** The files kept for [book]. */
    private fun saved(book: String) = file("x").parentFile!!.list()!!.filter { it.startsWith("$book.") }

    private suspend fun until(condition: suspend () -> Boolean) = withTimeout(10_000) {
        while (!condition()) delay(10)
    }

    private fun file(name: String) = File(temp.root, "library/$SERVER/$name").also { it.parentFile!!.mkdirs() }

    private fun entity(
        book: String,
        status: DownloadStatus,
        format: ContentFormat = ContentFormat.EPUB,
        parts: List<DownloadPart> = emptyList(),
    ) = DownloadEntity.new(
        serverId = SERVER,
        bookId = book,
        title = book,
        authors = emptyList(),
        series = null,
        coverUrl = null,
        format = format,
        sourceUrl = "https://books.test/$book",
        durationMs = null,
        seriesIndex = null,
        parts = parts,
        chapters = emptyList(),
    ).copy(status = status.name)

    private companion object {
        const val SERVER = "server"
    }
}

private class FakeDownloadDao : DownloadDao {
    private val rows = MutableStateFlow(emptyMap<String, DownloadEntity>())

    fun status(book: String): DownloadStatus? = rows.value["server::$book"]?.let { DownloadStatus.valueOf(it.status) }

    override fun observeAll(): Flow<List<DownloadEntity>> = rows.map { it.values.toList() }
    override suspend fun activeDownloads() = rows.value.values.filter { it.status == "QUEUED" || it.status == "RUNNING" }
    override fun observe(key: String): Flow<DownloadEntity?> = rows.map { it[key] }
    override suspend fun find(key: String): DownloadEntity? = rows.value[key]
    override suspend fun upsert(entity: DownloadEntity) = rows.update { it + (entity.key to entity) }

    override suspend fun updateState(
        key: String,
        status: String,
        downloaded: Long,
        total: Long?,
        localPath: String?,
        error: String?,
        updatedAt: Long,
    ) = rows.update { all ->
        val row = all[key] ?: return@update all
        all + (
            key to row.copy(
                status = status, downloadedBytes = downloaded, totalBytes = total,
                localPath = localPath, error = error, updatedAt = updatedAt,
            )
            )
    }

    override suspend fun deleteByKey(key: String) = rows.update { it - key }
    override suspend fun updateSeries(key: String, series: String?, seriesIndex: Double?) = Unit
    override suspend fun forServer(serverId: String) = rows.value.values.filter { it.serverId == serverId }
    override suspend fun deleteForServer(serverId: String) = rows.update { all -> all.filterValues { it.serverId != serverId } }
    override suspend fun findOrphaned(): List<DownloadEntity> = emptyList()
    override suspend fun deleteOrphaned() = Unit
}
