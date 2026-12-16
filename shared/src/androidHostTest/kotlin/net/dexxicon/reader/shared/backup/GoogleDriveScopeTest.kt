package net.dexxicon.reader.shared.backup

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.serverapi.backup.GoogleDriveOAuth
import org.junit.Test

/** issue #756 — Google Play services' grant without the Drive box ticked is "didn't allow access". */
class GoogleDriveScopeTest {
    @Test
    fun `the Drive scope has to be among those granted`() {
        assertThat(hasDriveScope(listOf(GoogleDriveOAuth.SCOPE_APPDATA, GoogleDriveOAuth.SCOPE_EMAIL))).isTrue()
        assertThat(hasDriveScope(listOf("https://www.googleapis.com/auth/userinfo.email", "openid"))).isFalse()
        // An empty or missing list says nothing either way: Drive's own answer decides then.
        assertThat(hasDriveScope(emptyList())).isTrue()
        assertThat(hasDriveScope(null)).isTrue()
    }
}
