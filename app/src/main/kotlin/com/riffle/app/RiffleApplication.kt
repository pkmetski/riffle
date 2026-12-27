package com.riffle.app

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.riffle.app.di.riffleViewModelKoinModules
import com.riffle.core.data.di.coreDataKoinModules
import com.riffle.core.logging.loggingKoinModule
import com.riffle.core.sync.kickSweepsOnReconnect
import com.riffle.core.data.AnnotationPullSweep
import com.riffle.core.data.AnnotationSyncTargetHolder
import com.riffle.core.data.AnnotationSweep
import com.riffle.core.data.LocalStoreMigrator
import com.riffle.core.data.PlaylistSweep
import com.riffle.core.sync.ProgressSweep
import com.riffle.core.data.localfiles.LocalFilesFolderWatcher
import com.riffle.feature.library.EpubLengthPrefetcher
import com.riffle.core.domain.ApplicationScope
import com.riffle.core.network.createImageLoaderOkHttpClient
import org.koin.android.ext.android.get
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import org.acra.ACRA
import org.acra.ReportField
import org.acra.config.dialog
import org.acra.config.limiter
import org.acra.ktx.initAcra
import java.util.concurrent.TimeUnit

class RiffleApplication : Application(), SingletonImageLoader.Factory {

    private var logger: com.riffle.core.logging.Logger = com.riffle.core.logging.NoopLogger

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        initAcra {
            reportContent = listOf(
                ReportField.STACK_TRACE,
                ReportField.PHONE_MODEL,
                ReportField.ANDROID_VERSION,
                ReportField.APP_VERSION_NAME,
                ReportField.AVAILABLE_MEM_SIZE,
            )
            // Show a confirmation on next launch so the user knows the app crashed and can
            // open Settings → Crash reports to share the details. Without this, the only
            // signal was the process restart itself.
            dialog {
                text = getString(com.riffle.app.R.string.crash_report_text)
                title = getString(com.riffle.app.R.string.crash_report_title)
                // Single OK button — the previous Save report / Discard pair looked like two
                // "close" options because ACRA's positive/negative both close the dialog and either
                // way the report is saved locally (FileCrashReportSender), so the choice was noise.
                positiveButtonText = "OK"
                negativeButtonText = null
            }
            // Cap retention so a looping bug can't fill the disk between launches. Pairs with
            // FileCrashReportSender.pruneToMax — Limiter bounds the upstream queue, the sender
            // bounds the on-disk archive.
            limiter {
                period = 7
                periodUnit = TimeUnit.DAYS
                overallLimit = 50
                stacktraceLimit = 5
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (shouldSkipMainProcessStartup(ACRA.isACRASenderServiceProcess())) return
        startKoin {
            androidContext(this@RiffleApplication)
            modules(riffleKoinModules())
        }
        val applicationScope = get<ApplicationScope>()
        logger = get<com.riffle.core.logging.Logger>()

        // One-time relocation of legacy flat cache/download files into per-Source dirs (ADR 0031).
        // Idempotent and best-effort; runs off the main thread and never blocks startup.
        val migrator = get<LocalStoreMigrator>()
        applicationScope.launchSurvivable {
            runCatching { migrator.migrate() }
        }

        // Reclaim any update APK left behind by a previous self-update: a successful install restarts
        // the app before the download flow can delete it, so we sweep the update cache on launch.
        val appUpdate = get<com.riffle.core.domain.AppUpdateRepository>()
        applicationScope.launchSurvivable {
            runCatching { appUpdate.sweepStaleApks() }
        }

        // Durable offline progress reconcile (ADR 0036): a foreground kick to flush any progress made
        // offline (waits for connectivity via the worker's CONNECTED constraint), plus the periodic
        // safety net for progress on a book that is never reopened.
        com.riffle.app.sync.ProgressSyncScheduler.sweepNow(this)
        com.riffle.app.sync.ProgressSyncScheduler.ensurePeriodic(this)
        // Durable offline annotation reconcile (ADR 0043): symmetric with progress.
        com.riffle.app.sync.AnnotationSyncScheduler.sweepNow(this)
        com.riffle.app.sync.AnnotationSyncScheduler.ensurePeriodic(this)
        // Durable playlist sync (WebDAV To Read lists): a foreground kick plus a 1h safety net so
        // To Read changes propagate even when the app is rarely restarted.
        com.riffle.app.sync.PlaylistSyncScheduler.sweepNow(this)
        com.riffle.app.sync.PlaylistSyncScheduler.ensurePeriodic(this)
        com.riffle.app.sync.ContentCacheCleanupScheduler.sweepNow(this)
        com.riffle.app.sync.ContentCacheCleanupScheduler.ensurePeriodic(this)

        // Flush promptly when connectivity returns mid-session (offline edits made while the app kept
        // running would otherwise wait for the periodic sweep). We run the sweeps INLINE rather than
        // going through the WorkManager schedulers because those schedulers gate on OS-level
        // `NetworkType.CONNECTED`, the same raw signal PR #402's ValidatedNetworkTracker was built to
        // work around. On flaky devices (Huawei / Android 13 / captive portals) the validated
        // observer can already report "online" while the OS constraint still holds the queued sweep
        // — leaving "will retry automatically when connectivity returns" as a broken promise. The
        // validated edge is authoritative.
        val connectivity = get<com.riffle.core.domain.ConnectivityObserver>()
        val annotationSweep = get<AnnotationSweep>()
        val annotationPullSweep = get<AnnotationPullSweep>()
        val progressSweep = get<ProgressSweep>()
        val playlistSweep = get<PlaylistSweep>()
        applicationScope.launchSurvivable {
            kickSweepsOnReconnect(
                isOnline = connectivity.isOnline,
                runProgressSweep = { runCatching { progressSweep.run() } },
                runAnnotationSweep = {
                    runCatching { annotationSweep.run() }
                    runCatching { annotationPullSweep.run() }
                },
                runPlaylistSweep = { runCatching { playlistSweep.run() } },
            )
        }
        // Pull peer annotations into Room on startup so the elided view is populated without
        // requiring each book to be individually opened in the reader.
        applicationScope.launchSurvivable { runCatching { annotationPullSweep.run() } }

        // Re-run the pull sweep whenever a source is added or re-authed (null → non-null
        // transition on the holder), so the elided view populates immediately without a restart.
        val holder = get<AnnotationSyncTargetHolder>()
        applicationScope.launchSurvivable {
            // Start with prevNull=false so the initial null→non-null at startup (which the
            // explicit launchSurvivable above already handles) does not fire a second sweep.
            // Only genuine mid-session additions (prevNull=true after a null seen at runtime)
            // trigger an extra run.
            var prevNull = false
            holder.observe().collect { target ->
                val nowNull = target == null
                if (prevNull && !nowNull) runCatching { annotationPullSweep.run() }
                prevNull = nowNull
            }
        }

        // Auto-scan configured LocalFiles folders on app foreground and on SAF change events.
        // Users adding a book to a picked folder never have to hit a manual "Rescan" button.
        get<LocalFilesFolderWatcher>().start()

        // Backfill EPUB lengths in the background (Wi-Fi only) when the user has opted in; the
        // service gates on its own off-by-default preference, so start() is safe to call always.
        get<EpubLengthPrefetcher>().start()
    }

    /**
     * Log every memory-pressure event so a later OOM-kill (which typically leaves no crash trace on
     * Android 7.x) can be traced back to which trim levels the system fired first. Runtime.freeMemory
     * gives a rough app-heap snapshot to correlate with the level. See the RIFFLE_OOM channel.
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val rt = Runtime.getRuntime()
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
        val maxMb = rt.maxMemory() / (1024 * 1024)
        logger.d(com.riffle.core.logging.LogChannel.Oom) {
            "[DEBUG-OOM] app.onTrimMemory level=$level heap=${usedMb}MB/${maxMb}MB"
        }
        // With largeHeap=true the default Coil memory cache can reach 128 MB before the system
        // fires any pressure signal. Evict it as soon as the system asks us to release memory
        // so that the heap is available for active WebView tile rasters in the reader.
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) {
            SingletonImageLoader.get(this).memoryCache?.clear()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        val rt = Runtime.getRuntime()
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
        val maxMb = rt.maxMemory() / (1024 * 1024)
        logger.d(com.riffle.core.logging.LogChannel.Oom) {
            "[DEBUG-OOM] app.onLowMemory heap=${usedMb}MB/${maxMb}MB"
        }
        SingletonImageLoader.get(this).memoryCache?.clear()
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { createImageLoaderOkHttpClient() }))
            }
            .memoryCache {
                // Coil defaults to 25% of maxMemory(). With largeHeap=true that reaches 128 MB
                // on high-RAM devices, crowding out WebView tile rasters in the reader and
                // causing OOM (seen as a 64-byte allocation failure in InsetsController on
                // SM-F776B / Android 17). 10% (~51 MB) is ample for cover images.
                MemoryCache.Builder()
                    .maxSizeBytes((Runtime.getRuntime().maxMemory() * IMAGE_MEMORY_CACHE_PERCENT).toLong())
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(IMAGE_DISK_CACHE_MAX_BYTES)
                    .build()
            }
            .build()
}

/**
 * ACRA spawns a private `:acra` process to render the crash dialog, and `Application.onCreate` runs
 * in that process too. WorkManager's ContentProvider auto-initializer is scoped to the main
 * process, so touching WorkManager from `:acra` (as `ProgressSyncScheduler.sweepNow` does) throws
 * `WorkManager is not initialized properly` and crash-loops the reporter. Skip main-process init
 * when we're the ACRA process.
 */
internal fun shouldSkipMainProcessStartup(isAcraProcess: Boolean): Boolean = isAcraProcess

internal fun riffleKoinModules(): List<org.koin.core.module.Module> =
    coreDataKoinModules() + loggingKoinModule + riffleViewModelKoinModules()

/** 100 MB cap for the on-disk cover cache. */
internal const val IMAGE_DISK_CACHE_MAX_BYTES = 100L * 1024 * 1024

/** 10% of maxMemory() for the in-memory cover cache (~51 MB with largeHeap=true / 512 MB max). */
internal const val IMAGE_MEMORY_CACHE_PERCENT = 0.10
