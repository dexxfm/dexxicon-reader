package net.dexxicon.reader.core.data.download

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import net.dexxicon.reader.core.common.ebook.EbookConverter
import net.dexxicon.reader.core.common.ebook.EbookException
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipFile
import kotlin.test.assertFailsWith

/** issue #620 — the EPUB made from a MOBI, AZW3 or FB2 is kept next to it and made once. */
class ConvertedBooksTest {
    @get:Rule val folder = TemporaryFolder()

    private val fb2 = """<?xml version="1.0" encoding="utf-8"?>
        <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0">
        <description><title-info><book-title>Lamp</book-title><lang>en</lang></title-info></description>
        <body><section><title><p>One</p></title><p>The keeper counted ships.</p></section></body>
        </FictionBook>"""

    @Test
    fun `converts once, next to the book, and deletes with it`() = runTest {
        val book = File(folder.root, "42.fb2").apply { writeText(fb2) }
        val epub = ConvertedBooks.epubFor(book.path)
        assertThat(epub).startsWith("${book.path}.v${EbookConverter.VERSION}-")
        assertThat(epub).endsWith(".epub")
        ZipFile(epub).use { zip -> assertThat(zip.getEntry("OEBPS/content.opf")).isNotNull() }

        // Made once: a second open uses it as it is, even after the book's file time changes
        // (the reader's cache touches a book each time it's opened).
        val made = File(epub).lastModified()
        File(epub).setLastModified(made - 10_000)
        book.setLastModified(made + 60_000)
        assertThat(ConvertedBooks.epubFor(book.path)).isEqualTo(epub)
        assertThat(File(epub).lastModified()).isEqualTo(made - 10_000)

        // A copy from another converter version is removed; a replaced book is made again.
        val old = File("${book.path}.v0.epub").apply { writeText("old") }
        book.writeText(fb2.replace("counted ships", "counted boats"))
        val remade = ConvertedBooks.epubFor(book.path)
        assertThat(remade).isNotEqualTo(epub)
        assertThat(old.exists()).isFalse()
        assertThat(File(epub).exists()).isFalse()
        assertThat(folder.root.list()!!.toList()).containsExactly("42.fb2", File(remade).name)

        ConvertedBooks.delete(book.path)
        assertThat(File(remade).exists()).isFalse()
        assertThat(book.exists()).isTrue()
        assertThat(folder.root.list()!!.toList()).containsExactly("42.fb2")
    }

    @Test
    fun `a book that can't be converted leaves nothing behind and says why`() = runTest {
        // A MOBI whose PalmDOC header names an encryption type.
        val bytes = ByteArray(400)
        "BOOKMOBI".toByteArray().copyInto(bytes, 60)
        bytes[77] = 1 // one record
        bytes[78 + 3] = 100.toByte() // at offset 100
        bytes[100 + 13] = 2 // encryption type 2
        val book = File(folder.root, "7.mobi").apply { writeBytes(bytes) }
        val error = assertFailsWith<EbookException.CopyProtected> { ConvertedBooks.epubFor(book.path) }
        assertThat(conversionErrorMessage(error)).isEqualTo("This book is copy-protected, so the app can't open it.")
        assertThat(folder.root.list()!!.toList()).containsExactly("7.mobi")
        assertThat(conversionErrorMessage(IllegalStateException("x"))).isEqualTo("Couldn't open this book: x")
    }
}
