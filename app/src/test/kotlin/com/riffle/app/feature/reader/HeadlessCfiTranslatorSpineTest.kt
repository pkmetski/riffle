package com.riffle.app.feature.reader

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

// Mirrors core/domain iosTest HeadlessCfiTranslatorSpineTest, which drives IosEbookCfiTranslator.
class HeadlessCfiTranslatorSpineTest {

    private val epubFiles = mutableListOf<File>()

    @After
    fun cleanup() {
        epubFiles.forEach { it.delete() }
    }

    private fun buildTestEpub(spineItemrefs: String): File {
        val opfXml = """
            <?xml version="1.0"?>
            <package>
              <manifest>
                <item id="cover" href="cover.xhtml"/>
                <item id="ch1" href="chapter1.xhtml"/>
                <item id="ch2" href="chapter2.xhtml"/>
              </manifest>
              <spine>$spineItemrefs</spine>
            </package>
        """.trimIndent()
        val entries = linkedMapOf(
            "META-INF/container.xml" to
                """<?xml version="1.0"?><container><rootfiles><rootfile full-path="OEBPS/content.opf"/></rootfiles></container>""",
            "OEBPS/content.opf" to opfXml,
            "OEBPS/cover.xhtml" to "<html><body><p>Cover</p></body></html>",
            "OEBPS/chapter1.xhtml" to "<html><body><p>Hello world</p><p>Second paragraph</p></body></html>",
            "OEBPS/chapter2.xhtml" to "<html><body><p id=\"c2\">Chapter two content here</p></body></html>",
        )
        val file = File.createTempFile("cfi_test_", ".epub").also(epubFiles::add)
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (name, text) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.encodeToByteArray())
                zip.closeEntry()
            }
        }
        return file
    }

    private fun hrefOf(locatorJson: String?): String? = locatorJson?.let { JSONObject(it).getString("href") }

    @Test
    fun linearNoCoverTakesTheFirstSpineStep() = runTest {
        val translator = EbookCfiTranslatorImpl(
            buildTestEpub("""<itemref idref="cover" linear="no"/><itemref idref="ch1"/><itemref idref="ch2"/>"""),
        )
        assertEquals("OEBPS/chapter1.xhtml", hrefOf(translator.cfiToLocatorJson("epubcfi(/6/4!/4/2/1:0)")))
        val cfi = translator.locatorJsonToCfi("""{"href":"OEBPS/chapter2.xhtml","locations":{"progression":0.0}}""")
        assertNotNull(cfi)
        assertTrue("expected step 6 for chapter2 in $cfi", cfi!!.startsWith("epubcfi(/6/6!"))
    }

    @Test
    fun concurrentFirstCallsEachResolveTheirOwnChapter() = runTest {
        val translator = EbookCfiTranslatorImpl(
            buildTestEpub("""<itemref idref="cover" linear="no"/><itemref idref="ch1"/><itemref idref="ch2"/>"""),
        )
        val cfis = List(200) { if (it % 2 == 0) "epubcfi(/6/4!/4/2/1:0)" else "epubcfi(/6/6!/4/2[c2]/1:0)" }

        val hrefs = withContext(Dispatchers.Default) {
            cfis.map { cfi -> async { hrefOf(translator.cfiToLocatorJson(cfi)) } }.awaitAll()
        }

        hrefs.forEachIndexed { i, href ->
            assertEquals("call $i", if (i % 2 == 0) "OEBPS/chapter1.xhtml" else "OEBPS/chapter2.xhtml", href)
        }
    }

    @Test
    fun itemrefMissingFromTheManifestKeepsItsSpineStep() = runTest {
        val translator = EbookCfiTranslatorImpl(
            buildTestEpub("""<itemref idref="ch1"/><itemref idref="ghost"/><itemref idref="ch2"/>"""),
        )
        assertEquals("OEBPS/chapter2.xhtml", hrefOf(translator.cfiToLocatorJson("epubcfi(/6/6!/4/2[c2]/1:0)")))
        assertNull(translator.cfiToLocatorJson("epubcfi(/6/4!/4/2/1:0)"))
        val cfi = translator.locatorJsonToCfi("""{"href":"OEBPS/chapter2.xhtml","locations":{"progression":0.0}}""")
        assertNotNull(cfi)
        assertTrue("expected step 6 for chapter2 in $cfi", cfi!!.startsWith("epubcfi(/6/6!"))
    }
}
