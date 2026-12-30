package com.riffle.feature.designsystem

import com.riffle.feature.library.FacetType

object NoOp {
    val unit: () -> Unit = {}

    val string: (String) -> Unit = {}

    /** Playlist advancement is not applicable when there is no playlist context. */
    val playlistAdvanceUnavailable: (String, String) -> Unit = { _, _ -> }

    /** Facet navigation is not available in the Downloads context — there is no library tab to drill into. */
    val facetNavUnavailableInDownloads: (String, String, FacetType, String) -> Unit = { _, _, _, _ -> }

    /** Series navigation is not available in the Downloads context — there is no library tab to navigate to. */
    val seriesNavUnavailableInDownloads: (String, String, String, String) -> Unit = { _, _, _, _ -> }

    /** The back-stack in this iOS context is managed by the host, not by the screen. */
    val backHandledByIosHost: () -> Unit = {}
}
