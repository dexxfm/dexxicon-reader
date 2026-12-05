package net.dexxicon.reader.core.serverapi.opds

import io.ktor.client.HttpClient
import io.ktor.client.plugins.RedirectResponseException
import io.ktor.client.plugins.ResponseException
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.http.contentType
import io.ktor.http.takeFrom

/**
 * issue #291 — fetches OPDS catalogs. Every request asks for OPDS 2.0 first
 * (`application/opds+json`) with OPDS 1.2 (Atom) as the fallback, then parses whichever the
 * server actually sent. Many servers ignore `Accept` and only ever send one, so the choice is
 * made from the response (its content type, else its first character) rather than trusted to
 * negotiation.
 *
 * Credentials come from [client]'s auth plugin for a saved server (HTTP Basic, matched by
 * host); [authorization] overrides that for a catalog that isn't saved yet (Add server's test).
 */
class OpdsClient(private val client: HttpClient) {

    suspend fun feed(url: String, authorization: String? = null): OpdsFeed =
        parseFeed(fetch(url, authorization))

    private fun parseFeed(fetched: Fetched): OpdsFeed {
        val (body, contentType, finalUrl) = fetched
        return when (kindOf(body, contentType)) {
            Kind.JSON -> Opds2Parser.parseFeed(body, finalUrl)
            Kind.XML -> Opds1Parser.parseFeed(body, finalUrl)
            Kind.OTHER -> throw OpdsFormatException("That address didn't return an OPDS catalog")
        }
    }

    /**
     * Issue #548 — Add server's test: the feed at [url], or, when [url] is just a site (no path)
     * and isn't a feed itself, the catalog found there: first the page's OPDS auto-discovery
     * link, then the paths catalogs commonly live at ([COMMON_PATHS]). A sign-in refusal or an
     * unreachable site is reported as it is rather than hidden behind more guesses.
     */
    suspend fun discover(url: String, authorization: String? = null): OpdsFeed {
        val siteOnly = Url(url).encodedPath.trim('/').isEmpty()
        val page = try {
            fetch(url, authorization)
        } catch (e: ResponseException) {
            if (!siteOnly || e.response.status.value in SIGN_IN_REFUSED) throw e
            null
        }
        if (page != null) {
            try {
                return parseFeed(page)
            } catch (e: OpdsFormatException) {
                if (!siteOnly) throw e
            }
            discoveryLink(page.body, page.finalUrl)?.let { link ->
                tryFeed(link, authorization)?.let { return it }
            }
        }
        for (path in COMMON_PATHS) {
            val candidate = URLBuilder(url).takeFrom(path).buildString()
            tryFeed(candidate, authorization)?.let { return it }
        }
        throw OpdsFormatException("That address didn't return an OPDS catalog")
    }

    /** A web page's OPDS auto-discovery link, resolved against [pageUrl]. */
    private fun discoveryLink(html: String, pageUrl: String): String? =
        LINK_TAG.findAll(html).firstNotNullOfOrNull { tag ->
            val type = TYPE.find(tag.value)?.groupValues?.get(1)?.lowercase().orEmpty()
            val opds = "opds-catalog" in type || "application/opds+json" in type
            HREF.find(tag.value)?.groupValues?.get(1)?.takeIf { opds }
        }?.let { href -> URLBuilder(pageUrl).takeFrom(href.replace("&amp;", "&")).buildString() }

    /** The feed at [url], or null when there's none there; a sign-in refusal still throws. */
    private suspend fun tryFeed(url: String, authorization: String?): OpdsFeed? = try {
        feed(url, authorization)
    } catch (e: ResponseException) {
        if (e.response.status.value in SIGN_IN_REFUSED) throw e
        null
    } catch (e: OpdsFormatException) {
        null
    }

    /**
     * A publication's full entry, from its [OpdsPublication.detailUrl]: an OPDS 2 publication
     * document, or an OPDS 1 feed/entry whose first publication is the one (Gutenberg's
     * `/ebooks/<n>.opds`).
     */
    suspend fun publication(url: String): OpdsPublication? {
        val (body, contentType, finalUrl) = fetch(url, null)
        return when (kindOf(body, contentType)) {
            Kind.JSON -> {
                // Some catalogs answer a detail link with a one-publication feed instead.
                Opds2Parser.parsePublication(body, finalUrl)
                    ?: runCatching { Opds2Parser.parseFeed(body, finalUrl).publications.firstOrNull() }.getOrNull()
            }
            Kind.XML -> {
                val wrapped = if (body.contains("<feed")) body else wrapEntry(body)
                mergeEditions(Opds1Parser.parseFeed(wrapped, finalUrl).publications)
            }
            Kind.OTHER -> null
        }
    }

