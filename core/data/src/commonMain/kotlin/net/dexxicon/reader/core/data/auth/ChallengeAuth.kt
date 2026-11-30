package net.dexxicon.reader.core.data.auth

import io.ktor.http.Url
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.kotlincrypto.hash.md.MD5

/**
 * issue #329 — signing requests in answer to a server's `WWW-Authenticate` challenge: HTTP
 * Digest (RFC 7616 with MD5, what Calibre's content server asks for when accounts are on), or
 * Basic where the server asks for that instead.
 */
data class AuthChallenge(
    val digest: Boolean,
    val realm: String,
    val nonce: String = "",
    val qop: String? = null,
    val algorithm: String? = null,
    val opaque: String? = null,
) {
    companion object {
        private val PARAMETER = Regex("""([A-Za-z0-9_-]+)\s*=\s*(?:"((?:[^"\\]|\\.)*)"|([^,\s]+))""")

        /** [header] is a `WWW-Authenticate` value; null for a scheme this can't answer. */
        fun parse(header: String): AuthChallenge? {
            val scheme = header.trim().substringBefore(' ')
            val parameters = PARAMETER.findAll(header.trim().substringAfter(' ', "")).associate { match ->
                val quoted = match.groups[2]?.value?.replace(Regex("""\\(.)"""), "$1")
                match.groupValues[1].lowercase() to (quoted ?: match.groupValues[3])
            }
            val realm = parameters["realm"].orEmpty()
            return when {
                scheme.equals("Basic", ignoreCase = true) -> AuthChallenge(digest = false, realm = realm)
                scheme.equals("Digest", ignoreCase = true) -> {
                    val nonce = parameters["nonce"] ?: return null
                    val algorithm = parameters["algorithm"]
                    if (algorithm != null && algorithm.uppercase() !in setOf("MD5", "MD5-SESS")) return null
                    // Only `auth` (or no qop at all) is answered; `auth-int` would hash the body.
                    val offered = parameters["qop"]?.split(',')?.map { it.trim() }
                    if (offered != null && "auth" !in offered) return null
                    AuthChallenge(true, realm, nonce, offered?.let { "auth" }, algorithm, parameters["opaque"])
                }
                else -> null
            }
        }
    }
}

/**
 * The `Authorization` value answering [challenge] for a [method] request to [uri] (the path and
 * query exactly as sent). [count] numbers the requests signed with this nonce.
 */
@OptIn(ExperimentalEncodingApi::class)
fun challengeResponse(
    challenge: AuthChallenge,
    username: String,
    password: String,
    method: String,
    uri: String,
    count: Int,
    clientNonce: String,
): String? {
    if (!challenge.digest) return "Basic " + Base64.Default.encode("$username:$password".encodeToByteArray())
    // A header can only carry plain text, and the user name travels in it as typed.
    if (username.any { it.code !in 0x20..0x7e }) return null
    val first = md5("$username:${challenge.realm}:$password")
    val ha1 = if (challenge.algorithm.equals("MD5-sess", ignoreCase = true)) {
        md5("$first:${challenge.nonce}:$clientNonce")
    } else {
        first
    }
    val ha2 = md5("$method:$uri")
    val nc = count.toString(16).padStart(8, '0')
    val response = if (challenge.qop == null) {
        md5("$ha1:${challenge.nonce}:$ha2")
    } else {
        md5("$ha1:${challenge.nonce}:$nc:$clientNonce:${challenge.qop}:$ha2")
    }
    return buildString {
        append("Digest username=").append(quoted(username))
        append(", realm=").append(quoted(challenge.realm))
        append(", nonce=").append(quoted(challenge.nonce))
        append(", uri=").append(quoted(uri))
        challenge.algorithm?.let { append(", algorithm=").append(it) }
        append(", response=").append(quoted(response))
        challenge.qop?.let { append(", qop=").append(it).append(", nc=").append(nc).append(", cnonce=").append(quoted(clientNonce)) }
        // MD5-sess needs the client nonce even without a qop.
        if (challenge.qop == null && challenge.algorithm.equals("MD5-sess", ignoreCase = true)) {
            append(", cnonce=").append(quoted(clientNonce))
        }
        challenge.opaque?.let { append(", opaque=").append(quoted(it)) }
    }
}

/** The path and query as they stand on the request line, which a Digest header repeats. */
internal val Url.requestTarget: String
    get() = encodedPath.ifEmpty { "/" } + encodedQuery.let { if (it.isEmpty()) "" else "?$it" }

private fun quoted(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

private fun md5(text: String): String = MD5().let { it.update(text.encodeToByteArray()); it.digest() }
    .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

/**
 * The latest challenge from each server, and how many requests have been signed with it. A
 * nonce is used for [MAX_AGE_MILLIS] (Calibre's lasts an hour) before a fresh one is wanted.
 */
@OptIn(ExperimentalTime::class)
class ChallengeSessions(private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() }) {

    private data class Session(val challenge: AuthChallenge, val receivedAt: Long, val count: Int)

    // A flow's atomic update, as the blocking caller (OkHttp's interceptor) can't suspend.
    private val sessions = MutableStateFlow<Map<String, Session>>(emptyMap())

    fun accept(serverId: String, challenge: AuthChallenge) {
        sessions.update { it + (serverId to Session(challenge, now(), 0)) }
    }

    /** The header for one request, or null when there's no challenge fresh enough to answer. */
    fun header(serverId: String, username: String, password: String, method: String, uri: String): String? {
        var taken: Session? = null
        sessions.update { all ->
            val session = all[serverId]?.takeIf { now() - it.receivedAt < MAX_AGE_MILLIS }
            taken = session?.copy(count = session.count + 1)
            taken?.let { all + (serverId to it) } ?: all
        }
        val session = taken ?: return null
        val clientNonce = Random.nextLong().toULong().toString(16)
        return challengeResponse(session.challenge, username, password, method, uri, session.count, clientNonce)
    }

    private companion object {
        const val MAX_AGE_MILLIS = 45 * 60 * 1000L
    }
}
