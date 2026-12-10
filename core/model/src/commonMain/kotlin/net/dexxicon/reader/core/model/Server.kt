package net.dexxicon.reader.core.model

/**
 * A configured remote library. Secrets (password, sync tokens) are never stored on this
 * object — they live in the encrypted credential store, keyed by [id].
 */
data class Server(
    val id: String,
    val displayName: String,
    val baseUrl: String,
    val type: ServerType = ServerType.GENERIC,
    val authMode: AuthMode = AuthMode.NATIVE,
    val username: String = "",
    val opdsPath: String = "/api/v1/opds",
    val koSyncPath: String? = null,
    /** Full base URL of the KOReader sync server (e.g. `https://host/koreader`). */
    val koSyncUrl: String? = null,
    val koSyncUsername: String? = null,
    val koboEndpoint: String? = null,
    val enabledProviders: Set<SyncProviderKind> = emptySet(),
    val createdAt: Long = 0L,
    /**
     * User-defined display priority. Lower comes first everywhere servers are listed or
     * their books merged. New servers go to the end; [createdAt] breaks ties.
     */
    val sortOrder: Int = 0,
    /**
     * issue #507 — false while the user has turned the server off: it's kept, with its
     * sign-in, but left out of browsing, Home, Stats and sync until it's turned on again.
     */
    val enabled: Boolean = true,
    /**
     * issue #544 — why the last connection test failed (Add/Edit server's test, or Turn on's),
     * or null when it passed or none has run. Shown on a turned-off server's row.
     */
    val lastError: String? = null,
    /** issue #544 — when that test ran (epoch millis), or null. */
    val lastTestedAt: Long? = null,
    /**
     * issue #542 — the [SyncServer] this library's reading progress is shared through, or null.
     * A library without sync of its own syncs only through it; one with its own sync (BookOrbit,
     * Komga, …) also sends its progress there, so KOReader on other devices stays in step.
     */
    val syncServerId: String? = null,
    /**
     * issue #616 — a WebDAV server's libraries: the folders the user ticked, as paths under
     * [baseUrl] ("Books", "Media/Comics"), each shown as a library of its own.
     */
    val libraryPaths: List<String> = emptyList(),
    /**
     * issue #616 — a WebDAV server keeps reading progress in a small file beside each book (true,
     * the default), or not: then it stays on the device, or goes to [syncServerId] if one is set.
     */
    val progressFile: Boolean = true,
    /** issue #616 — the progress file also carries the book's highlights and bookmarks. */
    val progressAnnotations: Boolean = true,
) {
    /** Base URL with any trailing slash removed. */
    val normalizedBaseUrl: String get() = baseUrl.trimEnd('/')

    fun resolve(path: String): String =
        normalizedBaseUrl + "/" + path.trimStart('/')

    /** Where this server family hosts its KOReader (kosync) endpoint, by convention. */
    val assumedKoSyncUrl: String
        get() = when (type) {
            ServerType.BOOKORBIT -> "$normalizedBaseUrl/api/v1/koreader"
            ServerType.GRIMMORY -> "$normalizedBaseUrl/api/koreader"
            // issue #327 — Komga's KOReader endpoint takes an API key as the user; the app
            // syncs Komga through its own read-progress API instead, so this is never used.
            ServerType.KOMGA -> "$normalizedBaseUrl/koreader"
            // issue #328 — Kavita's needs an auth key in the path; synced natively instead.
            ServerType.KAVITA -> "$normalizedBaseUrl/api/koreader"
            // issue #352 — Audiobookshelf has no KOReader sync; it's synced through its API.
            ServerType.AUDIOBOOKSHELF -> "$normalizedBaseUrl/api/koreader"
            // issue #329 — nor has Calibre's content server; it keeps its own last-read positions.
            ServerType.CALIBRE -> "$normalizedBaseUrl/api/koreader"
            // issue #353 — Stump's KOReader sync needs an API key in the path; synced natively instead.
            ServerType.STUMP -> "$normalizedBaseUrl/koreader"
            // issue #511 — Codex's KOReader sync takes a device key, not the account; synced natively instead.
            ServerType.CODEX -> "$normalizedBaseUrl/koreader"
            // issue #354 — Storyteller has no KOReader sync; it keeps Readium positions of its own.
            ServerType.STORYTELLER -> "$normalizedBaseUrl/koreader"
            // issue #616 — a WebDAV folder has no KOReader sync; a sync server is picked instead.
            ServerType.WEBDAV -> "$normalizedBaseUrl/koreader"
            ServerType.GENERIC -> defaultKoSyncUrlForCatalog(baseUrl)
        }

    /** The kosync base URL actually used: a custom override, else the assumed one. */
    val effectiveKoSyncUrl: String
        get() = koSyncUrl?.trimEnd('/')?.takeIf { it.isNotBlank() } ?: assumedKoSyncUrl

    /**
     * issue #260 — this book's page in the server's own web app. Every native family happens to
     * use the same route (BookOrbit's `client/src/router`, Grimmory's `app.routes.ts` and Komga's
     * web UI all declare `/book/:bookId`). Null for generic OPDS servers, which have no known web UI.
     */
    fun webBookUrl(bookId: String): String? = when {
        !type.supportsNativeApi || bookId.isBlank() -> null
        // issue #616 — a WebDAV folder is files, with no web app of its own.
        type == ServerType.WEBDAV -> null
        // Kavita's reader routes need the library and series ids as well as the chapter's.
        type == ServerType.KAVITA -> null
        // issue #352 — Audiobookshelf serves its web app under `/audiobookshelf` by default.
        type == ServerType.AUDIOBOOKSHELF ->
            normalizedBaseUrl.removeSuffix("/audiobookshelf") + "/audiobookshelf/item/$bookId"
        // issue #329 — a Calibre book id carries its library (see CalibreBookRef).
        type == ServerType.CALIBRE -> CalibreBookRef.parse(bookId)?.let {
            resolve("/#book_id=${it.id}&library_id=${it.libraryId}&panel=book_details")
        }
        // issue #353 — Stump's web app routes a book as `/books/:id`.
        type == ServerType.STUMP -> resolve("/books/$bookId")
        // issue #511 — Codex's web app has no book page; `/read/:pk` opens the comic in its reader.
        type == ServerType.CODEX -> resolve("/read/$bookId")
        // issue #354 — Storyteller's web app routes a book as `/books/:uuid`.
        type == ServerType.STORYTELLER -> resolve("/books/$bookId")
        else -> resolve("/book/$bookId")
    }
}

