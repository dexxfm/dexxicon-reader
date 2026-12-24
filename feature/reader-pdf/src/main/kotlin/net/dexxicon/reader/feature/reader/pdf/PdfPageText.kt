package net.dexxicon.reader.feature.reader.pdf

import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.PdfRendererPreV
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.ext.SdkExtensions
import androidx.annotation.RequiresApi
import androidx.annotation.RequiresExtension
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
 * PDFium (Readium's adapter), which has no way to read their text; Android's own renderer can, on
 * Android 15, and on Android 12 to 14 once Google Play's system updates have brought it
 * (SDK extension 13). It opens the same file on its own, so it never gets in the reader's way.
 *
 * The renderer has one page open at a time and isn't safe across threads: every call runs on one
 * thread of its own.
 */
internal class PdfPageText private constructor(
    private val file: ParcelFileDescriptor,
    private val renderer: PageTexts,
) : Closeable {
    private var closed = false

    /** Page [page]'s text (1-based); null when it can't be read. Blank for a scanned page. */
    suspend fun text(page: Int): String? = withContext(THREAD) {
        if (closed || page < 1 || page > renderer.pageCount) return@withContext null
        try {
            renderer.text(page - 1)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(TAG, "No text on page $page: ${e.message}")
            null
        } catch (e: LinkageError) {
            // issue #919 — this phone hasn't got what it said it had: no X-Ray, rather than no PDF.
            Logger.w(TAG, "This phone can't read a PDF's text: ${e.message}")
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

        /** What reads a PDF's text on this phone; null when nothing does. */
        private fun rendererFor(pdf: ParcelFileDescriptor): PageTexts? = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM -> Android15Texts(pdf)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 13 -> UpdatedTexts(pdf)
            else -> null
        }

        /** [pdf]'s text, page by page; null on a phone that can't, or for a PDF it can't open (a password). */
        suspend fun open(pdf: File): PdfPageText? {
            // Before Android 12 there's nothing to ask.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
            return withContext(THREAD) {
                var descriptor: ParcelFileDescriptor? = null
                try {
                    descriptor = ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)
                    val renderer = rendererFor(descriptor)
                    if (renderer == null) descriptor.close()
                    renderer?.let { PdfPageText(descriptor, it) }
                } catch (e: CancellationException) {
                    descriptor?.close()
                    throw e
                } catch (e: Exception) {
                    // A password, a damaged file: no X-Ray for it.
                    Logger.w(TAG, "Can't read this PDF's text: ${e.message}")
                    runCatching { descriptor?.close() }
                    null
                } catch (e: LinkageError) {
                    Logger.w(TAG, "This phone can't read a PDF's text: ${e.message}")
                    runCatching { descriptor?.close() }
                    null
                }
            }
        }
    }
}

/** One PDF's page texts. */
private interface PageTexts : Closeable {
    val pageCount: Int

    /** Page [index]'s text, counted from 0. */
    fun text(index: Int): String
}

/** Android 15 and later: PdfRenderer reads text itself. */
@RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
private class Android15Texts(pdf: ParcelFileDescriptor) : PageTexts {
    private val renderer = PdfRenderer(pdf)
    override val pageCount: Int get() = renderer.pageCount
    override fun text(index: Int): String =
        renderer.openPage(index).use { page -> page.textContents.joinToString("\n") { it.text.orEmpty() } }
    override fun close() = renderer.close()
}

/**
 * issue #919 — Android 12 to 14 with SDK extension 13: the update can't add to PdfRenderer, which is
 * part of the phone's own Android, so it has the same thing in a class of its own. Calling the
 * other one crashed the app on every PDF.
 */
@RequiresExtension(extension = Build.VERSION_CODES.S, version = 13)
private class UpdatedTexts(pdf: ParcelFileDescriptor) : PageTexts {
    private val renderer = PdfRendererPreV(pdf)
    override val pageCount: Int get() = renderer.pageCount
    override fun text(index: Int): String =
        renderer.openPage(index).use { page -> page.textContents.joinToString("\n") { it.text.orEmpty() } }
    override fun close() = renderer.close()
}
