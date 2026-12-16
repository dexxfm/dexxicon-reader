package net.dexxicon.reader.core.data.backup

import net.dexxicon.reader.core.database.DexxiconDatabase
import net.dexxicon.reader.core.database.entity.BookmarkEntity
import net.dexxicon.reader.core.database.entity.HighlightEntity
import net.dexxicon.reader.core.database.entity.ReadingProgressEntity
import net.dexxicon.reader.core.database.entity.SavedWordEntity
import net.dexxicon.reader.core.database.entity.ServerEntity
import net.dexxicon.reader.core.database.entity.SyncServerEntity
import net.dexxicon.reader.core.datastore.BackupPrefsSection

/** issue #628 — the device's side of a backup: read everything that goes in, apply a restore. */
interface BackupLocalData {
    /** What's on the device now, in the backup's shape (no metadata yet). */
    suspend fun read(): BackupFile

    suspend fun apply(plan: RestorePlan)
}

/**
 * The real [BackupLocalData]: the Room database and the settings files.
 *
 * Only [sections] are read: the app, reader and player settings, What's next, pairing, series
 * reading and Social. Reading sites (Hardcover, MyAnimeList…) are left out on purpose: their
 * files describe a sign-in, and sign-ins never go in a backup. The credential store is never
 * read here at all.
 *
 * [removeServer] is the app's own server removal, so Replace takes a server's downloads and
 * saved password with it, the same as removing it in Manage servers.
 */
class RoomBackupLocalData(
    private val database: DexxiconDatabase,
    private val sections: List<BackupPrefsSection>,
    private val removeServer: suspend (String) -> Unit,
) : BackupLocalData {
    override suspend fun read(): BackupFile = BackupFile(
        settings = sections.associate { it.backupName to BackupPrefs.encode(it.exportForBackup()) },
        servers = database.serverDao().getAll().map { it.toBackup() },
        syncServers = database.syncServerDao().getAll().map { BackupSyncServer(it.id, it.displayName, it.url, it.username, it.createdAt) },
        progress = database.readingProgressDao().all().map { it.toBackup() },
        highlights = database.highlightDao().allKept().map { it.toBackup() },
        bookmarks = database.bookmarkDao().allKept().map { it.toBackup() },
        savedWords = database.savedWordDao().all().map { it.toBackup() },
    )

    override suspend fun apply(plan: RestorePlan) {
        plan.serverIdsToRemove.forEach { removeServer(it) }
        val syncDao = database.syncServerDao()
        plan.syncServerIdsToRemove.forEach { syncDao.deleteById(it) }
        plan.syncServersToSave.forEach { syncDao.upsert(SyncServerEntity(it.id, it.displayName, it.url, it.username, it.createdAt)) }
        val serverDao = database.serverDao()
        plan.serversToSave.forEach { s ->
            // Keep what this device knows about a server it already has (its last test).
            val here = serverDao.findById(s.id)
            serverDao.upsert(s.toEntity(here))
        }
        if (plan.clearProgress) database.readingProgressDao().deleteAll()
        if (plan.clearAnnotations) {
            database.highlightDao().deleteAll()
            database.bookmarkDao().deleteAll()
            database.savedWordDao().deleteAll()
        }
        val progressDao = database.readingProgressDao()
        plan.progressToSave.forEach { progressDao.upsert(it.toEntity()) }
        val highlightDao = database.highlightDao()
        plan.highlightsToSave.forEach { highlightDao.upsert(it.toEntity()) }
        val bookmarkDao = database.bookmarkDao()
        plan.bookmarksToSave.forEach { bookmarkDao.upsert(it.toEntity()) }
        val savedWordDao = database.savedWordDao()
        plan.savedWordsToSave.forEach { savedWordDao.upsert(it.toEntity()) }
        val replace = plan.mode == RestoreMode.REPLACE
        val settings = plan.settings ?: return
        sections.forEach { section ->
            val values = settings[section.backupName]
            if (values != null) {
                section.importFromBackup(BackupPrefs.decode(values), replace)
            } else if (replace) {
                section.importFromBackup(emptyMap(), replace = true)
            }
        }
    }
}

internal fun ServerEntity.toBackup() = BackupServer(
    id = id,
    displayName = displayName,
    baseUrl = baseUrl,
    type = type,
    authMode = authMode,
    username = username,
    opdsPath = opdsPath,
    koSyncPath = koSyncPath,
    koSyncUrl = koSyncUrl,
    koSyncUsername = koSyncUsername,
    // koboEndpoint is left out: a Kobo sync address carries its own token.
    enabledProviders = enabledProviders.split(',').filter { it.isNotBlank() },
    createdAt = createdAt,
    sortOrder = sortOrder,
    enabled = enabled,
    syncServerId = syncServerId,
)

