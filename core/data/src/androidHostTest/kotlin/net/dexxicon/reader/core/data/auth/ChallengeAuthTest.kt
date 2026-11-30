package net.dexxicon.reader.core.data.auth

import com.google.common.truth.Truth.assertThat
import io.ktor.http.Url
import org.junit.Test

/** issue #329 — answering a server's Digest challenge, which Calibre asks for. */
class ChallengeAuthTest {

    private val rfc = """Digest realm="testrealm@host.com", qop="auth,auth-int", """ +
        """nonce="dcd98b7102dd2f0e8b11d0f600bfb0c093", opaque="5ccc069c403ebaf9f0171e9517f40e41""""

    @Test
    fun theRfcExampleIsSignedAsPublished() {
        val challenge = AuthChallenge.parse(rfc)!!

        val header = challengeResponse(challenge, "Mufasa", "Circle Of Life", "GET", "/dir/index.html", 1, "0a4f113b")!!

        assertThat(header).startsWith("Digest username=\"Mufasa\", realm=\"testrealm@host.com\"")
        assertThat(header).contains("response=\"6629fae49393a05397450978507c4ef1\"")
        assertThat(header).contains("qop=auth, nc=00000001, cnonce=\"0a4f113b\"")
        assertThat(header).contains("opaque=\"5ccc069c403ebaf9f0171e9517f40e41\"")
    }

    @Test
    fun calibresChallengeIsRead() {
        val challenge = AuthChallenge.parse("""Digest realm="calibre", nonce="40f1:ca84", algorithm="MD5", qop="auth"""")!!

        assertThat(challenge.digest).isTrue()
        assertThat(challenge.realm).isEqualTo("calibre")
        assertThat(challenge.nonce).isEqualTo("40f1:ca84")
        assertThat(challenge.qop).isEqualTo("auth")
    }

    @Test
    fun theMethodIsPartOfWhatIsSigned() {
        val challenge = AuthChallenge.parse(rfc)!!

        val get = challengeResponse(challenge, "a", "b", "GET", "/x", 1, "c")
        val post = challengeResponse(challenge, "a", "b", "POST", "/x", 1, "c")

        assertThat(get).isNotEqualTo(post)
    }

    @Test
    fun aBasicChallengeGetsBasic() {
        val challenge = AuthChallenge.parse("""Basic realm="calibre", charset="UTF-8"""")!!

        assertThat(challengeResponse(challenge, "user", "pw", "GET", "/", 1, "c")).isEqualTo("Basic dXNlcjpwdw==")
    }

    @Test
    fun schemesItCantAnswerAreLeftAlone() {
        assertThat(AuthChallenge.parse("Bearer realm=\"x\"")).isNull()
        assertThat(AuthChallenge.parse("""Digest realm="x", nonce="n", algorithm=SHA-256""")).isNull()
        assertThat(AuthChallenge.parse("""Digest realm="x", nonce="n", qop="auth-int"""")).isNull()
        assertThat(AuthChallenge.parse("""Digest realm="x"""")).isNull()
    }

    @Test
    fun eachRequestIsNumberedAndAnOldNonceIsDropped() {
        var now = 0L
        val sessions = ChallengeSessions { now }
        assertThat(sessions.header("s", "u", "p", "GET", "/")).isNull()

        sessions.accept("s", AuthChallenge.parse(rfc)!!)

        assertThat(sessions.header("s", "u", "p", "GET", "/")).contains("nc=00000001")
        assertThat(sessions.header("s", "u", "p", "GET", "/")).contains("nc=00000002")
        assertThat(sessions.header("other", "u", "p", "GET", "/")).isNull()

        now = 46 * 60 * 1000L
        assertThat(sessions.header("s", "u", "p", "GET", "/")).isNull()
    }

    @Test
    fun theRequestTargetKeepsItsQueryAsSent() {
        assertThat(Url("http://host:8080/ajax/search/lib?query=%22a%22&num=2").requestTarget)
            .isEqualTo("/ajax/search/lib?query=%22a%22&num=2")
        assertThat(Url("http://host").requestTarget).isEqualTo("/")
    }
}
