package net.dexxicon.reader.shared.reader.comic

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** issue #923 — finding the pages of a CBR from the head of each of its blocks. */
class RarBlocksTest {
    private fun bytes(hex: String) = hex.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun theSignatureTellsTheVersion() {
        assertEquals(7, RarBlocks.signatureSize(bytes("52 61 72 21 1a 07 00 cf")))
        assertEquals(8, RarBlocks.signatureSize(bytes("52 61 72 21 1a 07 01 00")))
        assertEquals(0, RarBlocks.signatureSize(bytes("50 4b 03 04 14 00 00 00")))
        assertEquals(0, RarBlocks.signatureSize(bytes("52 61 72 21")))
    }

    @Test
    fun rar4Blocks() {
        // The archive's own block: 13 bytes, nothing after it.
        assertEquals(RarBlock(RarBlockKind.OTHER, 13, 0), RarBlocks.block(bytes("cf 90 73 00 00 0d 00 00 00 00 00 00 00"), 7))
        // A file: a 45-byte header, then 0x011db2 bytes.
        assertEquals(RarBlock(RarBlockKind.FILE, 45, 0x011DB2), RarBlocks.block(bytes("11 22 74 a0 80 2d 00 b2 1d 01 00"), 7))
        // The end.
        assertEquals(RarBlock(RarBlockKind.END, 7, 0), RarBlocks.block(bytes("c4 3d 7b 00 40 07 00"), 7))
    }

    @Test
    fun aRar4FileOver4Gb() {
        val head = bytes("11 22 74 00 81 2d 00 01 00 00 00") + ByteArray(21) + bytes("02 00 00 00")
        assertEquals(RarBlock(RarBlockKind.FILE, 45, (2L shl 32) + 1), RarBlocks.block(head, 7))
    }

    @Test
    fun rar5Blocks() {
        // The checksum (4), then size 3: type 1, flags 0, archive flags 0.
        assertEquals(RarBlock(RarBlockKind.OTHER, 8, 0), RarBlocks.block(bytes("f3 e1 82 eb 03 01 00 00"), 8))
        // Size 0x25: type 2, flags 3, extras of 10 bytes, and 300 bytes of data.
        assertEquals(RarBlock(RarBlockKind.FILE, 4 + 1 + 0x25, 300), RarBlocks.block(bytes("11 22 33 44 25 02 03 0a ac 02"), 8))
        // A size that takes two bytes to write.
        assertEquals(RarBlock(RarBlockKind.FILE, 4 + 2 + 0x90, 0), RarBlocks.block(bytes("11 22 33 44 90 01 02 00"), 8))
        assertEquals(RarBlock(RarBlockKind.END, 8, 0), RarBlocks.block(bytes("1d 77 56 51 03 05 04 00"), 8))
    }

    @Test
    fun whatCantBeFollowedIsNull() {
        assertNull(RarBlocks.block(bytes("cf 90 73 80 00 0d 00 00 00 00 00 00 00"), 7), "encrypted headers")
        assertNull(RarBlocks.block(bytes("11 22 33 44 21 04 00 00"), 8), "encrypted headers")
        assertNull(RarBlocks.block(ByteArray(64), 7), "not here yet, or damaged")
        assertNull(RarBlocks.block(ByteArray(64), 8), "not here yet, or damaged")
        assertNull(RarBlocks.block(bytes("11 22 74 a0"), 7), "too short")
        assertNull(RarBlocks.block(ByteArray(0), 8), "nothing")
    }
}
