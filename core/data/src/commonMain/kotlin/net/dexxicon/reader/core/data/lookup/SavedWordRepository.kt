package net.dexxicon.reader.core.data.lookup

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.database.dao.SavedWordDao
import net.dexxicon.reader.core.database.entity.SavedWordEntity
import net.dexxicon.reader.core.model.SavedWord

/** issue #619 — the words kept from the reader's dictionary, per book. On this device only. */
class SavedWordRepository(private val dao: SavedWordDao, private val io: CoroutineDispatcher) {
    /** The newest first. */
    fun observe(serverId: String, bookId: String): Flow<List<SavedWord>> =
        dao.observeForBook(serverId, bookId).map { list -> list.map { it.toDomain() } }

    suspend fun save(word: SavedWord) = withContext(io) { dao.upsert(SavedWordEntity.fromDomain(word)) }

    suspend fun remove(word: SavedWord) = withContext(io) { dao.delete(word.serverId, word.bookId, word.word, word.language) }
}
