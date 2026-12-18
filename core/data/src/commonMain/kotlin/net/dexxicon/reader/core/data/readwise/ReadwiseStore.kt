package net.dexxicon.reader.core.data.readwise

import kotlinx.coroutines.flow.Flow
import net.dexxicon.reader.core.datastore.SiteStore
import net.dexxicon.reader.core.security.CredentialStore

/**
 * issue #796 — where Readwise's token, switches and records are kept. The token lives in the
 * credential store, like Metron's; the rest in Readwise's own [SiteStore] file, so removing the
 * token wipes it in one go.
 */
interface ReadwiseStore {
    suspend fun token(): String?
    suspend fun setToken(token: String?)
    fun switch(key: String): Flow<Boolean>
    suspend fun setSwitch(key: String, on: Boolean)
    fun records(kind: String): Flow<Map<String, String>>
    suspend fun record(kind: String, key: String): String?
    suspend fun setRecord(kind: String, key: String, value: String?)

    /** Forgets everything but the token. */
    suspend fun clear()
}

/** The switches on Settings › Readwise; both start on. */
object ReadwiseSwitch {
    const val KEEP_UP = "keep_up_to_date"
    const val EDITS = "edits_and_deletions"
}

class SiteReadwiseStore(private val site: SiteStore, private val credentials: CredentialStore) : ReadwiseStore {
    override suspend fun token(): String? = credentials.getSession(CREDENTIAL_ID)

    override suspend fun setToken(token: String?) {
        if (token == null) credentials.removeSession(CREDENTIAL_ID) else credentials.putSession(CREDENTIAL_ID, token)
    }

    override fun switch(key: String): Flow<Boolean> = site.switch(key)
    override suspend fun setSwitch(key: String, on: Boolean) = site.setSwitch(key, on)
    override fun records(kind: String): Flow<Map<String, String>> = site.records(kind)
    override suspend fun record(kind: String, key: String): String? = site.record(kind, key)
    override suspend fun setRecord(kind: String, key: String, value: String?) = site.setRecord(kind, key, value)
    override suspend fun clear() = site.clear()

    companion object {
        /** The credential slot, and the name of Readwise's store file. */
        const val CREDENTIAL_ID = "readwise"
    }
}
