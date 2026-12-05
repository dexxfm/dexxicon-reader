package net.dexxicon.reader.core.model

/**
 * issue #542 — a reading-sync server (KOReader sync, "kosync") added under Servers like any
 * library, and picked on each library's Edit screen ([Server.syncServerId]). Its password lives
 * in the credential store under [id], like a library's.
 */
data class SyncServer(
    val id: String,
    val displayName: String,
    /** The kosync base URL, e.g. `https://sync.example.org` or `https://host/api/koreader`. */
    val url: String,
    val username: String,
    val createdAt: Long = 0L,
) {
    val normalizedUrl: String get() = url.trimEnd('/')
}
