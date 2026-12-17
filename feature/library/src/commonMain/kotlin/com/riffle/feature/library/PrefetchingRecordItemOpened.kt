package com.riffle.feature.library

import com.riffle.core.domain.ApplicationScope
import com.riffle.core.domain.LibraryMutator
import com.riffle.core.domain.ReadingSessionRepository
import com.riffle.core.domain.usecase.RecordItemOpened

class PrefetchingRecordItemOpened(
    libraryMutator: LibraryMutator,
    readingSessionRepository: ReadingSessionRepository,
    private val prefetch: NextSeriesPrefetcher,
    private val applicationScope: ApplicationScope,
) : RecordItemOpened(libraryMutator, readingSessionRepository) {
    override suspend fun invoke(itemId: String) {
        super.invoke(itemId)
        applicationScope.launchSurvivable { runCatching { prefetch(itemId) } }
    }
}
