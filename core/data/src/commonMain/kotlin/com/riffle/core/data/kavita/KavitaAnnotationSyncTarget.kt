package com.riffle.core.data.kavita

import com.riffle.core.catalog.kavita.KavitaAnnotation
import com.riffle.core.catalog.kavita.KavitaAnnotationApi
import com.riffle.core.catalog.kavita.KavitaAnnotationWrite
import com.riffle.core.catalog.kavita.KavitaCfiXPathConverter
import com.riffle.core.catalog.kavita.KavitaChapterContext
import com.riffle.core.common.parseIso8601ToEpochMillis
import com.riffle.core.common.platformSystemClock
import com.riffle.core.data.AnnotationFileHeaderCodec
import com.riffle.core.data.AnnotationFilenames
import com.riffle.core.data.AnnotationW3CCodec
import com.riffle.core.database.AnnotationEntity
import com.riffle.core.domain.AnnotationFileRef
import com.riffle.core.domain.AnnotationSyncTarget
import com.riffle.core.domain.DeviceFileSummary
import com.riffle.core.domain.NamespaceDeviceListing
import com.riffle.core.domain.NamespaceSummary
import com.riffle.core.models.AnnotationFileHeader
import com.riffle.core.models.HighlightColor
import com.riffle.core.models.W3CAnnotation
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt

/**
 * Native-Kavita-backed [AnnotationSyncTarget] (#831).
 *
 * Kavita stores highlights as element-anchored `(xPath, endingXPath)` pairs against its own
 * server-transformed `book-page` DOM, keyed per chapter and shared across a user's devices — unlike
 * ABS bookmarks (opaque per-device blobs). So this target maps the shared native set to/from the W3C
 * file the merge pipeline expects, with [KavitaCfiXPathConverter] as the only Kavita-specific
 * transform (text-anchored, since the Kavita DOM and Readium's raw-EPUB DOM differ structurally):
 *
 * - **Pull** ([list]/[read]): native annotations → a single synthetic `annotations-kavita.jsonld`
 *   peer file. Annotations Riffle itself created round-trip losslessly — the full Riffle anchor
 *   (id, cfi, chapterHref, spineIndex, progression, context) rides in Kavita's opaque `context`
 *   field and is restored verbatim. Annotations created in Kavita's web reader are imported
 *   best-effort: the selected text + a page-derived progression drive Riffle's text re-anchoring
 *   (`EpubHighlightText.anchorRangeToSnippet`).
 * - **Push** ([write]): the device's merged W3C snapshot reconciles the native set — create/update
 *   highlights, delete tombstones, and **leave native annotations not present in the snapshot
 *   untouched** (they are peer creations not yet pulled, or deletions made in Kavita's own UI which
 *   carry no tombstone — a documented v1 limitation). Identity is the embedded Riffle id, else a
 *   stable `kavita-<serverId>`.
 *
 * **Coupling to one Kavita account.** Bound 1:1 to a `(baseUrl, userId)`; [namespace] is validated
 * against [accountNamespace] on every call, mirroring the ABS/WebDAV targets. Device meta is a no-op
 * (Kavita has no namespace-scoped key-value slot).
 */