    /**
     * A search URL for [query]: OPDS 2 templates expand directly; an OpenSearch description
     * (OPDS 1) is fetched for its template first.
     *
     * Issue #558 — Gutenberg still links an OpenSearch description it no longer serves (404).
     * When a description can't be loaded or has no template, a catalog whose search address is
     * known gets that instead; any other throws [OpdsSearchUnavailableException]. A network
     * failure is left to surface as one.
     */
    suspend fun searchUrl(search: OpdsSearch, query: String): String = when (search) {
        is OpdsSearch.Template -> search.expand(query)
        is OpdsSearch.Description -> {
            val template = try {
                val (body, _, finalUrl) = fetch(search.url, null)
                Opds1Parser.parseOpenSearchTemplate(body, finalUrl)
            } catch (e: ResponseException) {
                null
            } catch (e: OpdsFormatException) {
                null
            }
            (template ?: knownSearchTemplate(search.url))?.let { OpdsSearch.Template(it).expand(query) }
                ?: throw OpdsSearchUnavailableException()
        }
    }

    private data class Fetched(val body: String, val contentType: String?, val finalUrl: String)

    /**
     * Issue #541 — a catalog's links are relative to where its feed actually came from, so a
     * redirect (unglue.it sends `/api/opds` to `/api/opds/`) must move the base too: against
     * the typed address, `all/` resolved to `/api/all/` (404) instead of `/api/opds/all/`.
     * The client normally follows the redirect itself; one it hands back unfollowed is
     * followed here, so a 3xx never ends up shown as an error.
     */
    private suspend fun fetch(url: String, authorization: String?, hops: Int = 0): Fetched {
        val response = try {
            client.get(url) {
                header(HttpHeaders.Accept, ACCEPT)
                authorization?.let { header(HttpHeaders.Authorization, it) }
            }
        } catch (e: RedirectResponseException) {
            val location = e.response.headers[HttpHeaders.Location]
            if (location.isNullOrBlank() || hops >= MAX_REDIRECTS) throw e
            val next = URLBuilder(url).takeFrom(location).buildString()
            // Credentials only go along to the same host, as the client itself does.
            val sameHost = Url(next).host.equals(Url(url).host, ignoreCase = true)
            return fetch(next, authorization.takeIf { sameHost }, hops + 1)
        }
        return Fetched(response.bodyAsText(), response.contentType()?.toString(), response.call.request.url.toString())
    }

    private enum class Kind { JSON, XML, OTHER }

    private fun kindOf(body: String, contentType: String?): Kind {
        val type = contentType.orEmpty().lowercase()
        val first = body.firstOrNull { !it.isWhitespace() && it != '﻿' }
        return when {
            "json" in type || first == '{' -> Kind.JSON
            ("atom" in type || "xml" in type) && "html" !in type -> Kind.XML
            first == '<' && !body.trimStart().startsWith("<!DOCTYPE html", ignoreCase = true) &&
                !body.trimStart().startsWith("<html", ignoreCase = true) -> Kind.XML
            else -> Kind.OTHER
        }
    }

    /**
     * A book's own OPDS 1 feed can list it more than once, one entry per edition (Gutenberg:
     * with and without images). The richest entry wins, with the other editions' downloads
     * added after its own, so every file stays on offer.
     */
    private fun mergeEditions(entries: List<OpdsPublication>): OpdsPublication? {
        val main = entries.maxByOrNull { it.acquisitions.size } ?: return null
        val editions = entries.filter { it.title == main.title && it !== main }
        return main.copy(acquisitions = (main.acquisitions + editions.flatMap { it.acquisitions }).distinctBy { it.href })
    }

    private fun wrapEntry(entryXml: String): String =
        "<feed xmlns=\"http://www.w3.org/2005/Atom\"><title>entry</title>" +
            entryXml.substringAfter("?>") + "</feed>"

    internal companion object {
        /** Issue #558 — search addresses for catalogs whose own description is broken. */
        fun knownSearchTemplate(descriptionUrl: String): String? {
            val host = runCatching { Url(descriptionUrl).host.lowercase() }.getOrNull() ?: return null
            return when (host.removePrefix("www.")) {
                "gutenberg.org" -> "https://www.gutenberg.org/ebooks/search.opds/?query={searchTerms}"
                else -> null
            }
        }

        val SIGN_IN_REFUSED = setOf(401, 403)

        /**
         * Issue #548 — where catalogs usually live, most common first: Calibre-Web, calibre's
         * content server and COPS (`/opds`); unglue.it (`/api/opds/`); Komga and Stump
         * (`/opds/v1.2/catalog`); BookLore-style servers (`/api/v1/opds`); COPS's own feed
         * (`/feed.php`); Ubooquity (`/opds-books/`); Standard Ebooks (`/feeds/opds`); Feedbooks-
         * style catalogs (`/catalog.atom`).
         */
        val COMMON_PATHS = listOf(
            "/opds", "/api/opds/", "/opds/v1.2/catalog", "/api/v1/opds", "/feed.php",
            "/opds-books/", "/feeds/opds", "/catalog.atom",
        )

        /** `<link … type="…opds-catalog…" href="…">` or an OPDS 2 `application/opds+json` link. */
        val LINK_TAG = Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE)
        val HREF = Regex("\\bhref\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
        val TYPE = Regex("\\btype\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)

        const val MAX_REDIRECTS = 5
        const val ACCEPT = "application/opds+json, application/atom+xml;profile=opds-catalog;q=0.9, " +
            "application/atom+xml;q=0.8, application/json;q=0.5, */*;q=0.1"
    }
}
