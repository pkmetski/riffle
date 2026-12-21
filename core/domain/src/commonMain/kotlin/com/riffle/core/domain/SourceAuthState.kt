package com.riffle.core.domain

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * Tracks which sources have had their stored token rejected (HTTP 401) and so need the user to sign
 * in again. The refresh path marks a source when a catalog call returns an auth failure and clears
 * it on the next successful refresh (which a re-login triggers); the library UI observes this to show
 * a "session expired — sign in again" banner. ABS 3 invalidated legacy per-user tokens, so a token
 * minted under ABS 2 now 401s on every call — without this the failure reads as a spurious "offline".
 */
class SourceAuthState {
    private val _sourcesNeedingReauth = MutableStateFlow<Set<String>>(emptySet())
    val sourcesNeedingReauth: StateFlow<Set<String>> = _sourcesNeedingReauth

    fun markNeedsReauth(sourceId: String) = _sourcesNeedingReauth.update { it + sourceId }

    fun clearNeedsReauth(sourceId: String) = _sourcesNeedingReauth.update { it - sourceId }

    fun needsReauth(sourceId: String): Boolean = sourceId in _sourcesNeedingReauth.value
}