/**
 * issue #318 — the likeliest KOReader sync endpoint for a custom OPDS catalog: `/api/koreader`
 * on the catalog's host (BookLore/Grimmory/Kavita's convention). A catalog's address is its
 * feed (e.g. `https://host/opds`), not the server root, so only the scheme, host and port are
 * kept. Just a starting point; the user can edit it.
 */
fun defaultKoSyncUrlForCatalog(catalogUrl: String): String {
    val trimmed = catalogUrl.trim()
    val scheme = trimmed.substringBefore("://", "https")
    val authority = trimmed.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
    return "$scheme://$authority/api/koreader"
}

/** How the app authenticates to a server. */
enum class AuthMode {
    /** HTTP Basic with dedicated OPDS credentials (generic OPDS servers). */
    BASIC,

    /** Username + password exchanged for a bearer token via the server's native API. */
    NATIVE,

    /** OpenID Connect: browser auth-code + PKCE, exchanged for a native session. */
    OIDC,

    /**
     * issue #329 — each request answers the server's own sign-in challenge: Digest, or Basic
     * where the server asks for that (Calibre's content server). With no account saved, nothing
     * is sent.
     */
    DIGEST,
}

/** OIDC parameters discovered from a server, needed to run the browser flow. */
data class OidcConfig(
    /** BookOrbit only: the provider slug (`/api/v1/auth/oidc/{slug}/state`). */
    val providerSlug: String? = null,
    val issuerUri: String? = null,
    val authorizationEndpoint: String? = null,
    val clientId: String,
    val scopes: String,
    val providerName: String? = null,
)

enum class ServerType {
    GENERIC,
    BOOKORBIT,
    GRIMMORY,

    /** issue #327 — Komga, through its own REST API with HTTP Basic sign-in ([AuthMode.BASIC]). */
    KOMGA,

