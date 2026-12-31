package com.riffle.feature.shellui

import com.riffle.core.domain.UpdateDownloadState

fun updateDownloadBadgePercent(state: UpdateDownloadState?): Int? =
    (state as? UpdateDownloadState.Downloading)?.percent
