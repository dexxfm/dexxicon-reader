package net.dexxicon.reader.core.data.webdav

import net.dexxicon.reader.core.model.Chapter

/**
 * issue #642 — what an audio file says about itself: its length, its tags, its chapters and its
 * cover. All optional: a file with no tags still has a length, and that is all playing needs.
 */
class AudioFileDetails(
    val durationMs: Long?,
    val title: String? = null,
    val album: String? = null,
    val artist: String? = null,
    val albumArtist: String? = null,
    val composer: String? = null,
    val narrator: String? = null,
    val description: String? = null,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    val chapters: List<Chapter> = emptyList(),
    val cover: ByteArray? = null,
    val coverExtension: String? = null,
) {
    /** The book's authors: the album artist, else the artist (Audiobookshelf reads them the same way). */
    val authors: List<String> get() = names(albumArtist ?: artist)

    /** The narrators: a narrator tag, else the composer (where Audiobookshelf puts them). */
    val narrators: List<String> get() = names(narrator ?: composer)

    fun copy(cover: ByteArray?, coverExtension: String?) = AudioFileDetails(
        durationMs, title, album, artist, albumArtist, composer, narrator, description, trackNumber, discNumber,
        chapters, cover, coverExtension,
    )

    private fun names(text: String?): List<String> =
        text?.split(';', '/', '\u0000')?.map { it.trim() }?.filter { it.isNotEmpty() }?.distinct().orEmpty()
}

/**
 * issue #642 — reads an audio file's length, tags, chapters and cover a few byte ranges at a time
 * (see [RangeReader]), the way [BookFileReader] reads EPUBs:
 *  - MP3: the ID3v2 tag at the start (with its `CHAP` chapters), then the first audio frame's
 *    Xing/Info or VBRI header for the length, or the bitrate for a constant-rate file.
 *  - M4B/M4A: the top-level boxes are walked to `moov`, which is read whole: `mvhd` for the length,
 *    the `ilst` tags and cover, and chapters from Nero's `chpl` or a QuickTime chapter track.
 *  - FLAC: STREAMINFO for the length, the Vorbis comments (with `CHAPTERnnn` chapters) and the
 *    picture block.
 *
 *  - OGG and Opus (Android only): the Vorbis or Opus headers and comments at the start, and the
 *    last page's granule position at the end for the length.
 *
 * Without [withCover], a tag isn't read past its first [SMALL_HEAD] bytes: the other files of a
 * book made of many only need their length and name, not the same cover again and again.
 */
object AudioFileReader {

    suspend fun read(reader: RangeReader, size: Long, fileName: String, withCover: Boolean): AudioFileDetails? =
        when (fileName.substringAfterLast('.', "").lowercase()) {
            "mp3" -> Mp3.read(reader, size, withCover)
            "m4b", "m4a", "mp4", "aac" -> Mp4.read(reader, size, withCover)
            "flac" -> Flac.read(reader, size, withCover)
            "ogg", "oga", "opus" -> Ogg.read(reader, size, withCover)
            else -> null
        }

    internal const val HEAD = 64 * 1024
    internal const val SMALL_HEAD = 16 * 1024
    private fun headFor(withCover: Boolean) = if (withCover) HEAD else SMALL_HEAD
    internal const val MAX_TAG = 8 * 1024 * 1024
    internal const val MAX_MOOV = 24 * 1024 * 1024

    // ---- MP3 ----

    internal object Mp3 {
        suspend fun read(reader: RangeReader, size: Long, withCover: Boolean): AudioFileDetails? {
            val head = reader.read(0, minOf(size, headFor(withCover).toLong()).toInt())
            if (head.size < 10) return null
            var tag: Id3? = null
            var audioStart = 0L
            if (head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() && head[2] == '3'.code.toByte()) {
                val tagSize = syncSafe(head, 6)
                val footer = if (head[5].toInt() and 0x10 != 0) 10 else 0
                audioStart = 10L + tagSize + footer
                val bytes = if (withCover && audioStart > head.size && audioStart <= MAX_TAG) {
                    reader.read(0, audioStart.toInt())
                } else {
                    head
                }
                tag = Id3.parse(bytes, withCover)
            }
            val frameBytes = if (audioStart + FRAME_PROBE <= head.size) {
                head.copyOfRange(audioStart.toInt(), (audioStart + FRAME_PROBE).toInt())
            } else if (audioStart < size) {
                reader.read(audioStart, minOf(FRAME_PROBE.toLong(), size - audioStart).toInt())
            } else {
                ByteArray(0)
            }
            val duration = durationMs(frameBytes, size - audioStart) ?: tag?.lengthMs
            return AudioFileDetails(
                durationMs = duration,
                title = tag?.text("TIT2"),
                album = tag?.text("TALB"),
                artist = tag?.text("TPE1"),
                albumArtist = tag?.text("TPE2"),
                composer = tag?.text("TCOM"),
                narrator = tag?.custom("NARRATOR") ?: tag?.custom("NARRATEDBY"),
                description = tag?.custom("DESCRIPTION") ?: tag?.text("COMM"),
                trackNumber = tag?.text("TRCK")?.let(::leadingNumber),
                discNumber = tag?.text("TPOS")?.let(::leadingNumber),
                chapters = tag?.chapters.orEmpty(),
                cover = tag?.cover,
                coverExtension = tag?.coverExtension,
            )
        }

