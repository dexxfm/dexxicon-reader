package net.dexxicon.reader.shared.profile

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.common.profile.ProfileSpace
import net.dexxicon.reader.core.security.CredentialStore
import platform.Foundation.NSDate
import platform.Foundation.NSHTTPCookie
import platform.Foundation.NSHTTPCookieDomain
import platform.Foundation.NSHTTPCookieExpires
import platform.Foundation.NSHTTPCookieName
import platform.Foundation.NSHTTPCookiePath
import platform.Foundation.NSHTTPCookieSecure
import platform.Foundation.NSHTTPCookieStorage
import platform.Foundation.NSHTTPCookieValue
import platform.Foundation.NSUserDefaults
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.timeIntervalSince1970

/**
 * issue #937 — the system's one cookie store holds the servers' sign-in cookies (issue #878), so
 * two profiles with accounts on the same server would share a session. The store always has the
 * running profile's: the others' wait in the Keychain, with their other sign-ins.
 *
 * [follow] runs before a profile's container is made. Whose cookies the store has is written
 * down last, so if the app is closed part-way it simply starts over.
 */
internal object ProfileCookies {
    private const val OWNER = "profileCookiesOwner"
    private const val SLOT = "dexxicon-cookies"

    fun follow(profile: String) = runBlocking {
        val defaults = NSUserDefaults.standardUserDefaults
        val owner = defaults.stringForKey(OWNER) ?: ProfileSpace.FIRST
        if (owner == profile) return@runBlocking
        val store = NSHTTPCookieStorage.sharedHTTPCookieStorage
        val held = store.cookies.orEmpty().filterIsInstance<NSHTTPCookie>()
        // An empty store may be one already put away before the app was closed: keep what's kept.
        if (held.isNotEmpty()) CredentialStore(owner).putSyncSecret(SLOT, SLOT, Json.encodeToString(held.map(::saved)))
        held.forEach(store::deleteCookie)
        val own = CredentialStore(profile)
        own.getSyncSecret(SLOT, SLOT)?.let { kept ->
            runCatching { Json.decodeFromString<List<SavedCookie>>(kept) }.getOrDefault(emptyList())
                .mapNotNull(::cookie).forEach(store::setCookie)
        }
        defaults.setObject(profile, OWNER)
        own.clear(SLOT)
    }

    @Serializable
    private data class SavedCookie(
        val name: String,
        val value: String,
        val domain: String,
        val path: String,
        val secure: Boolean,
        /** Seconds since 1970; null for one that lasts until the app closes. */
        val expires: Double?,
    )

    private fun saved(c: NSHTTPCookie) =
        SavedCookie(c.name, c.value, c.domain, c.path, c.isSecure(), c.expiresDate?.timeIntervalSince1970)

    private fun cookie(c: SavedCookie): NSHTTPCookie? {
        val properties = buildMap<Any?, Any?> {
            put(NSHTTPCookieName, c.name)
            put(NSHTTPCookieValue, c.value)
            put(NSHTTPCookieDomain, c.domain)
            put(NSHTTPCookiePath, c.path)
            if (c.secure) put(NSHTTPCookieSecure, "TRUE")
            c.expires?.let { put(NSHTTPCookieExpires, NSDate.dateWithTimeIntervalSince1970(it)) }
        }
        return NSHTTPCookie.cookieWithProperties(properties)
    }
}
