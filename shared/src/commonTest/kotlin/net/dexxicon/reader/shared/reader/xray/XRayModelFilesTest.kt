package net.dexxicon.reader.shared.reader.xray

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import net.dexxicon.reader.core.network.NetworkStatus
import okio.FileSystem
import okio.Path
import org.kotlincrypto.hash.sha2.SHA256

/** issue #811, part 3 — the model's download: resumed, checked against its checksum, kept, removed. */
class XRayModelFilesTest {
    private val dir: Path = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "xray-model-test-${Random.nextLong().toULong()}"
    private val fs = FileSystem.SYSTEM

    @AfterTest
    fun cleanUp() {
        fs.deleteRecursively(dir)
    }

    private val bytes = ByteArray(300_000) { (it * 31 % 251).toByte() }
    private val spec = XRayModelSpec("test-model", "test-model.gguf", "https://models.example/test.gguf", bytes.size.toLong(), sha(bytes))
    private val requests = mutableListOf<HttpRequestData>()

    private fun sha(data: ByteArray): String =
        SHA256().let { it.update(data); it.digest() }.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

    /** A site that serves [served] and honours ranges unless told not to; [cutAt] stops the body there. */
    private fun site(served: ByteArray = bytes, ranges: Boolean = true, cutAt: Int? = null): HttpClient =
        HttpClient(MockEngine { request -> serve(request, served, ranges, cutAt) }) { expectSuccess = true }

    private fun MockRequestHandleScope.serve(request: HttpRequestData, served: ByteArray, ranges: Boolean, cutAt: Int?) = run {
        requests += request
        val range = request.headers[HttpHeaders.Range]?.removePrefix("bytes=")?.removeSuffix("-")?.toIntOrNull()
        val from = if (ranges && range != null) range else 0
        val end = cutAt ?: served.size
        respond(
            served.copyOfRange(from, end),
            if (from > 0) HttpStatusCode.PartialContent else HttpStatusCode.OK,
            headersOf(HttpHeaders.ContentType, "application/octet-stream"),
        )
    }

    private fun files(client: HttpClient, scope: CoroutineScope, network: NetworkStatus = NetworkStatus.UNMETERED, free: Long? = null) =
        XRayModelFiles(client, dir.toString(), Dispatchers.Unconfined, scope, { network }, spec, freeBytes = { free })

    private suspend fun XRayModelFiles.finished(): XRayModelState =
        state.first { it is XRayModelState.Ready || it is XRayModelState.Failed }

    @Test
    fun aDownloadIsCheckedAndKept() = runTest {
        val files = files(site(), backgroundScope)
        assertEquals(XRayModelState.Absent, files.refresh())
        files.start()
        assertEquals(XRayModelState.Ready(spec.bytes), files.finished())
        assertTrue(fs.exists(dir / spec.fileName))
        assertFalse(fs.exists(dir / "${spec.fileName}.part"))
        assertNull(requests.single().headers[HttpHeaders.Range])
        // The next run of the app finds it checked, without reading it again or asking the site.
        val again = files(site(), backgroundScope)
        assertIs<XRayModelState.Ready>(again.refresh())
        assertEquals(1, requests.size)
    }

    @Test
    fun aCutOffDownloadCarriesOnFromWhereItStopped() = runTest {
        val first = files(site(cutAt = 120_000), backgroundScope)
        first.start()
        val failed = assertIs<XRayModelState.Failed>(first.finished())
        assertEquals(XRayDownloadProblem.NETWORK, failed.problem)
        assertEquals(120_000L, failed.done)

        // A new run of the app sees the part download, and carries it on with a range.
        val second = files(site(), backgroundScope)
        assertIs<XRayModelState.Failed>(second.refresh())
        second.start()
        assertEquals(XRayModelState.Ready(spec.bytes), second.finished())
        assertEquals("bytes=120000-", requests.last().headers[HttpHeaders.Range])
        assertEquals(bytes.toList(), fs.read(dir / spec.fileName) { readByteArray() }.toList())
    }

    @Test
    fun aSiteThatIgnoresTheRangeStartsAgain() = runTest {
        files(site(cutAt = 50_000), backgroundScope).apply { start(); finished() }
        val files = files(site(ranges = false), backgroundScope)
        files.start()
        assertEquals(XRayModelState.Ready(spec.bytes), files.finished())
        assertEquals(bytes.toList(), fs.read(dir / spec.fileName) { readByteArray() }.toList())
    }