internal fun BackupServer.toEntity(here: ServerEntity?) = ServerEntity(
    id = id,
    displayName = displayName,
    baseUrl = baseUrl,
    type = type,
    authMode = authMode,
    username = username,
    opdsPath = opdsPath,
    koSyncPath = koSyncPath,
    koSyncUrl = koSyncUrl,
    koSyncUsername = koSyncUsername,
    koboEndpoint = here?.koboEndpoint,
    enabledProviders = enabledProviders.joinToString(","),
    createdAt = createdAt,
    sortOrder = sortOrder,
    enabled = enabled,
    lastError = here?.lastError,
    lastTestedAt = here?.lastTestedAt,
    syncServerId = syncServerId,
)

internal fun ReadingProgressEntity.toBackup() = BackupProgress(
    serverId = serverId,
    bookId = bookId,
    percent = percent,
    locator = locator,
    updatedAt = updatedAt,
    title = title,
    author = author,
    coverUrl = coverUrl,
    format = format,
    digestUrl = digestUrl,
    dirty = dirty,
    series = series,
    seriesIndex = seriesIndex,
    hiddenAtPercent = hiddenAtPercent,
    epubCfi = epubCfi,
    syncFromPercent = syncFromPercent,
)

internal fun BackupProgress.toEntity() = ReadingProgressEntity(
    key = key,
    serverId = serverId,
    bookId = bookId,
    percent = percent,
    locator = locator,
    updatedAt = updatedAt,
    title = title,
    author = author,
    coverUrl = coverUrl,
    format = format,
    digestUrl = digestUrl,
    dirty = dirty,
    series = series,
    seriesIndex = seriesIndex,
    hiddenAtPercent = hiddenAtPercent,
    epubCfi = epubCfi,
    syncFromPercent = syncFromPercent,
)

internal fun HighlightEntity.toBackup() = BackupHighlight(
    id = id,
    serverId = serverId,
    bookId = bookId,
    locatorJson = locatorJson,
    progression = progression,
    text = text,
    note = note,
    color = color,
    chapterTitle = chapterTitle,
    createdAt = createdAt,
    updatedAt = updatedAt,
    remoteId = remoteId,
    dirty = dirty,
    cfi = cfi,
    pageNumber = pageNumber,
    pendingNote = pendingNote,
    pendingColor = pendingColor,
    pendingUnclassified = pendingUnclassified,
    bookOrbitFileId = bookOrbitFileId,
    bookOrbitCreatePending = bookOrbitCreatePending,
    bookOrbitUploadUnavailable = bookOrbitUploadUnavailable,
    style = style,
    pendingStyle = pendingStyle,
)

internal fun BackupHighlight.toEntity() = HighlightEntity(
    id = id,
    serverId = serverId,
    bookId = bookId,
    locatorJson = locatorJson,
    progression = progression,
    text = text,
    note = note,
    color = color,
    chapterTitle = chapterTitle,
    createdAt = createdAt,
    updatedAt = updatedAt,
    remoteId = remoteId,
    dirty = dirty,
    deleted = false,
    cfi = cfi,
    pageNumber = pageNumber,
    pendingNote = pendingNote,
    pendingColor = pendingColor,
    pendingUnclassified = pendingUnclassified,
    bookOrbitFileId = bookOrbitFileId,
    bookOrbitCreatePending = bookOrbitCreatePending,
    bookOrbitUploadUnavailable = bookOrbitUploadUnavailable,
    style = style,
    pendingStyle = pendingStyle,
)

internal fun BookmarkEntity.toBackup() = BackupBookmark(
    id = id,
    serverId = serverId,
    bookId = bookId,
    locatorJson = locatorJson,
    progression = progression,
    title = title,
    foreignCfi = foreignCfi,
    createdAt = createdAt,
    remoteId = remoteId,
    dirty = dirty,
)

internal fun BackupBookmark.toEntity() = BookmarkEntity(
    id = id,
    serverId = serverId,
    bookId = bookId,
    locatorJson = locatorJson,
    progression = progression,
    title = title,
    foreignCfi = foreignCfi,
    createdAt = createdAt,
    remoteId = remoteId,
    dirty = dirty,
    deleted = false,
)

internal fun SavedWordEntity.toBackup() =
    BackupSavedWord(serverId, bookId, word, language, meaning, sentence, bookTitle, createdAt)

internal fun BackupSavedWord.toEntity() =
    SavedWordEntity(serverId, bookId, word, language, meaning, sentence, bookTitle, createdAt)