        private const val FRAME_PROBE = 4096

        private val BITRATES = arrayOf(
            intArrayOf(0, 32, 64, 96, 128, 160, 192, 224, 256, 288, 320, 352, 384, 416, 448), // V1 L1
            intArrayOf(0, 32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384), // V1 L2
            intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320), // V1 L3
            intArrayOf(0, 32, 48, 56, 64, 80, 96, 112, 128, 144, 160, 176, 192, 224, 256), // V2 L1
            intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160), // V2 L2/L3
        )

        /** The length from the first frame in [bytes]: its Xing/Info or VBRI count, else its bitrate. */
        internal fun durationMs(bytes: ByteArray, audioBytes: Long): Long? {
            var i = 0
            while (i + 4 <= bytes.size) {
                val b1 = bytes[i + 1].toInt() and 0xFF
                if ((bytes[i].toInt() and 0xFF) == 0xFF && (b1 and 0xE0) == 0xE0) {
                    frame(bytes, i, audioBytes)?.let { return it }
                }
                i++
            }
            return null
        }

        private fun frame(bytes: ByteArray, at: Int, audioBytes: Long): Long? {
            val b1 = bytes[at + 1].toInt() and 0xFF
            val b2 = bytes[at + 2].toInt() and 0xFF
            val b3 = bytes[at + 3].toInt() and 0xFF
            val version = (b1 shr 3) and 3 // 3: MPEG-1, 2: MPEG-2, 0: MPEG-2.5
            val layer = (b1 shr 1) and 3 // 1: III, 2: II, 3: I
            val bitrateIndex = b2 shr 4
            val rateIndex = (b2 shr 2) and 3
            if (version == 1 || layer == 0 || bitrateIndex == 0 || bitrateIndex == 15 || rateIndex == 3) return null
            val mpeg1 = version == 3
            val sampleRate = intArrayOf(44100, 48000, 32000)[rateIndex] / when (version) { 3 -> 1; 2 -> 2; else -> 4 }
            val table = when {
                mpeg1 && layer == 3 -> 0
                mpeg1 && layer == 2 -> 1
                mpeg1 -> 2
                layer == 3 -> 3
                else -> 4
            }
            val bitrate = BITRATES[table][bitrateIndex] * 1000
            val samplesPerFrame = when {
                layer == 3 -> 384
                layer == 2 -> 1152
                mpeg1 -> 1152
                else -> 576
            }
            val mono = (b3 shr 6) == 3
            val side = if (mpeg1) (if (mono) 17 else 32) else (if (mono) 9 else 17)
            val xing = at + 4 + side
            if (xing + 12 <= bytes.size) {
                val id = bytes.decodeToString(xing, xing + 4)
                if (id == "Xing" || id == "Info") {
                    val flags = int32(bytes, xing + 4)
                    if (flags and 1 != 0) {
                        val frames = int32(bytes, xing + 8).toLong() and 0xFFFFFFFFL
                        if (frames > 0) return frames * samplesPerFrame * 1000 / sampleRate
                    }
                }
            }
            val vbri = at + 4 + 32
            if (vbri + 18 <= bytes.size && bytes.decodeToString(vbri, vbri + 4) == "VBRI") {
                val frames = int32(bytes, vbri + 14).toLong() and 0xFFFFFFFFL
                if (frames > 0) return frames * samplesPerFrame * 1000 / sampleRate
            }
            if (bitrate <= 0 || audioBytes <= 0) return null
            return audioBytes * 8 * 1000 / bitrate
        }
    }

    /** An ID3v2 tag's frames (2.2, 2.3 and 2.4), as far as [bytes] holds them. */
    internal class Id3 private constructor(
        private val texts: Map<String, String>,
        private val customs: Map<String, String>,
        val chapters: List<Chapter>,
        val cover: ByteArray?,
        val coverExtension: String?,
    ) {
        fun text(id: String): String? = texts[id]
        fun custom(description: String): String? = customs[description.uppercase()]
        val lengthMs: Long? get() = texts["TLEN"]?.trim()?.toLongOrNull()?.takeIf { it > 0 }

        companion object {
            private val V22 = mapOf(
                "TT2" to "TIT2", "TAL" to "TALB", "TP1" to "TPE1", "TP2" to "TPE2", "TCM" to "TCOM",
                "TRK" to "TRCK", "TPA" to "TPOS", "TLE" to "TLEN", "TXX" to "TXXX", "PIC" to "APIC", "COM" to "COMM",
            )

            fun parse(bytes: ByteArray, withCover: Boolean): Id3 {
                val major = bytes[3].toInt()
                val flags = bytes[5].toInt() and 0xFF
                val end = minOf(bytes.size.toLong(), 10L + syncSafe(bytes, 6)).toInt()
                var pos = 10
                if (major >= 3 && flags and 0x40 != 0 && pos + 4 <= end) {
                    pos += if (major == 4) syncSafe(bytes, pos) else int32(bytes, pos) + 4
                }
                val texts = mutableMapOf<String, String>()
                val customs = mutableMapOf<String, String>()
                val chapters = mutableListOf<Chapter>()
                var cover: ByteArray? = null
                var coverExt: String? = null
                frames(bytes, pos, end, major) { id, data ->
                    when {
                        id == "TXXX" -> {
                            val parts = decodeText(data).split('\u0000', limit = 2)
                            if (parts.size == 2) customs[parts[0].trim().uppercase()] = parts[1].trim()
                        }
                        id == "COMM" -> if (data.size > 4) {
                            // encoding, language (3), description, text
                            val body = byteArrayOf(data[0]) + data.copyOfRange(4, data.size)
                            decodeText(body).split('\u0000', limit = 2).getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
                                ?.let { texts.getOrPut("COMM") { it } }
                        }
                        id.startsWith("T") -> decodeText(data).trim('\u0000', ' ').takeIf { it.isNotEmpty() }?.let { texts.getOrPut(id) { it } }
                        id == "CHAP" -> chapter(data, major)?.let { chapters += it }
                        id == "APIC" && withCover && cover == null -> picture(data, major == 2)?.let { (b, e) -> cover = b; coverExt = e }
                    }
                }
                return Id3(texts, customs, chapters.sortedBy { it.startMs }, cover, coverExt)
            }

            private fun frames(bytes: ByteArray, start: Int, end: Int, major: Int, each: (String, ByteArray) -> Unit) {
                var pos = start
                val headerSize = if (major == 2) 6 else 10
                while (pos + headerSize <= end) {
                    if (bytes[pos].toInt() == 0) return // padding
                    val rawId = bytes.decodeToString(pos, pos + if (major == 2) 3 else 4)
                    val size = when (major) {
                        2 -> ((bytes[pos + 3].toInt() and 0xFF) shl 16) or ((bytes[pos + 4].toInt() and 0xFF) shl 8) or (bytes[pos + 5].toInt() and 0xFF)
                        4 -> syncSafe(bytes, pos + 4)
                        else -> int32(bytes, pos + 4)
                    }
                    if (size <= 0 || !rawId.all { it.isLetterOrDigit() }) return
                    val dataStart = pos + headerSize
                    val dataEnd = dataStart.toLong() + size
                    // A frame cut off by the end of what was read (a big cover) is left out.
                    if (dataEnd <= end) {
                        val id = if (major == 2) V22[rawId] ?: rawId else rawId
                        each(id, bytes.copyOfRange(dataStart, dataEnd.toInt()))
                    }
                    if (dataEnd > end) return
                    pos = dataEnd.toInt()
                }
            }

            /** `CHAP`: element id, start and end (ms), byte offsets, then frames of its own (its title). */
            private fun chapter(data: ByteArray, major: Int): Chapter? {
                val idEnd = zeroAt(data, 0).takeIf { it >= 0 } ?: return null
                val at = idEnd + 1
                if (at + 16 > data.size) return null
                val start = int32(data, at).toLong() and 0xFFFFFFFFL
                var title: String? = null
                frames(data, at + 16, data.size, major) { id, sub ->
                    if (id == "TIT2" && title == null) title = decodeText(sub).trim('\u0000', ' ').takeIf { it.isNotEmpty() }
                }
                return Chapter(title ?: "", start)
            }

            private fun picture(data: ByteArray, v22: Boolean): Pair<ByteArray, String>? {
                if (data.size < 4) return null
                val encoding = data[0].toInt()
                var pos = 1
                val ext: String
                if (v22) {
                    ext = data.decodeToString(1, 4).lowercase().let { if (it == "png") "png" else "jpg" }
                    pos = 4
                } else {
                    val mimeEnd = zeroAt(data, pos).takeIf { it >= 0 } ?: return null
                    val mime = data.decodeToString(pos, mimeEnd).lowercase()
                    ext = if ("png" in mime) "png" else "jpg"
                    pos = mimeEnd + 1
                }
                pos += 1 // picture type
                pos = skipTerminated(data, pos, encoding)
                if (pos >= data.size) return null
                return data.copyOfRange(pos, data.size) to ext
            }

            private fun skipTerminated(data: ByteArray, from: Int, encoding: Int): Int {
                var i = from
                if (encoding == 1 || encoding == 2) {
                    while (i + 1 < data.size && !(data[i].toInt() == 0 && data[i + 1].toInt() == 0)) i += 2
                    return i + 2
                }
                while (i < data.size && data[i].toInt() != 0) i++
                return i + 1
            }
        }
    }

    // ---- MP4 (M4B, M4A) ----

    internal object Mp4 {
        suspend fun read(reader: RangeReader, size: Long, withCover: Boolean): AudioFileDetails? {
            val head = reader.read(0, minOf(size, headFor(withCover).toLong()).toInt())
            val moov = findMoov(reader, head, size) ?: return null
            return parseMoov(moov, withCover, reader)
        }

        private suspend fun findMoov(reader: RangeReader, head: ByteArray, size: Long): ByteArray? {
            var offset = 0L
            repeat(64) {
                if (offset + 8 > size) return null
                val header = if (offset + 16 <= head.size) {
                    head.copyOfRange(offset.toInt(), offset.toInt() + 16)
                } else {
                    reader.read(offset, minOf(16L, size - offset).toInt())
                }
                if (header.size < 8) return null
                var boxSize = int32(header, 0).toLong() and 0xFFFFFFFFL
                val type = header.decodeToString(4, 8)
                if (boxSize == 1L && header.size >= 16) boxSize = int64(header, 8)
                if (boxSize == 0L) boxSize = size - offset
                if (boxSize < 8) return null
                if (type == "moov") {
                    if (boxSize > MAX_MOOV) return null
                    return if (offset + boxSize <= head.size) {
                        head.copyOfRange(offset.toInt(), (offset + boxSize).toInt())
                    } else {
                        reader.read(offset, boxSize.toInt())
                    }
                }
                offset += boxSize
            }
            return null
        }

        internal class Box(val type: String, val data: ByteArray, val start: Int, val end: Int) {
            fun children(skip: Int = 0): List<Box> = boxes(data, start + skip, end)
            fun child(type: String, skip: Int = 0): Box? = children(skip).firstOrNull { it.type == type }
        }

        /** The boxes laid end to end in [data] between [from] and [to]. */
        internal fun boxes(data: ByteArray, from: Int, to: Int): List<Box> {
            val out = mutableListOf<Box>()
            var pos = from
            while (pos + 8 <= to) {
                var size = int32(data, pos).toLong() and 0xFFFFFFFFL
                var header = 8
                if (size == 1L && pos + 16 <= to) {
                    size = int64(data, pos + 8)
                    header = 16
                }
                if (size == 0L) size = (to - pos).toLong()
                if (size < header || pos + size > to) break
                out += Box(data.decodeToString(pos + 4, pos + 8, throwOnInvalidSequence = false).let(::fourCc), data, pos + header, (pos + size).toInt())
                pos = (pos + size).toInt()
            }
            return out
        }

        // '©' arrives as 0xA9, which isn't valid UTF-8 on its own.
        private fun fourCc(raw: String) = raw.replace('�', '©')

        internal suspend fun parseMoov(moovBox: ByteArray, withCover: Boolean, reader: RangeReader?): AudioFileDetails {
            val moov = Box("moov", moovBox, 8, moovBox.size)
            val mvhd = moov.child("mvhd")
            val duration = mvhd?.let { box ->
                val d = box.data
                val s = box.start
                if (d[s].toInt() == 1) {
                    val scale = int32(d, s + 20).toLong()
                    if (scale > 0) int64(d, s + 24) * 1000 / scale else null
                } else {
                    val scale = int32(d, s + 12).toLong()
                    if (scale > 0) (int32(d, s + 16).toLong() and 0xFFFFFFFFL) * 1000 / scale else null
                }
            }
            val udta = moov.child("udta")
            val ilst = udta?.child("meta")?.let { meta ->
                // `meta` is a full box in MP4 (4 bytes of version and flags) but not in QuickTime.
                val full = meta.end - meta.start >= 8 && meta.data.decodeToString(meta.start + 4, meta.start + 8) != "hdlr"
                meta.child("ilst", skip = if (full) 4 else 0)
            }
            val tags = mutableMapOf<String, String>()
            var cover: ByteArray? = null
            var coverExt: String? = null
            var track: Int? = null
            var disc: Int? = null
            ilst?.children()?.forEach { item ->
                if (item.type == "----") {
                    val name = item.child("name")?.let { textOf(it.data, it.start + 4, it.end) }
                    val value = item.child("data")?.let { dataText(it) }
                    if (name != null && value != null) tags[name.uppercase()] = value
                    return@forEach
                }
                val data = item.child("data") ?: return@forEach
                when (item.type) {
                    "covr" -> if (withCover && cover == null && data.end - data.start > 8) {
                        val kind = int32(data.data, data.start)
                        cover = data.data.copyOfRange(data.start + 8, data.end)
                        coverExt = if (kind and 0xFFFFFF == 14) "png" else "jpg"
                    }
                    "trkn" -> track = number(data)
                    "disk" -> disc = number(data)
                    else -> dataText(data)?.let { tags[item.type] = it }
                }
            }
            val chapters = udta?.child("chpl")?.let(::nero).orEmpty().ifEmpty { quickTimeChapters(moov, reader) }
            return AudioFileDetails(
                durationMs = duration,
                title = tags["©nam"],
                album = tags["©alb"],
                artist = tags["©ART"],
                albumArtist = tags["aART"],
                composer = tags["©wrt"],
                narrator = tags["©nrt"] ?: tags["NARRATOR"],
                description = tags["ldes"] ?: tags["desc"] ?: tags["©cmt"],
                trackNumber = track,
                discNumber = disc,
                chapters = chapters,
                cover = cover,
                coverExtension = coverExt,
            )
        }

        private fun textOf(data: ByteArray, from: Int, to: Int) = if (to > from) data.decodeToString(from, to) else ""

        private fun dataText(data: Box): String? {
            if (data.end - data.start < 8) return null
            val kind = int32(data.data, data.start) and 0xFFFFFF
            if (kind != 1) return null
            return data.data.decodeToString(data.start + 8, data.end).trim().takeIf { it.isNotEmpty() }
        }

        private fun number(data: Box): Int? =
            if (data.end - data.start >= 12) int16(data.data, data.start + 10).takeIf { it > 0 } else null

        /** Nero's `chpl`: version, flags, 4 more bytes (version 1), a count, then start (100 ns) + title each. */
        internal fun nero(box: Box): List<Chapter> {
            val d = box.data
            var pos = box.start + 4
            if (d[box.start].toInt() == 1) pos += 4
            if (pos >= box.end) return emptyList()
            val count = d[pos].toInt() and 0xFF
            pos++
            val out = mutableListOf<Chapter>()
            repeat(count) {
                if (pos + 9 > box.end) return out
                val start = int64(d, pos) / 10_000
                val length = d[pos + 8].toInt() and 0xFF
                pos += 9
                if (pos + length > box.end) return out
                out += Chapter(d.decodeToString(pos, pos + length).trim(), start)
                pos += length
            }
            return out
        }

        /**
         * A QuickTime chapter track (Apple's audiobooks): a `text` track whose samples are the
         * chapter titles, each lasting until the next. The samples sit in `mdat`, so they're read
         * from the file: in one go when they're close together, as they usually are.
         */
        private suspend fun quickTimeChapters(moov: Box, reader: RangeReader?): List<Chapter> {
            reader ?: return emptyList()
            val text = moov.children().filter { it.type == "trak" }.firstOrNull { trak ->
                trak.child("mdia")?.child("hdlr")?.let { h -> h.data.decodeToString(h.start + 8, h.start + 12) } == "text"
            } ?: return emptyList()
            val mdia = text.child("mdia") ?: return emptyList()
            val mdhd = mdia.child("mdhd") ?: return emptyList()
            val scale = int32(mdhd.data, mdhd.start + if (mdhd.data[mdhd.start].toInt() == 1) 20 else 12).toLong()
            if (scale <= 0) return emptyList()
            val stbl = mdia.child("minf")?.child("stbl") ?: return emptyList()
            val starts = sampleStarts(stbl.child("stts") ?: return emptyList())
            val sizes = sampleSizes(stbl.child("stsz") ?: return emptyList(), starts.size)
            val offsets = sampleOffsets(stbl, sizes) ?: return emptyList()
            val n = minOf(starts.size, sizes.size, offsets.size, MAX_CHAPTERS)
            if (n == 0) return emptyList()
            val first = (0 until n).minOf { offsets[it] }
            val last = (0 until n).maxOf { offsets[it] + sizes[it] }
            val span: ByteArray? = if (last - first <= CHAPTER_SPAN) reader.read(first, (last - first).toInt()) else null
            return (0 until n).map { i ->
                val bytes = span?.let { s ->
                    val from = (offsets[i] - first).toInt()
                    s.copyOfRange(from, minOf(s.size, from + sizes[i].toInt()))
                } ?: reader.read(offsets[i], minOf(sizes[i], 1024L).toInt())
                Chapter(sampleText(bytes), starts[i] * 1000 / scale)
            }
        }

        private fun sampleText(bytes: ByteArray): String {
            if (bytes.size < 2) return ""
            val length = minOf(int16(bytes, 0), bytes.size - 2)
            if (length >= 2 && (bytes[2].toInt() and 0xFF) == 0xFE && (bytes[3].toInt() and 0xFF) == 0xFF) {
                return utf16(bytes.copyOfRange(4, 2 + length), bigEndian = true).trim()
            }
            return bytes.decodeToString(2, 2 + length).trim()
        }

        private fun sampleStarts(stts: Box): List<Long> {
            val d = stts.data
            val count = int32(d, stts.start + 4)
            val out = mutableListOf<Long>()
            var t = 0L
            for (e in 0 until count) {
                val at = stts.start + 8 + e * 8
                if (at + 8 > stts.end) break
                val samples = int32(d, at)
                val delta = int32(d, at + 4).toLong() and 0xFFFFFFFFL
                repeat(minOf(samples, MAX_CHAPTERS - out.size).coerceAtLeast(0)) { out += t; t += delta }
            }
            return out
        }

        private fun sampleSizes(stsz: Box, count: Int): List<Long> {
            val d = stsz.data
            val fixed = int32(d, stsz.start + 4).toLong() and 0xFFFFFFFFL
            val n = minOf(int32(d, stsz.start + 8), count)
            if (fixed != 0L) return List(n) { fixed }
            return (0 until n).mapNotNull { i ->
                val at = stsz.start + 12 + i * 4
                if (at + 4 <= stsz.end) int32(d, at).toLong() and 0xFFFFFFFFL else null
            }
        }

        private fun sampleOffsets(stbl: Box, sizes: List<Long>): List<Long>? {
            val chunkOffsets = stbl.child("stco")?.let { b ->
                (0 until int32(b.data, b.start + 4)).mapNotNull { i ->
                    val at = b.start + 8 + i * 4
                    if (at + 4 <= b.end) int32(b.data, at).toLong() and 0xFFFFFFFFL else null
                }
            } ?: stbl.child("co64")?.let { b ->
                (0 until int32(b.data, b.start + 4)).mapNotNull { i ->
                    val at = b.start + 8 + i * 8
                    if (at + 8 <= b.end) int64(b.data, at) else null
                }
            } ?: return null
            val stsc = stbl.child("stsc") ?: return null
            val runs = (0 until int32(stsc.data, stsc.start + 4)).mapNotNull { i ->
                val at = stsc.start + 8 + i * 12
                if (at + 12 <= stsc.end) int32(stsc.data, at) to int32(stsc.data, at + 4) else null
            }
            val out = mutableListOf<Long>()
            var sample = 0
            for (chunk in chunkOffsets.indices) {
                val perChunk = runs.lastOrNull { it.first <= chunk + 1 }?.second ?: 1
                var offset = chunkOffsets[chunk]
                repeat(perChunk) {
                    if (sample >= sizes.size) return out
                    out += offset
                    offset += sizes[sample]
                    sample++
                }
            }
            return out
        }

        private const val MAX_CHAPTERS = 1000
        private const val CHAPTER_SPAN = 256 * 1024
    }

    // ---- FLAC ----

    internal object Flac {
        suspend fun read(reader: RangeReader, size: Long, withCover: Boolean): AudioFileDetails? {
            val head = reader.read(0, minOf(size, headFor(withCover).toLong()).toInt())
            if (head.size < 8 || head.decodeToString(0, 4) != "fLaC") return null
            var pos = 4
            var duration: Long? = null
            val pairs = mutableListOf<Pair<String, String>>()
            var cover: ByteArray? = null
            var coverExt: String? = null
            while (pos + 4 <= size) {
                val header = if (pos + 4 <= head.size) head.copyOfRange(pos, pos + 4) else reader.read(pos.toLong(), 4)
                if (header.size < 4) break
                val last = header[0].toInt() and 0x80 != 0
                val type = header[0].toInt() and 0x7F
                val length = ((header[1].toInt() and 0xFF) shl 16) or ((header[2].toInt() and 0xFF) shl 8) or (header[3].toInt() and 0xFF)
                val start = pos + 4
                val wanted = type == 0 || type == 4 || (type == 6 && withCover && cover == null && length <= MAX_TAG)
                if (wanted) {
                    val block = if (start + length <= head.size) head.copyOfRange(start, start + length) else reader.read(start.toLong(), length)
                    when (type) {
                        0 -> if (block.size >= 18) {
                            val rate = ((block[10].toInt() and 0xFF) shl 12) or ((block[11].toInt() and 0xFF) shl 4) or ((block[12].toInt() and 0xFF) shr 4)
                            val samples = ((block[13].toLong() and 0x0F) shl 32) or (int32(block, 14).toLong() and 0xFFFFFFFFL)
                            if (rate > 0 && samples > 0) duration = samples * 1000 / rate
                        }
                        4 -> pairs += vorbisComments(block)
                        6 -> picture(block)?.let { (b, e) -> cover = b; coverExt = e }
                    }
                }
                pos = start + length
                if (last) break
            }
            return details(duration, pairs, cover, coverExt)
        }

        /** An audio file's details from its Vorbis comments (FLAC, OGG), with `CHAPTERnnn` chapters. */
        internal fun details(duration: Long?, pairs: List<Pair<String, String>>, cover: ByteArray?, coverExt: String?): AudioFileDetails {
            val comments = mutableMapOf<String, String>()
            val chapterTimes = mutableMapOf<String, Long>()
            val chapterNames = mutableMapOf<String, String>()
            pairs.forEach { (k, v) ->
                val chapter = CHAPTER_KEY.matchEntire(k)
                when {
                    chapter == null -> comments.getOrPut(k) { v }
                    chapter.groupValues[2] == "NAME" -> chapterNames[chapter.groupValues[1]] = v
                    else -> clockMs(v)?.let { chapterTimes[chapter.groupValues[1]] = it }
                }
            }
            return AudioFileDetails(
                durationMs = duration,
                title = comments["TITLE"],
                album = comments["ALBUM"],
                artist = comments["ARTIST"],
                albumArtist = comments["ALBUMARTIST"] ?: comments["ALBUM ARTIST"],
                composer = comments["COMPOSER"],
                narrator = comments["NARRATOR"] ?: comments["PERFORMER"],
                description = comments["DESCRIPTION"] ?: comments["COMMENT"],
                trackNumber = comments["TRACKNUMBER"]?.let(::leadingNumber),
                discNumber = comments["DISCNUMBER"]?.let(::leadingNumber),
                chapters = chapterTimes.entries.sortedBy { it.value }.map { Chapter(chapterNames[it.key].orEmpty(), it.value) },
                cover = cover,
                coverExtension = coverExt,
            )
        }

        private val CHAPTER_KEY = Regex("CHAPTER(\\d+)(NAME)?")

        internal fun vorbisComments(block: ByteArray): List<Pair<String, String>> {
            var pos = 0
            fun le32(): Int = if (pos + 4 <= block.size) {
                ((block[pos].toInt() and 0xFF) or ((block[pos + 1].toInt() and 0xFF) shl 8) or
                    ((block[pos + 2].toInt() and 0xFF) shl 16) or ((block[pos + 3].toInt() and 0xFF) shl 24)).also { pos += 4 }
            } else {
                -1
            }
            val vendor = le32()
            if (vendor < 0 || pos + vendor > block.size) return emptyList()
            pos += vendor
            val count = le32()
            val out = mutableListOf<Pair<String, String>>()
            repeat(count.coerceIn(0, 10_000)) {
                val n = le32()
                if (n < 0 || pos + n > block.size) return out
                val entry = block.decodeToString(pos, pos + n)
                pos += n
                val eq = entry.indexOf('=')
                if (eq > 0) out += entry.substring(0, eq).uppercase() to entry.substring(eq + 1).trim()
            }
            return out
        }

        private fun picture(block: ByteArray): Pair<ByteArray, String>? {
            var pos = 4
            if (pos + 4 > block.size) return null
            val mimeLength = int32(block, pos)
            pos += 4
            if (mimeLength < 0 || pos + mimeLength > block.size) return null
            val mime = block.decodeToString(pos, pos + mimeLength).lowercase()
            pos += mimeLength
            if (pos + 4 > block.size) return null
            val descLength = int32(block, pos)
            pos += 4 + descLength + 16
            if (descLength < 0 || pos + 4 > block.size) return null
            val length = int32(block, pos)
            pos += 4
            if (length <= 0 || pos + length > block.size) return null
            return block.copyOfRange(pos, pos + length) to if ("png" in mime) "png" else "jpg"
        }
    }

    // ---- OGG (Vorbis, Opus) ----

    internal object Ogg {
        suspend fun read(reader: RangeReader, size: Long, withCover: Boolean): AudioFileDetails? {
            val head = reader.read(0, minOf(size, headFor(withCover).toLong()).toInt())
            val packets = packets(head, 2)
            val id = packets.getOrNull(0) ?: return null
            val opus = id.size >= 19 && id.decodeToString(0, 8) == "OpusHead"
            val vorbis = id.size >= 16 && id[0].toInt() == 1 && id.decodeToString(1, 7) == "vorbis"
            if (!opus && !vorbis) return null
            val rate = if (opus) 48_000L else le32(id, 12).toLong() and 0xFFFFFFFFL
            val preSkip = if (opus) le16(id, 10).toLong() else 0L
            val comment = packets.getOrNull(1)?.let { c ->
                when {
                    opus && c.size >= 8 && c.decodeToString(0, 8) == "OpusTags" -> c.copyOfRange(8, c.size)
                    vorbis && c.size >= 7 && c[0].toInt() == 3 && c.decodeToString(1, 7) == "vorbis" -> c.copyOfRange(7, c.size)
                    else -> null
                }
            }
            val pairs = comment?.let(Flac::vorbisComments).orEmpty()
            val tailStart = maxOf(0L, size - TAIL)
            val tail = if (size <= head.size) head else reader.read(tailStart, (size - tailStart).toInt())
            val granule = lastGranule(tail)
            val duration = granule?.takeIf { rate > 0 && it > preSkip }?.let { (it - preSkip) * 1000 / rate }
            return Flac.details(duration, pairs, null, null)
        }

        private const val TAIL = 64 * 1024

        /** The first [count] packets of the first pages in [bytes], joined across page boundaries. */
        private fun packets(bytes: ByteArray, count: Int): List<ByteArray> {
            val out = mutableListOf<ByteArray>()
            var current = ByteArray(0)
            var pos = 0
            while (pos + 27 <= bytes.size && out.size < count) {
                if (bytes.decodeToString(pos, pos + 4) != "OggS") return out
                val segments = bytes[pos + 26].toInt() and 0xFF
                val table = pos + 27
                if (table + segments > bytes.size) return out
                var data = table + segments
                for (i in 0 until segments) {
                    val length = bytes[table + i].toInt() and 0xFF
                    if (data + length > bytes.size) return out
                    current += bytes.copyOfRange(data, data + length)
                    data += length
                    if (length < 255) {
                        out += current
                        current = ByteArray(0)
                        if (out.size >= count) return out
                    }
                }
                pos = data
            }
            return out
        }

        /** The granule position of the last page header in [bytes]. */
        private fun lastGranule(bytes: ByteArray): Long? {
            var i = bytes.size - 27
            while (i >= 0) {
                if (bytes[i] == 'O'.code.toByte() && bytes[i + 1] == 'g'.code.toByte() && bytes[i + 2] == 'g'.code.toByte() &&
                    bytes[i + 3] == 'S'.code.toByte() && bytes[i + 4].toInt() == 0
                ) {
                    var g = 0L
                    for (b in 7 downTo 0) g = (g shl 8) or (bytes[i + 6 + b].toLong() and 0xFF)
                    if (g >= 0) return g
                }
                i--
            }
            return null
        }

        private fun le16(b: ByteArray, at: Int) = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)
        private fun le32(b: ByteArray, at: Int) = le16(b, at) or (le16(b, at + 2) shl 16)
    }

    // ---- Bytes ----

    internal fun syncSafe(b: ByteArray, at: Int): Int =
        ((b[at].toInt() and 0x7F) shl 21) or ((b[at + 1].toInt() and 0x7F) shl 14) or
            ((b[at + 2].toInt() and 0x7F) shl 7) or (b[at + 3].toInt() and 0x7F)

    internal fun int16(b: ByteArray, at: Int): Int = ((b[at].toInt() and 0xFF) shl 8) or (b[at + 1].toInt() and 0xFF)

    internal fun int32(b: ByteArray, at: Int): Int =
        ((b[at].toInt() and 0xFF) shl 24) or ((b[at + 1].toInt() and 0xFF) shl 16) or
            ((b[at + 2].toInt() and 0xFF) shl 8) or (b[at + 3].toInt() and 0xFF)

    internal fun int64(b: ByteArray, at: Int): Long =
        ((int32(b, at).toLong() and 0xFFFFFFFFL) shl 32) or (int32(b, at + 4).toLong() and 0xFFFFFFFFL)

    /** An ID3 text frame's body: its encoding byte, then the text. */
    internal fun decodeText(data: ByteArray): String {
        if (data.isEmpty()) return ""
        val body = data.copyOfRange(1, data.size)
        return when (data[0].toInt()) {
            0 -> body.map { (it.toInt() and 0xFF).toChar() }.joinToString("")
            1 -> {
                // UTF-16 with a byte-order mark (each value of a list may carry its own).
                val bigEndian = !(body.size >= 2 && (body[0].toInt() and 0xFF) == 0xFF && (body[1].toInt() and 0xFF) == 0xFE)
                utf16(body, bigEndian).replace("﻿", "")
            }
            2 -> utf16(body, bigEndian = true)
            else -> body.decodeToString()
        }
    }

    internal fun utf16(bytes: ByteArray, bigEndian: Boolean): String = buildString {
        var i = 0
        while (i + 1 < bytes.size) {
            val hi = bytes[if (bigEndian) i else i + 1].toInt() and 0xFF
            val lo = bytes[if (bigEndian) i + 1 else i].toInt() and 0xFF
            val c = ((hi shl 8) or lo).toChar()
            if (c != '﻿' && c != '￾') append(c)
            i += 2
        }
    }

    internal fun zeroAt(data: ByteArray, from: Int): Int {
        for (i in from until data.size) if (data[i].toInt() == 0) return i
        return -1
    }

    internal fun leadingNumber(text: String): Int? = Regex("^\\s*(\\d+)").find(text)?.groupValues?.get(1)?.toIntOrNull()

    /** `HH:MM:SS.mmm` (Vorbis chapters) in milliseconds. */
    internal fun clockMs(text: String): Long? {
        val m = Regex("^(\\d+):(\\d{1,2}):(\\d{1,2})(?:\\.(\\d+))?$").matchEntire(text.trim()) ?: return null
        val (h, mi, s, frac) = m.destructured
        val ms = frac.take(3).padEnd(3, '0').ifEmpty { "0" }.toLong()
        return ((h.toLong() * 60 + mi.toLong()) * 60 + s.toLong()) * 1000 + ms
    }
}
