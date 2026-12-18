package net.dexxicon.reader.shared.servers

import net.dexxicon.reader.core.model.AuthMode
import kotlin.test.Test
import kotlin.test.assertEquals

class ServerEditLabelTest {
    @Test
    fun `every server can be edited with OPDS and Komga included`() {
        // Issue #540: HTTP Basic servers (OPDS catalogs, Komga) had no Edit item.
        assertEquals("Edit", serverEditLabel(AuthMode.BASIC))
        assertEquals("Edit", serverEditLabel(AuthMode.NATIVE))
        assertEquals("Edit", serverEditLabel(AuthMode.DIGEST))
    }

    @Test
    fun `an SSO server signs in again`() {
        assertEquals("Sign in again", serverEditLabel(AuthMode.OIDC))
    }
}
