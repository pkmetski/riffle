package com.riffle.app.feature.reader

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ContinuousPaceRelayoutGuardTest {

    @Test
    fun `pace-only preference changes return before continuous re-slicing and re-injection`() {
        val source = resolveSource("ContinuousWindowController.kt").readText()
        assertTrue(
            "updatePreferences must return early for pace-only changes, before buildLiveUpdateJs re-injects every chapter",
            Regex("""isPaceOnlyChangeFrom\(formattingPrefs\)\)\s*\{[\s\S]{0,120}?return\s*\}[\s\S]*?buildLiveUpdateJs""")
                .containsMatchIn(source),
        )
    }

    @Test
    fun `reflow reapply key ignores pace so a speed nudge does not re-apply decorations`() {
        val source = resolveSource("EpubReaderScreen.kt").readText()
        assertTrue(
            "rememberReflowReapplyGeneration must be keyed on formattingPrefs.withoutPaceSettings()",
            Regex("""rememberReflowReapplyGeneration\(\s*formattingPrefs\.withoutPaceSettings\(\)""").containsMatchIn(source),
        )
    }

    @Test
    fun `cadence volume-key flag follows the speed-adjustable predicate, not Running alone`() {
        val source = resolveSource("EpubReaderViewModel.kt").readText()
        assertTrue(
            "the ViewModel must publish isSpeedAdjustable to the holder so Paused matches the pill",
            source.contains("isCadenceSpeedAdjustable = it.isSpeedAdjustable"),
        )
    }

    private fun resolveSource(name: String): File {
        val relative = "src/main/kotlin/com/riffle/app/feature/reader/$name"
        val candidates = listOf(File(relative), File("app/$relative"))
        return candidates.firstOrNull { it.exists() } ?: error(
            "$name not found. Tried: ${candidates.map { it.absolutePath }}",
        )
    }
}
