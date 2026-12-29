package com.riffle.shared.reader

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.ContentScale
import com.riffle.core.domain.comic.ComicLook
import com.riffle.core.domain.comic.ComicLookRenderer
import com.riffle.core.domain.comic.panel.PanelBinaryMask
import com.riffle.core.domain.comic.panel.PanelReportRepository
import com.riffle.core.domain.comic.panel.PanelSource
import com.riffle.core.models.LibraryItem
import com.riffle.feature.designsystem.RiffleIcons
import com.riffle.feature.designsystem.generated.resources.error_comic_page_load_failed
import com.riffle.feature.designsystem.generated.resources.ui_more_options
import com.riffle.feature.designsystem.generated.resources.ui_report_panel_detection_issue
import com.riffle.feature.reader.CbzReaderState
import com.riffle.feature.reader.CbzReaderViewModel
import com.riffle.feature.reader.ImmersiveModeState
import com.riffle.feature.reader.ui.CbzReaderScreen
import com.riffle.feature.reader.ui.PanelReportSheet
import com.riffle.feature.reader.ui.PanelReportViewModel
import com.riffle.feature.reader.ui.generated.resources.error_mark_false_panel
import com.riffle.feature.reader.ui.generated.resources.error_select_failure_type
import com.riffle.feature.settings.ui.panels.ComicFormattingSheet
import com.riffle.shared.IosAppActiveEvents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.SamplingMode
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIAccessibilityIsReduceMotionEnabled
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import com.riffle.feature.designsystem.generated.resources.Res as DsRes
import com.riffle.feature.reader.ui.generated.resources.Res as ReaderRes
import org.jetbrains.skia.Bitmap as SkiaBitmap
import org.jetbrains.skia.Image as SkiaImage

private const val MAX_PAGE_DIMENSION = 4096
private const val MAX_THUMB_DIMENSION = 256
private const val THUMBNAIL_CACHE_SIZE = 50

// See ADR 0066 — cap the CPU-baked styling resolution to keep the bake within budget.
private const val STYLED_MAX_PAGE_DIMENSION = 2048
private const val PREWARM_DELAY_MS = 2_000L

