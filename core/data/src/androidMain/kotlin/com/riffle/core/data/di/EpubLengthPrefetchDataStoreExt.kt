package com.riffle.core.data.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore

val Context.epubLengthPrefetchDataStore: DataStore<Preferences>
    by preferencesDataStore(name = "epub_length_prefetch_preferences")
