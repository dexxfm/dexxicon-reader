package net.dexxicon.reader.core.reader

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile

/** issue #923 — where a CBR's bytes come from: a file here, or one still on its way ([ArrivingFile]). */
internal interface RarSource : Closeable {
    val length: Long

    /** Up to [count] bytes at [position] into [buffer]; -1 at the end. Waits for bytes not here yet. */
    fun read(position: Long, buffer: ByteArray, offset: Int, count: Int): Int

    /** From where it's read next, [count] bytes will all be read: they can be fetched in one go. */
    fun expect(count: Long) = Unit
}

internal class FileRarSource(file: File) : RarSource {
    private val input = RandomAccessFile(file, "r")
    override val length: Long = input.length()

    override fun read(position: Long, buffer: ByteArray, offset: Int, count: Int): Int {
        input.seek(position)
        return input.read(buffer, offset, count)
    }

    override fun close() = input.close()
}
