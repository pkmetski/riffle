package com.riffle.core.data

import com.riffle.core.database.LibraryItemEntity
import com.riffle.core.models.EbookFormat

/** True when this ABS item carries a readable ebook (epub/pdf/cbz), i.e. not an audio-only stub. */
internal fun LibraryItemEntity.hasReadableEbook(): Boolean =
    EbookFormat.from(ebookFormat) != EbookFormat.Unsupported
