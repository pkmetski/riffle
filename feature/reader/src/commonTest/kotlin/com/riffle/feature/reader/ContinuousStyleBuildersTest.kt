package com.riffle.feature.reader

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Pins the shared continuous-mode CSS/JS builders ([ContinuousStyleBuilders]) lifted out of the
 * Android `ContinuousStyleInjector` and the Swift `IosContinuousCssInjector` (epic #1506 / #1510).
 * Runs on both the JVM and `iosSimulatorArm64Test`, so these assertions execute the iOS code path.
 *
 * The Android counterpart (same builders consumed through `ContinuousStyleInjector`) is
 * `app/src/test/.../ContinuousStyleInjectorTest.kt`.
 */
class ContinuousStyleBuildersTest {

    private val androidStyle = ContinuousUserStyle(
        pageMarginsCss = "1.0",
        appearance = ContinuousAppearance.Night,
        textColorHex = "#AAAAAA",
        fontFamilyCss = "\"Literata\"",
        fontSizePercentCss = "150%",
        justify = true,
        lineHeightCss = "1.6",
    )

    private val minimalStyle = ContinuousUserStyle(
        pageMarginsCss = "1",
        appearance = ContinuousAppearance.None,
        textColorHex = null,
        fontFamilyCss = null,
        fontSizePercentCss = "100%",
        justify = false,
        lineHeightCss = null,
    )

    @Test
    fun userStyleAttrWithImportantEmitsEveryVariableInReadiumOrder() {
        val css = ContinuousStyleBuilders.buildUserStyleAttr(androidStyle, emitImportant = true)
        assertEquals(
            "--USER__view: readium-scroll-on !important; " +
                "--USER__pageMargins: 1.0 !important; " +
                "--USER__appearance: readium-night-on !important; " +
                "--USER__textColor: #AAAAAA !important; " +
                "--USER__fontOverride: readium-font-on !important; " +
                "--USER__fontFamily: \"Literata\" !important; " +
                "--USER__fontSize: 150% !important; " +
                "--USER__advancedSettings: readium-advanced-on !important; " +
                "--USER__textAlign: justify !important; " +
                "--USER__lineHeight: 1.6 !important;",
            css,
        )
    }

    @Test
    fun userStyleAttrWithoutImportantOmitsImportant() {
        val css = ContinuousStyleBuilders.buildUserStyleAttr(minimalStyle, emitImportant = false)
        assertEquals(
            "--USER__view: readium-scroll-on; " +
                "--USER__pageMargins: 1; " +
                "--USER__fontSize: 100%; " +
                "--USER__advancedSettings: readium-advanced-on;",
            css,
        )
        assertFalse(css.contains("!important"))
        assertFalse(css.contains("--USER__appearance"), "None appearance must omit the variable")
        assertFalse(css.contains("--USER__textColor"))
        assertFalse(css.contains("--USER__fontOverride"))
        assertFalse(css.contains("--USER__textAlign"))
        assertFalse(css.contains("--USER__lineHeight"))
    }

    @Test
    fun styleSetAttributeJsSetsTheWholeStyleAttribute() {
        val js = ContinuousStyleBuilders.buildStyleSetAttributeJs(androidStyle)
        assertContains(js, "document.documentElement.setAttribute('style'")
        assertContains(js, "--USER__appearance: readium-night-on !important;")
        assertFalse(js.contains("visibility"), "non-theme live update must not toggle visibility")
    }

    @Test
    fun styleInjectionJsTogglesVisibilityForThemeSwitch() {
        val js = ContinuousStyleBuilders.buildStyleInjectionJs(androidStyle)
        assertContains(js, "de.style.visibility = 'hidden';")
        assertContains(js, "requestAnimationFrame(restore);")
        assertContains(js, "setTimeout(restore, 100);")
    }

    @Test
    fun styleSetPropertiesJsSetsAndRemovesPerProperty() {
        val set = ContinuousStyleBuilders.buildStyleSetPropertiesJs(androidStyle)
        assertContains(set, "r.style.setProperty('--USER__view','readium-scroll-on','important');")
        assertContains(set, "r.style.setProperty('--USER__appearance','readium-night-on','important');")
        assertContains(set, "r.style.setProperty('--USER__textAlign','justify','important');")

        val cleared = ContinuousStyleBuilders.buildStyleSetPropertiesJs(minimalStyle)
        assertContains(cleared, "r.style.removeProperty('--USER__appearance');")
        assertContains(cleared, "r.style.removeProperty('--USER__textColor');")
        assertContains(cleared, "r.style.removeProperty('--USER__fontOverride');")
        assertContains(cleared, "r.style.removeProperty('--USER__fontFamily');")
        assertContains(cleared, "r.style.removeProperty('--USER__textAlign');")
        assertContains(cleared, "r.style.removeProperty('--USER__lineHeight');")
    }

    @Test
    fun bundledFontFacesUseTheGivenBase() {
        val faces = ContinuousStyleBuilders.bundledFontFaces("riffle-epub://app-fonts")
        assertContains(faces, "src:url('riffle-epub://app-fonts/Literata-Regular.ttf') format('truetype');")
        assertContains(faces, "Merriweather-Regular.ttf")
        assertContains(faces, "OpenDyslexic-Regular.otf")
    }

    @Test
    fun domReadyScriptGatesOnSizedOnlyWhenAsked() {
        val gated = ContinuousStyleBuilders.domReadyScript(sized = true, gateOnSized = true)
        assertContains(gated, "var s=true;")
        assertContains(gated, "if(s&&window.RiffleChapter")

        val ungated = ContinuousStyleBuilders.domReadyScript(sized = true, gateOnSized = false)
        assertFalse(ungated.contains("var s="))
        assertContains(ungated, "if(window.RiffleChapter&&window.RiffleChapter.onDomReady)")
    }

    @Test
    fun sliceHideJsHidesOutOfRangeBlocksAndBandClipsWhenBanded() {
        val unbanded = ContinuousStyleBuilders.sliceHideJs(firstChildIndex = 2, lastChildIndex = 5)
        assertContains(unbanded, "(k<2||k>5)")
        assertFalse(unbanded.contains("n.style.overflow='hidden'"), "unbanded slice must not clip")

        val banded = ContinuousStyleBuilders.sliceHideJs(
            firstChildIndex = 0, lastChildIndex = 0, pixelTopPx = 300, bandHeightPx = 1200,
        )
        assertContains(banded, "n.style.height=(1200/dpr)+'px';n.style.overflow='hidden';")
        assertContains(banded, "tgt.style.marginTop=(-300/dpr)+'px';")
    }

    @Test
    fun stampAndShowAllRoundTripBlockAttributes() {
        val stamp = ContinuousStyleBuilders.stampFlatBlocksJs(listOf("0", "1/2", "3"))
        assertContains(stamp, "var paths=[\"0\",\"1/2\",\"3\"];")
        assertContains(stamp, "setAttribute('data-rfl-blk',k)")

        val showAll = ContinuousStyleBuilders.sliceShowAllJs()
        assertContains(showAll, "fb[i].style.display='';")
        assertTrue(showAll.contains("n.style.height='';"))
    }

    @Test
    fun measureBlockOffsetsUsesDevicePixelRatioAndCap() {
        val js = ContinuousStyleBuilders.measureBlockOffsetsJs(maxRenderableHeightPx = 16000)
        assertContains(js, "var dpr=window.devicePixelRatio||1;")
        assertContains(js, "var cap=16000/dpr;")
    }
}
