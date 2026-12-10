package net.dexxicon.reader.core.database

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * issue #674 — database 25 → 26 adds `audioParts` to `downloads`. The
 * migration's SQL is checked against the schema Room exported for version 26, so the two can't
 * drift apart (a mismatch is what makes Room refuse to open a migrated database).
 */
class Migration25To26Test {

    /** Records the SQL a migration runs. */
    private class RecordingConnection : SQLiteConnection {
        val sql = mutableListOf<String>()
        override fun prepare(sql: String): SQLiteStatement {
            this.sql += sql
            return DoneStatement
        }
        override fun close() = Unit
    }

    private object DoneStatement : SQLiteStatement {
        override fun step(): Boolean = false
        override fun close() = Unit
        override fun reset() = Unit
        override fun clearBindings() = Unit
        override fun bindBlob(index: Int, value: ByteArray) = Unit
        override fun bindDouble(index: Int, value: Double) = Unit
        override fun bindLong(index: Int, value: Long) = Unit
        override fun bindText(index: Int, value: String) = Unit
        override fun bindNull(index: Int) = Unit
        override fun getBlob(index: Int): ByteArray = error("no rows")
        override fun getDouble(index: Int): Double = error("no rows")
        override fun getLong(index: Int): Long = error("no rows")
        override fun getText(index: Int): String = error("no rows")
        override fun isNull(index: Int): Boolean = error("no rows")
        override fun getColumnCount(): Int = 0
        override fun getColumnName(index: Int): String = error("no columns")
        override fun getColumnType(index: Int): Int = error("no columns")
    }

    private val schema26 = File("schemas/net.dexxicon.reader.core.database.DexxiconDatabase/26.json").readText()

    /** The `downloads` table's `CREATE TABLE` in the exported schema. */
    private fun downloadsCreate(): String =
        Regex(""""createSql":\s*"(CREATE TABLE IF NOT EXISTS `\$\{TABLE_NAME\}` \([^"]*)"""")
            .findAll(schema26)
            .map { it.groupValues[1] }
            .first { "`downloadedBytes`" in it }

    @Test
    fun addsTheAudioPartsColumnAsTheSchemaHasIt() {
        val connection = RecordingConnection()
        MIGRATION_25_26.migrate(connection)

        assertEquals(25, MIGRATION_25_26.startVersion)
        assertEquals(26, MIGRATION_25_26.endVersion)
        assertEquals(listOf("ALTER TABLE `downloads` ADD COLUMN `audioParts` TEXT DEFAULT NULL"), connection.sql)
        assertTrue("`audioParts` TEXT DEFAULT NULL" in downloadsCreate(), "the exported schema has the column")
    }

    @Test
    fun theLatestMigrationReachesTheDatabaseVersion() {
        assertEquals(26, ALL_MIGRATIONS.maxOf { it.endVersion })
        assertTrue(ALL_MIGRATIONS.any { it === MIGRATION_25_26 })
    }
}
