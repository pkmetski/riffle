@file:Suppress("PARAMETER_NAME_CHANGED_ON_OVERRIDE")

package com.riffle.core.database

import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

@Database(
    entities = [
        SourceEntity::class,
        LibraryEntity::class,
        LibraryItemEntity::class,
        SeriesEntity::class,
        CollectionEntity::class,
        SeriesItemEntity::class,
        CollectionItemEntity::class,
        ReadingPositionEntity::class,
        BookFormattingPreferencesEntity::class,
        ReadaloudLinkEntity::class,
        ReadaloudCandidateEntity::class,
        ReadaloudDismissalEntity::class,
        CrossEpubIndexEntity::class,
        AnnotationEntity::class,
        ReadaloudResumePositionEntity::class,
        AudioPlaybackPreferencesEntity::class,
        AudiobookPositionEntity::class,
        AudiobookBookmarkEntity::class,
        TocCacheEntity::class,
        AudiobookChapterCacheEntity::class,
        LocalFilesFolderEntity::class,
        LocalFilesFileEntity::class,
        LocalFilesFileFolderEntity::class,
        LocalFileMetadataOverrideEntity::class,
        RemoteItemFreshnessEntity::class,
        PlaylistEntity::class,
        PlaylistItemEntity::class,
        PublicationMetricsCacheEntity::class,
        BookComicFormattingPreferencesEntity::class,
        DictionaryPackEntity::class,
        LookupHistoryEntity::class,
        CoverGridScaleEntity::class,
    ],
    version = 80,
    exportSchema = true,
)
@ConstructedBy(RiffleDatabaseConstructor::class)
abstract class RiffleDatabase : RoomDatabase() {
    abstract fun sourceDao(): SourceDao
    abstract fun libraryDao(): LibraryDao
    abstract fun libraryItemDao(): LibraryItemDao
    abstract fun seriesDao(): SeriesDao
    abstract fun collectionDao(): CollectionDao
    abstract fun readingPositionDao(): ReadingPositionDao
    abstract fun bookFormattingPreferencesDao(): BookFormattingPreferencesDao
    abstract fun readaloudLinkDao(): ReadaloudLinkDao
    abstract fun readaloudCandidateDao(): ReadaloudCandidateDao
    abstract fun readaloudDismissalDao(): ReadaloudDismissalDao
    abstract fun crossEpubIndexDao(): CrossEpubIndexDao
    abstract fun annotationDao(): AnnotationDao
    abstract fun readaloudResumePositionDao(): ReadaloudResumePositionDao
    abstract fun audioPlaybackPreferencesDao(): AudioPlaybackPreferencesDao
    abstract fun audiobookPositionDao(): AudiobookPositionDao
    abstract fun audiobookBookmarkDao(): AudiobookBookmarkDao
    abstract fun tocCacheDao(): TocCacheDao
    abstract fun audiobookChapterCacheDao(): AudiobookChapterCacheDao
    abstract fun localFilesFolderDao(): LocalFilesFolderDao
    abstract fun localFilesFileDao(): LocalFilesFileDao
    abstract fun localFilesFileFolderDao(): LocalFilesFileFolderDao
    abstract fun localFileMetadataOverrideDao(): LocalFileMetadataOverrideDao
    abstract fun remoteItemFreshnessDao(): RemoteItemFreshnessDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun publicationMetricsCacheDao(): PublicationMetricsCacheDao
    abstract fun bookComicFormattingPreferencesDao(): BookComicFormattingPreferencesDao
    abstract fun dictionaryPackDao(): DictionaryPackDao
    abstract fun lookupHistoryDao(): LookupHistoryDao
    abstract fun coverGridScaleDao(): CoverGridScaleDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `libraries` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `mediaType` TEXT NOT NULL, `serverId` TEXT NOT NULL, PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `library_items` (`id` TEXT NOT NULL, `libraryId` TEXT NOT NULL, `title` TEXT NOT NULL, `author` TEXT NOT NULL, `coverUrl` TEXT, `readingProgress` REAL NOT NULL, `isDownloaded` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE `libraries` ADD COLUMN `isUnsupported` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `library_items` ADD COLUMN `isSupported` INTEGER NOT NULL DEFAULT 1")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE `library_items` ADD COLUMN `ebookFileIno` TEXT")
                db.execSQL("CREATE TABLE IF NOT EXISTS `reading_positions` (`itemId` TEXT NOT NULL, `cfi` TEXT NOT NULL, PRIMARY KEY(`itemId`))")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `book_formatting_preferences` (`itemId` TEXT NOT NULL, `fontSize` REAL NOT NULL, `theme` TEXT NOT NULL, `fontFamily` TEXT NOT NULL, `lineSpacing` REAL NOT NULL, `margins` REAL NOT NULL, `orientation` TEXT NOT NULL, PRIMARY KEY(`itemId`))"
                )
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE `library_items` ADD COLUMN `ebookFormat` TEXT NOT NULL DEFAULT 'epub'")
                db.execSQL(
                    "ALTER TABLE `book_formatting_preferences` ADD COLUMN `showChapterMap` INTEGER NOT NULL DEFAULT 1"
                )
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `series` (`id` TEXT NOT NULL, `libraryId` TEXT NOT NULL, `name` TEXT NOT NULL, `coverUrl` TEXT, `bookCount` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `collections` (`id` TEXT NOT NULL, `libraryId` TEXT NOT NULL, `name` TEXT NOT NULL, `bookCount` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `series_items` (`seriesId` TEXT NOT NULL, `itemId` TEXT NOT NULL, `sequenceOrder` REAL NOT NULL, PRIMARY KEY(`seriesId`, `itemId`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `collection_items` (`collectionId` TEXT NOT NULL, `itemId` TEXT NOT NULL, PRIMARY KEY(`collectionId`, `itemId`))"
                )
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE `library_items` ADD COLUMN `description` TEXT")
                db.execSQL("ALTER TABLE `library_items` ADD COLUMN `seriesName` TEXT")
                db.execSQL("ALTER TABLE `library_items` ADD COLUMN `publishedYear` TEXT")
                db.execSQL("ALTER TABLE `library_items` ADD COLUMN `genres` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `library_items` ADD COLUMN `publisher` TEXT")
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE `library_items` ADD COLUMN `lastOpenedAt` INTEGER")
                db.execSQL("ALTER TABLE `reading_positions` ADD COLUMN `localUpdatedAt` INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `library_items_new` (" +
                        "`id` TEXT NOT NULL, `libraryId` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                        "`author` TEXT NOT NULL, `coverUrl` TEXT, `readingProgress` REAL NOT NULL, " +
                        "`isSupported` INTEGER NOT NULL, `ebookFileIno` TEXT, `ebookFormat` TEXT NOT NULL, " +
                        "`description` TEXT, `seriesName` TEXT, `publishedYear` TEXT, " +
                        "`genres` TEXT NOT NULL, `publisher` TEXT, `lastOpenedAt` INTEGER, PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "INSERT INTO `library_items_new` " +
                        "(id, libraryId, title, author, coverUrl, readingProgress, isSupported, " +
                        "ebookFileIno, ebookFormat, description, seriesName, publishedYear, genres, publisher, lastOpenedAt) " +
                        "SELECT id, libraryId, title, author, coverUrl, readingProgress, isSupported, " +
                        "ebookFileIno, ebookFormat, description, seriesName, publishedYear, genres, publisher, lastOpenedAt " +
                        "FROM `library_items`"
                )
                db.execSQL("DROP TABLE `library_items`")
                db.execSQL("ALTER TABLE `library_items_new` RENAME TO `library_items`")
            }
        }

        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `library_items_new` (" +
                        "`id` TEXT NOT NULL, `libraryId` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                        "`author` TEXT NOT NULL, `coverUrl` TEXT, `readingProgress` REAL NOT NULL, " +
                        "`ebookFileIno` TEXT, `ebookFormat` TEXT NOT NULL, " +
                        "`description` TEXT, `seriesName` TEXT, `publishedYear` TEXT, " +
                        "`genres` TEXT NOT NULL, `publisher` TEXT, `lastOpenedAt` INTEGER, PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "INSERT INTO `library_items_new` " +
                        "(id, libraryId, title, author, coverUrl, readingProgress, " +
                        "ebookFileIno, ebookFormat, description, seriesName, publishedYear, genres, publisher, lastOpenedAt) " +
                        "SELECT id, libraryId, title, author, coverUrl, readingProgress, " +
                        "ebookFileIno, ebookFormat, description, seriesName, publishedYear, genres, publisher, lastOpenedAt " +
                        "FROM `library_items`"
                )
                db.execSQL("DROP TABLE `library_items`")
                db.execSQL("ALTER TABLE `library_items_new` RENAME TO `library_items`")
            }
        }

        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE `library_items` ADD COLUMN `addedAt` INTEGER")
            }
        }

        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE `book_formatting_preferences` ADD COLUMN `doublePageSpread` INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE `servers` ADD COLUMN `username` TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE `book_formatting_preferences` ADD COLUMN `justifyText` INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `book_formatting_preferences_new` (" +
                        "`itemId` TEXT NOT NULL, " +
                        "`fontSize` REAL, " +
                        "`theme` TEXT, " +
                        "`fontFamily` TEXT, " +
                        "`lineSpacing` REAL, " +
                        "`margins` REAL, " +
                        "`orientation` TEXT, " +
                        "`showChapterMap` INTEGER, " +
                        "`doublePageSpread` INTEGER, " +
                        "`justifyText` INTEGER, " +
                        "PRIMARY KEY(`itemId`))"
                )
                db.execSQL(
                    "INSERT INTO `book_formatting_preferences_new` " +
                        "(itemId, fontSize, theme, fontFamily, lineSpacing, margins, orientation, showChapterMap, doublePageSpread, justifyText) " +
                        "SELECT itemId, fontSize, theme, fontFamily, lineSpacing, margins, orientation, showChapterMap, doublePageSpread, justifyText " +
                        "FROM `book_formatting_preferences`"
                )
                db.execSQL("DROP TABLE `book_formatting_preferences`")
                db.execSQL("ALTER TABLE `book_formatting_preferences_new` RENAME TO `book_formatting_preferences`")
            }
        }

        val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "ALTER TABLE `book_formatting_preferences` ADD COLUMN `showReadingProgressLabels` INTEGER DEFAULT NULL"
                )
            }
        }

        // Generalises Server beyond Audiobookshelf: a Server is now either ABS or Storyteller
        // (ADR 0024). Existing rows backfill to AUDIOBOOKSHELF — the only Server type that existed
        // before this migration.
        val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE `servers` ADD COLUMN `serverType` TEXT NOT NULL DEFAULT 'AUDIOBOOKSHELF'")
            }
        }

        // Scope reading_positions by serverId so the same itemId can hold distinct positions
        // for different ABS accounts (or different servers). Rows from the previous schema are
        // backfilled to the currently-active server when one exists; if there's no active server
        // we drop the rows — they can't be attributed to any user, and the next sync will refetch.
        // The new FK to servers(id) cascade-deletes positions when a server is removed.
        val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SQLiteConnection) {
                val activeServerId: String? = db.prepare(
                    "SELECT id FROM servers WHERE isActive = 1 LIMIT 1"
                ).use { stmt -> if (stmt.step()) stmt.getText(0) else null }
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `reading_positions_new` (" +
                        "`serverId` TEXT NOT NULL, " +
                        "`itemId` TEXT NOT NULL, " +
                        "`cfi` TEXT NOT NULL, " +
                        "`localUpdatedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`serverId`, `itemId`), " +
                        "FOREIGN KEY(`serverId`) REFERENCES `servers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
                if (activeServerId != null) {
                    db.prepare(
                        "INSERT INTO `reading_positions_new` (serverId, itemId, cfi, localUpdatedAt) " +
                            "SELECT ?, itemId, cfi, localUpdatedAt FROM `reading_positions`"
                    ).use { stmt ->
                        stmt.bindText(1, activeServerId)
                        stmt.step()
                    }
                }
                db.execSQL("DROP TABLE `reading_positions`")
                db.execSQL("ALTER TABLE `reading_positions_new` RENAME TO `reading_positions`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_reading_positions_serverId` ON `reading_positions` (`serverId`)")
            }
        }

        val MIGRATION_19_20 = object : Migration(19, 20) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "ALTER TABLE `book_formatting_preferences` ADD COLUMN `showCurrentChapterLabel` INTEGER DEFAULT NULL"
                )
            }
        }

        // Servers are now identified by their ServerType (Audiobookshelf / Storyteller) in the UI,
        // so the URL-host-derived displayName column has no consumers. Drop it.
        val MIGRATION_20_21 = object : Migration(20, 21) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `servers_new` (" +
                        "`id` TEXT NOT NULL, " +
                        "`url` TEXT NOT NULL, " +
                        "`isActive` INTEGER NOT NULL, " +
                        "`insecureConnectionAllowed` INTEGER NOT NULL, " +
                        "`username` TEXT NOT NULL, " +
                        "`serverType` TEXT NOT NULL DEFAULT 'AUDIOBOOKSHELF', " +
                        "PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "INSERT INTO `servers_new` " +
                        "(id, url, isActive, insecureConnectionAllowed, username, serverType) " +
                        "SELECT id, url, isActive, insecureConnectionAllowed, username, serverType " +
                        "FROM `servers`"
                )
                db.execSQL("DROP TABLE `servers`")
                db.execSQL("ALTER TABLE `servers_new` RENAME TO `servers`")
            }
        }

        // Storyteller↔ABS matching (issue #36, ADR 0025). Two coupled changes:
        //
        // 1. `library_items` gains `isbn`/`asin` columns so the matcher can run Tier 1
        //    (exact identifier match) without joining a separate metadata table.
        // 2. New `readaloud_links` table records Confirmed pairings. The ABS-side PK
        //    reflects the natural multiplicity — each ABS item has at most one readaloud,
        //    but a single readaloud can be referenced from many ABS items (the same
        //    conceptual book regularly lives as both an ebook in a Books library and an
        //    audiobook stub in an Audiobooks library). FK-cascade on both server columns
        //    realises "Server removal cascade clears ReadaloudLink rows" from the AC.
        val MIGRATION_21_22 = object : Migration(21, 22) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE `library_items` ADD COLUMN `isbn` TEXT")
                db.execSQL("ALTER TABLE `library_items` ADD COLUMN `asin` TEXT")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `readaloud_links` (" +
                        "`absServerId` TEXT NOT NULL, " +
                        "`absLibraryItemId` TEXT NOT NULL, " +
                        "`storytellerServerId` TEXT NOT NULL, " +
                        "`storytellerBookId` TEXT NOT NULL, " +
                        "`state` TEXT NOT NULL DEFAULT 'CONFIRMED', " +
                        "`userConfirmed` INTEGER NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`absServerId`, `absLibraryItemId`), " +
                        "FOREIGN KEY(`storytellerServerId`) REFERENCES `servers`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE, " +
                        "FOREIGN KEY(`absServerId`) REFERENCES `servers`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_readaloud_links_storytellerServerId_storytellerBookId` " +
                        "ON `readaloud_links` (`storytellerServerId`, `storytellerBookId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_readaloud_links_storytellerServerId` " +
                        "ON `readaloud_links` (`storytellerServerId`)"
                )
            }
        }

        // Completes the ADR 0025 match ladder (issue #39). Two new tables back the review queue:
        //
        // 1. `readaloud_candidates` records Tier 3 fuzzy candidates awaiting user review — one
        //    row per (readaloud, ABS item) pair with the matcher's similarity score. Both
        //    server columns FK-cascade so candidates clear when either Server is removed.
        // 2. `readaloud_dismissals` records sticky user decisions: a per-book "don't ask again"
        //    (BOOK scope, empty ABS ids) and per-candidate dismissals (CANDIDATE scope). Only
        //    the Storyteller service FK-cascades; the ABS id is a sentinel for book scope.
        val MIGRATION_22_23 = object : Migration(22, 23) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `readaloud_candidates` (" +
                        "`storytellerServerId` TEXT NOT NULL, " +
                        "`storytellerBookId` TEXT NOT NULL, " +
                        "`absServerId` TEXT NOT NULL, " +
                        "`absLibraryItemId` TEXT NOT NULL, " +
                        "`score` REAL NOT NULL, " +
                        "PRIMARY KEY(`storytellerServerId`, `storytellerBookId`, `absServerId`, `absLibraryItemId`), " +
                        "FOREIGN KEY(`storytellerServerId`) REFERENCES `servers`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE, " +
                        "FOREIGN KEY(`absServerId`) REFERENCES `servers`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_readaloud_candidates_absServerId` " +
                        "ON `readaloud_candidates` (`absServerId`)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `readaloud_dismissals` (" +
                        "`storytellerServerId` TEXT NOT NULL, " +
                        "`storytellerBookId` TEXT NOT NULL, " +
                        "`scope` TEXT NOT NULL, " +
                        "`absServerId` TEXT NOT NULL, " +
                        "`absLibraryItemId` TEXT NOT NULL, " +
                        "PRIMARY KEY(`storytellerServerId`, `storytellerBookId`, `absServerId`, `absLibraryItemId`), " +
                        "FOREIGN KEY(`storytellerServerId`) REFERENCES `servers`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
            }
        }

        // Cross-EPUB character-position index cache (issue #38, ADR 0023). A standalone
        // local cache table keyed by the two source EPUBs' checksums — no foreign keys,
        // since a row is invalidated by a checksum change (keyed-lookup miss), not by any
        // Server lifecycle event.
        val MIGRATION_23_24 = object : Migration(23, 24) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `cross_epub_index` (" +
                        "`absEpubChecksum` TEXT NOT NULL, " +
                        "`storytellerEpubChecksum` TEXT NOT NULL, " +
                        "`perChapterMapsBlob` TEXT NOT NULL, " +
                        "`builtAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`absEpubChecksum`, `storytellerEpubChecksum`))"
                )
            }
        }

        // 24 → 25: the sync-ready Annotations store (ADR 0028 / ADR 0029). One table carries every
        // field the future W3C format + per-device-file merge needs — stable UUID identity,
        // origin/last-modified device ids, a `deleted` tombstone, the CFI range anchor, colour
        // token, nullable note, and the snippet + chapter href fallback. Scoped to the ABS
        // Library Item (serverId + itemId); FK-cascade on serverId clears rows when the server
        // is removed. v1 writes locally only — no sync target reads any of it yet.
        val MIGRATION_24_25 = object : Migration(24, 25) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `annotations` (" +
                        "`id` TEXT NOT NULL, " +
                        "`serverId` TEXT NOT NULL, " +
                        "`itemId` TEXT NOT NULL, " +
                        "`type` TEXT NOT NULL, " +
                        "`cfi` TEXT NOT NULL, " +
                        "`color` TEXT NOT NULL, " +
                        "`note` TEXT, " +
                        "`textSnippet` TEXT NOT NULL, " +
                        "`chapterHref` TEXT NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, " +
                        "`originDeviceId` TEXT NOT NULL, " +
                        "`lastModifiedByDeviceId` TEXT NOT NULL, " +
                        "`deleted` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`), " +
                        "FOREIGN KEY(`serverId`) REFERENCES `servers`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_annotations_serverId_itemId` " +
                        "ON `annotations` (`serverId`, `itemId`)"
                )
            }
        }

        // 25 → 26: key Library Items by (serverId, itemId) end-to-end (issue #81, ADR 0029).
        // Item ids are unique only within a Server — two Storyteller Services each emit "1", "2", …
        // — so itemId-alone keying collides. Recreate `library_items` with a `serverId` column and
        // a composite PK (serverId, id), backfilling serverId from each item's owning library
        // (libraryId → libraries.serverId); an FK to servers cascade-deletes a Server's items.
        // The series_items / collection_items join tables and book_formatting_preferences gain
        // `serverId` in their PKs, backfilled by resolving itemId → the recreated library_items.
        // Rows whose itemId no longer resolves to a surviving item (hence Server) are dropped as
        // orphans. `reading_positions`, `readaloud_*`, and `annotations` are already (serverId,
        // itemId)-keyed and untouched.
        val MIGRATION_25_26 = object : Migration(25, 26) {
            override fun migrate(db: SQLiteConnection) {
                // library_items: add serverId + composite PK, backfilled from the owning library.
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `library_items_new` (" +
                        "`serverId` TEXT NOT NULL, " +
                        "`id` TEXT NOT NULL, " +
                        "`libraryId` TEXT NOT NULL, " +
                        "`title` TEXT NOT NULL, " +
                        "`author` TEXT NOT NULL, " +
                        "`coverUrl` TEXT, " +
                        "`readingProgress` REAL NOT NULL, " +
                        "`ebookFileIno` TEXT, " +
                        "`ebookFormat` TEXT NOT NULL, " +
                        "`description` TEXT, " +
                        "`seriesName` TEXT, " +
                        "`publishedYear` TEXT, " +
                        "`genres` TEXT NOT NULL, " +
                        "`publisher` TEXT, " +
                        "`lastOpenedAt` INTEGER, " +
                        "`addedAt` INTEGER, " +
                        "`isbn` TEXT, " +
                        "`asin` TEXT, " +
                        "PRIMARY KEY(`serverId`, `id`), " +
                        "FOREIGN KEY(`serverId`) REFERENCES `servers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
                db.execSQL(
                    "INSERT INTO `library_items_new` " +
                        "(serverId, id, libraryId, title, author, coverUrl, readingProgress, ebookFileIno, " +
                        "ebookFormat, description, seriesName, publishedYear, genres, publisher, lastOpenedAt, addedAt, isbn, asin) " +
                        "SELECT lib.serverId, li.id, li.libraryId, li.title, li.author, li.coverUrl, li.readingProgress, " +
                        "li.ebookFileIno, li.ebookFormat, li.description, li.seriesName, li.publishedYear, li.genres, " +
                        "li.publisher, li.lastOpenedAt, li.addedAt, li.isbn, li.asin " +
                        "FROM `library_items` li JOIN `libraries` lib ON li.libraryId = lib.id"
                )
                db.execSQL("DROP TABLE `library_items`")
                db.execSQL("ALTER TABLE `library_items_new` RENAME TO `library_items`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_library_items_serverId` ON `library_items` (`serverId`)")

                // series_items: add serverId to the PK, resolved via the item's owning server.
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `series_items_new` (" +
                        "`seriesId` TEXT NOT NULL, " +
                        "`serverId` TEXT NOT NULL, " +
                        "`itemId` TEXT NOT NULL, " +
                        "`sequenceOrder` REAL NOT NULL, " +
                        "PRIMARY KEY(`seriesId`, `serverId`, `itemId`))"
                )
                db.execSQL(
                    "INSERT INTO `series_items_new` (seriesId, serverId, itemId, sequenceOrder) " +
                        "SELECT si.seriesId, li.serverId, si.itemId, si.sequenceOrder " +
                        "FROM `series_items` si JOIN `library_items` li ON si.itemId = li.id"
                )
                db.execSQL("DROP TABLE `series_items`")
                db.execSQL("ALTER TABLE `series_items_new` RENAME TO `series_items`")

                // collection_items: same treatment.
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `collection_items_new` (" +
                        "`collectionId` TEXT NOT NULL, " +
                        "`serverId` TEXT NOT NULL, " +
                        "`itemId` TEXT NOT NULL, " +
                        "PRIMARY KEY(`collectionId`, `serverId`, `itemId`))"
                )
                db.execSQL(
                    "INSERT INTO `collection_items_new` (collectionId, serverId, itemId) " +
                        "SELECT ci.collectionId, li.serverId, ci.itemId " +
                        "FROM `collection_items` ci JOIN `library_items` li ON ci.itemId = li.id"
                )
                db.execSQL("DROP TABLE `collection_items`")
                db.execSQL("ALTER TABLE `collection_items_new` RENAME TO `collection_items`")

                // book_formatting_preferences: add serverId + composite PK for identity (still
                // per-device, never synced). Backfill via the item's owning server; orphans drop.
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `book_formatting_preferences_new` (" +
                        "`serverId` TEXT NOT NULL, " +
                        "`itemId` TEXT NOT NULL, " +
                        "`fontSize` REAL, " +
                        "`theme` TEXT, " +
                        "`fontFamily` TEXT, " +
                        "`lineSpacing` REAL, " +
                        "`margins` REAL, " +
                        "`orientation` TEXT, " +
                        "`showChapterMap` INTEGER, " +
                        "`showReadingProgressLabels` INTEGER, " +
                        "`showCurrentChapterLabel` INTEGER, " +
                        "`doublePageSpread` INTEGER, " +
                        "`justifyText` INTEGER, " +
                        "PRIMARY KEY(`serverId`, `itemId`), " +
                        "FOREIGN KEY(`serverId`) REFERENCES `servers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
                db.execSQL(
                    "INSERT INTO `book_formatting_preferences_new` " +
                        "(serverId, itemId, fontSize, theme, fontFamily, lineSpacing, margins, orientation, " +
                        "showChapterMap, showReadingProgressLabels, showCurrentChapterLabel, doublePageSpread, justifyText) " +
                        "SELECT li.serverId, bfp.itemId, bfp.fontSize, bfp.theme, bfp.fontFamily, bfp.lineSpacing, " +
                        "bfp.margins, bfp.orientation, bfp.showChapterMap, bfp.showReadingProgressLabels, " +
                        "bfp.showCurrentChapterLabel, bfp.doublePageSpread, bfp.justifyText " +
                        "FROM `book_formatting_preferences` bfp JOIN `library_items` li ON bfp.itemId = li.id"
                )
                db.execSQL("DROP TABLE `book_formatting_preferences`")
                db.execSQL("ALTER TABLE `book_formatting_preferences_new` RENAME TO `book_formatting_preferences`")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_book_formatting_preferences_serverId` " +
                        "ON `book_formatting_preferences` (`serverId`)"
                )
            }
        }

        // Per-device readaloud resume position so narration resumes where it stopped after leaving
        // and re-entering a book. Keyed like reading_positions; never synced.
        val MIGRATION_26_27 = object : Migration(26, 27) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `readaloud_resume_positions` (" +
                        "`serverId` TEXT NOT NULL, " +
                        "`itemId` TEXT NOT NULL, " +
                        "`href` TEXT NOT NULL, " +
                        "`progression` REAL, " +
                        "`fragmentRef` TEXT, " +
                        "`localUpdatedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`serverId`, `itemId`), " +
                        "FOREIGN KEY(`serverId`) REFERENCES `servers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_readaloud_resume_positions_serverId` " +
                        "ON `readaloud_resume_positions` (`serverId`)"
                )
            }
        }

        // Adds the book's `language` to `library_items` (ABS metadata.language), surfaced on the
        // Library Item Detail Screen and used as a Filtered Books facet (ADR 0033). Nullable — books
        // with no language set carry NULL.
        val MIGRATION_27_28 = object : Migration(27, 28) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE `library_items` ADD COLUMN `language` TEXT")
            }
        }

        // 28 → 29: record whether an ABS Library Item carries audio. `hasAudio` decides which matched
        // item is the audio target — possibly a different item than the ebook being read when a
        // library splits ebooks and audiobooks (ADR 0023). Defaults to 0; refreshed from ABS
        // (`numAudioFiles`/`numTracks`) on every library sync.
        val MIGRATION_28_29 = object : Migration(28, 29) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE `library_items` ADD COLUMN `hasAudio` INTEGER NOT NULL DEFAULT 0")
            }
        }

        // 29 → 30: the matched audiobook's total length, sent with audiobook progress so ABS reports
        // a real percentage rather than 0%. Defaults to 0; refreshed from ABS `duration` on every
        // library sync. Separate from 28 → 29 so a device already at v29 (which only added hasAudio)
        // upgrades cleanly instead of mismatching the schema.
        val MIGRATION_29_30 = object : Migration(29, 30) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE `library_items` ADD COLUMN `audioDurationSec` REAL NOT NULL DEFAULT 0")
            }
        }

        // Re-keys `libraries` from (id) to (serverId, id). Library ids are unique only within an
        // Audiobookshelf instance, so two Servers pointing at the same instance emit identical ids
        // (issue #113); the bare-id PK let one Server's libraries overwrite the other's. Adds the
        // serverId FK-cascade (libraries previously relied on manual cleanup in ServerRepository)
        // and a serverId index, matching `library_items`. Orphan rows whose serverId no longer
        // references a Server are dropped so the new FK holds.
        val MIGRATION_30_31 = object : Migration(30, 31) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `libraries_new` (" +
                        "`id` TEXT NOT NULL, " +
                        "`name` TEXT NOT NULL, " +
                        "`mediaType` TEXT NOT NULL, " +
                        "`serverId` TEXT NOT NULL, " +
                        "`isUnsupported` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`serverId`, `id`), " +
                        "FOREIGN KEY(`serverId`) REFERENCES `servers`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
                db.execSQL(
                    "INSERT INTO `libraries_new` (id, name, mediaType, serverId, isUnsupported) " +
                        "SELECT id, name, mediaType, serverId, isUnsupported FROM `libraries` " +
                        "WHERE serverId IN (SELECT id FROM `servers`)"
                )
                db.execSQL("DROP TABLE `libraries`")
                db.execSQL("ALTER TABLE `libraries_new` RENAME TO `libraries`")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_libraries_serverId` ON `libraries` (`serverId`)"
                )
            }
        }

        // Per-book audio playback settings (ADR 0040). Device-local, never synced. Keyed by a resolved
        // audio identity (serverId, bookId) — the linked audiobook's ABS id when present, else the
        // Storyteller readaloud id — so a Readaloud and its audiobook share one record. serverId
        // FK-cascades. `speed` is nullable; a row exists only when the user overrides the 1x default.
        val MIGRATION_31_32 = object : Migration(31, 32) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `audio_playback_preferences` (" +
                        "`serverId` TEXT NOT NULL, " +
                        "`bookId` TEXT NOT NULL, " +
                        "`speed` REAL, " +
                        "PRIMARY KEY(`serverId`, `bookId`), " +
                        "FOREIGN KEY(`serverId`) REFERENCES `servers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_audio_playback_preferences_serverId` " +
                        "ON `audio_playback_preferences` (`serverId`)"
                )
            }
        }

        // Durable local audiobook listen position (ADR 0035): book-absolute seconds + the wall-clock
        // it was last set at, keyed by (serverId, itemId) with serverId FK-cascade — mirrors
        // `reading_positions`. Server-synced (a last-update-wins peer against ABS), unlike the
        // device-local readaloud resume table.
        val MIGRATION_32_33 = object : Migration(32, 33) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `audiobook_positions` (" +
                        "`serverId` TEXT NOT NULL, " +
                        "`itemId` TEXT NOT NULL, " +
                        "`positionSec` REAL NOT NULL, " +
                        "`localUpdatedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`serverId`, `itemId`), " +
                        "FOREIGN KEY(`serverId`) REFERENCES `servers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_audiobook_positions_serverId` " +
                        "ON `audiobook_positions` (`serverId`)"
                )
            }
        }

        // Durable offline-reconcile marker (ADR 0036): add `lastSyncedAt` to both position tables.
        // A row is dirty when localUpdatedAt > lastSyncedAt; the sweep worker pushes dirty rows when
        // online. Default 0 ⇒ every existing row is dirty once and reconciled GET-before-PATCH (safe).
        val MIGRATION_33_34 = object : Migration(33, 34) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "ALTER TABLE `reading_positions` ADD COLUMN `lastSyncedAt` INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "ALTER TABLE `audiobook_positions` ADD COLUMN `lastSyncedAt` INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        val MIGRATION_35_36 = object : Migration(35, 36) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE `book_formatting_preferences` ADD COLUMN `showReadingTimeEstimate` INTEGER DEFAULT NULL")
            }
        }

        // Adds text context columns to annotations so the rendering Locator can disambiguate
        // multiple occurrences of the same word on a page (Readium's text-search uses before/after).
        val MIGRATION_36_37 = object : Migration(36, 37) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE `annotations` ADD COLUMN `textBefore` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `annotations` ADD COLUMN `textAfter` TEXT NOT NULL DEFAULT ''")
            }
        }

        // Adds three positional + display fields to annotations (issue #73):
        // - `spineIndex` — zero-based spine position, for cross-chapter sort order in the panel.
        // - `progression` — within-chapter fractional offset (0.0–1.0), for intra-chapter order.
        // - `bookmarkTitle` — user-editable label on BOOKMARK type annotations.
        val MIGRATION_37_38 = object : Migration(37, 38) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE `annotations` ADD COLUMN `spineIndex` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `annotations` ADD COLUMN `progression` REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE `annotations` ADD COLUMN `bookmarkTitle` TEXT NOT NULL DEFAULT ''")
            }
        }

        // Audiobook bookmarks (a COLLECTION of titled book-absolute positions per item, unlike the
        // single-value audiobook_positions). Dirty-tracking + soft-delete mirror ADR 0036. serverId
        // FK-cascades; indexed by serverId and (serverId, itemId) for per-item lookups.
        val MIGRATION_34_35 = object : Migration(34, 35) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `audiobook_bookmarks` (" +
                        "`id` TEXT NOT NULL, " +
                        "`serverId` TEXT NOT NULL, " +
                        "`itemId` TEXT NOT NULL, " +
                        "`positionSec` REAL NOT NULL, " +
                        "`title` TEXT NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, " +
                        "`localUpdatedAt` INTEGER NOT NULL, " +
                        "`lastSyncedAt` INTEGER NOT NULL, " +
                        "`deleted` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`), " +
                        "FOREIGN KEY(`serverId`) REFERENCES `servers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_audiobook_bookmarks_serverId` " +
                        "ON `audiobook_bookmarks` (`serverId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_audiobook_bookmarks_serverId_itemId` " +
                        "ON `audiobook_bookmarks` (`serverId`, `itemId`)"
                )
            }
        }

        // ADR 0040: persist the streaming identity verdict on each readaloud link.
        val MIGRATION_38_39 = object : Migration(38, 39) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "ALTER TABLE `readaloud_links` ADD COLUMN `identityResult` TEXT NOT NULL DEFAULT 'UNKNOWN'"
                )
            }
        }

        // Store the ABS-reported finish timestamp so the Completed section can sort by
        // most-recently-finished (matching ABS's own ordering) instead of alphabetically.
        val MIGRATION_39_40 = object : Migration(39, 40) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE `library_items` ADD COLUMN `finishedAt` INTEGER")
            }
        }

        // Annotation sync namespace = ABS `/api/me` user.id. The local servers.id (per-device
        // UUID) cannot serve as the WebDAV path key because two devices pointing at the same
        // ABS server mint different ids, hiding each other's annotation files. Nullable so
        // existing rows survive the migration; backfilled on the next successful /api/me call.
        val MIGRATION_41_42 = object : Migration(41, 42) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE `servers` ADD COLUMN `absUserId` TEXT")
            }
        }

        // ADR 0043: per-row dirty bit `lastSyncedAt`. A row is dirty when `updatedAt > lastSyncedAt`.
        // Default 0 ⇒ pre-existing rows are dirty until the first sweep stamps them — safe because the
        // W3C per-device-file format is idempotent (LWW by (uuid, updatedAt) on the receiver).
        val MIGRATION_42_43 = object : Migration(42, 43) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE `annotations` ADD COLUMN `lastSyncedAt` INTEGER NOT NULL DEFAULT 0")
            }
        }

        // Annotations reading view gets its own formatting-prefs chain, independent from the
        // full-book reader. Add `scope` to book_formatting_preferences' PK so a book can carry
        // two rows — one per FormattingScope. Existing rows are the full-book prefs, backfilled to
        // scope='FullBook'. Rebuild the table (Room migration pattern for PK changes) preserving
        // every other column verbatim. Runs after MIGRATION_43_44 (Server → Source rename), so
        // the column is `sourceId` and the FK targets `sources(id)`.
        val MIGRATION_44_45 = object : Migration(44, 45) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `book_formatting_preferences_new` (" +
                        "`sourceId` TEXT NOT NULL, " +
                        "`itemId` TEXT NOT NULL, " +
                        "`scope` TEXT NOT NULL, " +
                        "`fontSize` REAL, " +
                        "`theme` TEXT, " +
                        "`fontFamily` TEXT, " +
                        "`lineSpacing` REAL, " +
                        "`margins` REAL, " +
                        "`orientation` TEXT, " +
                        "`showChapterMap` INTEGER, " +
                        "`showReadingProgressLabels` INTEGER, " +
                        "`showCurrentChapterLabel` INTEGER, " +
                        "`doublePageSpread` INTEGER, " +
                        "`justifyText` INTEGER, " +
                        "`showReadingTimeEstimate` INTEGER, " +
                        "PRIMARY KEY(`sourceId`, `itemId`, `scope`), " +
                        "FOREIGN KEY(`sourceId`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
                db.execSQL(
                    "INSERT INTO `book_formatting_preferences_new` " +
                        "(sourceId, itemId, scope, fontSize, theme, fontFamily, lineSpacing, margins, " +
                        "orientation, showChapterMap, showReadingProgressLabels, showCurrentChapterLabel, " +
                        "doublePageSpread, justifyText, showReadingTimeEstimate) " +
                        "SELECT sourceId, itemId, 'FullBook', fontSize, theme, fontFamily, lineSpacing, " +
                        "margins, orientation, showChapterMap, showReadingProgressLabels, " +
                        "showCurrentChapterLabel, doublePageSpread, justifyText, showReadingTimeEstimate " +
                        "FROM `book_formatting_preferences`"
                )
                db.execSQL("DROP TABLE `book_formatting_preferences`")
                db.execSQL("ALTER TABLE `book_formatting_preferences_new` RENAME TO `book_formatting_preferences`")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_book_formatting_preferences_sourceId` " +
                        "ON `book_formatting_preferences` (`sourceId`)"
                )
            }
        }

        // TOC and audiobook-chapter caches keyed by (serverId, itemId). No foreign-key cascade —
        // cache rows are invalidated by a content-change check (ebookFileIno mismatch), not by
        // Server lifecycle events. Both tables store their list data as JSON blobs.
        val MIGRATION_40_41 = object : Migration(40, 41) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `toc_cache` (" +
                        "`serverId` TEXT NOT NULL, " +
                        "`itemId` TEXT NOT NULL, " +
                        "`ebookFileIno` TEXT NOT NULL, " +
                        "`entriesJson` TEXT NOT NULL, " +
                        "PRIMARY KEY(`serverId`, `itemId`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `audiobook_chapter_cache` (" +
                        "`serverId` TEXT NOT NULL, " +
                        "`itemId` TEXT NOT NULL, " +
                        "`chaptersJson` TEXT NOT NULL, " +
                        "PRIMARY KEY(`serverId`, `itemId`))"
                )
            }
        }

        // ADR 0049 (issue #432), Task 3: Server→Source rename at the schema level. Renames
        // `servers` → `sources`, adding a `type` column backfilled to 'ABS' for every existing
        // row (Storyteller row extraction is #441, tracked separately — intentionally NOT done
        // here). Renames `serverId` → `sourceId` on every carrying table, and
        // `absServerId`/`storytellerServerId` → `absSourceId`/`storytellerSourceId` on the three
        // readaloud tables. Every table is fully recreated (rename-column isn't supported by
        // SQLite's ALTER TABLE for FK-bearing tables pre-3.25 semantics we rely on elsewhere), so
        // foreign-key checks are suspended for the duration and every index is recreated under
        // the new column names.
        val MIGRATION_43_44 = object : Migration(43, 44) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("PRAGMA foreign_keys=OFF")
                try {
                    // --- servers -> sources (must land first; every FK below targets sources(id)) ---
                    db.execSQL(
                        "CREATE TABLE `sources` (" +
                            "`id` TEXT NOT NULL, " +
                            "`url` TEXT NOT NULL, " +
                            "`isActive` INTEGER NOT NULL, " +
                            "`insecureConnectionAllowed` INTEGER NOT NULL, " +
                            "`username` TEXT NOT NULL, " +
                            "`serverType` TEXT NOT NULL, " +
                            "`absUserId` TEXT, " +
                            "`type` TEXT NOT NULL DEFAULT 'ABS', " +
                            "PRIMARY KEY(`id`))"
                    )
                    db.execSQL(
                        "INSERT INTO `sources` (`id`, `url`, `isActive`, `insecureConnectionAllowed`, `username`, `serverType`, `absUserId`, `type`) " +
                            "SELECT `id`, `url`, `isActive`, `insecureConnectionAllowed`, `username`, `serverType`, `absUserId`, 'ABS' FROM `servers`"
                    )
                    db.execSQL("DROP TABLE `servers`")

                    // --- libraries ---
                    db.execSQL(
                        "CREATE TABLE `libraries_new` (" +
                            "`id` TEXT NOT NULL, " +
                            "`name` TEXT NOT NULL, " +
                            "`mediaType` TEXT NOT NULL, " +
                            "`sourceId` TEXT NOT NULL, " +
                            "`isUnsupported` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`sourceId`, `id`), " +
                            "FOREIGN KEY(`sourceId`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                    )
                    db.execSQL(
                        "INSERT INTO `libraries_new` (`id`, `name`, `mediaType`, `sourceId`, `isUnsupported`) " +
                            "SELECT `id`, `name`, `mediaType`, `serverId`, `isUnsupported` FROM `libraries`"
                    )
                    db.execSQL("DROP TABLE `libraries`")
                    db.execSQL("ALTER TABLE `libraries_new` RENAME TO `libraries`")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_libraries_sourceId` ON `libraries` (`sourceId`)")

                    // --- library_items ---
                    db.execSQL(
                        "CREATE TABLE `library_items_new` (" +
                            "`sourceId` TEXT NOT NULL, " +
                            "`id` TEXT NOT NULL, " +
                            "`libraryId` TEXT NOT NULL, " +
                            "`title` TEXT NOT NULL, " +
                            "`author` TEXT NOT NULL, " +
                            "`coverUrl` TEXT, " +
                            "`readingProgress` REAL NOT NULL, " +
                            "`ebookFileIno` TEXT, " +
                            "`ebookFormat` TEXT NOT NULL, " +
                            "`hasAudio` INTEGER NOT NULL, " +
                            "`audioDurationSec` REAL NOT NULL, " +
                            "`description` TEXT, " +
                            "`seriesName` TEXT, " +
                            "`publishedYear` TEXT, " +
                            "`genres` TEXT NOT NULL, " +
                            "`publisher` TEXT, " +
                            "`language` TEXT, " +
                            "`lastOpenedAt` INTEGER, " +
                            // NOT NULL: every Source is required to stamp a real timestamp. This
                            // migration DDL was amended in v53 (pre-ship) to enforce it; dev DBs
                            // migrating through here backfill NULL rows with 0 via COALESCE below.
                            "`addedAt` INTEGER NOT NULL, " +
                            "`isbn` TEXT, " +
                            "`asin` TEXT, " +
                            "`finishedAt` INTEGER, " +
                            "PRIMARY KEY(`sourceId`, `id`), " +
                            "FOREIGN KEY(`sourceId`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                    )
                    db.execSQL(
                        "INSERT INTO `library_items_new` (`sourceId`, `id`, `libraryId`, `title`, `author`, `coverUrl`, `readingProgress`, `ebookFileIno`, " +
                            "`ebookFormat`, `hasAudio`, `audioDurationSec`, `description`, `seriesName`, `publishedYear`, `genres`, `publisher`, `language`, " +
                            "`lastOpenedAt`, `addedAt`, `isbn`, `asin`, `finishedAt`) " +
                            "SELECT `serverId`, `id`, `libraryId`, `title`, `author`, `coverUrl`, `readingProgress`, `ebookFileIno`, `ebookFormat`, `hasAudio`, `audioDurationSec`, `description`, `seriesName`, `publishedYear`, `genres`, `publisher`, `language`, `lastOpenedAt`, COALESCE(`addedAt`, 0), `isbn`, `asin`, `finishedAt` FROM `library_items`"
                    )
                    db.execSQL("DROP TABLE `library_items`")
                    db.execSQL("ALTER TABLE `library_items_new` RENAME TO `library_items`")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_library_items_sourceId` ON `library_items` (`sourceId`)")

                    // --- series_items --- (no FK in v43, composite PK only)
                    db.execSQL(
                        "CREATE TABLE `series_items_new` (" +
                            "`seriesId` TEXT NOT NULL, " +
                            "`sourceId` TEXT NOT NULL, " +
                            "`itemId` TEXT NOT NULL, " +
                            "`sequenceOrder` REAL NOT NULL, " +
                            "PRIMARY KEY(`seriesId`, `sourceId`, `itemId`))"
                    )
                    db.execSQL(
                        "INSERT INTO `series_items_new` (`seriesId`, `sourceId`, `itemId`, `sequenceOrder`) " +
                            "SELECT `seriesId`, `serverId`, `itemId`, `sequenceOrder` FROM `series_items`"
                    )
                    db.execSQL("DROP TABLE `series_items`")
                    db.execSQL("ALTER TABLE `series_items_new` RENAME TO `series_items`")

                    // --- collection_items --- (no FK in v43, composite PK only)
                    db.execSQL(
                        "CREATE TABLE `collection_items_new` (" +
                            "`collectionId` TEXT NOT NULL, " +
                            "`sourceId` TEXT NOT NULL, " +
                            "`itemId` TEXT NOT NULL, " +
                            "PRIMARY KEY(`collectionId`, `sourceId`, `itemId`))"
                    )
                    db.execSQL(
                        "INSERT INTO `collection_items_new` (`collectionId`, `sourceId`, `itemId`) " +
                            "SELECT `collectionId`, `serverId`, `itemId` FROM `collection_items`"
                    )
                    db.execSQL("DROP TABLE `collection_items`")
                    db.execSQL("ALTER TABLE `collection_items_new` RENAME TO `collection_items`")

                    // --- reading_positions ---
                    db.execSQL(
                        "CREATE TABLE `reading_positions_new` (" +
                            "`sourceId` TEXT NOT NULL, " +
                            "`itemId` TEXT NOT NULL, " +
                            "`cfi` TEXT NOT NULL, " +
                            "`localUpdatedAt` INTEGER NOT NULL, " +
                            "`lastSyncedAt` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`sourceId`, `itemId`), " +
                            "FOREIGN KEY(`sourceId`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                    )
                    db.execSQL(
                        "INSERT INTO `reading_positions_new` (`sourceId`, `itemId`, `cfi`, `localUpdatedAt`, `lastSyncedAt`) " +
                            "SELECT `serverId`, `itemId`, `cfi`, `localUpdatedAt`, `lastSyncedAt` FROM `reading_positions`"
                    )
                    db.execSQL("DROP TABLE `reading_positions`")
                    db.execSQL("ALTER TABLE `reading_positions_new` RENAME TO `reading_positions`")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_reading_positions_sourceId` ON `reading_positions` (`sourceId`)")

                    // --- book_formatting_preferences ---
                    db.execSQL(
                        "CREATE TABLE `book_formatting_preferences_new` (" +
                            "`sourceId` TEXT NOT NULL, " +
                            "`itemId` TEXT NOT NULL, " +
                            "`fontSize` REAL, " +
                            "`theme` TEXT, " +
                            "`fontFamily` TEXT, " +
                            "`lineSpacing` REAL, " +
                            "`margins` REAL, " +
                            "`orientation` TEXT, " +
                            "`showChapterMap` INTEGER, " +
                            "`showReadingProgressLabels` INTEGER, " +
                            "`showCurrentChapterLabel` INTEGER, " +
                            "`doublePageSpread` INTEGER, " +
                            "`justifyText` INTEGER, " +
                            "`showReadingTimeEstimate` INTEGER, " +
                            "PRIMARY KEY(`sourceId`, `itemId`), " +
                            "FOREIGN KEY(`sourceId`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                    )
                    db.execSQL(
                        "INSERT INTO `book_formatting_preferences_new` (`sourceId`, `itemId`, `fontSize`, `theme`, `fontFamily`, `lineSpacing`, `margins`, " +
                            "`orientation`, `showChapterMap`, `showReadingProgressLabels`, `showCurrentChapterLabel`, `doublePageSpread`, `justifyText`, " +
                            "`showReadingTimeEstimate`) " +
                            "SELECT `serverId`, `itemId`, `fontSize`, `theme`, `fontFamily`, `lineSpacing`, `margins`, `orientation`, `showChapterMap`, `showReadingProgressLabels`, `showCurrentChapterLabel`, `doublePageSpread`, `justifyText`, `showReadingTimeEstimate` FROM `book_formatting_preferences`"
                    )
                    db.execSQL("DROP TABLE `book_formatting_preferences`")
                    db.execSQL("ALTER TABLE `book_formatting_preferences_new` RENAME TO `book_formatting_preferences`")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_book_formatting_preferences_sourceId` ON `book_formatting_preferences` (`sourceId`)")

                    // --- annotations ---
                    db.execSQL(
                        "CREATE TABLE `annotations_new` (" +
                            "`id` TEXT NOT NULL, " +
                            "`sourceId` TEXT NOT NULL, " +
                            "`itemId` TEXT NOT NULL, " +
                            "`type` TEXT NOT NULL, " +
                            "`cfi` TEXT NOT NULL, " +
                            "`color` TEXT NOT NULL, " +
                            "`note` TEXT, " +
                            "`textSnippet` TEXT NOT NULL, " +
                            "`textBefore` TEXT NOT NULL, " +
                            "`textAfter` TEXT NOT NULL, " +
                            "`chapterHref` TEXT NOT NULL, " +
                            "`spineIndex` INTEGER NOT NULL, " +
                            "`progression` REAL NOT NULL, " +
                            "`bookmarkTitle` TEXT NOT NULL, " +
                            "`createdAt` INTEGER NOT NULL, " +
                            "`updatedAt` INTEGER NOT NULL, " +
                            "`originDeviceId` TEXT NOT NULL, " +
                            "`lastModifiedByDeviceId` TEXT NOT NULL, " +
                            "`deleted` INTEGER NOT NULL, " +
                            "`lastSyncedAt` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`id`), " +
                            "FOREIGN KEY(`sourceId`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                    )
                    db.execSQL(
                        "INSERT INTO `annotations_new` (`id`, `sourceId`, `itemId`, `type`, `cfi`, `color`, `note`, `textSnippet`, `textBefore`, " +
                            "`textAfter`, `chapterHref`, `spineIndex`, `progression`, `bookmarkTitle`, `createdAt`, `updatedAt`, `originDeviceId`, " +
                            "`lastModifiedByDeviceId`, `deleted`, `lastSyncedAt`) " +
                            "SELECT `id`, `serverId`, `itemId`, `type`, `cfi`, `color`, `note`, `textSnippet`, `textBefore`, `textAfter`, `chapterHref`, `spineIndex`, `progression`, `bookmarkTitle`, `createdAt`, `updatedAt`, `originDeviceId`, `lastModifiedByDeviceId`, `deleted`, `lastSyncedAt` FROM `annotations`"
                    )
                    db.execSQL("DROP TABLE `annotations`")
                    db.execSQL("ALTER TABLE `annotations_new` RENAME TO `annotations`")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_annotations_sourceId_itemId` ON `annotations` (`sourceId`, `itemId`)")

                    // --- readaloud_resume_positions ---
                    db.execSQL(
                        "CREATE TABLE `readaloud_resume_positions_new` (" +
                            "`sourceId` TEXT NOT NULL, " +
                            "`itemId` TEXT NOT NULL, " +
                            "`href` TEXT NOT NULL, " +
                            "`progression` REAL, " +
                            "`fragmentRef` TEXT, " +
                            "`localUpdatedAt` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`sourceId`, `itemId`), " +
                            "FOREIGN KEY(`sourceId`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                    )
                    db.execSQL(
                        "INSERT INTO `readaloud_resume_positions_new` (`sourceId`, `itemId`, `href`, `progression`, `fragmentRef`, `localUpdatedAt`) " +
                            "SELECT `serverId`, `itemId`, `href`, `progression`, `fragmentRef`, `localUpdatedAt` FROM `readaloud_resume_positions`"
                    )
                    db.execSQL("DROP TABLE `readaloud_resume_positions`")
                    db.execSQL("ALTER TABLE `readaloud_resume_positions_new` RENAME TO `readaloud_resume_positions`")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_readaloud_resume_positions_sourceId` ON `readaloud_resume_positions` (`sourceId`)")

                    // --- audio_playback_preferences ---
                    db.execSQL(
                        "CREATE TABLE `audio_playback_preferences_new` (" +
                            "`sourceId` TEXT NOT NULL, " +
                            "`bookId` TEXT NOT NULL, " +
                            "`speed` REAL, " +
                            "PRIMARY KEY(`sourceId`, `bookId`), " +
                            "FOREIGN KEY(`sourceId`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                    )
                    db.execSQL(
                        "INSERT INTO `audio_playback_preferences_new` (`sourceId`, `bookId`, `speed`) " +
                            "SELECT `serverId`, `bookId`, `speed` FROM `audio_playback_preferences`"
                    )
                    db.execSQL("DROP TABLE `audio_playback_preferences`")
                    db.execSQL("ALTER TABLE `audio_playback_preferences_new` RENAME TO `audio_playback_preferences`")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_audio_playback_preferences_sourceId` ON `audio_playback_preferences` (`sourceId`)")

                    // --- audiobook_positions ---
                    db.execSQL(
                        "CREATE TABLE `audiobook_positions_new` (" +
                            "`sourceId` TEXT NOT NULL, " +
                            "`itemId` TEXT NOT NULL, " +
                            "`positionSec` REAL NOT NULL, " +
                            "`localUpdatedAt` INTEGER NOT NULL, " +
                            "`lastSyncedAt` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`sourceId`, `itemId`), " +
                            "FOREIGN KEY(`sourceId`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                    )
                    db.execSQL(
                        "INSERT INTO `audiobook_positions_new` (`sourceId`, `itemId`, `positionSec`, `localUpdatedAt`, `lastSyncedAt`) " +
                            "SELECT `serverId`, `itemId`, `positionSec`, `localUpdatedAt`, `lastSyncedAt` FROM `audiobook_positions`"
                    )
                    db.execSQL("DROP TABLE `audiobook_positions`")
                    db.execSQL("ALTER TABLE `audiobook_positions_new` RENAME TO `audiobook_positions`")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_audiobook_positions_sourceId` ON `audiobook_positions` (`sourceId`)")

                    // --- audiobook_bookmarks ---
                    db.execSQL(
                        "CREATE TABLE `audiobook_bookmarks_new` (" +
                            "`id` TEXT NOT NULL, " +
                            "`sourceId` TEXT NOT NULL, " +
                            "`itemId` TEXT NOT NULL, " +
                            "`positionSec` REAL NOT NULL, " +
                            "`title` TEXT NOT NULL, " +
                            "`createdAt` INTEGER NOT NULL, " +
                            "`localUpdatedAt` INTEGER NOT NULL, " +
                            "`lastSyncedAt` INTEGER NOT NULL, " +
                            "`deleted` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`id`), " +
                            "FOREIGN KEY(`sourceId`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                    )
                    db.execSQL(
                        "INSERT INTO `audiobook_bookmarks_new` (`id`, `sourceId`, `itemId`, `positionSec`, `title`, `createdAt`, `localUpdatedAt`, " +
                            "`lastSyncedAt`, `deleted`) " +
                            "SELECT `id`, `serverId`, `itemId`, `positionSec`, `title`, `createdAt`, `localUpdatedAt`, `lastSyncedAt`, `deleted` FROM `audiobook_bookmarks`"
                    )
                    db.execSQL("DROP TABLE `audiobook_bookmarks`")
                    db.execSQL("ALTER TABLE `audiobook_bookmarks_new` RENAME TO `audiobook_bookmarks`")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_audiobook_bookmarks_sourceId` ON `audiobook_bookmarks` (`sourceId`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_audiobook_bookmarks_sourceId_itemId` ON `audiobook_bookmarks` (`sourceId`, `itemId`)")

                    // --- toc_cache --- (no FK in v43, composite PK only)
                    db.execSQL(
                        "CREATE TABLE `toc_cache_new` (" +
                            "`sourceId` TEXT NOT NULL, " +
                            "`itemId` TEXT NOT NULL, " +
                            "`ebookFileIno` TEXT NOT NULL, " +
                            "`entriesJson` TEXT NOT NULL, " +
                            "PRIMARY KEY(`sourceId`, `itemId`))"
                    )
                    db.execSQL(
                        "INSERT INTO `toc_cache_new` (`sourceId`, `itemId`, `ebookFileIno`, `entriesJson`) " +
                            "SELECT `serverId`, `itemId`, `ebookFileIno`, `entriesJson` FROM `toc_cache`"
                    )
                    db.execSQL("DROP TABLE `toc_cache`")
                    db.execSQL("ALTER TABLE `toc_cache_new` RENAME TO `toc_cache`")

                    // --- audiobook_chapter_cache --- (no FK in v43, composite PK only)
                    db.execSQL(
                        "CREATE TABLE `audiobook_chapter_cache_new` (" +
                            "`sourceId` TEXT NOT NULL, " +
                            "`itemId` TEXT NOT NULL, " +
                            "`chaptersJson` TEXT NOT NULL, " +
                            "PRIMARY KEY(`sourceId`, `itemId`))"
                    )
                    db.execSQL(
                        "INSERT INTO `audiobook_chapter_cache_new` (`sourceId`, `itemId`, `chaptersJson`) " +
                            "SELECT `serverId`, `itemId`, `chaptersJson` FROM `audiobook_chapter_cache`"
                    )
                    db.execSQL("DROP TABLE `audiobook_chapter_cache`")
                    db.execSQL("ALTER TABLE `audiobook_chapter_cache_new` RENAME TO `audiobook_chapter_cache`")

                    // --- readaloud_links ---
                    db.execSQL(
                        "CREATE TABLE `readaloud_links_new` (" +
                            "`absSourceId` TEXT NOT NULL, " +
                            "`absLibraryItemId` TEXT NOT NULL, " +
                            "`storytellerSourceId` TEXT NOT NULL, " +
                            "`storytellerBookId` TEXT NOT NULL, " +
                            "`state` TEXT NOT NULL, " +
                            "`userConfirmed` INTEGER NOT NULL, " +
                            "`createdAt` INTEGER NOT NULL, " +
                            "`updatedAt` INTEGER NOT NULL, " +
                            "`identityResult` TEXT NOT NULL, " +
                            "PRIMARY KEY(`absSourceId`, `absLibraryItemId`), " +
                            "FOREIGN KEY(`storytellerSourceId`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                            "FOREIGN KEY(`absSourceId`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                    )
                    db.execSQL(
                        "INSERT INTO `readaloud_links_new` (`absSourceId`, `absLibraryItemId`, `storytellerSourceId`, `storytellerBookId`, `state`, " +
                            "`userConfirmed`, `createdAt`, `updatedAt`, `identityResult`) " +
                            "SELECT `absServerId`, `absLibraryItemId`, `storytellerServerId`, `storytellerBookId`, `state`, `userConfirmed`, `createdAt`, `updatedAt`, `identityResult` FROM `readaloud_links`"
                    )
                    db.execSQL("DROP TABLE `readaloud_links`")
                    db.execSQL("ALTER TABLE `readaloud_links_new` RENAME TO `readaloud_links`")
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_readaloud_links_storytellerSourceId_storytellerBookId` ON `readaloud_links` " +
                            "(`storytellerSourceId`, `storytellerBookId`)",
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_readaloud_links_storytellerSourceId` ON `readaloud_links` (`storytellerSourceId`)")

                    // --- readaloud_candidates ---
                    db.execSQL(
                        "CREATE TABLE `readaloud_candidates_new` (" +
                            "`storytellerSourceId` TEXT NOT NULL, " +
                            "`storytellerBookId` TEXT NOT NULL, " +
                            "`absSourceId` TEXT NOT NULL, " +
                            "`absLibraryItemId` TEXT NOT NULL, " +
                            "`score` REAL NOT NULL, " +
                            "PRIMARY KEY(`storytellerSourceId`, `storytellerBookId`, `absSourceId`, `absLibraryItemId`), " +
                            "FOREIGN KEY(`storytellerSourceId`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                            "FOREIGN KEY(`absSourceId`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                    )
                    db.execSQL(
                        "INSERT INTO `readaloud_candidates_new` (`storytellerSourceId`, `storytellerBookId`, `absSourceId`, `absLibraryItemId`, `score`) " +
                            "SELECT `storytellerServerId`, `storytellerBookId`, `absServerId`, `absLibraryItemId`, `score` FROM `readaloud_candidates`"
                    )
                    db.execSQL("DROP TABLE `readaloud_candidates`")
                    db.execSQL("ALTER TABLE `readaloud_candidates_new` RENAME TO `readaloud_candidates`")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_readaloud_candidates_absSourceId` ON `readaloud_candidates` (`absSourceId`)")

                    // --- readaloud_dismissals ---
                    db.execSQL(
                        "CREATE TABLE `readaloud_dismissals_new` (" +
                            "`storytellerSourceId` TEXT NOT NULL, " +
                            "`storytellerBookId` TEXT NOT NULL, " +
                            "`scope` TEXT NOT NULL, " +
                            "`absSourceId` TEXT NOT NULL, " +
                            "`absLibraryItemId` TEXT NOT NULL, " +
                            "PRIMARY KEY(`storytellerSourceId`, `storytellerBookId`, `absSourceId`, `absLibraryItemId`), " +
                            "FOREIGN KEY(`storytellerSourceId`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                    )
                    db.execSQL(
                        "INSERT INTO `readaloud_dismissals_new` (`storytellerSourceId`, `storytellerBookId`, `scope`, `absSourceId`, `absLibraryItemId`) " +
                            "SELECT `storytellerServerId`, `storytellerBookId`, `scope`, `absServerId`, `absLibraryItemId` FROM `readaloud_dismissals`"
                    )
                    db.execSQL("DROP TABLE `readaloud_dismissals`")
                    db.execSQL("ALTER TABLE `readaloud_dismissals_new` RENAME TO `readaloud_dismissals`")
                } finally {
                    db.execSQL("PRAGMA foreign_keys=ON")
                }
            }
        }

        // ADR 0049 phase 5a (issue #437): LocalFiles ingestion pipeline. Adds two additive tables
        // backing configured folders and per-file ingest records under a LocalFiles Source. No
        // existing tables are touched. Both tables FK-cascade on sources(id) so a Source removal
        // clears its folder configuration and file records; the actual library_items rows and the
        // copied bytes on disk are still cleaned up by the scanner's stale-row sweep (or by the
        // library_items FK cascade on Source removal — which also removes them).
        val MIGRATION_45_46 = object : Migration(45, 46) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `local_files_folders` (" +
                        "`sourceId` TEXT NOT NULL, " +
                        "`treeUri` TEXT NOT NULL, " +
                        "`displayName` TEXT NOT NULL, " +
                        "`addedAtEpochMs` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`sourceId`, `treeUri`), " +
                        "FOREIGN KEY(`sourceId`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_local_files_folders_sourceId` ON `local_files_folders` (`sourceId`)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `local_files_files` (" +
                        "`sourceId` TEXT NOT NULL, " +
                        "`sourceItemId` TEXT NOT NULL, " +
                        "`folderTreeUri` TEXT NOT NULL, " +
                        "`originalUri` TEXT NOT NULL, " +
                        "`copiedPath` TEXT NOT NULL, " +
                        "`coverPath` TEXT, " +
                        "`format` TEXT NOT NULL, " +
                        "`sizeBytes` INTEGER NOT NULL, " +
                        "`mtimeEpochMs` INTEGER NOT NULL, " +
                        "`lastSeenAtEpochMs` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`sourceId`, `sourceItemId`), " +
                        "FOREIGN KEY(`sourceId`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_local_files_files_sourceId` ON `local_files_files` (`sourceId`)"
                )
            }
        }

        // Figure-annotation support (TYPE_IMAGE): carries the anchored range's embedded figures
        // (JSON), the source image href, and inline SVG markup when the figure is SVG. All
        // nullable so existing HIGHLIGHT/BOOKMARK rows are unaffected.
        val MIGRATION_46_47 = object : Migration(46, 47) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE annotations ADD COLUMN embeddedFigures TEXT")
                db.execSQL("ALTER TABLE annotations ADD COLUMN imageHref TEXT")
                db.execSQL("ALTER TABLE annotations ADD COLUMN imageSvg TEXT")
            }
        }

        // TYPE_IMAGE captured bitmap (data URI, JPEG/PNG base64). Powers the annotations-panel
        // thumbnail AND the Highlights-mode elided reader without needing to load the source
        // Publication's container.
        val MIGRATION_47_48 = object : Migration(47, 48) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE annotations ADD COLUMN imageBytes TEXT")
            }
        }

        // Rename Storyteller Server → Storyteller Service per ADR 0049: Storyteller is a
        // Service (a sidecar that enriches items), not a Server or Source. The row stays in
        // the `sources` table for zero-cost storage — only the enum-encoded discriminator
        // in the `serverType` column changes from "STORYTELLER" to "STORYTELLER_SERVICE".
        val MIGRATION_48_49 = object : Migration(48, 49) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("UPDATE sources SET serverType = 'STORYTELLER_SERVICE' WHERE serverType = 'STORYTELLER'")
            }
        }

        // Position within a series ("1", "2.5", …), populated by the LocalFiles scanner from EPUB3
        // `group-position` / Calibre `series_index`. Nullable — books outside a series and books
        // whose OPF omits a position both carry NULL, and the shared SeriesEntryOrdering falls
        // back to title. No backfill: pre-existing rows will pick up a value the next time their
        // Source refreshes them.
        val MIGRATION_49_50 = object : Migration(49, 50) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE `library_items` ADD COLUMN `seriesSequence` TEXT")
            }
        }

        // Origin-font capture per annotation: computed `font-family` at the source range, so the
        // Annotations View renders each excerpt in the face the reader saw in the origin. Nullable
        // so existing rows survive the ALTER; lazy-backfilled on source-chapter load.
        val MIGRATION_50_51 = object : Migration(50, 51) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE annotations ADD COLUMN originFontFamily TEXT")
            }
        }

        // Page count for formats where a discrete page total is meaningful — comic archives (CBZ,
        // ADR 0050) today. Nullable; existing rows carry NULL and pick up a value on the next scan.
        val MIGRATION_51_52 = object : Migration(51, 52) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE `library_items` ADD COLUMN `pageCount` INTEGER")
            }
        }

        // Library-per-folder for LocalFiles Sources: each configured folder becomes its own
        // Library named after the folder (previously every folder funnelled into one synthetic
        // "local:root" Library). Adds:
        //   - `libraryId` to `local_files_folders` (stable unique ID per existing folder).
        //   - A `LibraryEntity` per folder in `libraries`, named from `displayName`.
        //   - `local_files_file_folders` junction — one row per (file, folder) membership.
        // Reassigns every `library_items.libraryId = 'local:root'` row to its file's owning
        // folder's new library, drops the synthetic `local:root` `LibraryEntity`, and drops
        // `folderTreeUri` from `local_files_files` (moved to the junction).
        val MIGRATION_52_53 = object : Migration(52, 53) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("PRAGMA foreign_keys=OFF")
                try {
                    // 1. Add `libraryId` to `local_files_folders`. Table recreation (not ALTER
                    //    ADD COLUMN) because we need a per-row ID that varies across rows.
                    db.execSQL(
                        "CREATE TABLE `local_files_folders_new` (" +
                            "`sourceId` TEXT NOT NULL, " +
                            "`treeUri` TEXT NOT NULL, " +
                            "`displayName` TEXT NOT NULL, " +
                            "`addedAtEpochMs` INTEGER NOT NULL, " +
                            "`libraryId` TEXT NOT NULL, " +
                            "PRIMARY KEY(`sourceId`, `treeUri`), " +
                            "FOREIGN KEY(`sourceId`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
                    )
                    // Collect existing folder rows so we can mint a stable ID per row.
                    data class OldFolder(
                        val sourceId: String,
                        val treeUri: String,
                        val displayName: String,
                        val addedAt: Long,
                    )
                    val oldFolders = mutableListOf<OldFolder>()
                    db.prepare("SELECT sourceId, treeUri, displayName, addedAtEpochMs FROM local_files_folders").use { stmt ->
                        while (stmt.step()) {
                            oldFolders += OldFolder(stmt.getText(0)!!, stmt.getText(1)!!, stmt.getText(2)!!, stmt.getLong(3))
                        }
                    }
                    val folderToLibraryId = mutableMapOf<Pair<String, String>, String>()
                    for (f in oldFolders) {
                        val newLibraryId = legacyFolderLibraryId(f.sourceId, f.treeUri)
                        folderToLibraryId[f.sourceId to f.treeUri] = newLibraryId
                        db.prepare(
                            "INSERT INTO `local_files_folders_new` (sourceId, treeUri, displayName, addedAtEpochMs, libraryId) VALUES (?, ?, ?, ?, ?)"
                        ).use { stmt ->
                            stmt.bindText(1, f.sourceId)
                            stmt.bindText(2, f.treeUri)
                            stmt.bindText(3, f.displayName)
                            stmt.bindLong(4, f.addedAt)
                            stmt.bindText(5, newLibraryId)
                            stmt.step()
                        }
                    }
                    db.execSQL("DROP TABLE `local_files_folders`")
                    db.execSQL("ALTER TABLE `local_files_folders_new` RENAME TO `local_files_folders`")
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_local_files_folders_sourceId` ON `local_files_folders` (`sourceId`)"
                    )

                    // 2. Create the junction table.
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `local_files_file_folders` (" +
                            "`sourceId` TEXT NOT NULL, " +
                            "`sourceItemId` TEXT NOT NULL, " +
                            "`folderTreeUri` TEXT NOT NULL, " +
                            "`lastSeenAtEpochMs` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`sourceId`, `sourceItemId`, `folderTreeUri`), " +
                            "FOREIGN KEY(`sourceId`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_local_files_file_folders_sourceId` ON `local_files_file_folders` (`sourceId`)"
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_local_files_file_folders_sourceId_folderTreeUri` " +
                            "ON `local_files_file_folders` (`sourceId`, `folderTreeUri`)"
                    )
                    // Backfill: one membership row per existing file, using the file's historical
                    // folderTreeUri. Cross-folder duplicates (a book in two folders) will
                    // materialise on the next scan pass.
                    db.execSQL(
                        "INSERT INTO `local_files_file_folders` (sourceId, sourceItemId, folderTreeUri, lastSeenAtEpochMs) " +
                            "SELECT sourceId, sourceItemId, folderTreeUri, lastSeenAtEpochMs FROM `local_files_files`"
                    )

                    // 3. Drop `folderTreeUri` from `local_files_files` via table recreation.
                    db.execSQL(
                        "CREATE TABLE `local_files_files_new` (" +
                            "`sourceId` TEXT NOT NULL, " +
                            "`sourceItemId` TEXT NOT NULL, " +
                            "`originalUri` TEXT NOT NULL, " +
                            "`copiedPath` TEXT NOT NULL, " +
                            "`coverPath` TEXT, " +
                            "`format` TEXT NOT NULL, " +
                            "`sizeBytes` INTEGER NOT NULL, " +
                            "`mtimeEpochMs` INTEGER NOT NULL, " +
                            "`lastSeenAtEpochMs` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`sourceId`, `sourceItemId`), " +
                            "FOREIGN KEY(`sourceId`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
                    )
                    db.execSQL(
                        "INSERT INTO `local_files_files_new` (sourceId, sourceItemId, originalUri, copiedPath, coverPath, format, sizeBytes, mtimeEpochMs, " +
                            "lastSeenAtEpochMs) " +
                            "SELECT sourceId, sourceItemId, originalUri, copiedPath, coverPath, format, sizeBytes, mtimeEpochMs, lastSeenAtEpochMs FROM `local_files_files`"
                    )
                    db.execSQL("DROP TABLE `local_files_files`")
                    db.execSQL("ALTER TABLE `local_files_files_new` RENAME TO `local_files_files`")
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_local_files_files_sourceId` ON `local_files_files` (`sourceId`)"
                    )

                    // 4. Insert one `LibraryEntity` per folder.
                    for (f in oldFolders) {
                        val newLibraryId = folderToLibraryId.getValue(f.sourceId to f.treeUri)
                        db.prepare(
                            "INSERT OR REPLACE INTO `libraries` (id, name, mediaType, sourceId, isUnsupported) VALUES (?, ?, 'book', ?, 0)"
                        ).use { stmt ->
                            stmt.bindText(1, newLibraryId)
                            stmt.bindText(2, f.displayName)
                            stmt.bindText(3, f.sourceId)
                            stmt.step()
                        }
                    }

                    // 5. Reassign existing library_items.libraryId = 'local:root' rows to the
                    //    per-folder library based on their file's historical folderTreeUri.
                    for (f in oldFolders) {
                        val newLibraryId = folderToLibraryId.getValue(f.sourceId to f.treeUri)
                        db.prepare(
                            "UPDATE library_items SET libraryId = ? WHERE sourceId = ? AND libraryId = 'local:root' " +
                                "AND id IN (SELECT sourceItemId FROM local_files_file_folders WHERE sourceId = ? AND folderTreeUri = ?)"
                        ).use { stmt ->
                            stmt.bindText(1, newLibraryId)
                            stmt.bindText(2, f.sourceId)
                            stmt.bindText(3, f.sourceId)
                            stmt.bindText(4, f.treeUri)
                            stmt.step()
                        }
                    }
                    // Any library_items row still tagged 'local:root' has no matching file — drop
                    // it. It's an orphan we can't serve, and leaving it would violate the FK-like
                    // invariant that a library_items row's libraryId names a real `libraries` row.
                    db.execSQL("DELETE FROM library_items WHERE libraryId = 'local:root'")

                    // 6. Drop the synthetic 'local:root' LibraryEntity across every LocalFiles Source.
                    db.execSQL("DELETE FROM libraries WHERE id = 'local:root'")

                    // 7. Flip `library_items.addedAt` from nullable → NOT NULL. Piggy-backed onto
                    //    the last migration that lands v53 (pre-ship) rather than adding a new
                    //    migration function: every Source is now required to stamp a real
                    //    timestamp, and NULLs (from pre-fix Chitanka / Storyteller readaloud rows)
                    //    coalesce to 0. This makes v53's schema converge to the entity — see
                    //    LibraryItemEntity.addedAt.
                    db.execSQL(
                        "CREATE TABLE `library_items_new` (" +
                            "`sourceId` TEXT NOT NULL, " +
                            "`id` TEXT NOT NULL, " +
                            "`libraryId` TEXT NOT NULL, " +
                            "`title` TEXT NOT NULL, " +
                            "`author` TEXT NOT NULL, " +
                            "`coverUrl` TEXT, " +
                            "`readingProgress` REAL NOT NULL, " +
                            "`ebookFileIno` TEXT, " +
                            "`ebookFormat` TEXT NOT NULL, " +
                            "`hasAudio` INTEGER NOT NULL, " +
                            "`audioDurationSec` REAL NOT NULL, " +
                            "`description` TEXT, " +
                            "`seriesName` TEXT, " +
                            "`seriesSequence` TEXT, " +
                            "`publishedYear` TEXT, " +
                            "`genres` TEXT NOT NULL, " +
                            "`publisher` TEXT, " +
                            "`language` TEXT, " +
                            "`lastOpenedAt` INTEGER, " +
                            "`addedAt` INTEGER NOT NULL, " +
                            "`isbn` TEXT, " +
                            "`asin` TEXT, " +
                            "`finishedAt` INTEGER, " +
                            "`pageCount` INTEGER, " +
                            "PRIMARY KEY(`sourceId`, `id`), " +
                            "FOREIGN KEY(`sourceId`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
                    )
                    db.execSQL(
                        "INSERT INTO `library_items_new` (`sourceId`, `id`, `libraryId`, `title`, `author`, `coverUrl`, `readingProgress`, `ebookFileIno`, " +
                            "`ebookFormat`, `hasAudio`, `audioDurationSec`, `description`, `seriesName`, `seriesSequence`, `publishedYear`, `genres`, " +
                            "`publisher`, `language`, `lastOpenedAt`, `addedAt`, `isbn`, `asin`, `finishedAt`, `pageCount`) " +
                            "SELECT `sourceId`, `id`, `libraryId`, `title`, `author`, `coverUrl`, `readingProgress`, `ebookFileIno`, `ebookFormat`, `hasAudio`, `audioDurationSec`, `description`, `seriesName`, `seriesSequence`, `publishedYear`, `genres`, `publisher`, `language`, `lastOpenedAt`, COALESCE(`addedAt`, 0), `isbn`, `asin`, `finishedAt`, `pageCount` FROM `library_items`"
                    )
                    db.execSQL("DROP TABLE `library_items`")
                    db.execSQL("ALTER TABLE `library_items_new` RENAME TO `library_items`")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_library_items_sourceId` ON `library_items` (`sourceId`)")
                } finally {
                    db.execSQL("PRAGMA foreign_keys=ON")
                }
            }
        }

        // ADR 0052: web-source item cache freshness table. Records the last successful
        // network refetch time for a persisted item so the WebSourceItemGate can serve
        // the library_items row without hitting the network when it's within TTL, and
        // fall back to the row (regardless of age) when the network is unavailable.
        // Only web sources (chitanka today, Gutenberg etc. later) populate this table.
        val MIGRATION_53_54 = object : Migration(53, 54) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `remote_item_freshness` (" +
                        "`sourceId` TEXT NOT NULL, " +
                        "`sourceItemId` TEXT NOT NULL, " +
                        "`lastFetchedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`sourceId`, `sourceItemId`), " +
                        "FOREIGN KEY(`sourceId`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
            }
        }

        // TTL bit on the audiobook chapter cache. Rows previously lived forever, so a bad
        // getAudiobookChapters result (e.g. the Gramofonche 128 kbps mis-derivation that
        // shipped chapters at half their real length) stuck on-device with no self-heal
        // path. Add a `cachedAt` timestamp; the repository treats rows older than its TTL
        // as absent and re-fetches. Default 0 means every pre-existing row is considered
        // maximally stale and refreshes on next open — the desired one-shot cache purge
        // for the Gramofonche fix.
        val MIGRATION_54_55 = object : Migration(54, 55) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "ALTER TABLE `audiobook_chapter_cache` ADD COLUMN `cachedAt` INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        // Same TTL pattern for `toc_cache` — its twin. Content-change invalidation via
        // `ebookFileIno` catches "the file changed under us," but a derivation-logic fix
        // (say, a Readium TOC parser bug) would otherwise stick forever for anyone who
        // opened the book before the fix. Default 0 forces re-extraction on next open.
        val MIGRATION_55_56 = object : Migration(55, 56) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "ALTER TABLE `toc_cache` ADD COLUMN `cachedAt` INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        // ADR 0056: emphasis annotations (bold/italic/underline/strike) as a sibling of
        // TYPE_HIGHLIGHT. New nullable column carries a comma-separated styles set for
        // TYPE_EMPHASIS rows; null (default) on every existing row and on every other type.
        val MIGRATION_56_57 = object : Migration(56, 57) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE `annotations` ADD COLUMN `emphasisStyles` TEXT DEFAULT NULL")
            }
        }

        // Mirrors ABS playlists to Room (previously a MutableStateFlow) so the Playlists tab is
        // populated on cold start without waiting for the first refresh. Shape mirrors collections:
        // `playlists` FK-cascades from `sources`, `playlist_items` FK-cascades from the composite
        // (sourceId, id) on `playlists` and stores `orderIndex` for stable itemIds reconstruction.
        val MIGRATION_57_58 = object : Migration(57, 58) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `playlists` (" +
                        "`id` TEXT NOT NULL, " +
                        "`sourceId` TEXT NOT NULL, " +
                        "`rootId` TEXT NOT NULL, " +
                        "`name` TEXT NOT NULL, " +
                        "`bookCount` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`sourceId`, `id`), " +
                        "FOREIGN KEY(`sourceId`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_playlists_sourceId` ON `playlists` (`sourceId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_playlists_rootId` ON `playlists` (`rootId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `playlist_items` (" +
                        "`playlistId` TEXT NOT NULL, " +
                        "`sourceId` TEXT NOT NULL, " +
                        "`itemId` TEXT NOT NULL, " +
                        "`orderIndex` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`playlistId`, `sourceId`, `itemId`), " +
                        "FOREIGN KEY(`sourceId`, `playlistId`) REFERENCES `playlists`(`sourceId`, `id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_playlist_items_sourceId_playlistId` " +
                        "ON `playlist_items` (`sourceId`, `playlistId`)"
                )
            }
        }

        // textSnippetHtml preserves the highlight's inline publisher formatting (<em>, <i>,
        // <strong>, <b>, <sup>, <sub>, <u>, <s>) captured from the source EPUB DOM at
        // annotation-create time so the elided view can render italicised / bold spans in each
        // excerpt instead of flattening the selection to plain text. Nullable so legacy rows
        // and sync-received rows (W3C wire format doesn't carry it) fall back to the plain
        // textSnippet render path.
        val MIGRATION_58_59 = object : Migration(58, 59) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE `annotations` ADD COLUMN `textSnippetHtml` TEXT DEFAULT NULL")
            }
        }

        // User-editable metadata overrides for local-file books. Two additive changes:
        //   1. `displayName` column on `local_files_files` — the document provider's display name
        //      (e.g. "My Book.epub"), used by the "reset title to filename" action. Empty string
        //      default; pre-existing rows receive the correct value on the next scan pass.
        //   2. New `local_file_metadata_overrides` table — one nullable row per book for any
        //      user-supplied title/author/series override. NULL field = use extracted value.
        //      FK-cascade from sources(id) so removing a LocalFiles Source clears its overrides.
        val MIGRATION_59_60 = object : Migration(59, 60) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "ALTER TABLE `local_files_files` ADD COLUMN `displayName` TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `local_file_metadata_overrides` (" +
                        "`sourceId` TEXT NOT NULL, " +
                        "`sourceItemId` TEXT NOT NULL, " +
                        "`title` TEXT, " +
                        "`author` TEXT, " +
                        "`seriesName` TEXT, " +
                        "`seriesIndex` REAL, " +
                        "PRIMARY KEY(`sourceId`, `sourceItemId`), " +
                        "FOREIGN KEY(`sourceId`) REFERENCES `sources`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_local_file_metadata_overrides_sourceId` " +
                        "ON `local_file_metadata_overrides` (`sourceId`)"
                )
            }
        }

        // User-selectable cover image for local-file books. Adds `coverUrl` (nullable TEXT) to
        // `local_file_metadata_overrides` so a gallery-picked cover can override the scanner-
        // extracted cover without touching `library_items`. NULL = use the scanned cover.
        val MIGRATION_60_61 = object : Migration(60, 61) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "ALTER TABLE `local_file_metadata_overrides` ADD COLUMN `coverUrl` TEXT"
                )
            }
        }

        // Optional colored chapter-map rendering. NULL keeps existing per-book rows following the
        // global preference, whose default is enabled for backward-compatible visuals.
        val MIGRATION_61_62 = object : Migration(61, 62) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "ALTER TABLE `book_formatting_preferences` " +
                        "ADD COLUMN `coloredChapterMap` INTEGER"
                )
            }
        }

        // Readium-derived publication facts used by the item-detail screen. EPUB position count
        // drives the personalized total/remaining reading-time estimate; PDF page count drives
        // the discrete page label. Both are keyed by ebookFileIno and TTL'd by the repository so
        // file replacements and future derivation fixes self-heal without becoming catalog data.
        val MIGRATION_62_63 = object : Migration(62, 63) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `publication_metrics_cache` (" +
                        "`sourceId` TEXT NOT NULL, " +
                        "`itemId` TEXT NOT NULL, " +
                        "`ebookFileIno` TEXT NOT NULL, " +
                        "`totalPositions` INTEGER, " +
                        "`pageCount` INTEGER, " +
                        "`cachedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`sourceId`, `itemId`), " +
                        "FOREIGN KEY(`sourceId`) REFERENCES `sources`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_publication_metrics_cache_sourceId` " +
                        "ON `publication_metrics_cache` (`sourceId`)"
                )
            }
        }

        // Paragraph-level DOM anchor captured at bookmark creation time (paginated mode). Used to
        // snap the reader column to the exact element instead of relying on progression math.
        // NULL for all pre-existing bookmarks and every non-BOOKMARK annotation type.
        val MIGRATION_63_64 = object : Migration(63, 64) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE `annotations` ADD COLUMN `fragmentAnchor` TEXT")
            }
        }

        val MIGRATION_64_65 = object : Migration(64, 65) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE `publication_metrics_cache` ADD COLUMN `epubVersion` TEXT")
            }
        }

        val MIGRATION_65_66 = object : Migration(65, 66) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `book_comic_formatting_preferences` (
                        `source_id` TEXT NOT NULL,
                        `item_id` TEXT NOT NULL,
                        `panel_view_on` INTEGER,
                        `panel_overflow` TEXT,
                        PRIMARY KEY(`source_id`, `item_id`),
                        FOREIGN KEY(`source_id`) REFERENCES `sources`(`id`) ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_book_comic_formatting_preferences_source_id` " +
                        "ON `book_comic_formatting_preferences` (`source_id`)"
                )
            }
        }

        val MIGRATION_66_67 = object : Migration(66, 67) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "ALTER TABLE `book_comic_formatting_preferences` ADD COLUMN `panel_animation_speed_ms` INTEGER"
                )
            }
        }

        val MIGRATION_67_68 = object : Migration(67, 68) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "ALTER TABLE `book_comic_formatting_preferences` ADD COLUMN `background_theme` TEXT"
                )
            }
        }

        val MIGRATION_68_69 = object : Migration(68, 69) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `dictionary_packs` (" +
                        "`languageTag` TEXT NOT NULL, " +
                        "`packVersion` TEXT NOT NULL, " +
                        "`installedAt` INTEGER NOT NULL, " +
                        "`sizeBytes` INTEGER NOT NULL, " +
                        "`attributionHtml` TEXT NOT NULL, " +
                        "`licenseUrl` TEXT NOT NULL, " +
                        "`state` TEXT NOT NULL, " +
                        "PRIMARY KEY(`languageTag`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `lookup_history` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`languageTag` TEXT NOT NULL, " +
                        "`form` TEXT NOT NULL, " +
                        "`lookedUpAt` INTEGER NOT NULL)"
                )
            }
        }

        val MIGRATION_69_70 = object : Migration(69, 70) {
            override fun migrate(db: SQLiteConnection) {
                // ALTER TABLE cannot change the PRIMARY KEY in SQLite, so a full table rebuild is
                // required to add `screenDimensionBucket` to the composite PK. Existing per-book
                // overrides are intentionally dropped; each book will be re-seeded from global
                // defaults on first open on any dimension.
                db.execSQL("DROP TABLE `book_formatting_preferences`")
                db.execSQL(
                    "CREATE TABLE `book_formatting_preferences` " +
                        "(`sourceId` TEXT NOT NULL, `itemId` TEXT NOT NULL, `scope` TEXT NOT NULL, " +
                        "`screenDimensionBucket` TEXT NOT NULL, " +
                        "`fontSize` REAL, `theme` TEXT, `fontFamily` TEXT, `lineSpacing` REAL, " +
                        "`margins` REAL, `orientation` TEXT, `showChapterMap` INTEGER, " +
                        "`coloredChapterMap` INTEGER, `showReadingProgressLabels` INTEGER, " +
                        "`showCurrentChapterLabel` INTEGER, `doublePageSpread` INTEGER, " +
                        "`justifyText` INTEGER, `showReadingTimeEstimate` INTEGER, " +
                        "PRIMARY KEY(`sourceId`, `itemId`, `scope`, `screenDimensionBucket`), " +
                        "FOREIGN KEY(`sourceId`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_book_formatting_preferences_sourceId` " +
                        "ON `book_formatting_preferences` (`sourceId`)"
                )
            }
        }

        // Remove `scope` from the per-book formatting-preferences PK. The full-book reader and the
        // elided (annotations) reader now share one row per (sourceId, itemId, screenDimensionBucket)
        // so per-book customisations (font size, margins, etc.) propagate to both views. Existing
        // FullBook rows are kept as the authoritative per-book settings; any Highlights rows (which
        // were written by a separate, now-removed preferences chain that had no settings UI) are
        // discarded. WHERE scope = 'FullBook' ensures only one row per natural key is inserted; the
        // INSERT OR IGNORE guard is belt-and-suspenders in case a device somehow has both scopes.
        val MIGRATION_70_71 = object : Migration(70, 71) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "CREATE TABLE `book_formatting_preferences_new` " +
                        "(`sourceId` TEXT NOT NULL, `itemId` TEXT NOT NULL, " +
                        "`screenDimensionBucket` TEXT NOT NULL, " +
                        "`fontSize` REAL, `theme` TEXT, `fontFamily` TEXT, `lineSpacing` REAL, " +
                        "`margins` REAL, `orientation` TEXT, `showChapterMap` INTEGER, " +
                        "`coloredChapterMap` INTEGER, `showReadingProgressLabels` INTEGER, " +
                        "`showCurrentChapterLabel` INTEGER, `doublePageSpread` INTEGER, " +
                        "`justifyText` INTEGER, `showReadingTimeEstimate` INTEGER, " +
                        "PRIMARY KEY(`sourceId`, `itemId`, `screenDimensionBucket`), " +
                        "FOREIGN KEY(`sourceId`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL(
                    "INSERT OR IGNORE INTO `book_formatting_preferences_new` " +
                        "(sourceId, itemId, screenDimensionBucket, fontSize, theme, fontFamily, " +
                        "lineSpacing, margins, orientation, showChapterMap, coloredChapterMap, " +
                        "showReadingProgressLabels, showCurrentChapterLabel, doublePageSpread, " +
                        "justifyText, showReadingTimeEstimate) " +
                        "SELECT sourceId, itemId, screenDimensionBucket, fontSize, theme, fontFamily, " +
                        "lineSpacing, margins, orientation, showChapterMap, coloredChapterMap, " +
                        "showReadingProgressLabels, showCurrentChapterLabel, doublePageSpread, " +
                        "justifyText, showReadingTimeEstimate " +
                        "FROM `book_formatting_preferences` WHERE scope = 'FullBook'"
                )
                db.execSQL("DROP TABLE `book_formatting_preferences`")
                db.execSQL(
                    "ALTER TABLE `book_formatting_preferences_new` RENAME TO `book_formatting_preferences`"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_book_formatting_preferences_sourceId` " +
                        "ON `book_formatting_preferences` (`sourceId`)"
                )
            }
        }

        val MIGRATION_71_72 = object : Migration(71, 72) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "CREATE TABLE `cover_grid_scale` " +
                        "(`sourceId` TEXT NOT NULL, `libraryId` TEXT NOT NULL, " +
                        "`screenDimensionBucket` TEXT NOT NULL, `scale` REAL NOT NULL, " +
                        "PRIMARY KEY(`sourceId`, `libraryId`, `screenDimensionBucket`), " +
                        "FOREIGN KEY(`sourceId`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_cover_grid_scale_sourceId` " +
                        "ON `cover_grid_scale` (`sourceId`)"
                )
            }
        }

        // Adds the soft-delete tombstone column to both position tables so user-initiated "remove
        // from library" on web-source items propagates to WebDAV and survives sync sweeps without
        // the item reappearing (mirrors the annotation deleted-flag pattern from ADR 0045).
        val MIGRATION_72_73 = object : Migration(72, 73) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "ALTER TABLE `reading_positions` ADD COLUMN `deleted` INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "ALTER TABLE `audiobook_positions` ADD COLUMN `deleted` INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        // Readium 3.4.0 fixed a PDFium page-position bug: positions were stored one too high
        // (visible page 1 → position 2). Decrement the "position" field in every stored PDF locator
        // so existing reading positions restore to the correct page after the engine upgrade.
        val MIGRATION_73_74 = object : Migration(73, 74) {
            private val positionRegex = Regex(""""position"\s*:\s*(\d+)""")

            override fun migrate(db: SQLiteConnection) {
                val rows = mutableListOf<Pair<Long, String>>()
                db.prepare("SELECT rowid, cfi FROM reading_positions WHERE cfi LIKE '%\"application/pdf\"%'")
                    .use { stmt ->
                        while (stmt.step()) {
                            rows.add(stmt.getLong(0) to stmt.getText(1)!!)
                        }
                    }
                for ((rowid, cfi) in rows) {
                    val corrected = decrementPdfiumPosition(cfi) ?: continue
                    db.prepare("UPDATE reading_positions SET cfi = ? WHERE rowid = ?").use { stmt ->
                        stmt.bindText(1, corrected)
                        stmt.bindLong(2, rowid)
                        stmt.step()
                    }
                }
            }

            private fun decrementPdfiumPosition(json: String): String? {
                val match = positionRegex.find(json) ?: return null
                val position = match.groupValues[1].toLongOrNull() ?: return null
                if (position <= 1L) return null
                return json.replaceFirst(match.value, """"position": ${position - 1}""")
            }
        }

        // Adds library_items.progressServerUpdatedAt (ABS lastUpdate of the stored readingProgress)
        // for last-update-wins so a lagging bulk /api/me pull can't overwrite a fresher per-item
        // value and make the library and detail progress bars disagree.
        val MIGRATION_74_75 = object : Migration(74, 75) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "ALTER TABLE library_items ADD COLUMN progressServerUpdatedAt INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        val MIGRATION_75_76 = object : Migration(75, 76) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL(
                    "ALTER TABLE book_comic_formatting_preferences ADD COLUMN show_chapter_map INTEGER"
                )
                db.execSQL(
                    "ALTER TABLE book_comic_formatting_preferences ADD COLUMN show_page_progress INTEGER"
                )
            }
        }

        val MIGRATION_76_77 = object : Migration(76, 77) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE book_formatting_preferences ADD COLUMN autoScrollWpm INTEGER")
                db.execSQL("ALTER TABLE book_formatting_preferences ADD COLUMN cadenceWpm INTEGER")
                db.execSQL("ALTER TABLE book_formatting_preferences ADD COLUMN forcePaginatedInLandscape INTEGER")
            }
        }

        val MIGRATION_77_78 = object : Migration(77, 78) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE book_formatting_preferences ADD COLUMN paginatedColumnCount INTEGER")
            }
        }

        val MIGRATION_78_79 = object : Migration(78, 79) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE book_comic_formatting_preferences ADD COLUMN comic_look TEXT")
            }
        }

        val MIGRATION_79_80 = object : Migration(79, 80) {
            override fun migrate(db: SQLiteConnection) {
                db.execSQL("ALTER TABLE book_comic_formatting_preferences ADD COLUMN comic_effect_intensity TEXT")
            }
        }

        // iOS witness migration: the hand-written SQLDelight schema (IosRiffleDatabaseSchema,
        // version 6) was kept column-for-column in sync with Room v75. No DDL is needed — the
        // existing tables and indices already match Room's expectations at v75. This migration
        // just advances user_version from 6 to 75 so Room accepts the database.
        // SQLite schema differences (missing backtick quoting, no ON UPDATE NO ACTION clause)
        // do not affect PRAGMA table_info / foreign_key_list validation, so Room's schema
        // check passes on the pre-existing SQLDelight-created tables.
        val MIGRATION_IOS_SQLDELIGHT_6_75 = object : Migration(6, 75) {
            override fun migrate(db: SQLiteConnection) = Unit
        }
    }
}

@Suppress("KotlinNoActualForExpect")
expect object RiffleDatabaseConstructor : RoomDatabaseConstructor<RiffleDatabase> {
    override fun initialize(): RiffleDatabase
}
