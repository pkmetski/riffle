package com.riffle.core.data.comic.panel

import com.riffle.core.domain.DispatcherProvider
import com.riffle.core.domain.comic.panel.PageImageDecoder
import com.riffle.core.domain.comic.panel.PanelBinaryMask
import com.riffle.core.domain.comic.panel.PanelDetectionConfig
import com.riffle.core.domain.comic.panel.PanelMaskBinarizer
import com.riffle.core.domain.comic.panel.PanelMaskService
import kotlinx.coroutines.withContext

/** iOS counterpart to `AndroidPanelMaskServiceImpl` — same decode → binarize pipeline. */
class IosPanelMaskServiceImpl(
    private val config: PanelDetectionConfig,
    private val decoder: PageImageDecoder,
    private val dispatchers: DispatcherProvider,
) : PanelMaskService {

    override suspend fun generateMask(
        pageIndex: Int,
        rawImageBytes: ByteArray,
    ): PanelBinaryMask? = withContext(dispatchers.io) {
        val decoded = decoder.decode(rawImageBytes) ?: return@withContext null
        PanelMaskBinarizer(config).binarize(decoded.grid)
    }
}
