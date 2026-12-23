package com.riffle.feature.reader.session

import com.riffle.feature.reader.NavigatorPosition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ResumeRestorerTest {

    private fun pos(href: String, progression: Float = 0f): NavigatorPosition = NavigatorPosition(
        href = href,
        progression = progression,
        totalProgression = null,
        locatorJson = """{"href":"$href","locations":{"progression":$progression}}""",
    )

    private class Fixture {
        val refired = mutableListOf<NavigatorPosition>()
        val restorer = ResumeRestorer(refire = { refired.add(it) })
    }

    @Test
    fun `setReturnAnchor does not overwrite existing anchor`() {
        val f = Fixture()
        f.restorer.setReturnAnchor(pos("a.html", 0.5f))
        f.restorer.setReturnAnchor(pos("b.html", 0.3f))
        assertEquals("a.html", f.restorer.peekReturnAnchor()?.href, "first anchor wins")
    }

    @Test
    fun `forceSetReturnAnchor overwrites existing anchor`() {
        val f = Fixture()
        f.restorer.setReturnAnchor(pos("a.html", 0.5f))
        f.restorer.forceSetReturnAnchor(pos("b.html", 0.3f))
        assertEquals("b.html", f.restorer.peekReturnAnchor()?.href)
    }

    @Test
    fun `consumeReturnAnchor round-trips then clears`() {
        val f = Fixture()
        f.restorer.setReturnAnchor(pos("a.html", 0.5f))
        assertEquals("a.html", f.restorer.consumeReturnAnchor()?.href)
        assertNull(f.restorer.consumeReturnAnchor())
    }

    @Test
    fun `armReturnRestore refires immediately and sets budget`() {
        val f = Fixture()
        val origin = pos("a.html", 0.5f)
        f.restorer.armReturnRestore(origin)
        assertEquals("a.html", f.restorer.peekReturnAnchor()?.href, "armed anchor stored")
        assertEquals(1, f.refired.size, "armed refire emitted")
    }

    @Test
    fun `onPositionEmitted refires when spurious chapter-top clobbers origin`() {
        val f = Fixture()
        f.restorer.armReturnRestore(pos("a.html", 0.5f))
        f.refired.clear()
        f.restorer.onPositionEmitted(pos("a.html", 0f))
        assertEquals(1, f.refired.size, "spurious clobber triggers refire")
        assertEquals("a.html", f.refired.first().href)
    }

    @Test
    fun `onPositionEmitted stays armed when incoming is at origin`() {
        val f = Fixture()
        f.restorer.armReturnRestore(pos("a.html", 0.5f))
        f.refired.clear()
        // A near-origin emission means the restore took this round — don't disarm.
        f.restorer.onPositionEmitted(pos("a.html", 0.5f))
        assertEquals(0, f.refired.size, "no refire when at origin")
        assertEquals("a.html", f.restorer.peekReturnAnchor()?.href, "anchor still armed")
        // A later spurious clobber must still be re-fired.
        f.restorer.onPositionEmitted(pos("a.html", 0f))
        assertEquals(1, f.refired.size, "late clobber still re-fired")
    }

    @Test
    fun `onPositionEmitted disarms when user navigates to a different href`() {
        val f = Fixture()
        f.restorer.armReturnRestore(pos("a.html", 0.5f))
        f.refired.clear()
        f.restorer.onPositionEmitted(pos("b.html", 0f))
        assertEquals(0, f.refired.size, "no refire when href differs")
        assertNull(f.restorer.peekReturnAnchor(), "anchor cleared on navigation away")
    }

    @Test
    fun `onPositionEmitted disarms when progression moves past origin`() {
        val f = Fixture()
        f.restorer.armReturnRestore(pos("a.html", 0.5f))
        f.refired.clear()
        f.restorer.onPositionEmitted(pos("a.html", 0.7f))
        assertEquals(0, f.refired.size, "no refire when past origin")
        assertNull(f.restorer.peekReturnAnchor(), "anchor cleared")
    }

    @Test
    fun `budget bounds the number of refires`() {
        val f = Fixture()
        f.restorer.armReturnRestore(pos("a.html", 0.5f))
        f.refired.clear()
        // Budget starts at 5; ten spurious clobbers should refire at most 5 times.
        repeat(10) { f.restorer.onPositionEmitted(pos("a.html", 0f)) }
        assertTrue(f.refired.size <= 5, "bounded refires: got ${f.refired.size}")
    }

    @Test
    fun `onUserInteracted disarms retry — subsequent chapter-top does not refire`() {
        val f = Fixture()
        f.restorer.armReturnRestore(pos("a.html", 0.5f))
        f.refired.clear()
        // The user touched the screen — any subsequent emission is user input, not Readium reflow.
        f.restorer.onUserInteracted()
        f.restorer.onPositionEmitted(pos("a.html", 0f))
        assertEquals(0, f.refired.size, "no refire after user touch")
    }

    @Test
    fun `onUserInteracted disarms retry — backward user scroll not fought`() {
        val f = Fixture()
        f.restorer.armReturnRestore(pos("a.html", 0.5f))
        f.refired.clear()
        f.restorer.onUserInteracted()
        // Genuine backward scroll within the same chapter — must reach the user, not be re-fired.
        f.restorer.onPositionEmitted(pos("a.html", 0.2f))
        assertEquals(0, f.refired.size, "no refire on backward scroll after touch")
    }

    @Test
    fun `onUserInteracted clears pending anchor so setReturnAnchor can capture fresh position`() {
        val f = Fixture()
        f.restorer.armReturnRestore(pos("a.html", 0.5f))
        f.restorer.onUserInteracted()
        // Anchor must be cleared: setReturnAnchor is a no-overwrite operation, so a lingering
        // stale anchor would prevent the next onReaderClosed from recording the current position
        // and the following resume would snap the user back to where they were two sessions ago.
        assertNull(f.restorer.peekReturnAnchor(), "anchor cleared after user takes over")
        f.restorer.setReturnAnchor(pos("b.html", 0.3f))
        assertEquals(
            "b.html",
            f.restorer.peekReturnAnchor()?.href,
            "setReturnAnchor now writes fresh position",
        )
    }

    @Test
    fun `armReturnRestore re-arms after prior onUserInteracted`() {
        val f = Fixture()
        f.restorer.armReturnRestore(pos("a.html", 0.5f))
        f.restorer.onUserInteracted()
        f.refired.clear()
        // Next resume cycle: a fresh arm must re-enable the retry watcher.
        f.restorer.armReturnRestore(pos("a.html", 0.5f))
        f.refired.clear()
        f.restorer.onPositionEmitted(pos("a.html", 0f))
        assertEquals(1, f.refired.size, "re-armed after fresh armReturnRestore")
    }

    @Test
    fun `reset clears anchor and budget`() {
        val f = Fixture()
        f.restorer.armReturnRestore(pos("a.html", 0.5f))
        f.refired.clear()
        f.restorer.reset()
        f.restorer.onPositionEmitted(pos("a.html", 0f))
        assertEquals(0, f.refired.size, "no refire after reset")
        assertNull(f.restorer.peekReturnAnchor())
    }
}
