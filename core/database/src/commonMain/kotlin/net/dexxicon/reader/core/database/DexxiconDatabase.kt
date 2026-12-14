package net.dexxicon.reader.core.database

import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import net.dexxicon.reader.core.database.dao.BookmarkDao
import net.dexxicon.reader.core.database.dao.DownloadDao
import net.dexxicon.reader.core.database.dao.HighlightDao
import net.dexxicon.reader.core.database.dao.ReadingProgressDao
import net.dexxicon.reader.core.database.dao.ReadingSessionDao
import net.dexxicon.reader.core.database.dao.SavedWordDao
import net.dexxicon.reader.core.database.dao.ServerDao
import net.dexxicon.reader.core.database.dao.SyncServerDao
import net.dexxicon.reader.core.database.entity.BookmarkEntity
import net.dexxicon.reader.core.database.entity.DownloadEntity
import net.dexxicon.reader.core.database.entity.HighlightEntity
import net.dexxicon.reader.core.database.entity.ReadingProgressEntity
import net.dexxicon.reader.core.database.entity.ReadingSessionEntity
import net.dexxicon.reader.core.database.entity.SavedWordEntity
import net.dexxicon.reader.core.database.entity.ServerEntity
import net.dexxicon.reader.core.database.entity.SyncServerEntity

@Database(
    entities = [
        ServerEntity::class,
        ReadingProgressEntity::class,
        DownloadEntity::class,
        HighlightEntity::class,
        BookmarkEntity::class,
        ReadingSessionEntity::class,
        SyncServerEntity::class,
        SavedWordEntity::class,
    ],
    version = 27,
    exportSchema = true,
)
@ConstructedBy(DexxiconDatabaseConstructor::class)
abstract class DexxiconDatabase : RoomDatabase() {
    abstract fun serverDao(): ServerDao
    abstract fun readingProgressDao(): ReadingProgressDao
    abstract fun downloadDao(): DownloadDao
    abstract fun highlightDao(): HighlightDao
    abstract fun bookmarkDao(): BookmarkDao

    /** issue #534 */
    abstract fun readingSessionDao(): ReadingSessionDao

    /** issue #542 */
    abstract fun syncServerDao(): SyncServerDao

    /** issue #619 */
    abstract fun savedWordDao(): SavedWordDao

    companion object {
        const val NAME = "dexxicon.db"
    }
}

/** The Room compiler generates the `actual` for this on each platform. */
@Suppress("KotlinNoActualForExpect")
expect object DexxiconDatabaseConstructor : RoomDatabaseConstructor<DexxiconDatabase> {
    override fun initialize(): DexxiconDatabase
}
