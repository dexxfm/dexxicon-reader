package net.dexxicon.reader.core.data.backup

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.JsonPrimitive
import net.dexxicon.reader.core.datastore.PrefValue
import org.junit.Assert.assertThrows
import org.junit.Test

/** issue #628 — the backup file's layout, its version, and reading older ones. */
class BackupFormatTest {
    private val sample = BackupFile(
        app = "2.2.0",
        platform = "android",
        device = "Pixel 9",
        createdAt = 1_765_271_520_000,
        settings = mapOf("app" to BackupPrefs.encode(mapOf("theme" to PrefValue.Text("DARK")))),
        servers = listOf(BackupServer("s1", "Kavita", "https://comics.example.org", "KAVITA", "NATIVE", username = "reader")),
        progress = listOf(BackupProgress("s1", "b1", percent = 0.42, updatedAt = 10)),
        highlights = listOf(BackupHighlight("h1", "s1", "b1", "{}", text = "A line", note = "Mine")),
        bookmarks = listOf(BackupBookmark("m1", "s1", "b1", "{}", title = "Chapter 2")),
        savedWords = listOf(BackupSavedWord("s1", "b1", "delineate", "en", "describe in vivid detail", "… how delineate …", "Frankenstein", 7)),
    )

    @Test
    fun `a backup reads back as written, with the current format`() {
        val back = BackupCodec.decode(BackupCodec.encode(sample))
        assertThat(back).isEqualTo(sample)
        assertThat(back.format).isEqualTo(BackupCodec.CURRENT_FORMAT)
        assertThat(back.kind).isEqualTo(BackupFile.KIND)
    }

    @Test
    fun `a backup from an older app, without the fields added since, still reads`() {
        val older = """
            {"kind":"dexxicon-reader-backup","format":1,"app":"2.2.0","createdAt":5,
             "servers":[{"id":"s1","displayName":"Komga","baseUrl":"https://k.example.org","type":"KOMGA","authMode":"BASIC"}],
             "progress":[{"serverId":"s1","bookId":"b1","percent":0.5}]}
        """.trimIndent()
        val file = BackupCodec.decode(older.encodeToByteArray())
        assertThat(file.servers.single().username).isEmpty()
        assertThat(file.servers.single().enabled).isTrue()
        assertThat(file.progress.single().percent).isEqualTo(0.5)
        assertThat(file.highlights).isEmpty()
        assertThat(file.savedWords).isEmpty()
        assertThat(file.syncServers).isEmpty()
        assertThat(file.settings).isEmpty()
    }

    @Test
    fun `fields this version doesn't know are skipped`() {
        val newerFields = """{"kind":"dexxicon-reader-backup","format":1,"somethingNew":{"a":1},
            "servers":[{"id":"s1","displayName":"A","baseUrl":"https://a","type":"WEBDAV_NEXT","authMode":"BASIC","colour":"red"}]}"""
        val file = BackupCodec.decode(newerFields.encodeToByteArray())
        assertThat(file.servers.single().type).isEqualTo("WEBDAV_NEXT")
    }

    @Test
    fun `a backup from a newer format is refused, not half read`() {
        val newer = """{"kind":"dexxicon-reader-backup","format":${BackupCodec.CURRENT_FORMAT + 1}}"""
        val e = assertThrows(BackupFormatException::class.java) { BackupCodec.decode(newer.encodeToByteArray()) }
        assertThat(e.message).contains("newer version")
    }

    @Test
    fun `other files are refused`() {
        assertThrows(BackupFormatException::class.java) { BackupCodec.decode("""{"hello":1}""".encodeToByteArray()) }
        assertThrows(BackupFormatException::class.java) { BackupCodec.decode("not json".encodeToByteArray()) }
        assertThrows(BackupFormatException::class.java) {
            BackupCodec.decode("""{"kind":"dexxicon-reader-backup"}""".encodeToByteArray())
        }
    }

    @Test
    fun `older formats are upgraded step by step before reading`() {
        // Every format below the current one needs a step; there are none below format 1.
        (1 until BackupCodec.CURRENT_FORMAT).forEach { assertThat(BackupCodec.upgrades).containsKey(it) }
    }

    @Test
    fun `settings keep their types`() {
        val values = mapOf(
            "b" to PrefValue.Bool(true),
            "i" to PrefValue.IntValue(7),
            "l" to PrefValue.LongValue(10_000_000_000),
            "f" to PrefValue.FloatValue(1.5f),
            "d" to PrefValue.DoubleValue(0.25),
            "s" to PrefValue.Text("x"),
            "set" to PrefValue.TextSet(setOf("a", "b")),
        )
        assertThat(BackupPrefs.decode(BackupPrefs.encode(values))).isEqualTo(values)
    }

    @Test
    fun `a setting of a type this version doesn't know is skipped`() {
        val prefs = listOf(BackupPref("ok", "bool", JsonPrimitive(true)), BackupPref("odd", "bytes", JsonPrimitive("AAE=")))
        assertThat(BackupPrefs.decode(prefs)).containsExactly("ok", PrefValue.Bool(true))
    }

    @Test
    fun `file names carry the date and device`() {
        val name = BackupNames.fileName(1_765_271_520_000, "Pixel 9")
        assertThat(name).isEqualTo("dexxicon-backup-1765271520000-Pixel_9.json")
        assertThat(BackupNames.parse(name)).isEqualTo(1_765_271_520_000L to "Pixel 9")
        assertThat(BackupNames.parse("holiday.jpg")).isNull()
        assertThat(BackupNames.parse("dexxicon-backup-12-x.json")).isNull()
    }
}