@Suppress("ktlint:standard:function-naming")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CbzReaderScreen(item: LibraryItem, onBack: () -> Unit) {
    KeepReaderScreenOn()
    val vm = koinInject<CbzReaderViewModel> { parametersOf(item.id, item.sourceId) }
    val appActiveEvents = koinInject<IosAppActiveEvents>()
    val panelReportRepository = koinInject<PanelReportRepository>()
    val effectiveComicFormatting by vm.effectiveComicFormatting.collectAsState()
    val hasComicOverrides by vm.hasComicOverrides.collectAsState()
    val developerModeEnabled by vm.developerModeEnabled.collectAsState()
    val currentPage by vm.currentPage.collectAsState()

    val immersiveClock = remember { kotlin.time.TimeSource.Monotonic.markNow() }
    val immersiveState = remember {
        ImmersiveModeState(
            controller = IosSystemBarsController,
            clock = { immersiveClock.elapsedNow().inWholeMilliseconds },
            initialIsImmersive = false,
        )
    }
    val isImmersive by immersiveState.isImmersive.collectAsState()
    val ready by vm.state.collectAsState()
    val readyState = ready as? CbzReaderState.Ready
    val comicLook = effectiveComicFormatting.comicLook
    val comicIntensity = effectiveComicFormatting.comicEffectIntensity
    val overlayStrength = comicIntensity.overlayStrength
    val effectiveThumbnailSource = readyState?.thumbnailSource ?: readyState?.imageSource
    // Keyed on look + intensity so switching either re-bakes the page cache (thumbnails stay unstyled).
    val pageCache = remember(readyState?.imageSource, comicLook, comicIntensity) { mutableMapOf<Int, ImageBitmap>() }
    val thumbnailCache = remember(effectiveThumbnailSource) { IosLruCache<Int, ImageBitmap>(THUMBNAIL_CACHE_SIZE) }

    LaunchedEffect(effectiveThumbnailSource) {
        if (effectiveThumbnailSource == null) return@LaunchedEffect
        delay(PREWARM_DELAY_MS)
        val startPage = currentPage
        val source = effectiveThumbnailSource
        val pageCount = readyState?.pageCount ?: return@LaunchedEffect
        withContext(Dispatchers.IO) {
            iosPrewarmThumbnailCache(startPage, pageCount, thumbnailCache) { index ->
                iosDecodeDownsampled(source.imageBytes(index), MAX_THUMB_DIMENSION)
            }
        }
    }

    LaunchedEffect(currentPage, readyState, comicLook, comicIntensity) {
        if (readyState == null) return@LaunchedEffect
        val next = currentPage + 1
        if (next < readyState.pageCount && !pageCache.containsKey(next)) {
            withContext(Dispatchers.IO) {
                iosDecodeWithRetry(attempts = readyState.imageSource.decodeRetries) {
                    runCatching {
                        iosDecodeDownsampled(readyState.imageSource.imageBytes(next), MAX_PAGE_DIMENSION, comicLook, overlayStrength)
                    }.getOrNull()
                }
            }?.let { pageCache[next] = it }
        }
        if (pageCache.size > 5) {
            val toRemove = pageCache.keys.filter { it < currentPage - 1 }
            toRemove.forEach { pageCache.remove(it) }
        }
    }

    DisposableEffect(item.id) {
        vm.onReaderResumed()
        val observer = NSNotificationCenter.defaultCenter.addObserverForName(
            name = UIApplicationDidEnterBackgroundNotification,
            `object` = null,
            queue = NSOperationQueue.mainQueue,
        ) { _ -> vm.onReaderClosed() }
        onDispose {
            NSNotificationCenter.defaultCenter.removeObserver(observer)
            vm.onReaderClosed()
        }
    }

    LaunchedEffect(appActiveEvents) {
        appActiveEvents.becameActive.collect { vm.onReaderResumed() }
    }

    DisposableEffect(immersiveState) {
        onDispose { immersiveState.show() }
    }

    val isReduceMotion = remember { UIAccessibilityIsReduceMotionEnabled() }

    val coroutineScope = rememberCoroutineScope()
    var reportSheetOpen by remember { mutableStateOf(false) }
    var reportData by remember { mutableStateOf<Pair<PanelBinaryMask, ImageBitmap>?>(null) }
    val currentPagePanels by vm.currentPagePanels.collectAsState()

    val pageContent: @Composable (Modifier, Int) -> Unit = { modifier, page ->
        val source = readyState?.imageSource
        if (source != null) {
            IosComicPageContent(modifier = modifier, imageSource = source, pageIndex = page, cache = pageCache, look = comicLook, strength = overlayStrength)
        }
    }

    val thumbnailContent: @Composable (Modifier, Int) -> Unit = { modifier, page ->
        val source = effectiveThumbnailSource
        if (source != null) {
            IosComicThumbnailContent(modifier = modifier, imageSource = source, pageIndex = page, cache = thumbnailCache)
        }
    }

    CbzReaderScreen(
        viewModel = vm,
        onNavigateBack = onBack,
        isImmersive = isImmersive,
        onToggleImmersive = immersiveState::toggle,
        onNavigate = immersiveState::dismissOverlay,
        pageContent = pageContent,
        thumbnailContent = thumbnailContent,
        extraTopBarActions = {
            if (developerModeEnabled && ready is CbzReaderState.Ready) {
                var menuOpen by remember { mutableStateOf(false) }
                IconButton(onClick = { menuOpen = true }) {
                    Icon(RiffleIcons.MoreVert, contentDescription = stringResource(DsRes.string.ui_more_options))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(DsRes.string.ui_report_panel_detection_issue)) },
                        onClick = {
                            menuOpen = false
                            coroutineScope.launch(Dispatchers.IO) {
                                val result = vm.generatePageReportData(currentPage) ?: return@launch
                                val (mask, pageBytes) = result
                                val pageBitmap = runCatching {
                                    SkiaImage.makeFromEncoded(pageBytes).toComposeImageBitmap()
                                }.getOrNull() ?: return@launch
                                reportData = mask to pageBitmap
                                reportSheetOpen = true
                            }
                        },
                    )
                }
            }
        },
        isReduceMotion = isReduceMotion,
        formattingSheet = { onDismiss ->
            ComicFormattingSheet(
                formatting = effectiveComicFormatting,
                hasBookOverrides = hasComicOverrides,
                onUpdate = vm::updateComicFormatting,
                onReset = vm::resetComicFormattingToDefaults,
                onDismiss = onDismiss,
            )
        },
    )

    val data = reportData
    if (reportSheetOpen && data != null) {
        val (mask, pageBitmap) = data
        val selectFailureTypeMessage = stringResource(ReaderRes.string.error_select_failure_type)
        val markFalsePanelMessage = stringResource(ReaderRes.string.error_mark_false_panel)
        val panelReportVm = remember(currentPage, selectFailureTypeMessage) {
            PanelReportViewModel(
                bookId = vm.bookId,
                pageIndex = currentPage,
                catalogItemId = vm.catalogItemId,
                libraryType = vm.libraryType,
                imageWidth = currentPagePanels?.imageWidth ?: mask.width,
                imageHeight = currentPagePanels?.imageHeight ?: mask.height,
                detectedPanels = currentPagePanels?.panels ?: emptyList(),
                detectedSource = currentPagePanels?.source ?: PanelSource.Fallback,
                repository = panelReportRepository,
                selectFailureTypeMessage = selectFailureTypeMessage,
                markFalsePanelMessage = markFalsePanelMessage,
                scope = coroutineScope,
            )
        }
        PanelReportSheet(
            viewModel = panelReportVm,
            pageBitmap = pageBitmap,
            maskWidth = mask.width,
            maskHeight = mask.height,
            onSubmit = { panelReportVm.submit() },
            onDismiss = { reportSheetOpen = false; reportData = null },
        )
    }
}

