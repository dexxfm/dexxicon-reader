package net.dexxicon.reader.shared.catalog

import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.data.catalog.WebDavCatalogSource
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** issue #642 — "Pull down to try again" shows under a book page's error unless retrying can't help. */
class RetryHintTest {

    @Test
    fun aFolderOfSeparateBooksOffersNoRetry() {
        assertFalse(retryHelps(DexxiconError.NotFound(WebDavCatalogSource.SEPARATE_BOOKS)))
    }

    @Test
    fun otherErrorsKeepTheHint() {
        assertTrue(retryHelps(DexxiconError.NotFound("This book is no longer on the server")))
        assertTrue(retryHelps(DexxiconError.Network("Couldn't read the length of 01.mp3. Try again in a moment.")))
    }
}
