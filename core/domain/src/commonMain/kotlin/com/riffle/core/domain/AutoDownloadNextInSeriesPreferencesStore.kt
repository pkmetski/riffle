package com.riffle.core.domain

import kotlinx.coroutines.flow.Flow

interface AutoDownloadNextInSeriesPreferencesStore {
    val enabled: Flow<Boolean>
    suspend fun setEnabled(value: Boolean)
}
