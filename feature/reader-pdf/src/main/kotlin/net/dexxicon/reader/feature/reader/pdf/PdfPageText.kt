package net.dexxicon.reader.feature.reader.pdf

import android.annotation.SuppressLint
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.ext.SdkExtensions
import java.io.Closeable
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.common.Logger

/**
 * issue #811, part 4 — a PDF's text, a page at a time, for X-Ray. The reader draws pages with
 * PDFium (Readium's adapter), which has no way to read their text; Android's own PdfRenderer can,
 * on Android 15, and on Android 12 to 14 once Google Play's system updates have brought it
 * (SDK extension 13). It opens the same file on its own, so it never gets in the reader's way.
 *
 * PdfRenderer has one page open at a time and isn't safe across threads: every call runs on one
 * thread of its own.
 */
internal class PdfPageText private constructor(
    private val file: ParcelFileDescriptor,
    private val renderer: PdfRenderer,
) : Closeable {
    private var closed = false

    /** Page [page]'s text (1-based); null when it can't be read. Blank for a scanned page. */
    @SuppressLint("NewApi")
    suspend fun text(page: Int): String? = withContext(THREAD) {
        if (closed || page < 1 || page > renderer.pageCount) return@withContext null
        try {
            renderer.openPage(page - 1).use { open -> open.textContents.joinToString("\n") { it.text.orEmpty() } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(TAG, "No text on page $page: ${e.message}")
            null
        }
    }

    override fun close() {
        // On its thread, after any page being read; the reader closing doesn't wait for it.
        CLOSING.launch {
            if (closed) return@launch
            closed = true
            runCatching { renderer.close() }
            runCatching { file.close() }
        }
    }

    companion object {
        private const val TAG = "XRay"

        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        private val THREAD = Dispatchers.IO.limitedParallelism(1)
        private val CLOSING = CoroutineScope(SupervisorJob() + THREAD)

        /** Whether this phone can read a PDF's text: Android 15, or 12 to 14 with SDK extension 13. */
        fun supported(): Boolean = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM -> true
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 13
            else -> false
        }

        /** [pdf]'s text, page by page; null on a phone that can't, or for a PDF it can't open (a password). */
        suspend fun open(pdf: File): PdfPageText? {
            if (!supported()) return null
            return withContext(THREAD) {
                var descriptor: ParcelFileDescriptor? = null
                try {
                    descriptor = ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)
                    PdfPageText(descriptor, PdfRenderer(descriptor))
                } catch (e: CancellationException) {
                    descriptor?.close()
                    throw e
                } catch (e: Exception) {
                    // A password, a damaged file: no X-Ray for it.
                    Logger.w(TAG, "Can't read this PDF's text: ${e.message}")
                    runCatching { descriptor?.close() }
                    null
                }
            }
        }
    }
}
