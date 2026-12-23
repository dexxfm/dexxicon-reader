package net.dexxicon.reader.shared.reader.epub

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import net.dexxicon.reader.core.common.ebook.ChapterRepair
import platform.Foundation.NSData
import platform.Foundation.create
import platform.posix.memcpy

/**
 * issue #889 — an EPUB chapter that isn't well-formed XML, made so for the web view; null to leave
 * [chapter] as it is. Android applies the same rule in `PublicationStreamer`.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
fun repairedEpubChapter(chapter: NSData): NSData? {
    if (chapter.length == 0uL) return null
    val bytes = ByteArray(chapter.length.toInt())
    bytes.usePinned { memcpy(it.addressOf(0), chapter.bytes, chapter.length) }
    val repaired = ChapterRepair.repair(bytes)?.takeIf { it.isNotEmpty() } ?: return null
    return repaired.usePinned { NSData.create(bytes = it.addressOf(0), length = repaired.size.toULong()) }
}
