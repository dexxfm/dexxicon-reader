package net.dexxicon.reader.core.data.sync

/**
 * The outcome of one [net.dexxicon.reader.core.data.ReadingProgressRepository.syncProgress]
 * pass. [failures] is empty when every configured server reconciled cleanly.
 */
data class SyncReport(
    /** When the pass ran (epoch millis). */
    val at: Long,
    val failures: List<ServerSyncFailure> = emptyList(),
    /** issue #251 — per server that answered, the book ids in its own "continue" lists this
     *  pass. A locally-tracked in-progress book missing from here is worth checking for having
     *  been deleted or re-imported server-side (see [net.dexxicon.reader.core.data
     *  .ReadingProgressRepository.pruneGone]). */
    val seenOnServer: Map<String, Set<String>> = emptyMap(),
) {
    val ok: Boolean get() = failures.isEmpty()

    /**
     * issue #670 — this report for the servers in use now ([serverIds]): one removed or turned
     * off since the pass (a restore that replaced all data, say) is no longer named as failing.
     */
    fun forServers(serverIds: Set<String>): SyncReport = copy(failures = failures.filter { it.serverId in serverIds })
}

/** One server that couldn't be reconciled this pass, and why. */
data class ServerSyncFailure(
    val serverId: String,
    val serverName: String,
    val reason: SyncFailureReason,
)

enum class SyncFailureReason {
    /** No network, or the server couldn't be reached. */
    OFFLINE,

    /** The session expired and can't be renewed without the user signing in. */
    SIGN_IN_REQUIRED,

    /** The server answered, but with an error. */
    SERVER_ERROR,
}
