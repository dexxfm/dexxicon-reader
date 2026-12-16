package net.dexxicon.reader.core.database

import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.CoroutineDispatcher

/**
 * The app's full migration history, ported from `SupportSQLiteDatabase` (Android-only) to
 * `SQLiteConnection` (commonMain) when `:core:database` went Kotlin Multiplatform (issue
 * #58). Every statement is unchanged from the original Android-only migrations — only the
 * receiver type and `db.execSQL(...)` → `connection.execSQL(...)` changed.
 */
internal val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `reading_progress` (
                `key` TEXT NOT NULL,
                `serverId` TEXT NOT NULL,
                `bookId` TEXT NOT NULL,
                `percent` REAL,
                `locator` TEXT,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`key`)
            )
            """.trimIndent(),
        )
    }
}

internal val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `downloads` (
                `key` TEXT NOT NULL,
                `serverId` TEXT NOT NULL,
                `bookId` TEXT NOT NULL,
                `title` TEXT NOT NULL,
                `authors` TEXT NOT NULL,
                `series` TEXT,
                `coverUrl` TEXT,
                `format` TEXT NOT NULL,
                `sourceUrl` TEXT NOT NULL,
                `status` TEXT NOT NULL,
                `downloadedBytes` INTEGER NOT NULL,
                `totalBytes` INTEGER,
                `localPath` TEXT,
                `error` TEXT,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`key`)
            )
            """.trimIndent(),
        )
    }
}

internal val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE `servers` ADD COLUMN `koSyncUrl` TEXT")
        connection.execSQL("ALTER TABLE `servers` ADD COLUMN `koSyncUsername` TEXT")
    }
}

