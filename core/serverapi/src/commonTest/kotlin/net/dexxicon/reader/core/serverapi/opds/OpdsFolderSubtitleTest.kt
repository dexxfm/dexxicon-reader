package net.dexxicon.reader.core.serverapi.opds

import kotlin.test.Test
import kotlin.test.assertEquals

/** issue #543 — the line under a folder's title. */
class OpdsFolderSubtitleTest {

    private fun opds1(entry: String) = Opds1Parser.parseFeed(
        """<?xml version="1.0"?><feed xmlns="http://www.w3.org/2005/Atom" xmlns:thr="http://purl.org/syndication/thread/1.0">
           <title>Root</title>$entry</feed>""",
        "https://c.example/opds",
    ).navigation.single()

    @Test
    fun anOpds1EntrysShortContentIsItsSubtitle() {
        val link = opds1(
            """<entry><title>Authors</title><id>a</id><content type="text">214 authors</content>
               <link rel="subsection" type="application/atom+xml" href="/opds/author"/></entry>""",
        )
        assertEquals("214 authors", link.subtitle)
    }

    @Test
    fun aThreadCountStandsInWhenThereIsNoContent() {
        val link = opds1(
            """<entry><title>New</title><id>n</id>
               <link rel="subsection" type="application/atom+xml" href="/opds/new" thr:count="12"/></entry>""",
        )
        assertEquals("12 items", link.subtitle)
    }

    @Test
    fun contentThatOnlyRepeatsTheTitleOrRunsLongIsLeftOut() {
        val repeat = opds1(
            """<entry><title>Series</title><id>s</id><content type="text">series</content>
               <link rel="subsection" type="application/atom+xml" href="/opds/series"/></entry>""",
        )
        assertEquals(null, repeat.subtitle)
        val long = opds1(
            """<entry><title>Hot</title><id>h</id><content type="text">${"Popular books ".repeat(10)}</content>
               <link rel="subsection" type="application/atom+xml" href="/opds/hot"/></entry>""",
        )
        assertEquals(null, long.subtitle)
    }

    @Test
    fun gutenbergsSocialLinksAreNotFolders() {
        val feed = Opds1Parser.parseFeed(
            """<?xml version="1.0"?><feed xmlns="http://www.w3.org/2005/Atom"><title>Latest</title>
               <entry><title>Follow new books on Mastodon</title><id>m</id>
                 <link rel="subsection" type="application/atom+xml;profile=opds-catalog" href="https://mastodon.social/@gutenberg_new"/></entry>
               <entry><title>Popular</title><id>p</id>
                 <link rel="subsection" type="application/atom+xml;profile=opds-catalog" href="/ebooks/search.opds/?sort_order=downloads"/></entry></feed>""",
            "https://www.gutenberg.org/ebooks/search.opds/?sort_order=release_date",
        )
        assertEquals(listOf("Popular"), feed.navigation.map { it.title })
    }

    @Test
    fun anOpds2NavigationLinksItemCountIsItsSubtitle() {
        val feed = Opds2Parser.parseFeed(
            """{"metadata":{"title":"Root"},"links":[],"navigation":[
                {"href":"/subjects","title":"Subjects","type":"application/opds+json","properties":{"numberOfItems":1}},
                {"href":"/new","title":"New","type":"application/opds+json"}]}""",
            "https://c.example/opds",
        )
        assertEquals(listOf("1 item", null), feed.navigation.map { it.subtitle })
    }
}
