package com.riffle.core.domain

/** [EpubCfiOps] backed by [CfiChapterDocument]: standard CFI paths, legacy Riffle paths still read. */
object KsoupEpubCfiOps : EpubCfiOps {
    override fun extractDocPath(cfi: String): String? = ksoupExtractCfiDocPath(cfi)

    override fun docPathToProgression(docPath: String, html: String): Double? =
        CfiChapterDocument(html).progressionAt(docPath)

    override fun progressionToDocPath(progression: Double, html: String): String? =
        CfiChapterDocument(html).docPathAtProgression(progression)
}
