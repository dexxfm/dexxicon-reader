package net.dexxicon.reader.core.common.ebook

/** issue #620 — why a book couldn't be converted, with a message to show as it is. */
sealed class EbookException(message: String, val userMessage: String) : Exception(message) {
    /** The file is copy-protected (DRM). It's refused: protection is never removed. */
    class CopyProtected : EbookException("copy-protected", "This book is copy-protected, so the app can't open it.")

    /** A format (or a part of one) the converter doesn't read, such as Kindle's KFX. */
    class Unsupported(what: String) : EbookException("unsupported: $what", "This book's file is in a form the app can't open.")

    /** The file is broken or isn't what it claims to be. */
    class Damaged(what: String) : EbookException("damaged: $what", "This book's file is damaged, so the app can't open it.")
}

/**
 * issue #620 — MOBI, AZW3 (KF8) and FB2 books to EPUB, so they open in the EPUB reader with
 * everything it has (themes, fonts, highlights, read aloud, sync). Runs the same in common code
 * on Android and iOS. The output depends only on the input: the same file always gives the same
 * bytes, so saved places and highlights stay where they were. [VERSION] changes whenever the
 * output would (a new version converts books again, and positions inside them may move).
 */
object EbookConverter {
    /** Bumped with any change to what the converter writes. */
    const val VERSION = 1

    enum class Kind { MOBI, FB2 }

    /** What [input] is, from its content: null when it's neither MOBI/AZW3 nor FB2. */
    fun sniff(input: ByteArray): Kind? {
        if (input.size >= 68) {
            val type = input.latin1(60, 68)
            if (type == "BOOKMOBI" || type == "TEXtREAd") return Kind.MOBI
        }
        if (ZipReader.isZip(input)) {
            val entries = runCatching { ZipReader.entries(input) }.getOrNull().orEmpty()
            return if (entries.any { it.name.lowercase().endsWith(".fb2") }) Kind.FB2 else null
        }
        val head = runCatching { Fb2Converter.decode(input.copyOfRange(0, minOf(input.size, 4096))) }.getOrNull().orEmpty()
        return if (head.contains("<FictionBook") || head.contains(":FictionBook")) Kind.FB2 else null
    }

    /** Converts [input] and writes the EPUB to [sink]. Throws [EbookException]. */
    fun convert(input: ByteArray, sink: ByteSink) {
        EpubWriter.write(toBook(input), sink)
    }

    /** Converts [input] to the bytes of an EPUB. Throws [EbookException]. */
    fun convert(input: ByteArray): ByteArray {
        val out = ByteBuilder(input.size + 64 * 1024)
        convert(input) { bytes, offset, length -> out.add(bytes, offset, offset + length) }
        return out.toByteArray()
    }

    internal fun toBook(input: ByteArray): EpubBook {
        if (input.size >= 68) {
            val type = input.latin1(60, 68)
            if (input.latin1(0, 3) == "TPZ" || type.startsWith("TPZ")) throw EbookException.Unsupported("Topaz")
        }
        if (input.size >= 8 && (input.latin1(0, 8) == "êDRMIONî" || input.latin1(0, 4) == "CONT")) {
            throw EbookException.Unsupported("KFX")
        }
        return try {
            when (sniff(input)) {
                Kind.MOBI -> MobiConverter.convert(Pdb(input))
                Kind.FB2 -> Fb2Converter.convert(input)
                null -> throw EbookException.Unsupported("unknown format")
            }
        } catch (e: EbookException) {
            throw e
        } catch (e: IndexOutOfBoundsException) {
            throw EbookException.Damaged(e.message ?: "out of bounds")
        } catch (e: IllegalArgumentException) {
            throw EbookException.Damaged(e.message ?: "bad value")
        } catch (e: IllegalStateException) {
            throw EbookException.Damaged(e.message ?: "bad state")
        }
    }
}
