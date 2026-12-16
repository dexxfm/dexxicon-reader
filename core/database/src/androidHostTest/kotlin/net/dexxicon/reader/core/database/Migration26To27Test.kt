package net.dexxicon.reader.core.database

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * issue #619 — database 26 → 27 adds `saved_words`. The
 * migration's SQL is checked against the schema Room exported for version 27, so the two can't
 * drift apart (a mismatch is what makes Room refuse to open a migrated database).
 */
class Migration26To27Test {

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

    private val schema27 = File("schemas/net.dexxicon.reader.core.database.DexxiconDatabase/27.json").readText()

    /** The `saved_words` table's `CREATE TABLE` in the exported schema. */
    private fun savedWordsCreate(): String =
        Regex(""""createSql":\s*"(CREATE TABLE IF NOT EXISTS `\$\{TABLE_NAME\}` \([^"]*)"""")
            .findAll(schema27)
            .map { it.groupValues[1] }
            .first { "`sentence`" in it }
            .replace("\${TABLE_NAME}", "saved_words")

    @Test
    fun createsTheSavedWordsTableAsTheSchemaHasIt() {
        val connection = RecordingConnection()
        MIGRATION_26_27.migrate(connection)

        assertEquals(26, MIGRATION_26_27.startVersion)
        assertEquals(27, MIGRATION_26_27.endVersion)
        assertEquals(listOf(savedWordsCreate()), connection.sql)
    }

    @Test
    fun theLatestMigrationReachesTheDatabaseVersion() {
        assertEquals(27, ALL_MIGRATIONS.maxOf { it.endVersion })
        assertTrue(ALL_MIGRATIONS.any { it === MIGRATION_26_27 })
    }
}
