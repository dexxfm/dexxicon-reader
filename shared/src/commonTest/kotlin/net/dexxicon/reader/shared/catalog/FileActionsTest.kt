package net.dexxicon.reader.shared.catalog

import net.dexxicon.reader.core.model.ContentFormat
import kotlin.test.Test
import kotlin.test.assertEquals

class FileActionsTest {
    private fun actions(
        format: ContentFormat = ContentFormat.EPUB,
        streamed: Boolean = false,
        catalogOnly: Boolean = false,
        hasFile: Boolean = true,
        supportsDownloads: Boolean = true,
    ) = fileActions(format, streamed, catalogOnly, hasFile, supportsDownloads)

    @Test
    fun anOpdsBookWithAFreeFileCanBeKeptAndSaved() {
        // Issue #545: these were hidden for every OPDS book.
        assertEquals(FileActions(offline = true, saveCopy = true), actions(catalogOnly = true, hasFile = true))
    }

    @Test
    fun anOpdsBookWithoutAFreeFileOffersNeither() {
        assertEquals(FileActions(offline = false, saveCopy = false), actions(catalogOnly = true, hasFile = false))
    }

    @Test
    fun aServerBookIsUnchanged() {
        assertEquals(FileActions(offline = true, saveCopy = true), actions())
        assertEquals(FileActions(offline = true, saveCopy = false), actions(format = ContentFormat.AUDIOBOOK))
        assertEquals(FileActions(offline = false, saveCopy = false), actions(streamed = true))
    }

    @Test
    fun withoutDownloadsOnlySavingACopyRemains() {
        assertEquals(FileActions(offline = false, saveCopy = true), actions(catalogOnly = true, supportsDownloads = false))
    }
}
