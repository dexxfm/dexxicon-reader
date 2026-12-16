package net.dexxicon.reader.shared.reader

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.data.download.ConvertedBooks
import net.dexxicon.reader.core.data.download.conversionErrorMessage

/**
 * issue #620 — for Swift's EPUB reader: the EPUB made from the MOBI, AZW3 or FB2 at [path], made
 * now the first time (off the main thread). [completion] gets the EPUB's path, or else the
 * message to show (a copy-protected book is refused, never unlocked). Called back on the main
 * thread.
 */
fun convertEbookForReader(path: String, completion: (String?, String?) -> Unit) {
    CoroutineScope(Dispatchers.Main).launch {
        try {
            val epub = ConvertedBooks.epubFor(path)
            completion(epub, null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w("EbookConversion", "Couldn't convert $path: ${e.message}")
            completion(null, conversionErrorMessage(e))
        }
    }
}
