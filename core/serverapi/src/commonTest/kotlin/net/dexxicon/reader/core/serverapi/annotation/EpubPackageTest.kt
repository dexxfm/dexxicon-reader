package net.dexxicon.reader.core.serverapi.annotation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EpubPackageTest {
    private val container = """<container><rootfiles><rootfile full-path="OPS/package.opf"/></rootfiles></container>"""
    private val pkg = """
        <package>
          <metadata/><manifest>
            <item id="cover" href="cover.xhtml"/>
            <item id="chapter" href="text/chapter.xhtml"/>
          </manifest>
          <spine><itemref idref="cover" linear="no"/><itemref idref="chapter"/></spine>
        </package>
    """.trimIndent()

    @Test
    fun usesActualSpineIncludingNonLinearItems() {
        assertEquals("OPS/package.opf", EpubPackage.rootFilePath(container))
        assertEquals(4, EpubPackage.spineStep(pkg, "OPS/package.opf", "OPS/text/chapter.xhtml"))
        assertEquals(4, EpubPackage.spineStep(pkg.replace("<metadata/>", "<extra/><metadata/>"), "OPS/package.opf", "OPS/text/chapter.xhtml"))
        assertEquals("OPS/text/chapter.xhtml", EpubPackage.spineHref(pkg, "OPS/package.opf", 4))
    }

    @Test
    fun rejectsAmbiguousOrUnmappableSpines() {
        assertNull(EpubPackage.rootFilePath(""))
        assertNull(EpubPackage.rootFilePath("<container>"))
        assertNull(EpubPackage.spineStep("", "OPS/package.opf", "OPS/text/chapter.xhtml"))
        assertNull(EpubPackage.spineStep(pkg.replace("</spine>", """<itemref idref="chapter"/></spine>"""), "OPS/package.opf", "OPS/text/chapter.xhtml"))
        assertNull(EpubPackage.spineStep(pkg.replace("idref=\"cover\"", "idref=\"missing\""), "OPS/package.opf", "OPS/text/chapter.xhtml"))
        assertNull(EpubPackage.spineHref(pkg, "OPS/package.opf", 3))
        assertNull(EpubPackage.spineHref(pkg.replace("</spine>", """<itemref idref="chapter"/></spine>"""), "OPS/package.opf", 4))
    }
}