class KavitaAnnotationSyncTarget(
    private val api: KavitaAnnotationApi,
    private val ownerUserId: Int,
    private val accountNamespace: String,
    private val listingCacheTtlMs: Long = 3_000L,
    private val clock: () -> Long = platformSystemClock::nowMs,
) : AnnotationSyncTarget {

    private val syntheticFilename = AnnotationFilenames.forDevice(KAVITA_DEVICE_ID)

    // One target instance can service overlapping chapters (a background annotation sweep while a
    // book is open), so the two caches are guarded by a Mutex rather than mutated bare.
    private val cacheMutex = Mutex()
    private val listingCache: MutableMap<Int, CachedListing> = mutableMapOf()
    private val pageHtmlCache: MutableMap<Pair<Int, Int>, String?> = mutableMapOf()

    private data class CachedListing(val fetchedAtMs: Long, val annotations: List<KavitaAnnotation>)

    override suspend fun list(namespace: String, itemId: String): List<String> {
        requireOwnNamespace(namespace)
        val chapterId = itemId.toIntOrNull() ?: return emptyList()
        return if (listForChapter(chapterId).isNotEmpty()) listOf(syntheticFilename) else emptyList()
    }

    override suspend fun read(namespace: String, itemId: String, filename: String): String? {
        requireOwnNamespace(namespace)
        if (filename != syntheticFilename) return null
        val chapterId = itemId.toIntOrNull() ?: return null
        val natives = listForChapter(chapterId)
        if (natives.isEmpty()) return null
        val ctx = api.chapterContext(chapterId)
        val jsonStrings = natives.mapNotNull { native -> nativeToW3CJson(native, chapterId, ctx) }
        if (jsonStrings.isEmpty()) return null
        val header = AnnotationFileHeader(deviceId = KAVITA_DEVICE_ID, bookTitle = null)
        return AnnotationFileHeaderCodec.buildFileBody(header, jsonStrings)
    }

    override suspend fun write(namespace: String, itemId: String, filename: String, content: String) {
        requireOwnNamespace(namespace)
        val chapterId = itemId.toIntOrNull() ?: return
        val records = AnnotationW3CCodec.w3cFileToAnnotations(content)
        if (records.isEmpty()) return
        val ctx = api.chapterContext(chapterId)
        val nativesById = listForChapter(chapterId).associateBy { identityOf(it) }

        var mutated = false
        for (rec in records) {
            val existing = nativesById[rec.id]
            when {
                rec.deleted -> if (existing != null) {
                    api.delete(existing.id)
                    mutated = true
                }
                !isSyncable(rec) -> Unit
                existing != null -> {
                    // Kavita's update only mutates slot/comment/spoiler — position is immutable, so
                    // reuse the stored anchor and keep the existing identity context.
                    api.update(
                        KavitaAnnotationWrite(
                            id = existing.id,
                            chapter = ctx,
                            ownerUserId = ownerUserId,
                            startXPath = existing.startXPath,
                            endXPath = existing.endXPath,
                            selectedText = existing.selectedText,
                            highlightCount = existing.highlightCount,
                            pageNumber = existing.pageNumber,
                            slotIndex = colorToSlot(rec.color),
                            comment = rec.note,
                            context = existing.context ?: encodeAnchorContext(rec),
                        ),
                    )
                    mutated = true
                }
                else -> {
                    val anchor = resolveOutbound(chapterId, rec, ctx.pages) ?: continue
                    api.create(
                        KavitaAnnotationWrite(
                            id = 0,
                            chapter = ctx,
                            ownerUserId = ownerUserId,
                            startXPath = anchor.startXPath,
                            endXPath = anchor.endXPath,
                            selectedText = rec.textSnippet,
                            highlightCount = rec.textSnippet.length,
                            pageNumber = anchor.pageNumber,
                            slotIndex = colorToSlot(rec.color),
                            comment = rec.note,
                            context = encodeAnchorContext(rec),
                        ),
                    )
                    mutated = true
                }
            }
        }
        if (mutated) invalidate(chapterId)
    }

    override suspend fun delete(namespace: String, itemId: String, filename: String) {
        requireOwnNamespace(namespace)
        if (filename != syntheticFilename) return
        val chapterId = itemId.toIntOrNull() ?: return
        var mutated = false
        for (native in listForChapter(chapterId)) {
            if (isRiffleOrigin(native)) {
                api.delete(native.id)
                mutated = true
            }
        }
        if (mutated) invalidate(chapterId)
    }

    override suspend fun readDeviceMeta(namespace: String, deviceId: String): String? {
        requireOwnNamespace(namespace)
        return null
    }

    override suspend fun writeDeviceMeta(namespace: String, deviceId: String, content: String) {
        requireOwnNamespace(namespace)
    }

    override suspend fun deleteDeviceMeta(namespace: String, deviceId: String) {
        requireOwnNamespace(namespace)
    }

    override suspend fun enumerateDevices(namespace: String): NamespaceDeviceListing {
        requireOwnNamespace(namespace)
        // Every Kavita annotation belongs to the single shared "kavita" peer; per-chapter enumeration
        // requires a chapter id, which the maintenance work-list derives from the files we return.
        // Kavita has no cross-chapter annotation index this target can cheaply walk, so there are no
        // files to enumerate without a chapter scope — the UI still shows the device row via reads.
        return NamespaceDeviceListing(
            devices = listOf(DeviceFileSummary(deviceId = KAVITA_DEVICE_ID, annotationFiles = emptyList<AnnotationFileRef>())),
        )
    }

    override suspend fun enumerateNamespaces(): List<NamespaceSummary> =
        listOf(NamespaceSummary(namespace = accountNamespace, annotationFileCount = 0))

    override suspend fun forgetNamespace(namespace: String): Int {
        requireOwnNamespace(namespace)
        // No cheap all-chapters annotation walk; forgetting is handled per-book via delete().
        return 0
    }

    // --- helpers -------------------------------------------------------------------------------

    private suspend fun listForChapter(chapterId: Int): List<KavitaAnnotation> {
        val now = clock()
        cacheMutex.withLock {
            listingCache[chapterId]?.let { if (now - it.fetchedAtMs < listingCacheTtlMs) return it.annotations }
        }
        val fresh = api.listForChapter(chapterId)
        cacheMutex.withLock { listingCache[chapterId] = CachedListing(now, fresh) }
        return fresh
    }

    private suspend fun invalidate(chapterId: Int) {
        cacheMutex.withLock { listingCache.remove(chapterId) }
    }

    private suspend fun bookPageHtml(chapterId: Int, page: Int): String? {
        val key = chapterId to page
        cacheMutex.withLock { if (pageHtmlCache.containsKey(key)) return pageHtmlCache[key] }
        val html = runCatching { api.bookPageHtml(chapterId, page) }.getOrNull()
        cacheMutex.withLock { pageHtmlCache[key] = html }
        return html
    }

    private data class Outbound(val pageNumber: Int, val startXPath: String, val endXPath: String)

    private suspend fun resolveOutbound(chapterId: Int, rec: W3CAnnotation, pages: Int): Outbound? {
        val guess = if (pages > 0) (rec.progression.coerceIn(0.0, 1.0) * (pages - 1)).roundToInt() else 0
        for (page in pageSearchOrder(guess, pages)) {
            val html = bookPageHtml(chapterId, page) ?: continue
            val xp = KavitaCfiXPathConverter.riffleSelectionToKavitaXPaths(
                pageHtml = html,
                selectedText = rec.textSnippet,
                textBefore = rec.textBefore,
                textAfter = rec.textAfter,
            ) ?: continue
            return Outbound(page, xp.startXPath, xp.endXPath)
        }
        return null
    }

    private suspend fun nativeToW3CJson(native: KavitaAnnotation, chapterId: Int, ctx: KavitaChapterContext): String? {
        val embedded = decodeAnchorContext(native.context)
        val entity = if (embedded != null) {
            buildEntity(
                id = embedded.rid,
                cfi = embedded.cfi,
                chapterHref = embedded.href,
                spineIndex = embedded.si,
                progression = embedded.pr,
                textSnippet = native.selectedText.ifEmpty { embedded.snip },
                textBefore = embedded.tb,
                textAfter = embedded.ta,
                native = native,
            )
        } else {
            val html = bookPageHtml(chapterId, native.pageNumber)
            val anchor = html?.let {
                KavitaCfiXPathConverter.kavitaAnnotationToRiffleAnchor(
                    pageHtml = it,
                    startXPath = native.startXPath,
                    endXPath = native.endXPath,
                    selectedText = native.selectedText,
                )
            }
            val overall = if (ctx.pages > 0) {
                ((native.pageNumber + (anchor?.withinPageProgression ?: 0.0)) / ctx.pages).coerceIn(0.0, 1.0)
            } else {
                0.0
            }
            buildEntity(
                id = KAVITA_ID_PREFIX + native.id,
                cfi = "",
                chapterHref = "",
                spineIndex = 0,
                progression = overall,
                textSnippet = anchor?.textSnippet ?: native.selectedText,
                textBefore = anchor?.textBefore ?: "",
                textAfter = anchor?.textAfter ?: "",
                native = native,
            )
        }
        return AnnotationW3CCodec.annotationEntityToW3C(entity)
    }

    private fun buildEntity(
        id: String,
        cfi: String,
        chapterHref: String,
        spineIndex: Int,
        progression: Double,
        textSnippet: String,
        textBefore: String,
        textAfter: String,
        native: KavitaAnnotation,
    ): AnnotationEntity {
        val created = native.createdUtc?.let { parseIso8601ToEpochMillis(it) } ?: clock()
        val modified = native.lastModifiedUtc?.let { parseIso8601ToEpochMillis(it) } ?: created
        return AnnotationEntity(
            id = id,
            sourceId = KAVITA_DEVICE_ID,
            itemId = native.id.toString(),
            type = AnnotationEntity.TYPE_HIGHLIGHT,
            cfi = cfi,
            color = slotToColor(native.slotIndex),
            note = native.comment,
            textSnippet = textSnippet,
            textBefore = textBefore,
            textAfter = textAfter,
            chapterHref = chapterHref,
            spineIndex = spineIndex,
            progression = progression,
            createdAt = created,
            updatedAt = modified,
            originDeviceId = KAVITA_DEVICE_ID,
            lastModifiedByDeviceId = KAVITA_DEVICE_ID,
            deleted = false,
        )
    }

    private fun identityOf(native: KavitaAnnotation): String =
        decodeAnchorContext(native.context)?.rid ?: (KAVITA_ID_PREFIX + native.id)

    private fun isRiffleOrigin(native: KavitaAnnotation): Boolean =
        decodeAnchorContext(native.context) != null

    private fun isSyncable(rec: W3CAnnotation): Boolean =
        rec.type == AnnotationEntity.TYPE_HIGHLIGHT && rec.textSnippet.isNotBlank()

    private fun encodeAnchorContext(rec: W3CAnnotation): String =
        ANCHOR_PREFIX + anchorJson.encodeToString(
            RiffleAnchorContext.serializer(),
            RiffleAnchorContext(
                rid = rec.id,
                cfi = rec.cfi,
                href = rec.chapterHref,
                si = rec.spineIndex,
                pr = rec.progression,
                snip = rec.textSnippet,
                tb = rec.textBefore,
                ta = rec.textAfter,
            ),
        )

    private fun decodeAnchorContext(context: String?): RiffleAnchorContext? {
        if (context == null || !context.startsWith(ANCHOR_PREFIX)) return null
        return runCatching {
            anchorJson.decodeFromString(RiffleAnchorContext.serializer(), context.removePrefix(ANCHOR_PREFIX))
        }.getOrNull()?.takeIf { it.rid.isNotEmpty() }
    }

    private fun requireOwnNamespace(namespace: String) {
        require(namespace == accountNamespace) {
            "KavitaAnnotationSyncTarget bound to namespace=$accountNamespace, got $namespace"
        }
    }

    companion object {
        const val KAVITA_DEVICE_ID = "kavita"
        private const val KAVITA_ID_PREFIX = "kavita-"
        private const val ANCHOR_PREFIX = "riffle-anchor:"

        // Riffle's four highlight colors ↔ Kavita's 0-4 slots. Slot 4 has no Riffle color; it maps
        // back to the default on import. Tokens come from the canonical HighlightColor palette so a
        // future swatch change (as happened once with pink→red) cannot silently drift here.
        private val COLOR_BY_SLOT = listOf(
            HighlightColor.YELLOW.token,
            HighlightColor.GREEN.token,
            HighlightColor.BLUE.token,
            HighlightColor.RED.token,
            HighlightColor.DEFAULT.token,
        )
        private val SLOT_BY_COLOR = mapOf(
            HighlightColor.YELLOW.token to 0,
            HighlightColor.GREEN.token to 1,
            HighlightColor.BLUE.token to 2,
            HighlightColor.RED.token to 3,
        )

        private fun slotToColor(slot: Int): String = COLOR_BY_SLOT.getOrElse(slot) { HighlightColor.DEFAULT.token }
        private fun colorToSlot(color: String?): Int = SLOT_BY_COLOR[HighlightColor.fromToken(color).token] ?: 0

        private val anchorJson = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        }

        private fun pageSearchOrder(guess: Int, pages: Int): List<Int> {
            if (pages <= 0) return listOf(0)
            val g = guess.coerceIn(0, pages - 1)
            val order = mutableListOf(g)
            var d = 1
            while (order.size < pages) {
                if (g - d >= 0) order.add(g - d)
                if (g + d <= pages - 1) order.add(g + d)
                d++
            }
            return order
        }
    }
}

@kotlinx.serialization.Serializable
private data class RiffleAnchorContext(
    val rid: String,
    val cfi: String,
    val href: String,
    val si: Int,
    val pr: Double,
    val snip: String = "",
    val tb: String = "",
    val ta: String = "",
)