private sealed interface PageState {
    data object Loading : PageState
    data class Loaded(val bitmap: ImageBitmap) : PageState
    data object Error : PageState
}

@Suppress("ktlint:standard:function-naming")
@Composable
private fun IosComicPageContent(
    imageSource: com.riffle.core.domain.comic.ComicPageSource,
    pageIndex: Int,
    cache: MutableMap<Int, ImageBitmap>,
    look: ComicLook,
    strength: Double,
    modifier: Modifier = Modifier,
) {
    var state by remember(imageSource, pageIndex) { mutableStateOf<PageState>(PageState.Loading) }

    LaunchedEffect(imageSource, pageIndex, look, strength) {
        val cached = cache[pageIndex]
        if (cached != null) {
            state = PageState.Loaded(cached)
            return@LaunchedEffect
        }
        // Keep the previously-baked page visible while a re-bake runs; a real page switch resets state via remember(pageIndex).
        val result = withContext(Dispatchers.IO) {
            iosDecodeWithRetry(attempts = imageSource.decodeRetries) {
                runCatching {
                    iosDecodeDownsampled(imageSource.imageBytes(pageIndex), MAX_PAGE_DIMENSION, look, strength)
                }.getOrNull()
            }
        }
        result?.let { cache[pageIndex] = it }
        state = if (result != null) PageState.Loaded(result) else PageState.Error
    }

    when (val s = state) {
        is PageState.Loaded -> {
            Image(
                bitmap = s.bitmap,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = modifier.fillMaxSize(),
            )
        }
        is PageState.Loading -> {
            Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        is PageState.Error -> {
            Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = stringResource(DsRes.string.error_comic_page_load_failed),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Suppress("ktlint:standard:function-naming")
@Composable
private fun IosComicThumbnailContent(
    imageSource: com.riffle.core.domain.comic.ComicPageSource,
    pageIndex: Int,
    cache: IosLruCache<Int, ImageBitmap>,
    modifier: Modifier = Modifier,
) {
    var bitmap by remember(imageSource, pageIndex) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(imageSource, pageIndex) {
        val cached = cache[pageIndex]
        if (cached != null) {
            bitmap = cached
            return@LaunchedEffect
        }
        val result = withContext(Dispatchers.IO) {
            iosDecodeWithRetry(attempts = imageSource.decodeRetries) {
                runCatching {
                    iosDecodeDownsampled(imageSource.imageBytes(pageIndex), MAX_THUMB_DIMENSION)
                }.getOrNull()
            }
        }
        if (result != null) {
            cache[pageIndex] = result
            bitmap = result
        }
    }

    val b = bitmap
    if (b != null) {
        Image(
            bitmap = b,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = modifier.fillMaxSize(),
        )
    }
}

internal suspend fun <T : Any> iosDecodeWithRetry(
    attempts: Int = 3,
    retryDelayMs: Long = 2_000,
    decode: suspend () -> T?,
): T? {
    repeat(attempts - 1) {
        decode()?.let { return it }
        delay(retryDelayMs)
    }
    return decode()
}

internal fun iosDecodeDownsampled(
    bytes: ByteArray,
    maxDimension: Int,
    look: ComicLook = ComicLook.OFF,
    strength: Double = ComicLookRenderer.DEFAULT_OVERLAY_STRENGTH,
): ImageBitmap? {
    val full = SkiaImage.makeFromEncoded(bytes) ?: return null
    val effectiveMax = if (look == ComicLook.OFF) maxDimension else minOf(maxDimension, STYLED_MAX_PAGE_DIMENSION)
    val maxSrc = maxOf(full.width, full.height)
    val decoded = if (maxSrc <= effectiveMax) {
        full.toComposeImageBitmap()
    } else {
        val scale = effectiveMax.toFloat() / maxSrc
        val w = (full.width * scale).toInt().coerceAtLeast(1)
        val h = (full.height * scale).toInt().coerceAtLeast(1)
        val dst = SkiaBitmap()
        dst.allocN32Pixels(w, h)
        val pixmap = dst.peekPixels()
        if (pixmap != null && full.scalePixels(pixmap, SamplingMode.LINEAR, true)) {
            SkiaImage.makeFromBitmap(dst).toComposeImageBitmap()
        } else {
            full.toComposeImageBitmap()
        }
    }
    return iosApplyComicLook(decoded, look, strength)
}

internal fun iosApplyComicLook(
    bitmap: ImageBitmap,
    look: ComicLook,
    strength: Double = ComicLookRenderer.DEFAULT_OVERLAY_STRENGTH,
): ImageBitmap {
    if (look == ComicLook.OFF || strength <= 0.0) return bitmap
    val w = bitmap.width
    val h = bitmap.height
    if (w <= 0 || h <= 0) return bitmap
    val pixelMap = bitmap.toPixelMap()
    val pixels = if (pixelMap.bufferOffset == 0 && pixelMap.stride == w && pixelMap.buffer.size == w * h) {
        pixelMap.buffer
    } else {
        IntArray(w * h).also { out ->
            for (y in 0 until h) {
                for (x in 0 until w) out[y * w + x] = pixelMap.buffer[pixelMap.bufferOffset + y * pixelMap.stride + x]
            }
        }
    }
    ComicLookRenderer.render(pixels, w, h, look, strength)
    val bytes = ByteArray(w * h * 4)
    var j = 0
    for (p in pixels) {
        bytes[j++] = (p and 0xFF).toByte() // B
        bytes[j++] = ((p shr 8) and 0xFF).toByte() // G
        bytes[j++] = ((p shr 16) and 0xFF).toByte() // R
        bytes[j++] = ((p ushr 24) and 0xFF).toByte() // A
    }
    val skiaBitmap = SkiaBitmap()
    if (!skiaBitmap.allocPixels(ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL))) return bitmap
    if (!skiaBitmap.installPixels(bytes)) return bitmap
    return SkiaImage.makeFromBitmap(skiaBitmap).toComposeImageBitmap()
}

internal class IosLruCache<K, V>(private val maxSize: Int) {
    private val map = LinkedHashMap<K, V>()

    operator fun get(key: K): V? = map[key]

    operator fun set(key: K, value: V) {
        map[key] = value
        while (map.size > maxSize) map.remove(map.keys.first())
    }
}

internal fun iosPrewarmThumbnailCache(
    startPage: Int,
    pageCount: Int,
    cache: IosLruCache<Int, ImageBitmap>,
    decode: (Int) -> ImageBitmap?,
) {
    var loaded = 0
    for (offset in 0..pageCount) {
        if (loaded >= THUMBNAIL_CACHE_SIZE) break
        for (candidate in listOf(startPage + offset, startPage - offset).distinct()) {
            if (loaded >= THUMBNAIL_CACHE_SIZE) break
            if (candidate in 0 until pageCount && cache[candidate] == null) {
                decode(candidate)?.let {
                    cache[candidate] = it
                    loaded++
                }
            }
        }
    }
}
