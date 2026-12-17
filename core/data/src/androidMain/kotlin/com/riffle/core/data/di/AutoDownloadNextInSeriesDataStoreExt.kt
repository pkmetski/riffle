package com.riffle.core.data.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore

val Context.autoDownloadNextInSeriesDataStore: DataStore<Preferences>
    by preferencesDataStore(name = "auto_download_next_in_series_preferences")
