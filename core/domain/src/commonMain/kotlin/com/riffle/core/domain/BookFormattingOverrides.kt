package com.riffle.core.domain

data class BookFormattingOverrides(
    val fontSize: Float? = null,
    val theme: ReaderTheme? = null,
    val fontFamily: ReaderFontFamily? = null,
    val lineSpacing: Float? = null,
    val margins: Float? = null,
    val orientation: ReaderOrientation? = null,
    val showChapterMap: Boolean? = null,
    val coloredChapterMap: Boolean? = null,
    val showReadingProgressLabels: Boolean? = null,
    val showCurrentChapterLabel: Boolean? = null,
    val showReadingTimeEstimate: Boolean? = null,
    val doublePageSpread: Boolean? = null,
    val paginatedColumnCount: Int? = null,
    val forcePaginatedInLandscape: Boolean? = null,
    val justifyText: Boolean? = null,
    val autoScrollWpm: Int? = null,
    val cadenceWpm: Int? = null,
) {
    val isEmpty: Boolean
        get() = fontSize == null &&
            theme == null &&
            fontFamily == null &&
            lineSpacing == null &&
            margins == null &&
            orientation == null &&
            showChapterMap == null &&
            coloredChapterMap == null &&
            showReadingProgressLabels == null &&
            showCurrentChapterLabel == null &&
            showReadingTimeEstimate == null &&
            doublePageSpread == null &&
            paginatedColumnCount == null &&
            forcePaginatedInLandscape == null &&
            justifyText == null &&
            autoScrollWpm == null &&
            cadenceWpm == null

    fun applyTo(global: FormattingPreferences): FormattingPreferences = FormattingPreferences(
        fontSize = fontSize ?: global.fontSize,
        theme = theme ?: global.theme,
        fontFamily = fontFamily ?: global.fontFamily,
        lineSpacing = lineSpacing ?: global.lineSpacing,
        margins = margins ?: global.margins,
        orientation = orientation ?: global.orientation,
        showChapterMap = showChapterMap ?: global.showChapterMap,
        coloredChapterMap = coloredChapterMap ?: global.coloredChapterMap,
        showReadingProgressLabels = showReadingProgressLabels ?: global.showReadingProgressLabels,
        showCurrentChapterLabel = showCurrentChapterLabel ?: global.showCurrentChapterLabel,
        showReadingTimeEstimate = showReadingTimeEstimate ?: global.showReadingTimeEstimate,
        doublePageSpread = doublePageSpread ?: global.doublePageSpread,
        paginatedColumnCount = paginatedColumnCount ?: global.paginatedColumnCount,
        forcePaginatedInLandscape = forcePaginatedInLandscape ?: global.forcePaginatedInLandscape,
        justifyText = justifyText ?: global.justifyText,
        // themeSchedule is intentionally global-only (no per-book override). Threading
        // global through keeps the in-reader Auto resolution honouring the user's
        // configured day/night times instead of silently falling back to defaults.
        themeSchedule = global.themeSchedule,
        autoReaderThemeMode = global.autoReaderThemeMode,
        appThemeReaderThemes = global.appThemeReaderThemes,
        autoScrollWpm = autoScrollWpm ?: global.autoScrollWpm,
        showAutoScroll = global.showAutoScroll,
        cadenceWpm = cadenceWpm ?: global.cadenceWpm,
        showCadence = global.showCadence,
        cadenceHighlightColor = global.cadenceHighlightColor,
        // Device capability — global only, no per-book override.
        cadencePlatformSupported = global.cadencePlatformSupported,
    )

    // Treat each field the user just changed (new != previously-effective) as an explicit book
    // override. Untouched fields keep their existing override state (often null = follow global).
    fun withChanges(
        previous: FormattingPreferences,
        new: FormattingPreferences,
    ): BookFormattingOverrides = copy(
        fontSize = if (new.fontSize != previous.fontSize) new.fontSize else fontSize,
        theme = if (new.theme != previous.theme) new.theme else theme,
        fontFamily = if (new.fontFamily != previous.fontFamily) new.fontFamily else fontFamily,
        lineSpacing = if (new.lineSpacing != previous.lineSpacing) new.lineSpacing else lineSpacing,
        margins = if (new.margins != previous.margins) new.margins else margins,
        orientation = if (new.orientation != previous.orientation) new.orientation else orientation,
        showChapterMap = if (new.showChapterMap != previous.showChapterMap) new.showChapterMap else showChapterMap,
        coloredChapterMap = if (new.coloredChapterMap != previous.coloredChapterMap) new.coloredChapterMap else coloredChapterMap,
        showReadingProgressLabels = if (new.showReadingProgressLabels != previous.showReadingProgressLabels) new.showReadingProgressLabels else showReadingProgressLabels,
        showCurrentChapterLabel = if (new.showCurrentChapterLabel != previous.showCurrentChapterLabel) new.showCurrentChapterLabel else showCurrentChapterLabel,
        showReadingTimeEstimate = if (new.showReadingTimeEstimate != previous.showReadingTimeEstimate) new.showReadingTimeEstimate else showReadingTimeEstimate,
        doublePageSpread = if (new.doublePageSpread != previous.doublePageSpread) new.doublePageSpread else doublePageSpread,
        paginatedColumnCount = if (new.paginatedColumnCount != previous.paginatedColumnCount) new.paginatedColumnCount else paginatedColumnCount,
        forcePaginatedInLandscape = if (new.forcePaginatedInLandscape != previous.forcePaginatedInLandscape) new.forcePaginatedInLandscape else forcePaginatedInLandscape,
        justifyText = if (new.justifyText != previous.justifyText) new.justifyText else justifyText,
        autoScrollWpm = if (new.autoScrollWpm != previous.autoScrollWpm) new.autoScrollWpm else autoScrollWpm,
        cadenceWpm = if (new.cadenceWpm != previous.cadenceWpm) new.cadenceWpm else cadenceWpm,
    )
}