internal val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `highlights` (
                `id` TEXT NOT NULL,
                `serverId` TEXT NOT NULL,
                `bookId` TEXT NOT NULL,
                `locatorJson` TEXT NOT NULL,
                `progression` REAL NOT NULL,
                `text` TEXT NOT NULL,
                `note` TEXT,
                `color` TEXT NOT NULL,
                `chapterTitle` TEXT,
                `createdAt` INTEGER NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                `remoteId` TEXT,
                `dirty` INTEGER NOT NULL,
                `deleted` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent(),
        )
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_highlights_serverId_bookId` ON `highlights` (`serverId`, `bookId`)")
    }
}

internal val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE `reading_progress` ADD COLUMN `title` TEXT")
        connection.execSQL("ALTER TABLE `reading_progress` ADD COLUMN `author` TEXT")
        connection.execSQL("ALTER TABLE `reading_progress` ADD COLUMN `coverUrl` TEXT")
        connection.execSQL("ALTER TABLE `reading_progress` ADD COLUMN `format` TEXT")
        connection.execSQL("ALTER TABLE `reading_progress` ADD COLUMN `digestUrl` TEXT")
    }
}

internal val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE `downloads` ADD COLUMN `createdAt` INTEGER NOT NULL DEFAULT 0")
    }
}

internal val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE `servers` ADD COLUMN `sortOrder` INTEGER NOT NULL DEFAULT 0")
        // Seed the priority from the existing add order so nothing visibly reshuffles.
        connection.execSQL(
            """
            UPDATE `servers` SET `sortOrder` =
                (SELECT COUNT(*) FROM `servers` AS s2 WHERE s2.`createdAt` < `servers`.`createdAt`)
            """.trimIndent(),
        )
    }
}

internal val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(connection: SQLiteConnection) {
        // Brand-new table — never carries data across an upgrade, so recreate cleanly.
        connection.execSQL("DROP TABLE IF EXISTS `bookmarks`")
        connection.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `bookmarks` (
                `id` TEXT NOT NULL,
                `serverId` TEXT NOT NULL,
                `bookId` TEXT NOT NULL,
                `locatorJson` TEXT NOT NULL,
                `progression` REAL NOT NULL,
                `title` TEXT NOT NULL,
                `foreignCfi` TEXT,
                `createdAt` INTEGER NOT NULL,
                `remoteId` TEXT,
                `dirty` INTEGER NOT NULL,
                `deleted` INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY(`id`)
            )
            """.trimIndent(),
        )
        connection.execSQL("CREATE INDEX IF NOT EXISTS `index_bookmarks_serverId_bookId` ON `bookmarks` (`serverId`, `bookId`)")
    }
}

internal val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE `reading_progress` ADD COLUMN `dirty` INTEGER NOT NULL DEFAULT 0")
    }
}

internal val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE `downloads` ADD COLUMN `durationMs` INTEGER DEFAULT NULL")
    }
}

/** issue #257 — series name/number snapshot for Home's Continue shelves. */
internal val MIGRATION_11_12 = object : Migration(11, 12) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE `reading_progress` ADD COLUMN `series` TEXT DEFAULT NULL")
        connection.execSQL("ALTER TABLE `reading_progress` ADD COLUMN `seriesIndex` REAL DEFAULT NULL")
    }
}

/** issue #251 — "Remove from Continue reading" remembers where the book was when hidden. */
internal val MIGRATION_12_13 = object : Migration(12, 13) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE `reading_progress` ADD COLUMN `hiddenAtPercent` REAL DEFAULT NULL")
    }
}

/** issue #266 — foreign highlights' CFI position and server page number, for the Highlights list. */
internal val MIGRATION_13_14 = object : Migration(13, 14) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE `highlights` ADD COLUMN `cfi` TEXT DEFAULT NULL")
        connection.execSQL("ALTER TABLE `highlights` ADD COLUMN `pageNumber` INTEGER DEFAULT NULL")
    }
}

/** issue #282 — a download's series number, for the Downloaded shelf's badge. */
internal val MIGRATION_14_15 = object : Migration(14, 15) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE `downloads` ADD COLUMN `seriesIndex` REAL DEFAULT NULL")
    }
}

internal val MIGRATION_15_16 = object : Migration(15, 16) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE `highlights` ADD COLUMN `pendingNote` INTEGER NOT NULL DEFAULT 0")
        connection.execSQL("ALTER TABLE `highlights` ADD COLUMN `pendingColor` INTEGER NOT NULL DEFAULT 0")
        connection.execSQL("ALTER TABLE `highlights` ADD COLUMN `pendingUnclassified` INTEGER NOT NULL DEFAULT 0")
        connection.execSQL(
            "UPDATE `highlights` SET `pendingUnclassified` = 1 WHERE `dirty` = 1 AND `remoteId` IS NOT NULL AND `deleted` = 0 AND `serverId` IN (SELECT `id` FROM `servers` WHERE `type` = 'BOOKORBIT')",
        )
    }
}

internal val MIGRATION_16_17 = object : Migration(16, 17) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE `highlights` ADD COLUMN `bookOrbitFileId` INTEGER DEFAULT NULL")
        connection.execSQL("ALTER TABLE `highlights` ADD COLUMN `bookOrbitCreatePending` INTEGER NOT NULL DEFAULT 0")
        connection.execSQL("ALTER TABLE `highlights` ADD COLUMN `bookOrbitUploadUnavailable` INTEGER NOT NULL DEFAULT 0")
    }
}

internal val MIGRATION_17_18 = object : Migration(17, 18) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE `highlights` ADD COLUMN `style` TEXT NOT NULL DEFAULT 'highlight'")
        connection.execSQL("ALTER TABLE `highlights` ADD COLUMN `pendingStyle` INTEGER NOT NULL DEFAULT 0")
    }
}

/**
 * Highlights made on a BookOrbit book before uploads existed have no exact position, so they
 * stay on the device. Mark them so the list says "Saved on this device only".
 */
internal val MIGRATION_18_19 = object : Migration(18, 19) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL(
            "UPDATE `highlights` SET `bookOrbitUploadUnavailable` = 1 WHERE `remoteId` IS NULL AND `deleted` = 0 AND `bookOrbitCreatePending` = 0 AND (`cfi` IS NULL OR `bookOrbitFileId` IS NULL) AND `serverId` IN (SELECT `id` FROM `servers` WHERE `type` = 'BOOKORBIT')",
        )
    }
}

internal val MIGRATION_19_20 = object : Migration(19, 20) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE `reading_progress` ADD COLUMN `epubCfi` TEXT")
        connection.execSQL("ALTER TABLE `reading_progress` ADD COLUMN `syncFromPercent` REAL")
    }
}

/** issue #507 — a server can be turned off without removing it. */
internal val MIGRATION_20_21 = object : Migration(20, 21) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE `servers` ADD COLUMN `enabled` INTEGER NOT NULL DEFAULT 1")
    }
}

/** issue #534 — reading sessions waiting to be reported to their server. */
internal val MIGRATION_21_22 = object : Migration(21, 22) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `reading_session_outbox` (
                `id` TEXT NOT NULL,
                `serverId` TEXT NOT NULL,
                `bookId` TEXT NOT NULL,
                `format` TEXT NOT NULL,
                `kind` TEXT NOT NULL,
                `fileUrl` TEXT,
                `startedAt` INTEGER NOT NULL,
                `endedAt` INTEGER NOT NULL,
                `durationSeconds` INTEGER NOT NULL,
                `startPercent` REAL,
                `endPercent` REAL,
                `startLocation` TEXT,
                `endLocation` TEXT,
                `closed` INTEGER NOT NULL,
                `processToken` TEXT,
                `sentSeconds` INTEGER NOT NULL,
                `attempts` INTEGER NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent(),
        )
    }
}

/** issue #544 — a server's last connection test failure, and when it ran. */
internal val MIGRATION_22_23 = object : Migration(22, 23) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE `servers` ADD COLUMN `lastError` TEXT")
        connection.execSQL("ALTER TABLE `servers` ADD COLUMN `lastTestedAt` INTEGER")
    }
}

/** issue #542 — sync servers of their own, picked per library. */
internal val MIGRATION_23_24 = object : Migration(23, 24) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL(
            "CREATE TABLE IF NOT EXISTS `sync_servers` (`id` TEXT NOT NULL, `displayName` TEXT NOT NULL, " +
                "`url` TEXT NOT NULL, `username` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
        connection.execSQL("ALTER TABLE `servers` ADD COLUMN `syncServerId` TEXT")
    }
}

/** issue #616 — a WebDAV server's library folders, and where its reading progress is kept. */
internal val MIGRATION_24_25 = object : Migration(24, 25) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE `servers` ADD COLUMN `libraryPaths` TEXT")
        connection.execSQL("ALTER TABLE `servers` ADD COLUMN `progressFile` INTEGER NOT NULL DEFAULT 1")
        connection.execSQL("ALTER TABLE `servers` ADD COLUMN `progressAnnotations` INTEGER NOT NULL DEFAULT 1")
    }
}

/** issue #674 — the files and chapters of an audiobook downloaded as several files. */
internal val MIGRATION_25_26 = object : Migration(25, 26) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE `downloads` ADD COLUMN `audioParts` TEXT DEFAULT NULL")
    }
}

/** issue #619 — words saved from the reader's dictionary. */
internal val MIGRATION_26_27 = object : Migration(26, 27) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL(
            "CREATE TABLE IF NOT EXISTS `saved_words` (`serverId` TEXT NOT NULL, `bookId` TEXT NOT NULL, " +
                "`word` TEXT NOT NULL, `language` TEXT NOT NULL, `meaning` TEXT NOT NULL, `sentence` TEXT NOT NULL, " +
                "`bookTitle` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
                "PRIMARY KEY(`serverId`, `bookId`, `word`, `language`))",
        )
    }
}

internal val ALL_MIGRATIONS = arrayOf(
    MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6,
    MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11,
    MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16,
    MIGRATION_16_17, MIGRATION_17_18, MIGRATION_18_19, MIGRATION_19_20, MIGRATION_20_21,
    MIGRATION_21_22, MIGRATION_22_23, MIGRATION_23_24,
    MIGRATION_24_25, MIGRATION_25_26, MIGRATION_26_27,
)

/**
 * Finishes a platform [getDatabaseBuilder]'s builder — driver, migrations, dispatcher.
 *
 * issue #428 — a database made by a newer build (a dev build with a pull request the next one
 * left out, or an older TestFlight build installed over a newer one) can't be migrated back.
 * Opening it used to crash the app at every launch until its data was cleared, so it is emptied
 * instead. A missing *upgrade* migration still fails, loudly.
 */
fun RoomDatabase.Builder<DexxiconDatabase>.finish(
    queryDispatcher: CoroutineDispatcher,
): DexxiconDatabase = setDriver(BundledSQLiteDriver())
    .setQueryCoroutineContext(queryDispatcher)
    .addMigrations(*ALL_MIGRATIONS)
    .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
    .build()
