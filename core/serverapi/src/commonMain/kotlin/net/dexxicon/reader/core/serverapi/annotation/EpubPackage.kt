package net.dexxicon.reader.core.serverapi.annotation

import io.ktor.http.Url
import net.dexxicon.reader.core.serverapi.opds.OpdsFormatException
import net.dexxicon.reader.core.serverapi.opds.XmlTree
import net.dexxicon.reader.core.serverapi.opds.resolveUrl
import nl.adaptivity.xmlutil.XmlException

/**
 * Resolves a chapter against the EPUB package's actual spine, including non-linear entries.
 * A null result means the package cannot be mapped unambiguously to BookOrbit's CFI scheme.
 */
object EpubPackage {
    fun rootFilePath(containerXml: String): String? = try {
        XmlTree.parse(containerXml).child("rootfiles")?.child("rootfile")?.attr("full-path")
            ?.takeIf { it.isNotBlank() }
    } catch (error: XmlException) {
        null
    } catch (error: OpdsFormatException) {
        null
    }

    fun spineStep(packageXml: String, packagePath: String, chapterHref: String): Int? = try {
        resolveSpineStep(packageXml, packagePath, chapterHref)
    } catch (error: XmlException) {
        null
    } catch (error: OpdsFormatException) {
        null
    } catch (error: IllegalArgumentException) {
        null
    }

    fun spineHref(packageXml: String, packagePath: String, step: Int): String? = try {
        if (step < 2 || step % 2 != 0) null
        else spinePaths(packageXml, packagePath)?.let { paths ->
            paths.getOrNull(step / 2 - 1)?.takeIf { path -> paths.count { it == path } == 1 }?.removePrefix("/")
        }
    } catch (error: XmlException) {
        null
    } catch (error: OpdsFormatException) {
        null
    } catch (error: IllegalArgumentException) {
        null
    }

    private fun resolveSpineStep(packageXml: String, packagePath: String, chapterHref: String): Int? {
        val spinePaths = spinePaths(packageXml, packagePath) ?: return null
        val selected = normalizedPath("", chapterHref)
        val matches = spinePaths.mapIndexedNotNull { index, path -> index.takeIf { path == selected } }
        return matches.singleOrNull()?.let { (it + 1) * 2 }
    }

    private fun spinePaths(packageXml: String, packagePath: String): List<String>? {
        val root = XmlTree.parse(packageXml)
        val manifest = root.child("manifest") ?: return null
        val spine = root.child("spine") ?: return null
        if (spine.children.any { it.name != "itemref" }) return null

        val items = manifest.all("item")
        val paths = items.mapNotNull { item ->
            val id = item.attr("id") ?: return@mapNotNull null
            val href = item.attr("href") ?: return@mapNotNull null
            id to normalizedPath(packagePath, href)
        }
        if (paths.map { it.first }.distinct().size != paths.size) return null
        val byId = paths.toMap()
        return spine.children.map { item ->
            byId[item.attr("idref")] ?: return null
        }
    }

    private fun normalizedPath(basePath: String, href: String): String {
        val base = "https://epub.invalid/$basePath"
        val url = Url(resolveUrl(base, href))
        require(url.host == "epub.invalid") { "EPUB resource is outside the package" }
        return url.encodedPath
    }
}
