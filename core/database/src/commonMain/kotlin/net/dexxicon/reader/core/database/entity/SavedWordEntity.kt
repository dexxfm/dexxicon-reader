package net.dexxicon.reader.core.database.entity

import androidx.room.Entity
import net.dexxicon.reader.core.model.SavedWord

/** issue #619 — a word kept from the reader's dictionary, once per book and language. */
@Entity(tableName = "saved_words", primaryKeys = ["serverId", "bookId", "word", "language"])
data class SavedWordEntity(
    val serverId: String,
    val bookId: String,
    val word: String,
    val language: String,
    val meaning: String,
    val sentence: String,
    val bookTitle: String,
    val createdAt: Long,
) {
    fun toDomain() = SavedWord(serverId, bookId, word, language, meaning, sentence, bookTitle, createdAt)

    companion object {
        fun fromDomain(w: SavedWord) =
            SavedWordEntity(w.serverId, w.bookId, w.word, w.language, w.meaning, w.sentence, w.bookTitle, w.createdAt)
    }
}
