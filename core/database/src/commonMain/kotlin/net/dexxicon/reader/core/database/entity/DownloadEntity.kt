package net.dexxicon.reader.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import net.dexxicon.reader.core.model.Chapter
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Download
import net.dexxicon.reader.core.model.DownloadPart
import net.dexxicon.reader.core.model.DownloadPartsCodec
import net.dexxicon.reader.core.model.DownloadStatus

@Entity(tableName = "downloads")
data class DownloadEntity(
    @PrimaryKey val key: String,
    val serverId: String,
    val bookId: String,
    val title: String,
    /** author names, one per line */
    val authors: String,
    val series: String?,
    val coverUrl: String?,
    val format: String,
    val sourceUrl: String,
    val status: String,
    val downloadedBytes: Long,
    val totalBytes: Long?,
    val localPath: String?,
    val error: String?,
    val updatedAt: Long,
    /** When the download was first queued. Fixed for the row's life — the list orders by it
     *  so tiles don't jump around as progress changes. */
    @ColumnInfo(defaultValue = "0") val createdAt: Long = 0L,
    /** See [Download.durationMs]'s own doc comment. */
    @ColumnInfo(defaultValue = "NULL") val durationMs: Long? = null,
    /** issue #282 — see [Download.seriesIndex]. */
    @ColumnInfo(defaultValue = "NULL") val seriesIndex: Double? = null,
    /** issue #674 — [Download.parts] and [Download.chapters] as [DownloadPartsCodec] keeps
     *  them; null for a book kept as one file. */
    @ColumnInfo(defaultValue = "NULL") val audioParts: String? = null,
) {
    fun toDomain(): Download = DownloadPartsCodec.decode(audioParts).let { (parts, chapters) -> toDomain(parts, chapters) }

    private fun toDomain(parts: List<DownloadPart>, chapters: List<Chapter>): Download = Download(
        serverId = serverId,
        bookId = bookId,
        title = title,
        authors = authors.split('\n').filter { it.isNotBlank() },
        series = series,
        seriesIndex = seriesIndex,
        coverUrl = coverUrl,
        format = runCatching { ContentFormat.valueOf(format) }.getOrDefault(ContentFormat.UNKNOWN),
        status = runCatching { DownloadStatus.valueOf(status) }.getOrDefault(DownloadStatus.QUEUED),
        downloadedBytes = downloadedBytes,
        totalBytes = totalBytes,
        localPath = localPath,
        error = error,
        updatedAt = updatedAt,
        durationMs = durationMs,
        sourceUrl = sourceUrl,
        parts = parts,
        chapters = chapters,
    )

    companion object {
        @OptIn(ExperimentalTime::class)
        fun new(
            serverId: String,
            bookId: String,
            title: String,
            authors: List<String>,
            series: String?,
            coverUrl: String?,
            format: ContentFormat,
            sourceUrl: String,
            durationMs: Long? = null,
            seriesIndex: Double? = null,
            parts: List<DownloadPart> = emptyList(),
            chapters: List<Chapter> = emptyList(),
        ): DownloadEntity = DownloadEntity(
            key = "$serverId::$bookId",
            serverId = serverId,
            bookId = bookId,
            title = title,
            authors = authors.joinToString("\n"),
            series = series,
            coverUrl = coverUrl,
            format = format.name,
            sourceUrl = sourceUrl,
            status = DownloadStatus.QUEUED.name,
            downloadedBytes = 0L,
            totalBytes = null,
            localPath = null,
            error = null,
            updatedAt = Clock.System.now().toEpochMilliseconds(),
            createdAt = Clock.System.now().toEpochMilliseconds(),
            durationMs = durationMs,
            seriesIndex = seriesIndex,
            audioParts = DownloadPartsCodec.encode(parts, chapters),
        )
    }
}
