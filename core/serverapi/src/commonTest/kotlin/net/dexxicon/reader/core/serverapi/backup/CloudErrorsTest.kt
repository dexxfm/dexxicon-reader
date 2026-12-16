package net.dexxicon.reader.core.serverapi.backup

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** issue #756 — each cloud's error answers, told apart: sign in again, no access, full, or try later. */
class CloudErrorsTest {
    private val driveFull = """{"error":{"errors":[{"domain":"global","reason":"storageQuotaExceeded",
        "message":"The user's Drive storage quota has been exceeded."}],"code":403,
        "message":"The user's Drive storage quota has been exceeded."}}"""
    private val driveScope = """{"error":{"code":403,"message":"Request had insufficient authentication scopes.",
        "errors":[{"message":"Insufficient Permission","domain":"global","reason":"insufficientPermissions"}],
        "status":"PERMISSION_DENIED","details":[{"@type":"type.googleapis.com/google.rpc.ErrorInfo",
        "reason":"ACCESS_TOKEN_SCOPE_INSUFFICIENT","domain":"googleapis.com"}]}}"""
    private val driveRate = """{"error":{"errors":[{"domain":"usageLimits","reason":"userRateLimitExceeded"}],"code":403}}"""
    private val oneDriveQuota = """{"error":{"code":"quotaLimitReached","message":"Insufficient Space Available"}}"""
    private val oneDriveDenied = """{"error":{"code":"accessDenied","message":"Access denied"}}"""

    @Test
    fun googleSignInRunOut() {
        assertIs<CloudAuthException>(CloudErrors.google(401, """{"error":{"code":401,"status":"UNAUTHENTICATED"}}""", "upload"))
    }

    @Test
    fun aFullGoogleDriveIsFullNotSignInAgain() {
        val e = CloudErrors.google(403, driveFull, "upload")
        assertIs<CloudStorageFullException>(e)
        assertEquals("Your Google Drive is full, so the backup wasn't saved.", e.message)
    }

    @Test
    fun googleWithoutTheDriveScopeIsNoAccess() {
        assertIs<CloudAccessDeniedException>(CloudErrors.google(403, driveScope, "list"))
        // The message alone is enough, as some answers carry no reason.
        assertIs<CloudAccessDeniedException>(
            CloudErrors.google(403, """{"error":{"message":"Request had insufficient authentication scopes."}}""", "list"),
        )
    }

    @Test
    fun aGoogleRateLimitIsTryLaterNotSignIn() {
        val e = CloudErrors.google(403, driveRate, "upload")
        assertIs<CloudApiException>(e)
        assertEquals(403, e.code)
        assertIs<CloudApiException>(CloudErrors.google(500, "oops", "list"))
        assertNull(CloudErrors.google(200, null, "list"))
    }

    @Test
    fun oneDriveAnswers() {
        assertIs<CloudAuthException>(CloudErrors.oneDrive(401, null, "upload"))
        assertIs<CloudStorageFullException>(CloudErrors.oneDrive(507, null, "upload"))
        assertIs<CloudStorageFullException>(CloudErrors.oneDrive(403, oneDriveQuota, "upload"))
        assertIs<CloudAccessDeniedException>(CloudErrors.oneDrive(403, oneDriveDenied, "upload"))
        assertIs<CloudApiException>(CloudErrors.oneDrive(503, null, "upload"))
        assertNull(CloudErrors.oneDrive(201, null, "upload"))
    }

    @Test
    fun anExpiredOrRevokedRefreshTokenMeansSignInAgain() {
        assertIs<CloudAuthException>(CloudErrors.token(400, """{"error":"invalid_grant","error_description":"Token has been expired or revoked."}"""))
        assertIs<CloudAuthException>(CloudErrors.token(401, """{"error":"invalid_client"}"""))
        assertIs<CloudApiException>(CloudErrors.token(503, null))
    }

    @Test
    fun grantedScopes() {
        val wanted = GoogleDriveOAuth.SCOPE_APPDATA
        assertTrue(CloudTokens("a", scope = null).grants(wanted))
        assertTrue(CloudTokens("a", scope = "openid $wanted https://www.googleapis.com/auth/userinfo.email").grants(wanted))
        assertFalse(CloudTokens("a", scope = "openid https://www.googleapis.com/auth/userinfo.email").grants(wanted))
    }

    private fun client(status: HttpStatusCode, body: String) = HttpClient(
        MockEngine { respond(body, status, headersOf(HttpHeaders.ContentType, "application/json")) },
    ) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }

    @Test
    fun theApisThrowTheMappedErrors() = runTest {
        assertFailsWith<CloudStorageFullException> {
            GoogleDriveApi(client(HttpStatusCode.Forbidden, driveFull)).upload("t", "dexxicon-backup-1-x.json", ByteArray(3))
        }
        assertFailsWith<CloudAccessDeniedException> {
            GoogleDriveApi(client(HttpStatusCode.Forbidden, driveScope)).list("t")
        }
        assertFailsWith<CloudAuthException> {
            GoogleDriveApi(client(HttpStatusCode.Unauthorized, "")).list("t")
        }
        assertFailsWith<CloudStorageFullException> {
            OneDriveApi(client(HttpStatusCode.InsufficientStorage, "")).upload("t", "dexxicon-backup-1-x.json", ByteArray(3))
        }
        assertFailsWith<CloudAuthException> {
            CloudOAuthApi(client(HttpStatusCode.BadRequest, """{"error":"invalid_grant"}""")).refresh("https://t", "c", "r")
        }
    }
}