    /** issue #328 — Kavita, through its own REST API with a JWT from a password sign-in. */
    KAVITA,

    /** issue #352 — Audiobookshelf, through its own REST API with its access and refresh tokens. */
    AUDIOBOOKSHELF,

    /** issue #329 — Calibre's desktop content server, through its own API ([AuthMode.DIGEST]). */
    CALIBRE,

    /** issue #353 — Stump, through its GraphQL API with a JWT and refresh token from a password sign-in. */
    STUMP,

    /**
     * issue #511 — Codex, a comic server, through its own REST API (`/api/v4`) and the session
     * cookie a password sign-in sets.
     */
    CODEX,

    /**
     * issue #354 — Storyteller, a read-along server, through its own REST API (`/api/v2`) with a
     * bearer token from a password sign-in.
     */
    STORYTELLER,

    /**
     * issue #616 — a WebDAV folder (Nextcloud, ownCloud, a network drive): books are files, read
     * with HTTP Basic sign-in ([AuthMode.BASIC]). Never written to, except the small progress
     * file beside a book.
     */
    WEBDAV;

    val supportsNativeApi: Boolean get() = this != GENERIC

    /**
     * issue #327 — whether bookmarks and highlights sync with this server. Only BookOrbit and
     * Grimmory have those APIs; elsewhere (Komga, OPDS) they stay on the device. The sync code
     * used to treat any native server other than BookOrbit as Grimmory.
     */
    val syncsAnnotations: Boolean get() = this == BOOKORBIT || this == GRIMMORY

    /** issue #327 — whether the server keeps a per-user rating (BookOrbit, Grimmory). */
    val hasRatings: Boolean get() = this == BOOKORBIT || this == GRIMMORY

    /** issue #551 — whether the server keeps your own written review of a book (BookOrbit's
     *  personal note). */
    val hasReviews: Boolean get() = this == BOOKORBIT

    /** issue #553 — whether the server keeps your review of a whole series, shared with its
     *  other readers (Kavita, which reviews series rather than files). */
    val hasSeriesReviews: Boolean get() = this == KAVITA

    /**
     * issue #327 — the reading statuses this server can store, in menu order. Komga only knows
     * read and unread (part-way is just progress), and so do Kavita and Audiobookshelf; a
     * catalog keeps none, and neither does Calibre (issue #329). Stump (issue #353) can also
     * finish a book as "did not finish". Codex (issue #511) keeps a finished flag and a page.
     * Storyteller (issue #354) keeps "To read", "Reading" and "Read". A WebDAV folder (issue
     * #616) keeps read or unread in its progress files.
     */
    val readingStatuses: List<ReadingStatus>
        get() = when (this) {
            GENERIC, CALIBRE -> emptyList()
            KOMGA, KAVITA, AUDIOBOOKSHELF, CODEX, WEBDAV -> listOf(ReadingStatus.UNREAD, ReadingStatus.READ)
            STUMP -> listOf(ReadingStatus.UNREAD, ReadingStatus.READ, ReadingStatus.ABANDONED)
            STORYTELLER -> listOf(ReadingStatus.UNREAD, ReadingStatus.READING, ReadingStatus.READ)
            BOOKORBIT, GRIMMORY -> ReadingStatus.entries
        }
}

enum class SyncProviderKind { KO_SYNC, KOBO, NATIVE_ANNOTATIONS }

/** Plain-text credentials, held only transiently while talking to the credential store. */
data class ServerCredentials(
    val username: String,
    val password: String,
)

/** Result of probing a server before it is saved. */
sealed interface ServerProbeResult {
    data class Success(
        val detectedType: ServerType,
        val detectedAuthMode: AuthMode,
        val serverName: String?,
        val serverVersion: String?,
        /** The address that actually answered, scheme included — what to save (issue #267:
         *  may be `http://` when the user typed no scheme and HTTPS couldn't connect). */
        val baseUrl: String,
    ) : ServerProbeResult

    data class InvalidCredentials(val message: String) : ServerProbeResult
    data class Unreachable(val message: String) : ServerProbeResult
    data class NotAServer(val message: String) : ServerProbeResult
}
