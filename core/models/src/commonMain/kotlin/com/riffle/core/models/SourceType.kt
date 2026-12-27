package com.riffle.core.models

enum class SourceType(
    /**
     * True when this Source's catalogue is too large to Room-mirror — the library screen must
     * browse it remotely on demand rather than reading from `library_items`. `library_items` for
     * these Sources only holds the handful of rows the user has already opened (ADR 0051). UI
     * routing keys off this flag instead of enumerating the type set so a future unbounded Source
     * (OPDS, Gutenberg, …) inherits the remote-browse UX without touching MainScreen.
     */
    val isUnboundedCatalog: Boolean = false,
) {
    ABS,
    LOCAL_FILES,
    CHITANKA(isUnboundedCatalog = true),
    GUTENBERG(isUnboundedCatalog = true),
    KOMGA,
    KAVITA,
    RADIO_ES(isUnboundedCatalog = true),
    OREILLY(isUnboundedCatalog = true);

    /** True for Sources whose items originate on the web rather than from a configured library. */
    val isWebSource: Boolean
        get() = when (this) {
            CHITANKA, GUTENBERG, RADIO_ES, OREILLY -> true
            ABS, LOCAL_FILES, KOMGA, KAVITA -> false
        }
}
