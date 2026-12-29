package com.riffle.core.domain

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Mirrors app/src/test HeadlessCfiTranslatorSpineTest, which drives the Android EbookCfiTranslatorImpl.
class HeadlessCfiTranslatorSpineTest {

    private val epubPaths = mutableListOf<String>()

    @AfterTest
    fun cleanup() {
        epubPaths.forEach { platform.posix.remove(it) }
    }

    private fun buildTestEpub(spineItemrefs: String): String {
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
        val entries = listOf(
            "META-INF/container.xml" to
                """<?xml version="1.0"?><container><rootfiles><rootfile full-path="OEBPS/content.opf"/></rootfiles></container>""",
            "OEBPS/content.opf" to opfXml,
            "OEBPS/cover.xhtml" to "<html><body><p>Cover</p></body></html>",
            "OEBPS/chapter1.xhtml" to "<html><body><p>Hello world</p><p>Second paragraph</p></body></html>",
            "OEBPS/chapter2.xhtml" to "<html><body><p id=\"c2\">Chapter two content here</p></body></html>",
        ).map { (name, text) -> name to text.encodeToByteArray() }
        val path = NSTemporaryDirectory() + "cfi_spine_test_" + NSUUID().UUIDString() + ".epub"
        writeFile(path, buildStoredZip(entries))
        epubPaths += path
        return path
    }

    @Test
    fun linearNoCoverTakesTheFirstSpineStep() = runTest {
        val translator = IosEbookCfiTranslator(
            buildTestEpub("""<itemref idref="cover" linear="no"/><itemref idref="ch1"/><itemref idref="ch2"/>"""),
        )
        val json = translator.cfiToLocatorJson("epubcfi(/6/4!/4/2/1:0)")
        assertNotNull(json)
        assertTrue(json.contains("\"OEBPS/chapter1.xhtml\""), "expected chapter1 href in $json")
        val cfi = translator.locatorJsonToCfi("""{"href":"OEBPS/chapter2.xhtml","locations":{"progression":0.0}}""")
        assertNotNull(cfi)
        assertTrue(cfi.startsWith("epubcfi(/6/6!"), "expected step 6 for chapter2 in $cfi")
    }

    @Test
    fun concurrentFirstCallsEachResolveTheirOwnChapter() = runTest {
        val translator = IosEbookCfiTranslator(
            buildTestEpub("""<itemref idref="cover" linear="no"/><itemref idref="ch1"/><itemref idref="ch2"/>"""),
        )
        val cfis = List(200) { if (it % 2 == 0) "epubcfi(/6/4!/4/2/1:0)" else "epubcfi(/6/6!/4/2[c2]/1:0)" }

        val jsons = withContext(Dispatchers.Default) {
            cfis.map { cfi -> async { translator.cfiToLocatorJson(cfi) } }.awaitAll()
        }

        jsons.forEachIndexed { i, json ->
            val expected = if (i % 2 == 0) "\"OEBPS/chapter1.xhtml\"" else "\"OEBPS/chapter2.xhtml\""
            assertEquals(true, json?.contains(expected), "call $i: $json")
        }
    }

    @Test
    fun itemrefMissingFromTheManifestKeepsItsSpineStep() = runTest {
        val translator = IosEbookCfiTranslator(
            buildTestEpub("""<itemref idref="ch1"/><itemref idref="ghost"/><itemref idref="ch2"/>"""),
        )
        val json = translator.cfiToLocatorJson("epubcfi(/6/6!/4/2[c2]/1:0)")
        assertNotNull(json)
        assertTrue(json.contains("\"OEBPS/chapter2.xhtml\""), "expected chapter2 href in $json")
        assertNull(translator.cfiToLocatorJson("epubcfi(/6/4!/4/2/1:0)"))
        val cfi = translator.locatorJsonToCfi("""{"href":"OEBPS/chapter2.xhtml","locations":{"progression":0.0}}""")
        assertNotNull(cfi)
        assertTrue(cfi.startsWith("epubcfi(/6/6!"), "expected step 6 for chapter2 in $cfi")
    }
}