    @Test
    fun aFileThatFailsTheChecksumIsThrownAway() = runTest {
        val wrong = bytes.copyOf().also { it[1000] = (it[1000] + 1).toByte() }
        val files = files(site(served = wrong), backgroundScope)
        files.start()
        val failed = assertIs<XRayModelState.Failed>(files.finished())
        assertEquals(XRayDownloadProblem.DAMAGED, failed.problem)
        assertFalse(fs.exists(dir / "${spec.fileName}.part"))
        assertFalse(fs.exists(dir / spec.fileName))
    }

    @Test
    fun aFileLargerThanPinnedStops() = runTest {
        val files = files(site(served = bytes + ByteArray(10)), backgroundScope)
        files.start()
        assertEquals(XRayDownloadProblem.DAMAGED, assertIs<XRayModelState.Failed>(files.finished()).problem)
    }

    @Test
    fun tooLittleSpaceStopsBeforeDownloading() = runTest {
        val files = files(site(), backgroundScope, free = 1_000)
        files.start()
        assertEquals(XRayDownloadProblem.SPACE, assertIs<XRayModelState.Failed>(files.finished()).problem)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun aSiteErrorSaysSo() = runTest {
        val client = HttpClient(MockEngine { respond("", HttpStatusCode.NotFound) }) { expectSuccess = true }
        val files = files(client, backgroundScope)
        files.start()
        assertEquals(XRayDownloadProblem.SERVER, assertIs<XRayModelState.Failed>(files.finished()).problem)
    }

    @Test
    fun theSheetKnowsMobileData() = runTest {
        assertTrue(files(site(), backgroundScope, network = NetworkStatus.AVAILABLE).metered())
        assertFalse(files(site(), backgroundScope, network = NetworkStatus.UNMETERED).metered())
    }

    @Test
    fun removeTakesTheModelAndTheSpeedTestAway() = runTest {
        val files = files(site(), backgroundScope)
        files.start()
        files.finished()
        files.saveGpu(true)
        assertEquals(true, files.savedGpu())
        files.remove()
        assertEquals(XRayModelState.Absent, files.state.value)
        assertFalse(fs.exists(dir / spec.fileName))
        assertNull(files.savedGpu())
        assertIs<XRayModelState.Absent>(files(site(), backgroundScope).refresh())
    }

    @Test
    fun anOlderModelsFileIsRemoved() = runTest {
        fs.createDirectories(dir)
        fs.write(dir / "qwen-old.gguf") { writeUtf8("old") }
        fs.write(dir / XRayModelFiles.LOW_MEMORY_MARK) { writeUtf8("") }
        files(site(), backgroundScope).refresh()
        assertFalse(fs.exists(dir / "qwen-old.gguf"))
        assertTrue(fs.exists(dir / XRayModelFiles.LOW_MEMORY_MARK))
    }

    @Test
    fun aDebugTestModelIsReadFromItsFile() {
        assertNull(XRayModelSpec.testFile(dir.toString()))
        fs.createDirectories(dir)
        fs.write(dir / XRayModelFiles.TEST_SPEC) { writeUtf8("""{"url":"http://127.0.0.1:8811/m.gguf","bytes":42,"sha256":"ABC"}""") }
        val spec = XRayModelSpec.testFile(dir.toString())!!
        assertEquals("http://127.0.0.1:8811/m.gguf", spec.url)
        assertEquals(42L, spec.bytes)
        assertEquals("abc", spec.sha256)
        assertEquals("debug-test.gguf", spec.fileName)
        // Its checksum mark mustn't overwrite the test file.
        assertTrue("${spec.id}.json" != XRayModelFiles.TEST_SPEC)
        fs.write(dir / XRayModelFiles.TEST_SPEC) { writeUtf8("not json") }
        assertNull(XRayModelSpec.testFile(dir.toString()))
    }

    @Test
    fun startingTwiceDownloadsOnce() = runTest {
        val files = files(site(), backgroundScope)
        files.start()
        files.start()
        files.finished()
        files.start()
        assertEquals(1, requests.size)
    }
}
