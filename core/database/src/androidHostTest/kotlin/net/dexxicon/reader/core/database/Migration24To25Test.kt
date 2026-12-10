package net.dexxicon.reader.core.database

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * issue #616 — database 24 → 25 adds a WebDAV server's three columns to `servers`. The
 * migration's SQL is checked against the schema Room exported for version 25, so the two can't
 * drift apart (a mismatch is what makes Room refuse to open a migrated database).
 */
class Migration24To25Test {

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

    private val schema25 = File("schemas/net.dexxicon.reader.core.database.DexxiconDatabase/25.json").readText()

    /** The `servers` table's `CREATE TABLE` in the exported schema. */
    private fun serversCreate(): String =
        Regex(""""createSql":\s*"(CREATE TABLE IF NOT EXISTS `\$\{TABLE_NAME\}` \([^"]*)"""")
            .findAll(schema25)
            .map { it.groupValues[1] }
            .first { "`syncServerId`" in it }

    @Test
    fun addsTheThreeWebDavColumnsAsTheSchemaHasThem() {
        val connection = RecordingConnection()
        MIGRATION_24_25.migrate(connection)

        assertEquals(24, MIGRATION_24_25.startVersion)
        assertEquals(25, MIGRATION_24_25.endVersion)
        assertEquals(3, connection.sql.size)

        val create = serversCreate()
        connection.sql.forEach { statement ->
            assertTrue(statement.startsWith("ALTER TABLE `servers` ADD COLUMN "), statement)
            val column = statement.removePrefix("ALTER TABLE `servers` ADD COLUMN ")
            assertTrue(column in create, "the exported schema has $column")
        }
    }

    @Test
    fun theLatestMigrationReachesTheDatabaseVersion() {
        assertTrue(ALL_MIGRATIONS.maxOf { it.endVersion } >= 25)
        assertTrue(ALL_MIGRATIONS.any { it === MIGRATION_24_25 })
    }
}
