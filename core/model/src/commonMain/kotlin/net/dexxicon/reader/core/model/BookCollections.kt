package net.dexxicon.reader.core.model

/**
 * issue #732 — what one of a server's collections holds. Most servers have one kind, a list of
 * books; Kavita and Komga have two: lists of single issues, and collections of whole series.
 */
enum class CollectionHolds {
    BOOKS,

    /** A reading list: each issue is added by itself. */
    ISSUES,

    /** A collection of series: adding a book adds every book of its series. */
    SERIES,
}

/** One collection on a server, as seen from one book. */
data class BookCollection(
    /** A [BookGroupKind.COLLECTION]. */
    val group: BookGroup,
    val holds: CollectionHolds,
    /** Whether the book (or, for [CollectionHolds.SERIES], its series) is in it. */
    val hasBook: Boolean,
    /** Whether this account may add to it and take from it. Somebody else's often can't be. */
    val editable: Boolean,
)

/** One server's collections for one book. */
data class BookCollections(
    val collections: List<BookCollection>,
    /** What this account can make here, with the book in it. Empty when it can't make any. */
    val canCreate: List<CollectionHolds>,
    /** How many books the book's series has, where the server knows: what [CollectionHolds.SERIES] adds. */
    val seriesSize: Int? = null,
    /** Everyone who can open the library sees a new one; otherwise only its owner does. */
    val sharedWithEveryone: Boolean = false,
) {
    /** False when the account can only look: nothing to tick, and nothing to make. */
    val canChange: Boolean get() = canCreate.isNotEmpty() || collections.any { it.editable }
}

/** issue #731 — whether a collection can be made on a server without a book to put in it. */
enum class NewCollectionRule {
    ALLOWED,

    /** The server keeps no empty collections: it takes a first book. */
    NEEDS_BOOK,

    /** This account may not make collections there. */
    NOT_ALLOWED,
}

/** issue #731 — one server as a place for a new collection. */
data class NewCollectionHome(
    val serverId: String,
    val serverName: String,
    val rule: NewCollectionRule,
    val holds: CollectionHolds,
    /** Everyone who can open the library sees it; otherwise only its owner does. */
    val sharedWithEveryone: Boolean,
)

/** What came of making a collection. */
sealed interface CreatedCollection {
    /** [hasBook] — whether the first book is already in it. */
    data class Created(val group: BookGroup, val hasBook: Boolean) : CreatedCollection

    /** The server already has one called that. */
    data object NameTaken : CreatedCollection
}

/** issue #743 — what this account may do to one collection as a whole. */
data class CollectionRights(
    val canRename: Boolean = false,
    val canDelete: Boolean = false,
    /** Everyone who can open the library sees it, so deleting it takes it from them too. */
    val sharedWithEveryone: Boolean = false,
    /** It's somebody else's; otherwise it's the account's own permissions that stop it. */
    val ownedByOther: Boolean = false,
    val holds: CollectionHolds = CollectionHolds.BOOKS,
) {
    val canChange: Boolean get() = canRename || canDelete
}

/** issue #743 — what came of renaming a collection. */
sealed interface RenamedCollection {
    data class Renamed(val group: BookGroup) : RenamedCollection

    /** The server already has another one called that. */
    data object NameTaken : RenamedCollection
}
