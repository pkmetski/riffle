package com.riffle.core.database

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.driver.SupportSQLiteConnection
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val TEST_DB = "migration-test"

@RunWith(AndroidJUnit4::class)
class MigrationTest {

    @get:Rule
    val helper: MigrationTestHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        RiffleDatabase::class.java,
    )

    @Test
    fun migration1To2() {
        helper.createDatabase(TEST_DB, 1).use { db ->
            db.execSQL(
                "INSERT INTO servers (id, url, displayName, isActive, insecureConnectionAllowed) VALUES ('s1', 'http://localhost', 'My Server', 1, 0)"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 2, true, RiffleDatabase.MIGRATION_1_2)

        db.query("SELECT url, displayName FROM servers WHERE id = 's1'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("http://localhost", cursor.getString(0))
            assertEquals("My Server", cursor.getString(1))
        }
        db.query("SELECT COUNT(*) FROM libraries").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }
        db.query("SELECT COUNT(*) FROM library_items").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }
    }

    @Test
    fun migration2To3() {
        helper.createDatabase(TEST_DB, 2).use { db ->
            db.execSQL(
                "INSERT INTO libraries (id, name, mediaType, serverId) VALUES ('lib1', 'Books', 'book', 's1')"
            )
            db.execSQL(
                "INSERT INTO library_items (id, libraryId, title, author, coverUrl, readingProgress, isDownloaded) VALUES ('item1', 'lib1', 'Dune', 'Herbert', NULL, 0.5, 0)"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 3, true, RiffleDatabase.MIGRATION_2_3)

        db.query("SELECT id, name, mediaType, serverId, isUnsupported FROM libraries WHERE id = 'lib1'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("lib1", cursor.getString(0))
            assertEquals("Books", cursor.getString(1))
            assertEquals("book", cursor.getString(2))
            assertEquals("s1", cursor.getString(3))
            assertEquals(0, cursor.getInt(4)) // isUnsupported defaults to 0
        }
        db.query("SELECT id, title, author, readingProgress, isDownloaded, isSupported FROM library_items WHERE id = 'item1'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("item1", cursor.getString(0))
            assertEquals("Dune", cursor.getString(1))
            assertEquals("Herbert", cursor.getString(2))
            assertEquals(0.5, cursor.getDouble(3), 0.001)
            assertEquals(0, cursor.getInt(4))
            assertEquals(1, cursor.getInt(5)) // isSupported defaults to 1
        }
    }

    @Test
    fun migration3To4() {
        helper.createDatabase(TEST_DB, 3).use { db ->
            db.execSQL(
                "INSERT INTO libraries (id, name, mediaType, serverId, isUnsupported) VALUES ('lib1', 'Books', 'book', 's1', 0)"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 4, true, RiffleDatabase.MIGRATION_3_4)

        db.query("SELECT id, name, mediaType, serverId, isUnsupported FROM libraries WHERE id = 'lib1'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("lib1", cursor.getString(0))
            assertEquals("Books", cursor.getString(1))
            assertEquals("book", cursor.getString(2))
            assertEquals("s1", cursor.getString(3))
            assertEquals(0, cursor.getInt(4))
        }
        db.query("SELECT COUNT(*) FROM series").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }
        db.query("SELECT COUNT(*) FROM collections").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }
        db.query("SELECT COUNT(*) FROM series_items").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }
        db.query("SELECT COUNT(*) FROM collection_items").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }
    }

    @Test
    fun migration4To5() {
        helper.createDatabase(TEST_DB, 4).use { db ->
            db.execSQL(
                "INSERT INTO library_items (id, libraryId, title, author, coverUrl, readingProgress, isDownloaded, isSupported) VALUES ('item1', 'lib1', 'Dune', 'Herbert', NULL, 0.25, 0, 1)"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 5, true, RiffleDatabase.MIGRATION_4_5)

        db.query("SELECT id, title, author, readingProgress, isDownloaded, isSupported, ebookFileIno FROM library_items WHERE id = 'item1'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("item1", cursor.getString(0))
            assertEquals("Dune", cursor.getString(1))
            assertEquals("Herbert", cursor.getString(2))
            assertEquals(0.25, cursor.getDouble(3), 0.001)
            assertEquals(0, cursor.getInt(4))
            assertEquals(1, cursor.getInt(5))
            assertNull(cursor.getString(6)) // ebookFileIno defaults to NULL
        }
        db.query("SELECT COUNT(*) FROM reading_positions").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }
    }

    @Test
    fun migration5To6() {
        helper.createDatabase(TEST_DB, 5).use { db ->
            db.execSQL(
                "INSERT INTO library_items (id, libraryId, title, author, coverUrl, readingProgress, isDownloaded, isSupported, ebookFileIno) VALUES ('item1', 'lib1', 'Dune', 'Herbert', NULL, 0.25, 0, 1, NULL)"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 6, true, RiffleDatabase.MIGRATION_5_6)

        db.query("SELECT COUNT(*) FROM book_formatting_preferences").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }
    }

    @Test
    fun migration6To7() {
        helper.createDatabase(TEST_DB, 6).use { db ->
            db.execSQL(
                "INSERT INTO book_formatting_preferences (itemId, fontSize, theme, fontFamily, lineSpacing, margins, orientation) VALUES ('item1', 1.0, 'Light', 'Serif', 1.2, 1.0, 'Horizontal')"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 7, true, RiffleDatabase.MIGRATION_6_7)

        db.query("SELECT itemId, showChapterMap FROM book_formatting_preferences WHERE itemId = 'item1'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("item1", cursor.getString(0))
            assertEquals(1, cursor.getInt(1)) // showChapterMap defaults to 1 (true)
        }
    }

    @Test
    fun migration7To8() {
        helper.createDatabase(TEST_DB, 7).use { db ->
            db.execSQL(
                "INSERT INTO library_items (id, libraryId, title, author, coverUrl, readingProgress, isDownloaded, isSupported, ebookFileIno, ebookFormat) VALUES ('item1', 'lib1', 'Dune', 'Herbert', NULL, 0.5, 0, 1, NULL, 'epub')"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 8, true, RiffleDatabase.MIGRATION_7_8)

        db.query("SELECT id, title, description, seriesName, publishedYear, genres, publisher FROM library_items WHERE id = 'item1'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("item1", cursor.getString(0))
            assertEquals("Dune", cursor.getString(1))
            assertNull(cursor.getString(2)) // description defaults to NULL
            assertNull(cursor.getString(3)) // seriesName defaults to NULL
            assertNull(cursor.getString(4)) // publishedYear defaults to NULL
            assertEquals("", cursor.getString(5)) // genres defaults to empty string
            assertNull(cursor.getString(6)) // publisher defaults to NULL
        }
    }

    @Test
    fun migration8To9() {
        helper.createDatabase(TEST_DB, 8).use { db ->
            db.execSQL(
                // genres (added at 7→8, NOT NULL) has only a Kotlin default, not a SQL one, so it
                // isn't in the generated CREATE — the seed must supply it.
                "INSERT INTO library_items (id, libraryId, title, author, coverUrl, readingProgress, isDownloaded, isSupported, ebookFileIno, ebookFormat, genres) VALUES ('item1', 'lib1', 'Dune', 'Herbert', NULL, 0.5, 0, 1, NULL, 'epub', '')"
            )
            db.execSQL(
                "INSERT INTO reading_positions (itemId, cfi) VALUES ('item-1', 'epubcfi(/6/4!/4/1:0)')"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 9, true, RiffleDatabase.MIGRATION_8_9)

        db.query("SELECT id, title, lastOpenedAt FROM library_items WHERE id = 'item1'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("item1", cursor.getString(0))
            assertEquals("Dune", cursor.getString(1))
            assertNull(cursor.getString(2)) // lastOpenedAt defaults to NULL
        }
        db.query("SELECT itemId, cfi, localUpdatedAt FROM reading_positions WHERE itemId = 'item-1'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("item-1", cursor.getString(0))
            assertEquals("epubcfi(/6/4!/4/1:0)", cursor.getString(1))
            assertEquals(0L, cursor.getLong(2)) // localUpdatedAt defaults to 0
        }
    }

    @Test
    fun migration9To10() {
        helper.createDatabase(TEST_DB, 9).use { db ->
            db.execSQL(
                "INSERT INTO library_items (id, libraryId, title, author, coverUrl, readingProgress, isDownloaded, isSupported, ebookFileIno, ebookFormat, " +
                    "description, seriesName, publishedYear, genres, publisher, lastOpenedAt) " +
                    "VALUES ('item1', 'lib1', 'Dune', 'Herbert', NULL, 0.5, 1, 1, NULL, 'epub', 'A desc', NULL, '1965', '', NULL, NULL)"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 10, true, RiffleDatabase.MIGRATION_9_10)

        db.query("SELECT id, title, author, readingProgress, isSupported, ebookFormat FROM library_items WHERE id = 'item1'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("item1", cursor.getString(0))
            assertEquals("Dune", cursor.getString(1))
            assertEquals("Herbert", cursor.getString(2))
            assertEquals(0.5, cursor.getDouble(3), 0.001)
            assertEquals(1, cursor.getInt(4))
            assertEquals("epub", cursor.getString(5))
        }
        // isDownloaded column must not exist
        db.query("PRAGMA table_info(library_items)").use { cursor ->
            val colNames = buildList {
                while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name")))
            }
            assertTrue("isDownloaded must be removed", !colNames.contains("isDownloaded"))
        }
    }

    @Test
    fun migration10To11() {
        helper.createDatabase(TEST_DB, 10).use { db ->
            db.execSQL(
                "INSERT INTO library_items (id, libraryId, title, author, coverUrl, readingProgress, isSupported, ebookFileIno, ebookFormat, description, " +
                    "seriesName, publishedYear, genres, publisher, lastOpenedAt) " +
                    "VALUES ('item1', 'lib1', 'Dune', 'Herbert', NULL, 0.5, 1, NULL, 'epub', 'A desc', NULL, '1965', '', NULL, NULL)"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 11, true, RiffleDatabase.MIGRATION_10_11)

        db.query("SELECT id, title, ebookFormat FROM library_items WHERE id = 'item1'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("item1", cursor.getString(0))
            assertEquals("Dune", cursor.getString(1))
            assertEquals("epub", cursor.getString(2))
        }
        db.query("PRAGMA table_info(library_items)").use { cursor ->
            val colNames = buildList {
                while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name")))
            }
            assertTrue("isSupported must be removed", !colNames.contains("isSupported"))
        }
    }

    @Test
    fun migration11To12() {
        helper.createDatabase(TEST_DB, 11).use { db ->
            db.execSQL(
                "INSERT INTO library_items (id, libraryId, title, author, coverUrl, readingProgress, ebookFileIno, ebookFormat, description, seriesName, " +
                    "publishedYear, genres, publisher, lastOpenedAt) " +
                    "VALUES ('item1', 'lib1', 'Dune', 'Herbert', NULL, 0.5, NULL, 'epub', NULL, NULL, NULL, '', NULL, NULL)"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 12, true, RiffleDatabase.MIGRATION_11_12)

        db.query("SELECT id, title, addedAt FROM library_items WHERE id = 'item1'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("item1", cursor.getString(0))
            assertEquals("Dune", cursor.getString(1))
            assertNull(cursor.getString(2)) // addedAt defaults to NULL
        }
    }

    @Test
    fun migration12To13() {
        helper.createDatabase(TEST_DB, 12).use { db ->
            db.execSQL(
                "INSERT INTO book_formatting_preferences (itemId, fontSize, theme, fontFamily, lineSpacing, margins, orientation, showChapterMap) VALUES ('item1', 1.0, 'Light', 'Serif', 1.2, 1.0, 'Horizontal', 1)"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 13, true, RiffleDatabase.MIGRATION_12_13)

        db.query("SELECT itemId, doublePageSpread FROM book_formatting_preferences WHERE itemId = 'item1'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("item1", cursor.getString(0))
            assertEquals(0, cursor.getInt(1)) // doublePageSpread defaults to 0 (false)
        }
    }

    @Test
    fun migration13To14() {
        helper.createDatabase(TEST_DB, 13).use { db ->
            db.execSQL(
                "INSERT INTO servers (id, url, displayName, isActive, insecureConnectionAllowed) " +
                    "VALUES ('s1', 'http://localhost', 'My Server', 1, 0)"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 14, true, RiffleDatabase.MIGRATION_13_14)

        db.query("SELECT id, url, displayName, username FROM servers WHERE id = 's1'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("s1", cursor.getString(0))
            assertEquals("http://localhost", cursor.getString(1))
            assertEquals("My Server", cursor.getString(2))
            assertEquals("", cursor.getString(3))
        }
    }

    @Test
    fun migration14To15() {
        helper.createDatabase(TEST_DB, 14).use { db ->
            db.execSQL(
                "INSERT INTO book_formatting_preferences (itemId, fontSize, theme, fontFamily, lineSpacing, margins, orientation, showChapterMap, " +
                    "doublePageSpread) " +
                    "VALUES ('item1', 1.0, 'Light', 'Serif', 1.2, 1.0, 'Horizontal', 1, 0)"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 15, true, RiffleDatabase.MIGRATION_14_15)

        db.query("SELECT itemId, justifyText FROM book_formatting_preferences WHERE itemId = 'item1'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("item1", cursor.getString(0))
            assertEquals(0, cursor.getInt(1)) // justifyText defaults to 0 (false)
        }
    }

    @Test
    fun migration15To16() {
        helper.createDatabase(TEST_DB, 15).use { db ->
            db.execSQL(
                "INSERT INTO book_formatting_preferences (itemId, fontSize, theme, fontFamily, lineSpacing, margins, orientation, showChapterMap, " +
                    "doublePageSpread, justifyText) " +
                    "VALUES ('item1', 1.3, 'Dark', 'Serif', 1.5, 1.2, 'Vertical', 1, 0, 1)"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 16, true, RiffleDatabase.MIGRATION_15_16)

        // Existing rows survive verbatim — they become explicit overrides, not null/follow-global.
        db.query(
            "SELECT itemId, fontSize, theme, fontFamily, lineSpacing, margins, orientation, showChapterMap, doublePageSpread, justifyText " +
                "FROM book_formatting_preferences WHERE itemId = 'item1'"
        ).use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("item1", cursor.getString(0))
            assertEquals(1.3, cursor.getDouble(1), 0.001)
            assertEquals("Dark", cursor.getString(2))
            assertEquals("Serif", cursor.getString(3))
            assertEquals(1.5, cursor.getDouble(4), 0.001)
            assertEquals(1.2, cursor.getDouble(5), 0.001)
            assertEquals("Vertical", cursor.getString(6))
            assertEquals(1, cursor.getInt(7))
            assertEquals(0, cursor.getInt(8))
            assertEquals(1, cursor.getInt(9))
        }

        // New writes can store NULL on any non-PK column ("follow global").
        db.execSQL(
            "INSERT INTO book_formatting_preferences (itemId, fontSize, theme, fontFamily, lineSpacing, margins, orientation, showChapterMap, " +
                "doublePageSpread, justifyText) " +
                "VALUES ('item2', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 1)"
        )
        db.query(
            "SELECT fontSize, theme, justifyText FROM book_formatting_preferences WHERE itemId = 'item2'"
        ).use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertTrue("fontSize should be null", cursor.isNull(0))
            assertTrue("theme should be null", cursor.isNull(1))
            assertEquals(1, cursor.getInt(2))
        }
    }

    @Test
    fun migration16To17() {
        helper.createDatabase(TEST_DB, 16).use { db ->
            // Existing row with sparse overrides — only showChapterMap is set.
            db.execSQL(
                "INSERT INTO book_formatting_preferences (itemId, fontSize, theme, fontFamily, lineSpacing, margins, orientation, showChapterMap, " +
                    "doublePageSpread, justifyText) " +
                    "VALUES ('item1', NULL, NULL, NULL, NULL, NULL, NULL, 0, NULL, NULL)"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 17, true, RiffleDatabase.MIGRATION_16_17)

        // Pre-existing data preserved; new column defaults to NULL = follow global.
        db.query(
            "SELECT itemId, showChapterMap, showReadingProgressLabels FROM book_formatting_preferences WHERE itemId = 'item1'"
        ).use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("item1", cursor.getString(0))
            assertEquals(0, cursor.getInt(1))
            assertTrue("showReadingProgressLabels should be null for legacy rows", cursor.isNull(2))
        }

        // New writes can populate the new column.
        db.execSQL(
            "INSERT INTO book_formatting_preferences (itemId, fontSize, theme, fontFamily, lineSpacing, margins, orientation, showChapterMap, " +
                "showReadingProgressLabels, doublePageSpread, justifyText) " +
                "VALUES ('item2', NULL, NULL, NULL, NULL, NULL, NULL, NULL, 0, NULL, NULL)"
        )
        db.query(
            "SELECT showReadingProgressLabels FROM book_formatting_preferences WHERE itemId = 'item2'"
        ).use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }
    }

    @Test
    fun migration17To18() {
        helper.createDatabase(TEST_DB, 17).use { db ->
            db.execSQL(
                "INSERT INTO servers (id, url, displayName, isActive, insecureConnectionAllowed, username) " +
                    "VALUES ('s1', 'http://localhost', 'My Server', 1, 0, 'plamen')"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 18, true, RiffleDatabase.MIGRATION_17_18)

        // Existing rows default to AUDIOBOOKSHELF — backfills the only Server type that existed before this migration.
        db.query("SELECT id, url, displayName, username, serverType FROM servers WHERE id = 's1'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("s1", cursor.getString(0))
            assertEquals("http://localhost", cursor.getString(1))
            assertEquals("My Server", cursor.getString(2))
            assertEquals("plamen", cursor.getString(3))
            assertEquals("AUDIOBOOKSHELF", cursor.getString(4))
        }

        // New Storyteller rows can be inserted with the new value.
        db.execSQL(
            "INSERT INTO servers (id, url, displayName, isActive, insecureConnectionAllowed, username, serverType) " +
                "VALUES ('s2', 'http://media-server:8001', 'My Storyteller', 0, 0, 'plamen', 'STORYTELLER')"
        )
        db.query("SELECT serverType FROM servers WHERE id = 's2'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("STORYTELLER", cursor.getString(0))
        }
    }

    @Test
    fun migration18To19_backfillsActiveServerIdAndCascadeDeletes() {
        helper.createDatabase(TEST_DB, 18).use { db ->
            db.execSQL(
                "INSERT INTO servers (id, url, displayName, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('s1', 'http://localhost', 'Server 1', 1, 0, 'alice', 'AUDIOBOOKSHELF')"
            )
            db.execSQL(
                "INSERT INTO servers (id, url, displayName, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('s2', 'http://other', 'Server 2', 0, 0, 'bob', 'AUDIOBOOKSHELF')"
            )
            db.execSQL(
                "INSERT INTO reading_positions (itemId, cfi, localUpdatedAt) VALUES ('item-1', 'epubcfi(/6/4!/4/1:0)', 12345)"
            )
            db.execSQL(
                "INSERT INTO reading_positions (itemId, cfi, localUpdatedAt) VALUES ('item-2', 'epubcfi(/6/8!/4/1:42)', 67890)"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 19, true, RiffleDatabase.MIGRATION_18_19)

        // Pre-existing rows are attributed to the active server.
        db.query("SELECT serverId, itemId, cfi, localUpdatedAt FROM reading_positions ORDER BY itemId").use { cursor ->
            assertEquals(2, cursor.count)
            cursor.moveToFirst()
            assertEquals("s1", cursor.getString(0))
            assertEquals("item-1", cursor.getString(1))
            assertEquals("epubcfi(/6/4!/4/1:0)", cursor.getString(2))
            assertEquals(12345L, cursor.getLong(3))
            cursor.moveToNext()
            assertEquals("s1", cursor.getString(0))
            assertEquals("item-2", cursor.getString(1))
            assertEquals("epubcfi(/6/8!/4/1:42)", cursor.getString(2))
            assertEquals(67890L, cursor.getLong(3))
        }

        // Different servers can now hold distinct positions for the same itemId.
        db.execSQL(
            "INSERT INTO reading_positions (serverId, itemId, cfi, localUpdatedAt) " +
                "VALUES ('s2', 'item-1', 'epubcfi(/6/4!/4/1:999)', 99999)"
        )
        db.query("SELECT cfi FROM reading_positions WHERE serverId = 's1' AND itemId = 'item-1'").use { cursor ->
            cursor.moveToFirst()
            assertEquals("epubcfi(/6/4!/4/1:0)", cursor.getString(0))
        }
        db.query("SELECT cfi FROM reading_positions WHERE serverId = 's2' AND itemId = 'item-1'").use { cursor ->
            cursor.moveToFirst()
            assertEquals("epubcfi(/6/4!/4/1:999)", cursor.getString(0))
        }

        // FK cascade: deleting a server wipes that server's positions but leaves others untouched.
        db.execSQL("PRAGMA foreign_keys = ON")
        db.execSQL("DELETE FROM servers WHERE id = 's2'")
        db.query("SELECT COUNT(*) FROM reading_positions WHERE serverId = 's2'").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }
        db.query("SELECT COUNT(*) FROM reading_positions WHERE serverId = 's1'").use { cursor ->
            cursor.moveToFirst()
            assertEquals(2, cursor.getInt(0))
        }
    }

    @Test
    fun migration18To19_dropsRowsWhenNoActiveServer() {
        helper.createDatabase(TEST_DB, 18).use { db ->
            db.execSQL(
                "INSERT INTO servers (id, url, displayName, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('s1', 'http://localhost', 'Server 1', 0, 0, 'alice', 'AUDIOBOOKSHELF')"
            )
            db.execSQL(
                "INSERT INTO reading_positions (itemId, cfi, localUpdatedAt) VALUES ('orphan', 'epubcfi(/6/4!/4/1:0)', 1)"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 19, true, RiffleDatabase.MIGRATION_18_19)

        db.query("SELECT COUNT(*) FROM reading_positions").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }
    }

    @Test
    fun migration19To20() {
        helper.createDatabase(TEST_DB, 19).use { db ->
            // Existing row with sparse overrides — only showReadingProgressLabels set.
            db.execSQL(
                "INSERT INTO book_formatting_preferences (itemId, fontSize, theme, fontFamily, lineSpacing, margins, orientation, showChapterMap, " +
                    "showReadingProgressLabels, doublePageSpread, justifyText) " +
                    "VALUES ('item1', NULL, NULL, NULL, NULL, NULL, NULL, NULL, 1, NULL, NULL)"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 20, true, RiffleDatabase.MIGRATION_19_20)

        // Pre-existing data preserved; new column defaults to NULL = follow global.
        db.query(
            "SELECT itemId, showReadingProgressLabels, showCurrentChapterLabel FROM book_formatting_preferences WHERE itemId = 'item1'"
        ).use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("item1", cursor.getString(0))
            assertEquals(1, cursor.getInt(1))
            assertTrue("showCurrentChapterLabel should be null for legacy rows", cursor.isNull(2))
        }

        // New writes can populate the new column.
        db.execSQL(
            "INSERT INTO book_formatting_preferences (itemId, fontSize, theme, fontFamily, lineSpacing, margins, orientation, showChapterMap, " +
                "showReadingProgressLabels, showCurrentChapterLabel, doublePageSpread, justifyText) " +
                "VALUES ('item2', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 1, NULL, NULL)"
        )
        db.query(
            "SELECT showCurrentChapterLabel FROM book_formatting_preferences WHERE itemId = 'item2'"
        ).use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals(1, cursor.getInt(0))
        }
    }

    @Test
    fun migration20To21_dropsDisplayNameAndPreservesData() {
        helper.createDatabase(TEST_DB, 20).use { db ->
            db.execSQL(
                "INSERT INTO servers (id, url, displayName, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('s1', 'http://media-server:13378', 'media-server', 1, 0, 'plamen', 'AUDIOBOOKSHELF')"
            )
            db.execSQL(
                "INSERT INTO servers (id, url, displayName, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('s2', 'http://media-server:8001', 'media-server', 0, 1, 'plamen', 'STORYTELLER')"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 21, true, RiffleDatabase.MIGRATION_20_21)

        // displayName column is gone; every other column survives unchanged.
        db.query("SELECT id, url, isActive, insecureConnectionAllowed, username, serverType FROM servers ORDER BY id").use { cursor ->
            assertEquals(2, cursor.count)
            cursor.moveToFirst()
            assertEquals("s1", cursor.getString(0))
            assertEquals("http://media-server:13378", cursor.getString(1))
            assertEquals(1, cursor.getInt(2))
            assertEquals(0, cursor.getInt(3))
            assertEquals("plamen", cursor.getString(4))
            assertEquals("AUDIOBOOKSHELF", cursor.getString(5))
            cursor.moveToNext()
            assertEquals("s2", cursor.getString(0))
            assertEquals("http://media-server:8001", cursor.getString(1))
            assertEquals(0, cursor.getInt(2))
            assertEquals(1, cursor.getInt(3))
            assertEquals("plamen", cursor.getString(4))
            assertEquals("STORYTELLER", cursor.getString(5))
        }
    }

    @Test
    fun migration21To22_addsIsbnAsinAndReadaloudLinksKeyedByAbsItem() {
        helper.createDatabase(TEST_DB, 21).use { db ->
            // Pre-existing library_item row that must survive the isbn/asin column add.
            db.execSQL(
                "INSERT INTO library_items (id, libraryId, title, author, coverUrl, readingProgress, ebookFileIno, ebookFormat, description, seriesName, " +
                    "publishedYear, genres, publisher, lastOpenedAt, addedAt) " +
                    "VALUES ('item1', 'lib1', 'Dune', 'Herbert', NULL, 0.5, NULL, 'epub', NULL, NULL, NULL, '', NULL, NULL, NULL)"
            )
            // Two servers — one Storyteller, one ABS — that the link will reference.
            db.execSQL(
                "INSERT INTO servers (id, url, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('st1', 'http://media-server:8001', 0, 0, 'plamen', 'STORYTELLER')"
            )
            db.execSQL(
                "INSERT INTO servers (id, url, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('abs1', 'http://media-server:13378', 1, 0, 'plamen', 'AUDIOBOOKSHELF')"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 22, true, RiffleDatabase.MIGRATION_21_22)

        // isbn/asin columns default to NULL on pre-existing rows.
        db.query("SELECT id, isbn, asin FROM library_items WHERE id = 'item1'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("item1", cursor.getString(0))
            assertNull(cursor.getString(1))
            assertNull(cursor.getString(2))
        }
        // New writes can populate them.
        db.execSQL(
            "INSERT INTO library_items (id, libraryId, title, author, coverUrl, readingProgress, ebookFileIno, ebookFormat, description, seriesName, " +
                "publishedYear, genres, publisher, lastOpenedAt, addedAt, isbn, asin) " +
                "VALUES ('item2', 'lib1', 'Atomic Habits', 'James Clear', NULL, 0.0, NULL, 'epub', NULL, NULL, NULL, '', NULL, NULL, NULL, '9780735211292', 'B07D23CFGR')"
        )
        db.query("SELECT isbn, asin FROM library_items WHERE id = 'item2'").use { cursor ->
            cursor.moveToFirst()
            assertEquals("9780735211292", cursor.getString(0))
            assertEquals("B07D23CFGR", cursor.getString(1))
        }

        // readaloud_links starts empty.
        db.query("SELECT COUNT(*) FROM readaloud_links").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }

        // A readaloud can hold multiple ABS-side rows — ebook entry + audiobook stub.
        db.execSQL(
            "INSERT INTO readaloud_links " +
                "(absServerId, absLibraryItemId, storytellerServerId, storytellerBookId, state, userConfirmed, createdAt, updatedAt) " +
                "VALUES ('abs1', 'item-ebook', 'st1', 'book-42', 'CONFIRMED', 0, 1000, 1000)"
        )
        db.execSQL(
            "INSERT INTO readaloud_links " +
                "(absServerId, absLibraryItemId, storytellerServerId, storytellerBookId, state, userConfirmed, createdAt, updatedAt) " +
                "VALUES ('abs1', 'item-audio', 'st1', 'book-42', 'CONFIRMED', 0, 1100, 1100)"
        )
        db.query("SELECT COUNT(*) FROM readaloud_links WHERE storytellerBookId = 'book-42'").use { cursor ->
            cursor.moveToFirst()
            assertEquals(2, cursor.getInt(0))
        }

        // Primary key is the ABS side: same (absServerId, absLibraryItemId) collides via REPLACE.
        db.execSQL(
            "INSERT OR REPLACE INTO readaloud_links " +
                "(absServerId, absLibraryItemId, storytellerServerId, storytellerBookId, state, userConfirmed, createdAt, updatedAt) " +
                "VALUES ('abs1', 'item-ebook', 'st1', 'book-42', 'CONFIRMED', 1, 1000, 2000)"
        )
        db.query(
            "SELECT storytellerBookId, userConfirmed, updatedAt FROM readaloud_links " +
                "WHERE absServerId = 'abs1' AND absLibraryItemId = 'item-ebook'",
        ).use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("book-42", cursor.getString(0))
            assertEquals(1, cursor.getInt(1))
            assertEquals(2000L, cursor.getLong(2))
        }

        // FK cascade on the ABS side.
        db.execSQL("PRAGMA foreign_keys = ON")
        db.execSQL("DELETE FROM servers WHERE id = 'abs1'")
        db.query("SELECT COUNT(*) FROM readaloud_links").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }

        // FK cascade on the Storyteller side.
        db.execSQL(
            "INSERT INTO servers (id, url, isActive, insecureConnectionAllowed, username, serverType) " +
                "VALUES ('abs2', 'http://other:13378', 0, 0, 'plamen', 'AUDIOBOOKSHELF')"
        )
        db.execSQL(
            "INSERT INTO readaloud_links " +
                "(absServerId, absLibraryItemId, storytellerServerId, storytellerBookId, state, userConfirmed, createdAt, updatedAt) " +
                "VALUES ('abs2', 'item-1', 'st1', 'book-99', 'CONFIRMED', 0, 5000, 5000)"
        )
        db.execSQL("DELETE FROM servers WHERE id = 'st1'")
        db.query("SELECT COUNT(*) FROM readaloud_links").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }
    }

    @Test
    fun migration22To23_addsReadaloudCandidatesAndDismissals() {
        helper.createDatabase(TEST_DB, 22).use { db ->
            db.execSQL(
                "INSERT INTO servers (id, url, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('st1', 'http://media-server:8001', 0, 0, 'plamen', 'STORYTELLER')"
            )
            db.execSQL(
                "INSERT INTO servers (id, url, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('abs1', 'http://media-server:13378', 1, 0, 'plamen', 'AUDIOBOOKSHELF')"
            )
            // A pre-existing readaloud_link must survive untouched.
            db.execSQL(
                "INSERT INTO readaloud_links " +
                    "(absServerId, absLibraryItemId, storytellerServerId, storytellerBookId, state, userConfirmed, createdAt, updatedAt) " +
                    "VALUES ('abs1', 'item-ebook', 'st1', 'book-42', 'CONFIRMED', 1, 1000, 1000)"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 23, true, RiffleDatabase.MIGRATION_22_23)

        // Both new tables start empty.
        db.query("SELECT COUNT(*) FROM readaloud_candidates").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }
        db.query("SELECT COUNT(*) FROM readaloud_dismissals").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }
        // The pre-existing link is preserved across the migration.
        db.query("SELECT userConfirmed FROM readaloud_links WHERE absServerId = 'abs1' AND absLibraryItemId = 'item-ebook'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals(1, cursor.getInt(0))
        }

        // Candidates can be written with a score; PK is the full (readaloud, ABS item) pair.
        db.execSQL(
            "INSERT INTO readaloud_candidates " +
                "(storytellerServerId, storytellerBookId, absServerId, absLibraryItemId, score) " +
                "VALUES ('st1', 'book-7', 'abs1', 'cand-a', 0.91)"
        )
        db.execSQL(
            "INSERT INTO readaloud_candidates " +
                "(storytellerServerId, storytellerBookId, absServerId, absLibraryItemId, score) " +
                "VALUES ('st1', 'book-7', 'abs1', 'cand-b', 0.88)"
        )
        db.query("SELECT score FROM readaloud_candidates WHERE storytellerBookId = 'book-7' AND absLibraryItemId = 'cand-a'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals(0.91, cursor.getDouble(0), 0.0001)
        }
        db.query("SELECT COUNT(*) FROM readaloud_candidates WHERE storytellerBookId = 'book-7'").use { cursor ->
            cursor.moveToFirst()
            assertEquals(2, cursor.getInt(0))
        }

        // Dismissals: a per-book "don't ask again" (empty ABS ids) and a per-candidate dismissal
        // coexist for the same book because the ABS ids are part of the key.
        db.execSQL(
            "INSERT INTO readaloud_dismissals " +
                "(storytellerServerId, storytellerBookId, scope, absServerId, absLibraryItemId) " +
                "VALUES ('st1', 'book-9', 'BOOK', '', '')"
        )
        db.execSQL(
            "INSERT INTO readaloud_dismissals " +
                "(storytellerServerId, storytellerBookId, scope, absServerId, absLibraryItemId) " +
                "VALUES ('st1', 'book-9', 'CANDIDATE', 'abs1', 'cand-x')"
        )
        db.query("SELECT COUNT(*) FROM readaloud_dismissals WHERE storytellerBookId = 'book-9'").use { cursor ->
            cursor.moveToFirst()
            assertEquals(2, cursor.getInt(0))
        }

        // FK cascade clears candidates when the ABS server is removed.
        db.execSQL("PRAGMA foreign_keys = ON")
        db.execSQL("DELETE FROM servers WHERE id = 'abs1'")
        db.query("SELECT COUNT(*) FROM readaloud_candidates").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }
        // Removing the Storyteller server cascades candidates and dismissals away.
        db.execSQL("DELETE FROM servers WHERE id = 'st1'")
        db.query("SELECT COUNT(*) FROM readaloud_dismissals").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }
    }

    @Test
    fun migration23To24_addsCrossEpubIndexCacheTable() {
        helper.createDatabase(TEST_DB, 23).use { db ->
            // A pre-existing readaloud_links row that must survive the new table being added.
            db.execSQL(
                "INSERT INTO servers (id, url, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('st1', 'http://media-server:8001', 0, 0, 'plamen', 'STORYTELLER')"
            )
            db.execSQL(
                "INSERT INTO servers (id, url, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('abs1', 'http://media-server:13378', 1, 0, 'plamen', 'AUDIOBOOKSHELF')"
            )
            db.execSQL(
                "INSERT INTO readaloud_links " +
                    "(absServerId, absLibraryItemId, storytellerServerId, storytellerBookId, state, userConfirmed, createdAt, updatedAt) " +
                    "VALUES ('abs1', 'item1', 'st1', 'book-1', 'CONFIRMED', 0, 1000, 1000)"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 24, true, RiffleDatabase.MIGRATION_23_24)

        // Pre-existing data survives.
        db.query("SELECT COUNT(*) FROM readaloud_links").use { cursor ->
            cursor.moveToFirst()
            assertEquals(1, cursor.getInt(0))
        }

        // New cache table exists and starts empty.
        db.query("SELECT COUNT(*) FROM cross_epub_index").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }

        // A row keyed by both checksums round-trips.
        db.execSQL(
            "INSERT INTO cross_epub_index (absEpubChecksum, storytellerEpubChecksum, perChapterMapsBlob, builtAt) " +
                "VALUES ('absChk', 'stChk', '[{\"absChars\":12,\"storytellerChars\":12}]', 5000)"
        )
        db.query(
            "SELECT perChapterMapsBlob, builtAt FROM cross_epub_index " +
                "WHERE absEpubChecksum = 'absChk' AND storytellerEpubChecksum = 'stChk'",
        ).use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("[{\"absChars\":12,\"storytellerChars\":12}]", cursor.getString(0))
            assertEquals(5000L, cursor.getLong(1))
        }

        // A different checksum on either side is a distinct row (invalidation = keyed miss).
        db.execSQL(
            "INSERT INTO cross_epub_index (absEpubChecksum, storytellerEpubChecksum, perChapterMapsBlob, builtAt) " +
                "VALUES ('absChk2', 'stChk', '[]', 6000)"
        )
        db.query("SELECT COUNT(*) FROM cross_epub_index").use { cursor ->
            cursor.moveToFirst()
            assertEquals(2, cursor.getInt(0))
        }

        // Same composite key collides via REPLACE.
        db.execSQL(
            "INSERT OR REPLACE INTO cross_epub_index (absEpubChecksum, storytellerEpubChecksum, perChapterMapsBlob, builtAt) " +
                "VALUES ('absChk', 'stChk', '[]', 9000)"
        )
        db.query("SELECT builtAt FROM cross_epub_index WHERE absEpubChecksum = 'absChk' AND storytellerEpubChecksum = 'stChk'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals(9000L, cursor.getLong(0))
        }
    }

    @Test
    fun migration24To25_addsSyncReadyAnnotationsStoreKeyedByAbsItem() {
        helper.createDatabase(TEST_DB, 24).use { db ->
            // An ABS server the annotation will reference (FK target).
            db.execSQL(
                "INSERT INTO servers (id, url, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('abs1', 'http://media-server:13378', 1, 0, 'plamen', 'AUDIOBOOKSHELF')"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 25, true, RiffleDatabase.MIGRATION_24_25)

        // The new table starts empty.
        db.query("SELECT COUNT(*) FROM annotations").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }

        // A full sync-ready highlight row — CFI *range*, snippet, chapter href, provenance,
        // tombstone flag — writes and reads back intact.
        db.execSQL(
            "INSERT INTO annotations " +
                "(id, serverId, itemId, type, cfi, color, note, textSnippet, chapterHref, createdAt, updatedAt, originDeviceId, lastModifiedByDeviceId, " +
                "deleted) " +
                "VALUES ('uuid-1', 'abs1', 'item-1', 'HIGHLIGHT', 'epubcfi(/6/4!/4/2,/1:0,/1:10)', 'yellow', NULL, 'hello world', 'chap01.xhtml', 1000, 1000, 'device-A', 'device-A', 0)"
        )
        db.query(
            "SELECT serverId, itemId, type, cfi, color, note, textSnippet, chapterHref, originDeviceId, lastModifiedByDeviceId, deleted " +
                "FROM annotations WHERE id = 'uuid-1'"
        ).use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("abs1", cursor.getString(0))
            assertEquals("item-1", cursor.getString(1))
            assertEquals("HIGHLIGHT", cursor.getString(2))
            assertEquals("epubcfi(/6/4!/4/2,/1:0,/1:10)", cursor.getString(3))
            assertEquals("yellow", cursor.getString(4))
            assertNull(cursor.getString(5))
            assertEquals("hello world", cursor.getString(6))
            assertEquals("chap01.xhtml", cursor.getString(7))
            assertEquals("device-A", cursor.getString(8))
            assertEquals("device-A", cursor.getString(9))
            assertEquals(0, cursor.getInt(10))
        }

        // A note (nullable column populated) coexists with the highlight.
        db.execSQL(
            "INSERT INTO annotations " +
                "(id, serverId, itemId, type, cfi, color, note, textSnippet, chapterHref, createdAt, updatedAt, originDeviceId, lastModifiedByDeviceId, " +
                "deleted) " +
                "VALUES ('uuid-2', 'abs1', 'item-1', 'HIGHLIGHT', 'epubcfi(/6/4!/6/2,/1:0,/1:4)', 'yellow', 'my thought', 'word', 'chap01.xhtml', 1100, 1100, 'device-A', 'device-A', 0)"
        )
        db.query("SELECT note FROM annotations WHERE id = 'uuid-2'").use { cursor ->
            cursor.moveToFirst()
            assertEquals("my thought", cursor.getString(0))
        }

        // FK cascade: removing the ABS server clears its annotations.
        db.execSQL("PRAGMA foreign_keys = ON")
        db.execSQL("DELETE FROM servers WHERE id = 'abs1'")
        db.query("SELECT COUNT(*) FROM annotations").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }
    }

    // 25 → 26: key Library Items by (serverId, itemId) end-to-end (issue #81, ADR 0029).
    // `library_items` gains a `serverId` column + composite PK (serverId, id), backfilled from
    // each item's owning library (libraryId → libraries.serverId). The series_items /
    // collection_items join tables and book_formatting_preferences gain `serverId` in their PKs,
    // backfilled by resolving itemId → library_items → libraries.serverId. This lets two
    // Storyteller Servers each hold a book "1" without collision. Orphan rows whose item/library
    // no longer resolves to a Server are dropped.
    @Test
    fun migration25To26_keysLibraryItemsByServerAndItem() {
        helper.createDatabase(TEST_DB, 25).use { db ->
            // Two Storyteller servers, each with one library.
            db.execSQL(
                "INSERT INTO servers (id, url, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('s1', 'http://story-a', 1, 0, 'plamen', 'STORYTELLER')"
            )
            db.execSQL(
                "INSERT INTO servers (id, url, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('s2', 'http://story-b', 0, 0, 'plamen', 'STORYTELLER')"
            )
            db.execSQL("INSERT INTO libraries (id, name, mediaType, serverId, isUnsupported) VALUES ('libA', 'Books A', 'book', 's1', 0)")
            db.execSQL("INSERT INTO libraries (id, name, mediaType, serverId, isUnsupported) VALUES ('libB', 'Books B', 'book', 's2', 0)")

            // Pre-migration the PK is itemId alone, so the two servers' book "1" can't both exist
            // yet; seed item "1" on s1 and item "2" on s2.
            db.execSQL(
                "INSERT INTO library_items (id, libraryId, title, author, coverUrl, readingProgress, ebookFormat, genres) " +
                    "VALUES ('1', 'libA', 'War and Peace', 'Tolstoy', NULL, 0.25, 'epub', '')"
            )
            db.execSQL(
                "INSERT INTO library_items (id, libraryId, title, author, coverUrl, readingProgress, ebookFormat, genres) " +
                    "VALUES ('2', 'libB', 'Picture Book', 'Anon', NULL, 0.5, 'epub', '')"
            )

            // Series / collection groupings and formatting prefs for s1's book "1".
            db.execSQL("INSERT INTO series (id, libraryId, name, coverUrl, bookCount) VALUES ('ser1', 'libA', 'Classics', NULL, 1)")
            db.execSQL("INSERT INTO collections (id, libraryId, name, bookCount) VALUES ('col1', 'libA', 'Favourites', 1)")
            db.execSQL("INSERT INTO series_items (seriesId, itemId, sequenceOrder) VALUES ('ser1', '1', 1.0)")
            db.execSQL("INSERT INTO collection_items (collectionId, itemId) VALUES ('col1', '1')")
            db.execSQL(
                "INSERT INTO book_formatting_preferences (itemId, fontSize, theme) VALUES ('1', 18.0, 'sepia')"
            )

            // An orphan formatting-pref row whose item no longer exists — must be dropped.
            db.execSQL(
                "INSERT INTO book_formatting_preferences (itemId, fontSize, theme) VALUES ('ghost', 99.0, 'dark')"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 26, true, RiffleDatabase.MIGRATION_25_26)

        // library_items: serverId backfilled from the owning library, data preserved.
        db.query("SELECT serverId, libraryId, title, readingProgress FROM library_items WHERE id = '1'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("s1", cursor.getString(0))
            assertEquals("libA", cursor.getString(1))
            assertEquals("War and Peace", cursor.getString(2))
            assertEquals(0.25f, cursor.getFloat(3), 0.0001f)
        }
        db.query("SELECT serverId FROM library_items WHERE id = '2'").use { cursor ->
            cursor.moveToFirst()
            assertEquals("s2", cursor.getString(0))
        }

        // Composite PK now lets the two servers' book "1" coexist as distinct rows.
        db.execSQL(
            "INSERT INTO library_items (serverId, id, libraryId, title, author, coverUrl, readingProgress, ebookFormat, genres) " +
                "VALUES ('s2', '1', 'libB', 'A Different Book', 'Someone', NULL, 0.0, 'epub', '')"
        )
        db.query("SELECT title FROM library_items WHERE serverId = 's1' AND id = '1'").use { cursor ->
            cursor.moveToFirst()
            assertEquals("War and Peace", cursor.getString(0))
        }
        db.query("SELECT title FROM library_items WHERE serverId = 's2' AND id = '1'").use { cursor ->
            cursor.moveToFirst()
            assertEquals("A Different Book", cursor.getString(0))
        }

        // Join tables carry serverId, backfilled from the item's owning server.
        db.query("SELECT serverId, sequenceOrder FROM series_items WHERE seriesId = 'ser1' AND itemId = '1'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("s1", cursor.getString(0))
            assertEquals(1.0f, cursor.getFloat(1), 0.0001f)
        }
        db.query("SELECT serverId FROM collection_items WHERE collectionId = 'col1' AND itemId = '1'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("s1", cursor.getString(0))
        }

        // Formatting prefs: serverId backfilled, value preserved; orphan dropped.
        db.query("SELECT serverId, fontSize, theme FROM book_formatting_preferences WHERE itemId = '1'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("s1", cursor.getString(0))
            assertEquals(18.0f, cursor.getFloat(1), 0.0001f)
            assertEquals("sepia", cursor.getString(2))
        }
        db.query("SELECT COUNT(*) FROM book_formatting_preferences WHERE itemId = 'ghost'").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }

        // Two servers' formatting for book "1" no longer collide.
        db.execSQL(
            "INSERT INTO book_formatting_preferences (serverId, itemId, fontSize, theme) VALUES ('s2', '1', 32.0, 'dark')"
        )
        db.query("SELECT fontSize FROM book_formatting_preferences WHERE serverId = 's1' AND itemId = '1'").use { cursor ->
            cursor.moveToFirst()
            assertEquals(18.0f, cursor.getFloat(0), 0.0001f)
        }
        db.query("SELECT fontSize FROM book_formatting_preferences WHERE serverId = 's2' AND itemId = '1'").use { cursor ->
            cursor.moveToFirst()
            assertEquals(32.0f, cursor.getFloat(0), 0.0001f)
        }

        // FK cascade: removing a server clears its library items.
        db.execSQL("PRAGMA foreign_keys = ON")
        db.execSQL("DELETE FROM servers WHERE id = 's2'")
        db.query("SELECT COUNT(*) FROM library_items WHERE serverId = 's2'").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }
        db.query("SELECT COUNT(*) FROM library_items WHERE serverId = 's1'").use { cursor ->
            cursor.moveToFirst()
            assertEquals(1, cursor.getInt(0))
        }
    }

    @Test
    fun migration26To27_addsReadaloudResumePositionsKeyedByServerAndItem() {
        helper.createDatabase(TEST_DB, 26).use { db ->
            // A server the resume position will reference (FK target), plus a pre-existing reading
            // position that must survive the new table being added.
            db.execSQL(
                "INSERT INTO servers (id, url, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('s1', 'http://media-server:8001', 1, 0, 'plamen', 'STORYTELLER')"
            )
            db.execSQL(
                "INSERT INTO reading_positions (serverId, itemId, cfi, localUpdatedAt) " +
                    "VALUES ('s1', 'item-1', 'epubcfi(/6/2!/4/1:0)', 1000)"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 27, true, RiffleDatabase.MIGRATION_26_27)

        // Pre-existing data survives.
        db.query("SELECT cfi FROM reading_positions WHERE serverId = 's1' AND itemId = 'item-1'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("epubcfi(/6/2!/4/1:0)", cursor.getString(0))
        }

        // New table exists and starts empty.
        db.query("SELECT COUNT(*) FROM readaloud_resume_positions").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }

        // A full resume row round-trips, including nullable progression/fragmentRef populated.
        db.execSQL(
            "INSERT INTO readaloud_resume_positions (serverId, itemId, href, progression, fragmentRef, localUpdatedAt) " +
                "VALUES ('s1', 'item-1', 'chap03.xhtml', 0.42, 'chap03.xhtml#sent12', 5000)"
        )
        db.query(
            "SELECT href, progression, fragmentRef, localUpdatedAt FROM readaloud_resume_positions " +
                "WHERE serverId = 's1' AND itemId = 'item-1'"
        ).use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("chap03.xhtml", cursor.getString(0))
            assertEquals(0.42, cursor.getDouble(1), 1e-9)
            assertEquals("chap03.xhtml#sent12", cursor.getString(2))
            assertEquals(5000L, cursor.getLong(3))
        }

        // Nullable columns accept NULL (close with no resolvable column/sentence).
        db.execSQL(
            "INSERT INTO readaloud_resume_positions (serverId, itemId, href, progression, fragmentRef, localUpdatedAt) " +
                "VALUES ('s1', 'item-2', 'chap01.xhtml', NULL, NULL, 6000)"
        )
        db.query("SELECT progression, fragmentRef FROM readaloud_resume_positions WHERE serverId = 's1' AND itemId = 'item-2'").use { cursor ->
            cursor.moveToFirst()
            assertTrue(cursor.isNull(0))
            assertTrue(cursor.isNull(1))
        }

        // FK cascade: removing the server clears its resume positions.
        db.execSQL("PRAGMA foreign_keys = ON")
        db.execSQL("DELETE FROM servers WHERE id = 's1'")
        db.query("SELECT COUNT(*) FROM readaloud_resume_positions").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }
    }

    @Test
    fun migration27To28_addsLanguageColumnToLibraryItems() {
        helper.createDatabase(TEST_DB, 27).use { db ->
            db.execSQL(
                "INSERT INTO servers (id, url, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('s1', 'http://media-server', 1, 0, 'plamen', 'AUDIOBOOKSHELF')"
            )
            db.execSQL("INSERT INTO libraries (id, name, mediaType, serverId, isUnsupported) VALUES ('lib1', 'Books', 'book', 's1', 0)")
            // A pre-existing item with all the columns the migration must preserve.
            db.execSQL(
                "INSERT INTO library_items (serverId, id, libraryId, title, author, coverUrl, readingProgress, ebookFormat, genres, publishedYear) " +
                    "VALUES ('s1', '1', 'lib1', 'The Colour of Magic', 'Terry Pratchett', NULL, 0.3, 'epub', 'Fiction', '1983')"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 28, true, RiffleDatabase.MIGRATION_27_28)

        // Pre-existing data preserved; new language column defaults to NULL.
        db.query("SELECT title, publishedYear, language FROM library_items WHERE serverId = 's1' AND id = '1'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("The Colour of Magic", cursor.getString(0))
            assertEquals("1983", cursor.getString(1))
            assertTrue(cursor.isNull(2))
        }

        // The new column accepts a value.
        db.execSQL("UPDATE library_items SET language = 'English' WHERE serverId = 's1' AND id = '1'")
        db.query("SELECT language FROM library_items WHERE serverId = 's1' AND id = '1'").use { cursor ->
            cursor.moveToFirst()
            assertEquals("English", cursor.getString(0))
        }
    }

    @Test
    fun migration28To29_addsHasAudioColumn() {
        helper.createDatabase(TEST_DB, 28).use { db ->
            db.execSQL(
                "INSERT INTO servers (id, url, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('s1', 'http://localhost', 1, 0, '', 'AUDIOBOOKSHELF')"
            )
            db.execSQL("INSERT INTO libraries (id, name, mediaType, serverId, isUnsupported) VALUES ('libA', 'Books', 'book', 's1', 0)")
            db.execSQL(
                "INSERT INTO library_items (serverId, id, libraryId, title, author, coverUrl, readingProgress, ebookFormat, genres) " +
                    "VALUES ('s1', '1', 'libA', 'Foundation''s Edge', 'Asimov', NULL, 0.25, 'epub', '')"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 29, true, RiffleDatabase.MIGRATION_28_29)

        // New hasAudio column defaults to 0 and pre-existing data is preserved.
        db.query("SELECT hasAudio, title, readingProgress FROM library_items WHERE serverId = 's1' AND id = '1'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
            assertEquals("Foundation's Edge", cursor.getString(1))
            assertEquals(0.25f, cursor.getFloat(2), 0.0001f)
        }

        // The column is writable as a real audio flag.
        db.execSQL(
            "INSERT INTO library_items (serverId, id, libraryId, title, author, coverUrl, readingProgress, ebookFormat, genres, hasAudio) " +
                "VALUES ('s1', '2', 'libA', 'Audiobook', 'Asimov', NULL, 0.0, 'unsupported', '', 1)"
        )
        db.query("SELECT hasAudio FROM library_items WHERE serverId = 's1' AND id = '2'").use { cursor ->
            cursor.moveToFirst()
            assertEquals(1, cursor.getInt(0))
        }
    }

    @Test
    fun migration29To30_addsAudioDurationSecColumn() {
        helper.createDatabase(TEST_DB, 29).use { db ->
            db.execSQL(
                "INSERT INTO servers (id, url, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('s1', 'http://localhost', 1, 0, '', 'AUDIOBOOKSHELF')"
            )
            db.execSQL("INSERT INTO libraries (id, name, mediaType, serverId, isUnsupported) VALUES ('libA', 'Books', 'book', 's1', 0)")
            db.execSQL(
                "INSERT INTO library_items (serverId, id, libraryId, title, author, coverUrl, readingProgress, ebookFormat, genres, hasAudio) " +
                    "VALUES ('s1', '1', 'libA', 'Foundation''s Edge', 'Asimov', NULL, 0.25, 'epub', '', 0)"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 30, true, RiffleDatabase.MIGRATION_29_30)

        // New audioDurationSec column defaults to 0; pre-existing data (incl. hasAudio) preserved.
        db.query("SELECT audioDurationSec, hasAudio, title FROM library_items WHERE serverId = 's1' AND id = '1'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals(0.0, cursor.getDouble(0), 0.0001)
            assertEquals(0, cursor.getInt(1))
            assertEquals("Foundation's Edge", cursor.getString(2))
        }

        // The column is writable as a real duration.
        db.execSQL(
            "INSERT INTO library_items (serverId, id, libraryId, title, author, coverUrl, readingProgress, ebookFormat, genres, hasAudio, audioDurationSec) " +
                "VALUES ('s1', '2', 'libA', 'Audiobook', 'Asimov', NULL, 0.0, 'unsupported', '', 1, 39214.5)"
        )
        db.query("SELECT audioDurationSec FROM library_items WHERE serverId = 's1' AND id = '2'").use { cursor ->
            cursor.moveToFirst()
            assertEquals(39214.5, cursor.getDouble(0), 0.0001)
        }
    }

    @Test
    fun migration30To31_reKeysLibrariesByServerIdAndId() {
        helper.createDatabase(TEST_DB, 30).use { db ->
            // Two Servers on the same Audiobookshelf instance (issue #113).
            db.execSQL(
                "INSERT INTO servers (id, url, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('s1', 'http://media-server', 1, 0, 'test', 'AUDIOBOOKSHELF')"
            )
            db.execSQL(
                "INSERT INTO servers (id, url, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('s2', 'http://media-server', 0, 0, 'plamen', 'AUDIOBOOKSHELF')"
            )
            // A pre-existing library owned by s1. Under the v30 bare-id PK only one row per id can
            // exist, so the collision can't be pre-seeded here — the migration must enable it.
            db.execSQL("INSERT INTO libraries (id, name, mediaType, serverId, isUnsupported) VALUES ('lib', 'Books', 'book', 's1', 1)")
            // An orphan whose serverId references no Server — dropped so the new FK holds.
            db.execSQL("INSERT INTO libraries (id, name, mediaType, serverId, isUnsupported) VALUES ('orphan', 'Ghost', 'book', 'ghost', 0)")
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 31, true, RiffleDatabase.MIGRATION_30_31)

        // s1's library is preserved with all its column values.
        db.query("SELECT name, mediaType, isUnsupported FROM libraries WHERE serverId = 's1' AND id = 'lib'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("Books", cursor.getString(0))
            assertEquals("book", cursor.getString(1))
            assertEquals(1, cursor.getInt(2))
        }
        // The orphan row was dropped.
        db.query("SELECT COUNT(*) FROM libraries WHERE id = 'orphan'").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }
        // The composite key now lets the other Server own a same-id library — the heart of #113.
        db.execSQL("INSERT INTO libraries (id, name, mediaType, serverId, isUnsupported) VALUES ('lib', 'Audiobooks', 'book', 's2', 0)")
        db.query("SELECT name FROM libraries WHERE id = 'lib' ORDER BY serverId").use { cursor ->
            assertEquals(2, cursor.count)
            cursor.moveToFirst()
            assertEquals("Books", cursor.getString(0))
            cursor.moveToNext()
            assertEquals("Audiobooks", cursor.getString(0))
        }
        // FK cascade: removing a Server clears its libraries (and only its own).
        db.execSQL("PRAGMA foreign_keys = ON")
        db.execSQL("DELETE FROM servers WHERE id = 's1'")
        db.query("SELECT serverId FROM libraries WHERE id = 'lib'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("s2", cursor.getString(0))
        }
    }

    @Test
    fun migration31To32_addsAudioPlaybackPreferencesTable() {
        helper.createDatabase(TEST_DB, 31).use { db ->
            db.execSQL(
                "INSERT INTO servers (id, url, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('s1', 'http://media-server', 1, 0, 'test', 'AUDIOBOOKSHELF')"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 32, true, RiffleDatabase.MIGRATION_31_32)

        // The new table exists and is empty (no rows are backfilled — absence means the 1x default).
        db.query("SELECT COUNT(*) FROM audio_playback_preferences").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }

        // A per-book speed override is writable and reads back.
        db.execSQL(
            "INSERT INTO audio_playback_preferences (serverId, bookId, speed) VALUES ('s1', '42', 1.5)"
        )
        db.query("SELECT speed FROM audio_playback_preferences WHERE serverId = 's1' AND bookId = '42'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals(1.5, cursor.getDouble(0), 0.0001)
        }

        // FK cascade: removing the Server clears its audio settings.
        db.execSQL("PRAGMA foreign_keys = ON")
        db.execSQL("DELETE FROM servers WHERE id = 's1'")
        db.query("SELECT COUNT(*) FROM audio_playback_preferences").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }
    }

    @Test
    fun migration32To33_addsAudiobookPositionsTable() {
        helper.createDatabase(TEST_DB, 32).use { db ->
            db.execSQL(
                "INSERT INTO servers (id, url, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('s1', 'http://media-server', 1, 0, 'test', 'AUDIOBOOKSHELF')"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 33, true, RiffleDatabase.MIGRATION_32_33)

        // The new table exists and is empty (no rows are backfilled).
        db.query("SELECT COUNT(*) FROM audiobook_positions").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }

        // A position row is writable and reads back with its seconds + timestamp intact.
        db.execSQL(
            "INSERT INTO audiobook_positions (serverId, itemId, positionSec, localUpdatedAt) " +
                "VALUES ('s1', '42', 123.5, 1700000000000)"
        )
        db.query(
            "SELECT positionSec, localUpdatedAt FROM audiobook_positions WHERE serverId = 's1' AND itemId = '42'"
        ).use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals(123.5, cursor.getDouble(0), 0.0001)
            assertEquals(1700000000000L, cursor.getLong(1))
        }

        // FK cascade: removing the Server clears its audiobook positions.
        db.execSQL("PRAGMA foreign_keys = ON")
        db.execSQL("DELETE FROM servers WHERE id = 's1'")
        db.query("SELECT COUNT(*) FROM audiobook_positions").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }
    }

    @Test
    fun migration33To34_addsLastSyncedAtToBothPositionTables() {
        helper.createDatabase(TEST_DB, 33).use { db ->
            db.execSQL(
                "INSERT INTO servers (id, url, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('s1', 'http://media-server', 1, 0, 'test', 'AUDIOBOOKSHELF')"
            )
            // Pre-existing rows in both position tables (v33 shape: no lastSyncedAt yet).
            db.execSQL(
                "INSERT INTO reading_positions (serverId, itemId, cfi, localUpdatedAt) " +
                    "VALUES ('s1', '10', 'epubcfi(/6/4!/4)', 1700000000000)"
            )
            db.execSQL(
                "INSERT INTO audiobook_positions (serverId, itemId, positionSec, localUpdatedAt) " +
                    "VALUES ('s1', '20', 321.5, 1700000000001)"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 34, true, RiffleDatabase.MIGRATION_33_34)

        // The ebook row is preserved and the new column defaults to 0 (⇒ dirty: localUpdatedAt > 0).
        db.query(
            "SELECT cfi, localUpdatedAt, lastSyncedAt FROM reading_positions WHERE serverId = 's1' AND itemId = '10'"
        ).use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("epubcfi(/6/4!/4)", cursor.getString(0))
            assertEquals(1700000000000L, cursor.getLong(1))
            assertEquals(0L, cursor.getLong(2))
        }

        // The audiobook row is preserved and likewise gains lastSyncedAt defaulting to 0.
        db.query(
            "SELECT positionSec, localUpdatedAt, lastSyncedAt FROM audiobook_positions WHERE serverId = 's1' AND itemId = '20'"
        ).use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals(321.5, cursor.getDouble(0), 0.0001)
            assertEquals(1700000000001L, cursor.getLong(1))
            assertEquals(0L, cursor.getLong(2))
        }

        // The new column is writable on both tables.
        db.execSQL("UPDATE reading_positions SET lastSyncedAt = 1700000000000 WHERE serverId = 's1' AND itemId = '10'")
        db.query("SELECT lastSyncedAt FROM reading_positions WHERE serverId = 's1' AND itemId = '10'").use { cursor ->
            cursor.moveToFirst()
            assertEquals(1700000000000L, cursor.getLong(0))
        }
    }

    @Test
    fun migration34To35_addsAudiobookBookmarksTable() {
        helper.createDatabase(TEST_DB, 34).use { db ->
            db.execSQL(
                "INSERT INTO servers (id, url, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('s1', 'http://media-server', 1, 0, 'test', 'AUDIOBOOKSHELF')"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 35, true, RiffleDatabase.MIGRATION_34_35)

        db.query("SELECT COUNT(*) FROM audiobook_bookmarks").use { c ->
            c.moveToFirst()
            assertEquals(0, c.getInt(0))
        }

        db.execSQL(
            "INSERT INTO audiobook_bookmarks (id, serverId, itemId, positionSec, title, createdAt, localUpdatedAt, lastSyncedAt, deleted) " +
                "VALUES ('b1', 's1', '42', 765.0, 'The Egg', 1700000000000, 1700000000000, 0, 0)"
        )
        db.query(
            "SELECT positionSec, title, createdAt, localUpdatedAt, lastSyncedAt, deleted FROM audiobook_bookmarks WHERE id = 'b1'"
        ).use { c ->
            assertEquals(1, c.count)
            c.moveToFirst()
            assertEquals(765.0, c.getDouble(0), 0.0001)
            assertEquals("The Egg", c.getString(1))
            assertEquals(1700000000000L, c.getLong(2))
            assertEquals(1700000000000L, c.getLong(3))
            assertEquals(0L, c.getLong(4))
            assertEquals(0, c.getInt(5))
        }

        db.execSQL("PRAGMA foreign_keys = ON")
        db.execSQL("DELETE FROM servers WHERE id = 's1'")
        db.query("SELECT COUNT(*) FROM audiobook_bookmarks").use { c ->
            c.moveToFirst()
            assertEquals(0, c.getInt(0))
        }
    }

    @Test
    fun migration35To36_addsShowReadingTimeEstimateColumn() {
        helper.createDatabase(TEST_DB, 35).use { db ->
            db.execSQL(
                "INSERT INTO servers (id, url, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('s1', 'http://media-server', 1, 0, 'test', 'AUDIOBOOKSHELF')"
            )
            // A pre-existing formatting-pref row with all v35 columns.
            db.execSQL(
                "INSERT INTO book_formatting_preferences (serverId, itemId, fontSize, theme, fontFamily, lineSpacing, margins, orientation, showChapterMap, " +
                    "showReadingProgressLabels, showCurrentChapterLabel, doublePageSpread, justifyText) " +
                    "VALUES ('s1', 'item1', 1.3, 'Dark', 'Serif', 1.5, 1.2, 'Vertical', 1, 1, 0, 0, 1)"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 36, true, RiffleDatabase.MIGRATION_35_36)

        // Pre-existing data preserved; new column defaults to NULL = follow global.
        db.query(
            "SELECT serverId, itemId, fontSize, theme, justifyText, showReadingTimeEstimate FROM book_formatting_preferences WHERE itemId = 'item1'"
        ).use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("s1", cursor.getString(0))
            assertEquals("item1", cursor.getString(1))
            assertEquals(1.3, cursor.getDouble(2), 0.001)
            assertEquals("Dark", cursor.getString(3))
            assertEquals(1, cursor.getInt(4))
            assertTrue("showReadingTimeEstimate should be null for legacy rows", cursor.isNull(5))
        }

        // New writes can populate the new column.
        db.execSQL(
            "INSERT INTO book_formatting_preferences (serverId, itemId, showReadingTimeEstimate) " +
                "VALUES ('s1', 'item2', 1)"
        )
        db.query(
            "SELECT showReadingTimeEstimate FROM book_formatting_preferences WHERE itemId = 'item2'"
        ).use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals(1, cursor.getInt(0))
        }
    }

    @Test
    fun migration36To37_addsTextContextColumnsToAnnotations() {
        helper.createDatabase(TEST_DB, 36).use { db ->
            db.execSQL(
                "INSERT INTO servers (id, url, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('s1', 'http://media-server', 1, 0, 'test', 'AUDIOBOOKSHELF')"
            )
            // A pre-existing annotation row with all v36 columns (no textBefore/textAfter yet).
            db.execSQL(
                "INSERT INTO annotations (id, serverId, itemId, type, cfi, color, textSnippet, chapterHref, createdAt, updatedAt, originDeviceId, " +
                    "lastModifiedByDeviceId, deleted) " +
                    "VALUES ('a1', 's1', 'book1', 'HIGHLIGHT', 'epubcfi(/6/4!/4/2,/1:0,/1:7)', 'yellow', 'meaning', 'chapter1.xhtml', 1000, 1000, 'dev', 'dev', 0)"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 37, true, RiffleDatabase.MIGRATION_36_37)

        // Pre-existing annotation preserved; new columns default to empty string.
        db.query(
            "SELECT id, textSnippet, textBefore, textAfter FROM annotations WHERE id = 'a1'"
        ).use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("a1", cursor.getString(0))
            assertEquals("meaning", cursor.getString(1))
            assertEquals("", cursor.getString(2))
            assertEquals("", cursor.getString(3))
        }

        // New annotations with context round-trip correctly.
        db.execSQL(
            "INSERT INTO annotations (id, serverId, itemId, type, cfi, color, textSnippet, textBefore, textAfter, chapterHref, createdAt, updatedAt, " +
                "originDeviceId, lastModifiedByDeviceId, deleted) " +
                "VALUES ('a2', 's1', 'book1', 'HIGHLIGHT', 'epubcfi(/6/4!/4/2,/1:8,/1:15)', 'green', 'example', 'before context', 'after context', 'chapter1.xhtml', 2000, 2000, 'dev', 'dev', 0)"
        )
        db.query("SELECT textBefore, textAfter FROM annotations WHERE id = 'a2'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("before context", cursor.getString(0))
            assertEquals("after context", cursor.getString(1))
        }
    }

    @Test
    fun migration37To38_addsPositionAndTitleColumnsToAnnotations() {
        helper.createDatabase(TEST_DB, 37).use { db ->
            db.execSQL(
                "INSERT INTO servers (id, url, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('s1', 'http://media-server', 1, 0, 'test', 'AUDIOBOOKSHELF')"
            )
            // Pre-existing highlight row with all v37 columns (no spineIndex/progression/bookmarkTitle yet).
            db.execSQL(
                "INSERT INTO annotations (id, serverId, itemId, type, cfi, color, textSnippet, textBefore, textAfter, chapterHref, createdAt, updatedAt, " +
                    "originDeviceId, lastModifiedByDeviceId, deleted) " +
                    "VALUES ('a1', 's1', 'book1', 'HIGHLIGHT', 'epubcfi(/6/4!/4/2,/1:0,/1:7)', 'yellow', 'meaning', '', '', 'ch1.xhtml', 1000, 1000, 'dev', 'dev', 0)"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 38, true, RiffleDatabase.MIGRATION_37_38)

        // Pre-existing row preserved; new columns default correctly.
        db.query(
            "SELECT id, spineIndex, progression, bookmarkTitle FROM annotations WHERE id = 'a1'"
        ).use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("a1", cursor.getString(0))
            assertEquals(0, cursor.getInt(1)) // spineIndex DEFAULT 0
            assertEquals(0.0, cursor.getDouble(2), 0.0001) // progression DEFAULT 0.0
            assertEquals("", cursor.getString(3)) // bookmarkTitle DEFAULT ''
        }

        // New bookmark row with populated fields round-trips correctly.
        db.execSQL(
            "INSERT INTO annotations (id, serverId, itemId, type, cfi, color, textSnippet, textBefore, textAfter, chapterHref, spineIndex, progression, " +
                "bookmarkTitle, createdAt, updatedAt, originDeviceId, lastModifiedByDeviceId, deleted) " +
                "VALUES ('b1', 's1', 'book1', 'BOOKMARK', 'epubcfi(/6/6!/4/1:0)', '', '', '', '', 'ch2.xhtml', 2, 0.42, 'Where it gets weird', 2000, 2000, 'dev', 'dev', 0)"
        )
        db.query("SELECT spineIndex, progression, bookmarkTitle FROM annotations WHERE id = 'b1'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals(2, cursor.getInt(0))
            assertEquals(0.42, cursor.getDouble(1), 0.001)
            assertEquals("Where it gets weird", cursor.getString(2))
        }
    }

    @Test
    fun migration38To39_addsIdentityResultToReadaloudLinks() {
        helper.createDatabase(TEST_DB, 38).use { db ->
            db.execSQL(
                "INSERT INTO servers (id, url, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('abs', 'http://abs', 1, 0, 'test', 'AUDIOBOOKSHELF')"
            )
            db.execSQL(
                "INSERT INTO servers (id, url, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('st', 'http://st', 0, 0, 'test', 'STORYTELLER')"
            )
            db.execSQL(
                "INSERT INTO readaloud_links " +
                    "(absServerId, absLibraryItemId, storytellerServerId, storytellerBookId, state, userConfirmed, createdAt, updatedAt) " +
                    "VALUES ('abs', 'item1', 'st', '42', 'CONFIRMED', 1, 100, 200)"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 39, true, RiffleDatabase.MIGRATION_38_39)

        // The pre-existing link is preserved and its new identity verdict defaults to UNKNOWN.
        db.query(
            "SELECT identityResult, userConfirmed, storytellerBookId, createdAt FROM readaloud_links " +
                "WHERE absServerId = 'abs' AND absLibraryItemId = 'item1'"
        ).use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("UNKNOWN", cursor.getString(0))
            assertEquals(1, cursor.getInt(1))
            assertEquals("42", cursor.getString(2))
            assertEquals(100L, cursor.getLong(3))
        }

        // The verdict column is writable.
        db.execSQL("UPDATE readaloud_links SET identityResult = 'VERIFIED' WHERE absServerId = 'abs'")
        db.query("SELECT identityResult FROM readaloud_links WHERE absServerId = 'abs'").use { cursor ->
            cursor.moveToFirst()
            assertEquals("VERIFIED", cursor.getString(0))
        }
    }

    @Test
    fun migration40To41_addsTocCacheAndAudiobookChapterCache() {
        helper.createDatabase(TEST_DB, 40).use { db ->
            db.execSQL(
                "INSERT INTO servers (id, url, isActive, insecureConnectionAllowed, username, serverType) VALUES ('srv', 'http://localhost', 1, 0, '', " +
                    "'AUDIOBOOKSHELF')",
            )
            db.execSQL("INSERT INTO libraries (id, name, mediaType, serverId, isUnsupported) VALUES ('lib1', 'Books', 'book', 'srv', 0)")
            db.execSQL(
                "INSERT INTO library_items (serverId, id, libraryId, title, author, coverUrl, readingProgress, ebookFormat, hasAudio, audioDurationSec, " +
                    "genres) VALUES ('srv', 'item1', 'lib1', 'Book', 'Author', NULL, 0.0, 'EPUB', 0, 0.0, '')",
            )
        }
        helper.runMigrationsAndValidate(TEST_DB, 41, true, RiffleDatabase.MIGRATION_40_41).use { db ->
            db.query("SELECT name FROM sqlite_master WHERE type='table' AND name='toc_cache'").use { c ->
                assertTrue("toc_cache table must exist", c.moveToFirst())
            }
            db.query("SELECT name FROM sqlite_master WHERE type='table' AND name='audiobook_chapter_cache'").use { c ->
                assertTrue("audiobook_chapter_cache table must exist", c.moveToFirst())
            }

            // toc_cache columns accept data
            db.execSQL("INSERT INTO toc_cache (serverId, itemId, ebookFileIno, entriesJson) VALUES ('srv', 'item1', 'ino42', '[]')")
            db.query("SELECT serverId, itemId, ebookFileIno, entriesJson FROM toc_cache WHERE itemId = 'item1'").use { c ->
                assertEquals(1, c.count)
                c.moveToFirst()
                assertEquals("srv", c.getString(0))
                assertEquals("item1", c.getString(1))
                assertEquals("ino42", c.getString(2))
                assertEquals("[]", c.getString(3))
            }

            // audiobook_chapter_cache columns accept data
            db.execSQL("INSERT INTO audiobook_chapter_cache (serverId, itemId, chaptersJson) VALUES ('srv', 'item1', '[]')")
            db.query("SELECT serverId, itemId, chaptersJson FROM audiobook_chapter_cache WHERE itemId = 'item1'").use { c ->
                assertEquals(1, c.count)
                c.moveToFirst()
                assertEquals("srv", c.getString(0))
                assertEquals("item1", c.getString(1))
                assertEquals("[]", c.getString(2))
            }
        }
    }

    @Test
    fun migration41To42_addsAbsUserIdToServers() {
        helper.createDatabase(TEST_DB, 41).use { db ->
            // Two ABS rows pre-migration — neither carries the new column. We'll verify both that
            // existing data is preserved and that the new column defaults to NULL (the legacy
            // "needs backfill" state that AnnotationSyncController + ServerRepository handle).
            db.execSQL(
                "INSERT INTO servers (id, url, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('srv-A', 'https://abs.example.com', 1, 0, 'alice', 'AUDIOBOOKSHELF')"
            )
            db.execSQL(
                "INSERT INTO servers (id, url, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('srv-B', 'https://abs.example.com', 0, 0, 'alice', 'AUDIOBOOKSHELF')"
            )
        }
        helper.runMigrationsAndValidate(TEST_DB, 42, true, RiffleDatabase.MIGRATION_41_42).use { db ->
            // Pre-existing rows survive verbatim with absUserId defaulted to NULL.
            db.query("SELECT id, url, username, serverType, absUserId FROM servers ORDER BY id").use { c ->
                assertEquals(2, c.count)
                c.moveToFirst()
                assertEquals("srv-A", c.getString(0))
                assertEquals("https://abs.example.com", c.getString(1))
                assertEquals("alice", c.getString(2))
                assertEquals("AUDIOBOOKSHELF", c.getString(3))
                assertTrue("legacy row must default absUserId to NULL", c.isNull(4))
                c.moveToNext()
                assertEquals("srv-B", c.getString(0))
                assertTrue("legacy row must default absUserId to NULL", c.isNull(4))
            }
            // The new column is writable for backfill.
            db.execSQL("UPDATE servers SET absUserId = 'abs-user-uuid' WHERE id = 'srv-A'")
            db.query("SELECT absUserId FROM servers WHERE id = 'srv-A'").use { c ->
                c.moveToFirst()
                assertEquals("abs-user-uuid", c.getString(0))
            }
            // Two devices configured against the same ABS server can share absUserId — this is
            // exactly what makes annotation sync cross-device discovery work.
            db.execSQL("UPDATE servers SET absUserId = 'abs-user-uuid' WHERE id = 'srv-B'")
            db.query("SELECT COUNT(*) FROM servers WHERE absUserId = 'abs-user-uuid'").use { c ->
                c.moveToFirst()
                assertEquals(2, c.getInt(0))
            }
        }
    }

    @Test
    fun migration42To43_addsLastSyncedAtToAnnotations() {
        helper.createDatabase(TEST_DB, 42).use { db ->
            // Seed a server (FK target) and two annotation rows so we can verify pre-existing rows
            // are preserved verbatim with lastSyncedAt defaulted to 0 (the "dirty until first push"
            // state the sweep relies on).
            db.execSQL(
                "INSERT INTO servers (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId) " +
                    "VALUES ('srv-A', 'https://abs.example.com', 1, 0, 'alice', 'AUDIOBOOKSHELF', 'abs-user-uuid')"
            )
            db.execSQL(
                "INSERT INTO annotations " +
                    "(id, serverId, itemId, type, cfi, color, note, textSnippet, textBefore, textAfter, " +
                    " chapterHref, spineIndex, progression, bookmarkTitle, createdAt, updatedAt, " +
                    " originDeviceId, lastModifiedByDeviceId, deleted) " +
                    "VALUES ('ann-1', 'srv-A', 'item-1', 'HIGHLIGHT', 'epubcfi(/6/4!/4/2)', 'yellow', NULL, " +
                    " 'snippet', '', '', 'OEBPS/ch1.xhtml', 0, 0.0, '', 1000, 1500, " +
                    " 'dev-A', 'dev-A', 0)"
            )
            db.execSQL(
                "INSERT INTO annotations " +
                    "(id, serverId, itemId, type, cfi, color, note, textSnippet, textBefore, textAfter, " +
                    " chapterHref, spineIndex, progression, bookmarkTitle, createdAt, updatedAt, " +
                    " originDeviceId, lastModifiedByDeviceId, deleted) " +
                    "VALUES ('ann-2', 'srv-A', 'item-1', 'HIGHLIGHT', 'epubcfi(/6/4!/4/4)', 'pink', NULL, " +
                    " 'snip2', '', '', 'OEBPS/ch1.xhtml', 0, 0.0, '', 2000, 2500, " +
                    " 'dev-A', 'dev-A', 1)"
            )
        }
        helper.runMigrationsAndValidate(TEST_DB, 43, true, RiffleDatabase.MIGRATION_42_43).use { db ->
            db.query("SELECT id, updatedAt, lastSyncedAt, deleted FROM annotations ORDER BY id").use { c ->
                assertEquals(2, c.count)
                c.moveToFirst()
                assertEquals("ann-1", c.getString(0))
                assertEquals(1500L, c.getLong(1))
                assertEquals(0L, c.getLong(2)) // new column defaults to 0 ⇒ dirty
                assertEquals(0, c.getInt(3))
                c.moveToNext()
                assertEquals("ann-2", c.getString(0))
                assertEquals(2500L, c.getLong(1))
                assertEquals(0L, c.getLong(2))
                assertEquals(1, c.getInt(3)) // tombstone preserved
            }
            // The new column is writable for the stamp-on-push path.
            db.execSQL("UPDATE annotations SET lastSyncedAt = 9999 WHERE id = 'ann-1'")
            db.query("SELECT lastSyncedAt FROM annotations WHERE id = 'ann-1'").use { c ->
                c.moveToFirst()
                assertEquals(9999L, c.getLong(0))
            }
        }
    }

    @Test
    fun migration44To45_addsScopeToBookFormattingPreferencesPk() {
        helper.createDatabase(TEST_DB, 44).use { db ->
            // Seed a source (FK target) and one book_formatting_preferences row so we can verify
            // pre-existing rows are preserved verbatim and backfilled with scope='FullBook'.
            db.execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('srv-A', 'https://abs.example.com', 1, 0, 'alice', 'AUDIOBOOKSHELF', NULL, 'ABS')"
            )
            db.execSQL(
                "INSERT INTO book_formatting_preferences " +
                    "(sourceId, itemId, fontSize, theme, fontFamily, lineSpacing, margins, orientation, " +
                    " showChapterMap, showReadingProgressLabels, showCurrentChapterLabel, doublePageSpread, " +
                    " justifyText, showReadingTimeEstimate) " +
                    "VALUES ('srv-A', 'item-1', 1.5, 'Dark', 'Serif', 1.3, 1.2, 'Vertical', " +
                    " 1, 1, 0, 0, 1, 1)"
            )
        }
        helper.runMigrationsAndValidate(TEST_DB, 45, true, RiffleDatabase.MIGRATION_44_45).use { db ->
            // Pre-existing row landed as FullBook with every column preserved.
            db.query(
                "SELECT sourceId, itemId, scope, fontSize, theme, fontFamily, lineSpacing, margins, " +
                    "orientation, showChapterMap, showReadingProgressLabels, showCurrentChapterLabel, " +
                    "doublePageSpread, justifyText, showReadingTimeEstimate " +
                    "FROM book_formatting_preferences WHERE sourceId = 'srv-A' AND itemId = 'item-1'"
            ).use { c ->
                assertEquals(1, c.count)
                c.moveToFirst()
                assertEquals("srv-A", c.getString(0))
                assertEquals("item-1", c.getString(1))
                assertEquals("FullBook", c.getString(2)) // backfilled — this is the whole point.
                assertEquals(1.5, c.getDouble(3), 0.001)
                assertEquals("Dark", c.getString(4))
                assertEquals("Serif", c.getString(5))
                assertEquals(1.3, c.getDouble(6), 0.001)
                assertEquals(1.2, c.getDouble(7), 0.001)
                assertEquals("Vertical", c.getString(8))
                assertEquals(1, c.getInt(9))
                assertEquals(1, c.getInt(10))
                assertEquals(0, c.getInt(11))
                assertEquals(0, c.getInt(12))
                assertEquals(1, c.getInt(13))
                assertEquals(1, c.getInt(14))
            }
            // Highlights-scope row must not collide with the FullBook row on the same book — the
            // whole point of promoting `scope` into the PK.
            db.execSQL(
                "INSERT INTO book_formatting_preferences (sourceId, itemId, scope, fontSize) " +
                    "VALUES ('srv-A', 'item-1', 'Highlights', 2.0)"
            )
            db.query(
                "SELECT scope, fontSize FROM book_formatting_preferences " +
                    "WHERE sourceId = 'srv-A' AND itemId = 'item-1' ORDER BY scope"
            ).use { c ->
                assertEquals(2, c.count)
                c.moveToFirst()
                assertEquals("FullBook", c.getString(0))
                assertEquals(1.5, c.getDouble(1), 0.001)
                c.moveToNext()
                assertEquals("Highlights", c.getString(0))
                assertEquals(2.0, c.getDouble(1), 0.001)
            }
        }
    }

    @Test
    fun migration45To46_addsLocalFilesTables() {
        helper.createDatabase(TEST_DB, 45).use { db ->
            // Pre-existing Source row must survive the additive migration.
            db.execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('src-A', 'https://abs.example.com', 1, 0, 'alice', 'AUDIOBOOKSHELF', NULL, 'ABS')"
            )
        }
        helper.runMigrationsAndValidate(TEST_DB, 46, true, RiffleDatabase.MIGRATION_45_46).use { db ->
            // Pre-existing sources row untouched.
            db.query("SELECT COUNT(*) FROM sources WHERE id = 'src-A'").use { c ->
                c.moveToFirst()
                assertEquals(1, c.getInt(0))
            }

            // local_files_folders exists and accepts insertions.
            db.execSQL(
                "INSERT INTO local_files_folders (sourceId, treeUri, displayName, addedAtEpochMs) " +
                    "VALUES ('src-A', 'content://books', 'Books', 100)"
            )
            db.query(
                "SELECT sourceId, treeUri, displayName, addedAtEpochMs FROM local_files_folders " +
                    "WHERE sourceId = 'src-A' AND treeUri = 'content://books'"
            ).use { c ->
                assertEquals(1, c.count)
                c.moveToFirst()
                assertEquals("src-A", c.getString(0))
                assertEquals("content://books", c.getString(1))
                assertEquals("Books", c.getString(2))
                assertEquals(100L, c.getLong(3))
            }

            // local_files_files exists with expected shape including nullable coverPath.
            db.execSQL(
                "INSERT INTO local_files_files " +
                    "(sourceId, sourceItemId, folderTreeUri, originalUri, copiedPath, coverPath, " +
                    " format, sizeBytes, mtimeEpochMs, lastSeenAtEpochMs) " +
                    "VALUES ('src-A', 'hash-1', 'content://books', 'content://books/a.epub', " +
                    " '/data/books/hash-1.epub', NULL, 'epub', 1024, 500, 1000)"
            )
            db.query(
                "SELECT sourceItemId, coverPath, format, sizeBytes, lastSeenAtEpochMs FROM local_files_files " +
                    "WHERE sourceId = 'src-A'"
            ).use { c ->
                assertEquals(1, c.count)
                c.moveToFirst()
                assertEquals("hash-1", c.getString(0))
                assertTrue("coverPath defaults nullable", c.isNull(1))
                assertEquals("epub", c.getString(2))
                assertEquals(1024L, c.getLong(3))
                assertEquals(1000L, c.getLong(4))
            }

            // Sources FK-cascades to both new tables.
            db.execSQL("PRAGMA foreign_keys = ON")
            db.execSQL("DELETE FROM sources WHERE id = 'src-A'")
            db.query("SELECT COUNT(*) FROM local_files_folders WHERE sourceId = 'src-A'").use { c ->
                c.moveToFirst()
                assertEquals(0, c.getInt(0))
            }
            db.query("SELECT COUNT(*) FROM local_files_files WHERE sourceId = 'src-A'").use { c ->
                c.moveToFirst()
                assertEquals(0, c.getInt(0))
            }
        }
    }

    @Test
    fun migrateFullChain() {
        helper.createDatabase(TEST_DB, 1).use { db ->
            db.execSQL(
                "INSERT INTO servers (id, url, displayName, isActive, insecureConnectionAllowed) VALUES ('s1', 'http://localhost', 'My Server', 1, 0)"
            )
        }

        val db = helper.runMigrationsAndValidate(
            TEST_DB, 80, true,
            RiffleDatabase.MIGRATION_1_2,
            RiffleDatabase.MIGRATION_2_3,
            RiffleDatabase.MIGRATION_3_4,
            RiffleDatabase.MIGRATION_4_5,
            RiffleDatabase.MIGRATION_5_6,
            RiffleDatabase.MIGRATION_6_7,
            RiffleDatabase.MIGRATION_7_8,
            RiffleDatabase.MIGRATION_8_9,
            RiffleDatabase.MIGRATION_9_10,
            RiffleDatabase.MIGRATION_10_11,
            RiffleDatabase.MIGRATION_11_12,
            RiffleDatabase.MIGRATION_12_13,
            RiffleDatabase.MIGRATION_13_14,
            RiffleDatabase.MIGRATION_14_15,
            RiffleDatabase.MIGRATION_15_16,
            RiffleDatabase.MIGRATION_16_17,
            RiffleDatabase.MIGRATION_17_18,
            RiffleDatabase.MIGRATION_18_19,
            RiffleDatabase.MIGRATION_19_20,
            RiffleDatabase.MIGRATION_20_21,
            RiffleDatabase.MIGRATION_21_22,
            RiffleDatabase.MIGRATION_22_23,
            RiffleDatabase.MIGRATION_23_24,
            RiffleDatabase.MIGRATION_24_25,
            RiffleDatabase.MIGRATION_25_26,
            RiffleDatabase.MIGRATION_26_27,
            RiffleDatabase.MIGRATION_27_28,
            RiffleDatabase.MIGRATION_28_29,
            RiffleDatabase.MIGRATION_29_30,
            RiffleDatabase.MIGRATION_30_31,
            RiffleDatabase.MIGRATION_31_32,
            RiffleDatabase.MIGRATION_32_33,
            RiffleDatabase.MIGRATION_33_34,
            RiffleDatabase.MIGRATION_34_35,
            RiffleDatabase.MIGRATION_35_36,
            RiffleDatabase.MIGRATION_36_37,
            RiffleDatabase.MIGRATION_37_38,
            RiffleDatabase.MIGRATION_38_39,
            RiffleDatabase.MIGRATION_39_40,
            RiffleDatabase.MIGRATION_40_41,
            RiffleDatabase.MIGRATION_41_42,
            RiffleDatabase.MIGRATION_42_43,
            RiffleDatabase.MIGRATION_43_44,
            RiffleDatabase.MIGRATION_44_45,
            RiffleDatabase.MIGRATION_45_46,
            RiffleDatabase.MIGRATION_46_47,
            RiffleDatabase.MIGRATION_47_48,
            RiffleDatabase.MIGRATION_48_49,
            RiffleDatabase.MIGRATION_49_50,
            RiffleDatabase.MIGRATION_50_51,
            RiffleDatabase.MIGRATION_51_52,
            RiffleDatabase.MIGRATION_52_53,
            RiffleDatabase.MIGRATION_53_54,
            RiffleDatabase.MIGRATION_54_55,
            RiffleDatabase.MIGRATION_55_56,
            RiffleDatabase.MIGRATION_56_57,
            RiffleDatabase.MIGRATION_57_58,
            RiffleDatabase.MIGRATION_58_59,
            RiffleDatabase.MIGRATION_59_60,
            RiffleDatabase.MIGRATION_60_61,
            RiffleDatabase.MIGRATION_61_62,
            RiffleDatabase.MIGRATION_62_63,
            RiffleDatabase.MIGRATION_63_64,
            RiffleDatabase.MIGRATION_64_65,
            RiffleDatabase.MIGRATION_65_66,
            RiffleDatabase.MIGRATION_66_67,
            RiffleDatabase.MIGRATION_67_68,
            RiffleDatabase.MIGRATION_68_69,
            RiffleDatabase.MIGRATION_69_70,
            RiffleDatabase.MIGRATION_70_71,
            RiffleDatabase.MIGRATION_71_72,
            RiffleDatabase.MIGRATION_72_73,
            RiffleDatabase.MIGRATION_73_74,
            RiffleDatabase.MIGRATION_74_75,
            RiffleDatabase.MIGRATION_75_76,
            RiffleDatabase.MIGRATION_76_77,
            RiffleDatabase.MIGRATION_77_78,
            RiffleDatabase.MIGRATION_78_79,
            RiffleDatabase.MIGRATION_79_80,
        )

        db.query("SELECT url, username, serverType, absUserId, type FROM sources WHERE id = 's1'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("http://localhost", cursor.getString(0))
            assertEquals("", cursor.getString(1))
            assertEquals("AUDIOBOOKSHELF", cursor.getString(2))
            assertTrue("legacy rows reach v44 with absUserId still NULL", cursor.isNull(3))
            assertEquals("ABS", cursor.getString(4))
        }
        db.query("PRAGMA user_version").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(80, cursor.getInt(0))
        }
        db.query("SELECT coverUrl FROM local_file_metadata_overrides LIMIT 0").use { cursor ->
            assertEquals("coverUrl", cursor.getColumnName(0))
        }
    }

    @Test
    fun bundledDriverMigratesFullChainOnAndroid() = runBlocking {
        helper.createDatabase(TEST_DB, 1).use { db ->
            db.execSQL(
                "INSERT INTO servers (id, url, displayName, isActive, insecureConnectionAllowed) " +
                    "VALUES ('s1', 'http://localhost', 'My Server', 1, 0)"
            )
        }

        val database = openRiffleDatabase(
            context = InstrumentationRegistry.getInstrumentation().targetContext,
            name = TEST_DB,
        )
        try {
            val source = database.sourceDao().getById("s1")
            assertEquals("http://localhost", source?.url)
            assertEquals("ABS", source?.type)
        } finally {
            database.close()
        }
    }

    @Test
    fun migration39To40_addsFinishedAtToLibraryItems() {
        helper.createDatabase(TEST_DB, 39).use { db ->
            db.execSQL(
                "INSERT INTO servers (id, url, isActive, insecureConnectionAllowed, username, serverType) " +
                    "VALUES ('abs', 'http://abs', 1, 0, 'test', 'AUDIOBOOKSHELF')"
            )
            db.execSQL(
                "INSERT INTO libraries (id, name, mediaType, serverId, isUnsupported) " +
                    "VALUES ('lib1', 'Books', 'book', 'abs', 0)"
            )
            db.execSQL(
                "INSERT INTO library_items (serverId, id, libraryId, title, author, coverUrl, readingProgress, " +
                    "ebookFormat, genres, hasAudio, audioDurationSec) " +
                    "VALUES ('abs', 'item1', 'lib1', 'Dune', 'Herbert', NULL, 1.0, 'epub', '', 0, 0.0)"
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 40, true, RiffleDatabase.MIGRATION_39_40)

        // Pre-existing rows get NULL finishedAt — column exists and is nullable.
        db.query("SELECT finishedAt FROM library_items WHERE id = 'item1' AND serverId = 'abs'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertNull(cursor.getLong(0).takeIf { !cursor.isNull(0) })
        }

        // Column is writable.
        db.execSQL("UPDATE library_items SET finishedAt = 1700000000000 WHERE id = 'item1'")
        db.query("SELECT finishedAt FROM library_items WHERE id = 'item1' AND serverId = 'abs'").use { cursor ->
            cursor.moveToFirst()
            assertEquals(1700000000000L, cursor.getLong(0))
        }
    }

    // Task 3 of the Server→Source rename (issue #432, ADR 0049): renames `servers` → `sources`
    // (backfilling a new `type` column) and `serverId` → `sourceId` across every carrying table.
    // Version 44's historical export disagrees with the actual migration on the pre-existing
    // library_items.addedAt nullability, so this test intentionally retains its direct,
    // assertion-driven validation. SupportSQLiteConnection adapts the helper's Android handle to
    // the KMP migration callback without changing that coverage.
    @Test
    fun migration43To44_renamesServersToSourcesAndCarriesFkColumns() {
        helper.createDatabase(TEST_DB, 43).use { db ->
            // Seed one ABS server row and one Storyteller server row.
            db.execSQL(
                "INSERT INTO servers(id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId) " +
                    "VALUES ('abs-1', 'https://abs.example', 1, 0, 'alice', 'AUDIOBOOKSHELF', 'abs-user-1')"
            )
            db.execSQL(
                "INSERT INTO servers(id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId) " +
                    "VALUES ('st-1', 'https://st.example', 0, 0, 'alice', 'STORYTELLER', NULL)"
            )
            // Library + a library item + an annotation → exercises FK chain.
            db.execSQL(
                "INSERT INTO libraries(id, name, mediaType, serverId, isUnsupported) VALUES ('lib-1', 'My Lib', 'book', 'abs-1', 0)"
            )
            db.execSQL(
                "INSERT INTO library_items(serverId, id, libraryId, title, author, coverUrl, readingProgress, ebookFileIno, ebookFormat, hasAudio, " +
                    "audioDurationSec, description, seriesName, publishedYear, genres, publisher, language, lastOpenedAt, addedAt, isbn, asin, finishedAt) " +
                    "VALUES ('abs-1', 'item-1', 'lib-1', 'Moby Dick', 'Melville', NULL, 0.0, NULL, 'epub', 0, 0.0, NULL, NULL, NULL, '[]', NULL, NULL, NULL, NULL, NULL, NULL, NULL)"
            )
            db.execSQL(
                "INSERT INTO annotations(id, serverId, itemId, type, cfi, color, note, textSnippet, textBefore, textAfter, chapterHref, spineIndex, " +
                    "progression, bookmarkTitle, createdAt, updatedAt, originDeviceId, lastModifiedByDeviceId, deleted, lastSyncedAt) " +
                    "VALUES ('ann-1', 'abs-1', 'item-1', 'HIGHLIGHT', 'epubcfi(/6/4)', 'yellow', NULL, 'snip', '', '', 'ch1.xhtml', 0, 0.0, '', 1000, 1500, 'dev-A', 'dev-A', 0, 0)"
            )
            db.execSQL(
                "INSERT INTO readaloud_links(absServerId, absLibraryItemId, storytellerServerId, storytellerBookId, state, userConfirmed, createdAt, " +
                    "updatedAt, identityResult) " +
                    "VALUES ('abs-1', 'item-1', 'st-1', 'st-item-1', 'LINKED', 1, 100, 200, '{}')"
            )

            RiffleDatabase.MIGRATION_43_44.migrate(SupportSQLiteConnection(db))

            // 1) `sources` exists with the ABS-backfilled type column; `serverType` preserved.
            db.query("SELECT type, serverType FROM sources WHERE id = 'abs-1'").use { c ->
                assertTrue("expected abs-1 row", c.moveToFirst())
                assertEquals("ABS", c.getString(0))
                assertEquals("AUDIOBOOKSHELF", c.getString(1))
            }
            db.query("SELECT type, serverType FROM sources WHERE id = 'st-1'").use { c ->
                assertTrue("expected st-1 row", c.moveToFirst())
                assertEquals("ABS", c.getString(0)) // backfill per spec
                assertEquals("STORYTELLER", c.getString(1))
            }
            // 2) `servers` is gone.
            db.query("SELECT name FROM sqlite_master WHERE type='table' AND name='servers'").use { c ->
                assertEquals(0, c.count)
            }
            // 3) Downstream tables carry sourceId.
            db.query("SELECT sourceId FROM libraries WHERE id = 'lib-1'").use { c ->
                assertTrue("expected lib-1 row", c.moveToFirst())
                assertEquals("abs-1", c.getString(0))
            }
            db.query("SELECT sourceId FROM library_items WHERE id = 'item-1'").use { c ->
                assertTrue("expected item-1 row", c.moveToFirst())
                assertEquals("abs-1", c.getString(0))
            }
            db.query("SELECT sourceId FROM annotations WHERE id = 'ann-1'").use { c ->
                assertTrue("expected ann-1 row", c.moveToFirst())
                assertEquals("abs-1", c.getString(0))
            }
            db.query("SELECT absSourceId, storytellerSourceId FROM readaloud_links").use { c ->
                assertTrue("expected readaloud_links row", c.moveToFirst())
                assertEquals("abs-1", c.getString(0))
                assertEquals("st-1", c.getString(1))
            }
            // 4) serverId column is gone from a representative downstream table.
            db.query("PRAGMA table_info(library_items)").use { c ->
                val cols = buildList<String> {
                    while (c.moveToNext()) add(c.getString(c.getColumnIndexOrThrow("name")))
                }
                assertTrue("library_items still has serverId: $cols", "serverId" !in cols)
                assertTrue("library_items missing sourceId: $cols", "sourceId" in cols)
            }
        }
    }

    // Figure-annotation support (TYPE_IMAGE): adds three nullable columns to `annotations` for
    // the anchored range's embedded figures (JSON), source image href, and inline SVG markup.
    // Pre-existing HIGHLIGHT rows must survive untouched with the new columns defaulting to NULL.
    @Test
    fun migration46To47() {
        helper.createDatabase(TEST_DB, 46).apply {
            execSQL(
                """
                INSERT INTO annotations
                  (id, sourceId, itemId, type, cfi, color, note, textSnippet, textBefore, textAfter,
                   chapterHref, spineIndex, progression, bookmarkTitle, createdAt, updatedAt,
                   originDeviceId, lastModifiedByDeviceId, deleted, lastSyncedAt)
                VALUES
                  ('a1','s1','i1','HIGHLIGHT','epubcfi(/6/2!/4/2)','yellow',NULL,'snippet','','',
                   'ch1.xhtml',0,0.5,'',1000,1000,'d1','d1',0,0)
                """.trimIndent()
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(TEST_DB, 47, true, RiffleDatabase.MIGRATION_46_47)
        db.query("SELECT id, embeddedFigures, imageHref, imageSvg FROM annotations").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("a1", c.getString(0))
            assertTrue(c.isNull(1))
            assertTrue(c.isNull(2))
            assertTrue(c.isNull(3))
        }
        db.close()
    }

    // Rename Storyteller Server → Storyteller Service per ADR 0049. Legacy Storyteller rows
    // must be rewritten from serverType='STORYTELLER' to 'STORYTELLER_SERVICE'; ABS rows and
    // any other value stay untouched.
    @Test
    fun migration48To49_rewritesStorytellerServerTypeToStorytellerService() {
        helper.createDatabase(TEST_DB, 48).apply {
            execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('st-1', 'http://storyteller', 1, 0, 'test', 'STORYTELLER', NULL, 'ABS')"
            )
            execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('abs-1', 'http://abs', 1, 0, 'test', 'AUDIOBOOKSHELF', 'u1', 'ABS')"
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(TEST_DB, 49, true, RiffleDatabase.MIGRATION_48_49)
        db.query("SELECT serverType FROM sources WHERE id = 'st-1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("STORYTELLER_SERVICE", c.getString(0))
        }
        db.query("SELECT serverType FROM sources WHERE id = 'abs-1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("AUDIOBOOKSHELF", c.getString(0))
        }
        db.close()
    }

    // Adds `seriesSequence` (TEXT NULL) to library_items so LocalFiles can persist the EPUB3
    // group-position / calibre:series_index value and the shared SeriesEntryOrdering can sort
    // "Book 10" after "Book 2". Existing rows must keep every other column intact and default
    // the new column to NULL.
    @Test
    fun migration49To50_addsSeriesSequenceToLibraryItems() {
        helper.createDatabase(TEST_DB, 49).apply {
            execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('s1', 'http://localhost', 1, 0, 'test', 'LOCAL_FILES', NULL, 'LOCAL_FILES')"
            )
            execSQL(
                "INSERT INTO libraries (id, name, mediaType, sourceId, isUnsupported) " +
                    "VALUES ('lib1', 'Local', 'book', 's1', 0)"
            )
            execSQL(
                """
                INSERT INTO library_items (
                    sourceId, id, libraryId, title, author, coverUrl, readingProgress,
                    ebookFileIno, ebookFormat, hasAudio, audioDurationSec, description,
                    seriesName, publishedYear, genres, publisher, language, lastOpenedAt,
                    addedAt, isbn, asin, finishedAt
                ) VALUES ('s1','i1','lib1','Book Two','Author',NULL,0.0,
                          NULL,'epub',0,0.0,NULL,
                          'The Series','2020','','Publisher','en',NULL,
                          NULL,NULL,NULL,NULL)
                """.trimIndent()
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(TEST_DB, 50, true, RiffleDatabase.MIGRATION_49_50)
        db.query("SELECT id, seriesName, seriesSequence FROM library_items WHERE id = 'i1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("i1", c.getString(0))
            assertEquals("The Series", c.getString(1))
            assertTrue("new seriesSequence column defaults to NULL", c.isNull(2))
        }
        db.close()
    }

    // Origin-font capture: adds a single nullable `originFontFamily` column to `annotations`
    // for per-annotation font-family (from `getComputedStyle` at the source range) so the
    // Annotations View can render each excerpt in the origin's face. Pre-existing rows must
    // survive with the new column defaulting to NULL; new rows must round-trip a value.
    @Test
    fun migration50To51_addsOriginFontFamilyColumnToAnnotations() {
        helper.createDatabase(TEST_DB, 50).apply {
            execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('s1', 'http://abs', 1, 0, 'test', 'AUDIOBOOKSHELF', 'u1', 'ABS')"
            )
            execSQL(
                """
                INSERT INTO annotations
                  (id, sourceId, itemId, type, cfi, color, note, textSnippet, textBefore, textAfter,
                   chapterHref, spineIndex, progression, bookmarkTitle, createdAt, updatedAt,
                   originDeviceId, lastModifiedByDeviceId, deleted, lastSyncedAt,
                   embeddedFigures, imageHref, imageSvg, imageBytes)
                VALUES
                  ('a-legacy','s1','i1','HIGHLIGHT','epubcfi(/6/2!/4/2,/1:0,/1:5)','yellow',NULL,
                   'meaning','','','ch1.xhtml',0,0.5,'',1000,1000,'d1','d1',0,0,
                   NULL,NULL,NULL,NULL)
                """.trimIndent()
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 51, true, RiffleDatabase.MIGRATION_50_51)

        // Pre-existing row preserved; new column defaults to NULL.
        db.query("SELECT id, textSnippet, originFontFamily FROM annotations WHERE id = 'a-legacy'").use { c ->
            assertEquals(1, c.count)
            assertTrue(c.moveToFirst())
            assertEquals("a-legacy", c.getString(0))
            assertEquals("meaning", c.getString(1))
            assertTrue("legacy row's originFontFamily defaults to NULL", c.isNull(2))
        }

        // New rows round-trip a captured font-family.
        db.execSQL(
            """
            INSERT INTO annotations
              (id, sourceId, itemId, type, cfi, color, note, textSnippet, textBefore, textAfter,
               chapterHref, spineIndex, progression, bookmarkTitle, createdAt, updatedAt,
               originDeviceId, lastModifiedByDeviceId, deleted, lastSyncedAt,
               embeddedFigures, imageHref, imageSvg, imageBytes, originFontFamily)
            VALUES
              ('a-new','s1','i1','HIGHLIGHT','epubcfi(/6/2!/4/2,/1:6,/1:12)','green',NULL,
               'example','','','ch1.xhtml',0,0.6,'',2000,2000,'d1','d1',0,0,
               NULL,NULL,NULL,NULL,'Georgia, serif')
            """.trimIndent()
        )
        db.query("SELECT originFontFamily FROM annotations WHERE id = 'a-new'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Georgia, serif", c.getString(0))
        }
        db.close()
    }

    // ADR 0050: comics carry an intrinsic page count. Existing rows must default to NULL and
    // preserve every other column.
    @Test
    fun migration51To52_addsPageCountToLibraryItems() {
        helper.createDatabase(TEST_DB, 51).apply {
            execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('s1', 'http://localhost', 1, 0, 'test', 'LOCAL_FILES', NULL, 'LOCAL_FILES')"
            )
            execSQL(
                "INSERT INTO libraries (id, name, mediaType, sourceId, isUnsupported) " +
                    "VALUES ('lib1', 'Local', 'book', 's1', 0)"
            )
            execSQL(
                """
                INSERT INTO library_items (
                    sourceId, id, libraryId, title, author, coverUrl, readingProgress,
                    ebookFileIno, ebookFormat, hasAudio, audioDurationSec, description,
                    seriesName, seriesSequence, publishedYear, genres, publisher, language,
                    lastOpenedAt, addedAt, isbn, asin, finishedAt
                ) VALUES ('s1','i1','lib1','A Comic','Author',NULL,0.0,
                          NULL,'cbz',0,0.0,NULL,
                          NULL,NULL,'2020','','Publisher','en',
                          NULL,NULL,NULL,NULL,NULL)
                """.trimIndent()
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(TEST_DB, 52, true, RiffleDatabase.MIGRATION_51_52)
        db.query("SELECT id, ebookFormat, pageCount FROM library_items WHERE id = 'i1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("i1", c.getString(0))
            assertEquals("cbz", c.getString(1))
            assertTrue("new pageCount column defaults to NULL", c.isNull(2))
        }
        db.close()
    }

    // Library-per-folder for LocalFiles: each configured folder becomes its own Library named
    // after the folder's displayName, and library_items rows migrate off the synthetic
    // "local:root" library onto the per-folder library. A junction table records folder
    // membership so a book in two folders can appear under both libraries after the next scan.
    @Test
    fun migration52To53_localFilesLibraryPerFolder() {
        helper.createDatabase(TEST_DB, 52).apply {
            execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('lf1', 'https://localfiles.invalid', 0, 0, '', 'AUDIOBOOKSHELF', NULL, 'LOCAL_FILES')"
            )
            // The synthetic root library that pre-53 LocalFiles installs seeded.
            execSQL(
                "INSERT INTO libraries (id, name, mediaType, sourceId, isUnsupported) " +
                    "VALUES ('local:root', 'Local Files', 'book', 'lf1', 0)"
            )
            // Two configured folders on this Source.
            execSQL(
                "INSERT INTO local_files_folders (sourceId, treeUri, displayName, addedAtEpochMs) VALUES " +
                    "('lf1', 'content://tree/A', 'Reading Now', 100), " +
                    "('lf1', 'content://tree/B', 'Archive', 200)"
            )
            // Three files: two anchored to folder A, one to folder B. Pre-53 each file row carries
            // a single folderTreeUri — the folder it was first ingested from.
            execSQL(
                "INSERT INTO local_files_files " +
                    "(sourceId, sourceItemId, folderTreeUri, originalUri, copiedPath, coverPath, " +
                    "format, sizeBytes, mtimeEpochMs, lastSeenAtEpochMs) VALUES " +
                    "('lf1','fA1','content://tree/A','uriA1','/tmp/A1',NULL,'epub',1,0,10), " +
                    "('lf1','fA2','content://tree/A','uriA2','/tmp/A2',NULL,'epub',1,0,10), " +
                    "('lf1','fB1','content://tree/B','uriB1','/tmp/B1',NULL,'epub',1,0,10)"
            )
            // library_items rows for each of those files, all tagged with the synthetic root.
            fun insertItem(id: String) = execSQL(
                "INSERT INTO library_items " +
                    "(sourceId, id, libraryId, title, author, coverUrl, readingProgress, " +
                    "ebookFileIno, ebookFormat, hasAudio, audioDurationSec, description, seriesName, " +
                    "seriesSequence, publishedYear, genres, publisher, language, lastOpenedAt, addedAt, " +
                    "isbn, asin, finishedAt, pageCount) VALUES " +
                    "('lf1','$id','local:root','$id-title','author',NULL,0.0,NULL,'epub',0,0.0,NULL,NULL,NULL,NULL,'',NULL,NULL,NULL,NULL,NULL,NULL,NULL,NULL)"
            )
            insertItem("fA1")
            insertItem("fA2")
            insertItem("fB1")
            // An orphan library_items row whose sourceItemId has no corresponding local_files_files
            // row — it should be dropped by the migration since we can't attribute it to a folder.
            execSQL(
                "INSERT INTO library_items " +
                    "(sourceId, id, libraryId, title, author, coverUrl, readingProgress, " +
                    "ebookFileIno, ebookFormat, hasAudio, audioDurationSec, description, seriesName, " +
                    "seriesSequence, publishedYear, genres, publisher, language, lastOpenedAt, addedAt, " +
                    "isbn, asin, finishedAt) VALUES " +
                    "('lf1','orphan','local:root','orphan-title','author',NULL,0.0,NULL,'epub',0,0.0,NULL,NULL,NULL,NULL,'',NULL,NULL,NULL,NULL,NULL,NULL,NULL)"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 53, true, RiffleDatabase.MIGRATION_52_53)

        // Folder A and Folder B both got a distinct per-folder libraryId of the form
        // "local:folder:<uuid>". Names lifted from the displayName column.
        val folderALib = db.query(
            "SELECT libraryId FROM local_files_folders WHERE sourceId = 'lf1' AND treeUri = 'content://tree/A'",
        ).use { c ->
            assertTrue(c.moveToFirst())
            c.getString(0)
        }
        val folderBLib = db.query(
            "SELECT libraryId FROM local_files_folders WHERE sourceId = 'lf1' AND treeUri = 'content://tree/B'",
        ).use { c ->
            assertTrue(c.moveToFirst())
            c.getString(0)
        }
        assertTrue(folderALib.startsWith("local:folder:"))
        assertTrue(folderBLib.startsWith("local:folder:"))
        assertTrue("Folders must not share the same libraryId", folderALib != folderBLib)
        assertEquals(legacyFolderLibraryId("lf1", "content://tree/A"), folderALib)
        assertEquals(legacyFolderLibraryId("lf1", "content://tree/B"), folderBLib)

        // A LibraryEntity now exists per folder, named after the folder's displayName.
        db.query(
            "SELECT name FROM libraries WHERE sourceId = 'lf1' AND id = ?",
            arrayOf<Any>(folderALib),
        ).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Reading Now", c.getString(0))
        }
        db.query(
            "SELECT name FROM libraries WHERE sourceId = 'lf1' AND id = ?",
            arrayOf<Any>(folderBLib),
        ).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Archive", c.getString(0))
        }

        // The synthetic "local:root" library row is gone.
        db.query("SELECT COUNT(*) FROM libraries WHERE id = 'local:root'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(0, c.getInt(0))
        }

        // Membership junction has one row per pre-migration file, keyed by the file's historical
        // folderTreeUri. Cross-folder duplicates would materialise on the next scan; this test
        // only validates the historical backfill.
        db.query(
            "SELECT sourceItemId, folderTreeUri FROM local_files_file_folders " +
                "WHERE sourceId = 'lf1' ORDER BY sourceItemId",
        ).use { c ->
            val rows = buildList {
                while (c.moveToNext()) add(c.getString(0) to c.getString(1))
            }
            assertEquals(
                listOf(
                    "fA1" to "content://tree/A",
                    "fA2" to "content://tree/A",
                    "fB1" to "content://tree/B",
                ),
                rows,
            )
        }

        // library_items rows are reassigned: fA1/fA2 → folderALib, fB1 → folderBLib.
        db.query("SELECT id, libraryId FROM library_items WHERE sourceId = 'lf1' ORDER BY id").use { c ->
            val rows = buildList {
                while (c.moveToNext()) add(c.getString(0) to c.getString(1))
            }
            assertEquals(
                listOf(
                    "fA1" to folderALib,
                    "fA2" to folderALib,
                    "fB1" to folderBLib,
                ),
                rows,
            )
        }

        // `folderTreeUri` is no longer a column on `local_files_files` — table was recreated.
        db.query("PRAGMA table_info(local_files_files)").use { c ->
            val columns = buildList { while (c.moveToNext()) add(c.getString(1)) }
            assertTrue("folderTreeUri must be moved off local_files_files", "folderTreeUri" !in columns)
            // Core columns still present, verifying the recreation copied data cleanly.
            assertTrue("sourceItemId" in columns)
            assertTrue("copiedPath" in columns)
        }

        db.close()
    }

    // ADR 0055: introduce `remote_item_freshness`, the freshness-timestamp table used by
    // WebSourceItemGate to short-circuit web-source item-open flows within the 24 h TTL and
    // fall back to the persisted row on network failure. Pre-existing data must survive the
    // migration; the new table starts empty.
    @Test
    fun migration53To54_addsRemoteItemFreshnessTable() {
        helper.createDatabase(TEST_DB, 53).apply {
            execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('chi1', 'https://chitanka.info', 1, 0, '', 'AUDIOBOOKSHELF', NULL, 'CHITANKA')"
            )
            execSQL(
                "INSERT INTO libraries (id, name, mediaType, sourceId, isUnsupported) " +
                    "VALUES ('books', 'Books', 'book', 'chi1', 0)"
            )
            execSQL(
                """
                INSERT INTO library_items (
                    sourceId, id, libraryId, title, author, coverUrl, readingProgress,
                    ebookFileIno, ebookFormat, hasAudio, audioDurationSec, description,
                    seriesName, seriesSequence, publishedYear, genres, publisher, language,
                    lastOpenedAt, addedAt, isbn, asin, finishedAt, pageCount
                ) VALUES ('chi1','text/44723-abu-hasan','books','Абу Хасан','Автор',NULL,0.0,
                          NULL,'epub',0,0.0,'desc',
                          NULL,NULL,'2020','','','bg',
                          NULL,1000,NULL,NULL,NULL,NULL)
                """.trimIndent()
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(TEST_DB, 54, true, RiffleDatabase.MIGRATION_53_54)

        db.query("SELECT COUNT(*) FROM remote_item_freshness").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(0, c.getInt(0))
        }

        db.execSQL(
            "INSERT INTO remote_item_freshness (sourceId, sourceItemId, lastFetchedAt) " +
                "VALUES ('chi1', 'text/44723-abu-hasan', 1700000000000)"
        )
        db.query(
            "SELECT lastFetchedAt FROM remote_item_freshness " +
                "WHERE sourceId = 'chi1' AND sourceItemId = 'text/44723-abu-hasan'"
        ).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(1_700_000_000_000L, c.getLong(0))
        }

        // Pre-existing item still there.
        db.query(
            "SELECT title FROM library_items WHERE sourceId = 'chi1' AND id = 'text/44723-abu-hasan'"
        ).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Абу Хасан", c.getString(0))
        }

        // FK ON DELETE CASCADE from sources → remote_item_freshness.
        db.execSQL("PRAGMA foreign_keys=ON")
        db.execSQL("DELETE FROM sources WHERE id = 'chi1'")
        db.query("SELECT COUNT(*) FROM remote_item_freshness").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(0, c.getInt(0))
        }

        db.close()
    }

    // Same TTL shape as MIGRATION_54_55 but on `toc_cache`. Content-change invalidation
    // via ebookFileIno already existed; the TTL is the ride-along for derivation-logic
    // fixes (Readium TOC parser bugs, etc.). Pre-existing rows carry cachedAt=0 and heal
    // on next open.
    @Test
    fun migration55To56_addsCachedAtToTocCache() {
        helper.createDatabase(TEST_DB, 55).apply {
            execSQL(
                "INSERT INTO toc_cache (sourceId, itemId, ebookFileIno, entriesJson) " +
                    "VALUES ('src1', 'item1', 'ino42', '[{\"title\":\"Ch\",\"href\":\"c.html\",\"children\":[]}]')"
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(TEST_DB, 56, true, RiffleDatabase.MIGRATION_55_56)

        db.query(
            "SELECT ebookFileIno, entriesJson, cachedAt FROM toc_cache " +
                "WHERE sourceId = 'src1' AND itemId = 'item1'"
        ).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("ino42", c.getString(0))
            assertTrue("entriesJson blob preserved", c.getString(1).contains("Ch"))
            assertEquals(0L, c.getLong(2))
        }

        db.execSQL(
            "INSERT INTO toc_cache (sourceId, itemId, ebookFileIno, entriesJson, cachedAt) " +
                "VALUES ('src1', 'item2', 'ino99', '[]', 1760000000000)"
        )
        db.query(
            "SELECT cachedAt FROM toc_cache WHERE sourceId = 'src1' AND itemId = 'item2'"
        ).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(1_760_000_000_000L, c.getLong(0))
        }

        db.close()
    }

    // TTL on the audiobook chapter cache. Adds `cachedAt INTEGER NOT NULL DEFAULT 0`; existing
    // rows land with cachedAt=0 so the repository treats them as maximally stale and re-fetches
    // on next open — the one-shot purge that ships alongside the Gramofonche chapter-duration
    // fix. Pre-existing chapter blobs must survive; new writes must record the timestamp.
    @Test
    fun migration54To55_addsCachedAtToAudiobookChapterCache() {
        helper.createDatabase(TEST_DB, 54).apply {
            execSQL(
                "INSERT INTO audiobook_chapter_cache (sourceId, itemId, chaptersJson) " +
                    "VALUES ('chi1', 'baa1831', '[{\"index\":0,\"startSec\":0.0,\"endSec\":700.0,\"title\":\"Stale\"}]')"
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(TEST_DB, 55, true, RiffleDatabase.MIGRATION_54_55)

        // Pre-existing row survives, cachedAt defaults to 0.
        db.query(
            "SELECT chaptersJson, cachedAt FROM audiobook_chapter_cache " +
                "WHERE sourceId = 'chi1' AND itemId = 'baa1831'"
        ).use { c ->
            assertTrue(c.moveToFirst())
            assertTrue("chaptersJson blob preserved", c.getString(0).contains("Stale"))
            assertEquals(0L, c.getLong(1))
        }

        // New writes carry the timestamp.
        db.execSQL(
            "INSERT INTO audiobook_chapter_cache (sourceId, itemId, chaptersJson, cachedAt) " +
                "VALUES ('chi1', 'baa9999', '[]', 1760000000000)"
        )
        db.query(
            "SELECT cachedAt FROM audiobook_chapter_cache " +
                "WHERE sourceId = 'chi1' AND itemId = 'baa9999'"
        ).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(1_760_000_000_000L, c.getLong(0))
        }

        db.close()
    }

    // ADR 0056: emphasis annotations (bold/italic/underline/strike) as a sibling of TYPE_HIGHLIGHT.
    // Adds a nullable `emphasisStyles` text column carrying the styles set for TYPE_EMPHASIS rows.
    // Every pre-existing row (highlights, bookmarks, images) must survive with emphasisStyles = NULL.
    @Test
    fun migration56To57_addsEmphasisStylesToAnnotations() {
        helper.createDatabase(TEST_DB, 56).apply {
            execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('s1', 'http://abs', 1, 0, 'test', 'AUDIOBOOKSHELF', 'u1', 'ABS')"
            )
            execSQL(
                """
                INSERT INTO annotations
                  (id, sourceId, itemId, type, cfi, color, note, textSnippet, textBefore, textAfter,
                   chapterHref, spineIndex, progression, bookmarkTitle, createdAt, updatedAt,
                   originDeviceId, lastModifiedByDeviceId, deleted, lastSyncedAt,
                   embeddedFigures, imageHref, imageSvg, imageBytes, originFontFamily)
                VALUES
                  ('a-legacy-hl','s1','i1','HIGHLIGHT','epubcfi(/6/2!/4/2,/1:0,/1:5)','yellow',NULL,
                   'meaning','','','ch1.xhtml',0,0.5,'',1000,1000,'d1','d1',0,0,
                   NULL,NULL,NULL,NULL,NULL)
                """.trimIndent()
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 57, true, RiffleDatabase.MIGRATION_56_57)

        // Pre-existing highlight preserved; new column defaults to NULL.
        db.query(
            "SELECT id, type, textSnippet, emphasisStyles FROM annotations WHERE id = 'a-legacy-hl'"
        ).use { c ->
            assertEquals(1, c.count)
            assertTrue(c.moveToFirst())
            assertEquals("a-legacy-hl", c.getString(0))
            assertEquals("HIGHLIGHT", c.getString(1))
            assertEquals("meaning", c.getString(2))
            assertTrue("legacy highlight has emphasisStyles = NULL", c.isNull(3))
        }

        // New TYPE_EMPHASIS row round-trips a styles set.
        db.execSQL(
            """
            INSERT INTO annotations
              (id, sourceId, itemId, type, cfi, color, note, textSnippet, textBefore, textAfter,
               chapterHref, spineIndex, progression, bookmarkTitle, createdAt, updatedAt,
               originDeviceId, lastModifiedByDeviceId, deleted, lastSyncedAt,
               embeddedFigures, imageHref, imageSvg, imageBytes, originFontFamily, emphasisStyles)
            VALUES
              ('a-emphasis','s1','i1','EMPHASIS','epubcfi(/6/2!/4/2,/1:6,/1:12)','yellow',NULL,
               'example','','','ch1.xhtml',0,0.6,'',2000,2000,'d1','d1',0,0,
               NULL,NULL,NULL,NULL,NULL,'bold,underline')
            """.trimIndent()
        )
        db.query("SELECT type, emphasisStyles FROM annotations WHERE id = 'a-emphasis'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("EMPHASIS", c.getString(0))
            assertEquals("bold,underline", c.getString(1))
        }

        db.close()
    }

    // Mirrors ABS playlists to Room so the Playlists tab is populated on cold start. Two new
    // tables: `playlists` (parent, FK-cascade to sources) and `playlist_items` (join, FK-cascade
    // to the composite (sourceId, id) on `playlists`; `orderIndex` preserves stable itemIds
    // reconstruction). Pre-existing rows must survive; FK-cascade must wipe both tables on
    // source removal — no dangling join rows.
    @Test
    fun migration57To58_addsPlaylistsTables() {
        helper.createDatabase(TEST_DB, 57).apply {
            execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('abs1', 'http://abs', 1, 0, '', 'AUDIOBOOKSHELF', NULL, 'ABS')"
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(TEST_DB, 58, true, RiffleDatabase.MIGRATION_57_58)

        // New tables start empty.
        db.query("SELECT COUNT(*) FROM playlists").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(0, c.getInt(0))
        }
        db.query("SELECT COUNT(*) FROM playlist_items").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(0, c.getInt(0))
        }

        // Playlist + items insert exercises every column and the composite PK / ordering.
        db.execSQL(
            "INSERT INTO playlists (id, sourceId, rootId, name, bookCount) " +
                "VALUES ('pl1', 'abs1', 'lib1', 'Weekend reading', 2)"
        )
        db.execSQL(
            "INSERT INTO playlist_items (playlistId, sourceId, itemId, orderIndex) " +
                "VALUES ('pl1', 'abs1', 'itemA', 0), ('pl1', 'abs1', 'itemB', 1)"
        )
        db.query(
            "SELECT itemId FROM playlist_items WHERE playlistId = 'pl1' ORDER BY orderIndex ASC"
        ).use { c ->
            val ids = mutableListOf<String>()
            while (c.moveToNext()) ids += c.getString(0)
            assertEquals(listOf("itemA", "itemB"), ids)
        }

        // FK ON DELETE CASCADE: removing the source drops both playlists and playlist_items
        // (the latter via the composite FK from playlist_items → playlists).
        db.execSQL("PRAGMA foreign_keys=ON")
        db.execSQL("DELETE FROM sources WHERE id = 'abs1'")
        db.query("SELECT COUNT(*) FROM playlists").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(0, c.getInt(0))
        }
        db.query("SELECT COUNT(*) FROM playlist_items").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(0, c.getInt(0))
        }

        db.close()
    }

    // v58 → v59 adds `textSnippetHtml` (nullable TEXT) to `annotations` so the elided view can
    // render publisher inline formatting (<em>/<i>/<strong>/<b>/<sup>/<sub>/<u>/<s>) in each
    // excerpt (issue: elided view drops italics). Legacy rows keep their text; new column
    // defaults NULL and only receives values from the reader's selection extractor on new
    // highlights created after the migration.
    @Test
    fun migration58To59_addsAnnotationsTextSnippetHtmlColumn() {
        helper.createDatabase(TEST_DB, 58).apply {
            execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('s1', 'http://abs', 1, 0, '', 'AUDIOBOOKSHELF', NULL, 'ABS')"
            )
            execSQL(
                """
                INSERT INTO annotations
                  (id, sourceId, itemId, type, cfi, color, note, textSnippet, textBefore, textAfter,
                   chapterHref, spineIndex, progression, bookmarkTitle, createdAt, updatedAt,
                   originDeviceId, lastModifiedByDeviceId, deleted, lastSyncedAt,
                   embeddedFigures, imageHref, imageSvg, imageBytes, originFontFamily, emphasisStyles)
                VALUES
                  ('a-legacy','s1','i1','HIGHLIGHT','epubcfi(/6/2!/4/2,/1:0,/1:6)','yellow',NULL,
                   'italic text','','','ch1.xhtml',0,0.4,'',1000,1000,'d1','d1',0,0,
                   NULL,NULL,NULL,NULL,NULL,NULL)
                """.trimIndent()
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 59, true, RiffleDatabase.MIGRATION_58_59)

        db.query(
            "SELECT id, textSnippet, textSnippetHtml FROM annotations WHERE id = 'a-legacy'"
        ).use { c ->
            assertEquals(1, c.count)
            assertTrue(c.moveToFirst())
            assertEquals("a-legacy", c.getString(0))
            assertEquals("italic text", c.getString(1))
            assertTrue("legacy row has textSnippetHtml = NULL after migration", c.isNull(2))
        }

        // New row round-trips a formatted HTML snippet (sanitised allowlist output shape).
        db.execSQL(
            """
            INSERT INTO annotations
              (id, sourceId, itemId, type, cfi, color, note, textSnippet, textBefore, textAfter,
               chapterHref, spineIndex, progression, bookmarkTitle, createdAt, updatedAt,
               originDeviceId, lastModifiedByDeviceId, deleted, lastSyncedAt,
               embeddedFigures, imageHref, imageSvg, imageBytes, originFontFamily, emphasisStyles,
               textSnippetHtml)
            VALUES
              ('a-formatted','s1','i1','HIGHLIGHT','epubcfi(/6/2!/4/2,/1:0,/1:12)','yellow',NULL,
               'italic bit here','','','ch1.xhtml',0,0.5,'',2000,2000,'d1','d1',0,0,
               NULL,NULL,NULL,NULL,NULL,NULL,'<em>italic bit</em> here')
            """.trimIndent()
        )
        db.query("SELECT textSnippetHtml FROM annotations WHERE id = 'a-formatted'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("<em>italic bit</em> here", c.getString(0))
        }

        db.close()
    }

    @Test
    fun migration59To60_addsDisplayNameAndOverridesTable() {
        helper.createDatabase(TEST_DB, 59).apply {
            execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('lf1', 'content://com.android.externalstorage.documents/tree/primary', 1, 0, '', 'LOCAL_FILES', NULL, 'LOCAL_FILES')"
            )
            execSQL(
                "INSERT INTO local_files_files (sourceId, sourceItemId, originalUri, copiedPath, coverPath, format, sizeBytes, mtimeEpochMs, " +
                    "lastSeenAtEpochMs) " +
                    "VALUES ('lf1', 'item1', 'content://authority/document/primary:Books/test.epub', '', NULL, 'EPUB', 12345, 1000, 2000)"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 60, true, RiffleDatabase.MIGRATION_59_60)

        // Pre-existing file row has displayName defaulted to empty string
        db.query("SELECT sourceItemId, displayName FROM local_files_files WHERE sourceId = 'lf1'").use { c ->
            assertEquals(1, c.count)
            assertTrue(c.moveToFirst())
            assertEquals("item1", c.getString(0))
            assertEquals("", c.getString(1))
        }

        // Overrides table exists and can accept a new row
        db.execSQL(
            "INSERT INTO local_file_metadata_overrides (sourceId, sourceItemId, title, author, seriesName, seriesIndex) " +
                "VALUES ('lf1', 'item1', 'My Custom Title', 'Author Name', NULL, NULL)"
        )
        db.query("SELECT title, author, seriesName, seriesIndex FROM local_file_metadata_overrides WHERE sourceId = 'lf1'").use { c ->
            assertEquals(1, c.count)
            assertTrue(c.moveToFirst())
            assertEquals("My Custom Title", c.getString(0))
            assertEquals("Author Name", c.getString(1))
            assertTrue("seriesName defaults to NULL", c.isNull(2))
            assertTrue("seriesIndex defaults to NULL", c.isNull(3))
        }

        db.close()
    }

    @Test
    fun migration60To61_addsCoverUrlToLocalFileMetadataOverrides() {
        helper.createDatabase(TEST_DB, 60).apply {
            execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('lf1', 'content://com.android.externalstorage.documents/tree/primary', 1, 0, '', 'LOCAL_FILES', NULL, 'LOCAL_FILES')"
            )
            // Pre-existing override row without coverUrl
            execSQL(
                "INSERT INTO local_file_metadata_overrides (sourceId, sourceItemId, title, author, seriesName, seriesIndex) " +
                    "VALUES ('lf1', 'item1', 'Custom Title', 'Custom Author', NULL, NULL)"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 61, true, RiffleDatabase.MIGRATION_60_61)

        // Pre-existing override row has coverUrl defaulted to NULL
        db.query(
            "SELECT sourceItemId, title, author, coverUrl FROM local_file_metadata_overrides WHERE sourceId = 'lf1'"
        ).use { c ->
            assertEquals(1, c.count)
            assertTrue(c.moveToFirst())
            assertEquals("item1", c.getString(0))
            assertEquals("Custom Title", c.getString(1))
            assertEquals("Custom Author", c.getString(2))
            assertTrue("pre-existing row has coverUrl = NULL after migration", c.isNull(3))
        }

        // New row can store a coverUrl
        db.execSQL(
            "INSERT INTO local_file_metadata_overrides (sourceId, sourceItemId, title, author, seriesName, seriesIndex, coverUrl) " +
                "VALUES ('lf1', 'item2', NULL, NULL, NULL, NULL, 'file:///data/data/com.riffle.app/files/local_covers/lf1_item2.jpg')"
        )
        db.query("SELECT coverUrl FROM local_file_metadata_overrides WHERE sourceItemId = 'item2'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(
                "file:///data/data/com.riffle.app/files/local_covers/lf1_item2.jpg",
                c.getString(0),
            )
        }

        db.close()
    }

    @Test
    fun migration62To63_addsPublicationMetricsCache() {
        helper.createDatabase(TEST_DB, 62).apply {
            execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('src1', 'http://localhost', 1, 0, '', 'AUDIOBOOKSHELF', NULL, 'ABS')"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            TEST_DB,
            63,
            true,
            RiffleDatabase.MIGRATION_62_63,
        )

        db.execSQL(
            "INSERT INTO publication_metrics_cache " +
                "(sourceId, itemId, ebookFileIno, totalPositions, pageCount, cachedAt) " +
                "VALUES ('src1', 'epub1', 'ino-epub', 480, NULL, 1234), " +
                "('src1', 'pdf1', 'ino-pdf', NULL, 321, 5678)"
        )
        db.query(
            "SELECT itemId, ebookFileIno, totalPositions, pageCount, cachedAt " +
                "FROM publication_metrics_cache ORDER BY itemId"
        ).use { cursor ->
            assertEquals(2, cursor.count)
            assertTrue(cursor.moveToFirst())
            assertEquals("epub1", cursor.getString(0))
            assertEquals("ino-epub", cursor.getString(1))
            assertEquals(480, cursor.getInt(2))
            assertTrue(cursor.isNull(3))
            assertEquals(1234L, cursor.getLong(4))

            assertTrue(cursor.moveToNext())
            assertEquals("pdf1", cursor.getString(0))
            assertTrue(cursor.isNull(2))
            assertEquals(321, cursor.getInt(3))
            assertEquals(5678L, cursor.getLong(4))
        }

        db.close()
    }

    @Test
    fun migration61To62_addsColoredChapterMapOverride() {
        helper.createDatabase(TEST_DB, 61).apply {
            execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('s1', 'http://abs', 1, 0, '', 'AUDIOBOOKSHELF', NULL, 'ABS')"
            )
            execSQL(
                "INSERT INTO book_formatting_preferences " +
                    "(sourceId, itemId, scope, showChapterMap) " +
                    "VALUES ('s1', 'item1', 'FullBook', 1)"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 62, true, RiffleDatabase.MIGRATION_61_62)

        db.query(
            "SELECT sourceId, itemId, scope, showChapterMap, coloredChapterMap " +
                "FROM book_formatting_preferences WHERE itemId = 'item1'"
        ).use { cursor ->
            assertEquals(1, cursor.count)
            assertTrue(cursor.moveToFirst())
            assertEquals("s1", cursor.getString(0))
            assertEquals("item1", cursor.getString(1))
            assertEquals("FullBook", cursor.getString(2))
            assertEquals(1, cursor.getInt(3))
            assertTrue("legacy override follows the global color preference", cursor.isNull(4))
        }
        db.close()
    }

    @Test
    fun migration63To64_addsFragmentAnchorToAnnotations() {
        helper.createDatabase(TEST_DB, 63).use { db ->
            db.execSQL(
                """INSERT INTO annotations (id, sourceId, itemId, type, cfi, color, textSnippet,
               textBefore, textAfter, chapterHref, spineIndex, progression, bookmarkTitle,
               createdAt, updatedAt, originDeviceId, lastModifiedByDeviceId, deleted, lastSyncedAt)
               VALUES ('bm-1', 'srv-1', 'item-1', 'BOOKMARK', 'epubcfi(/6/4!/4/2)',
               '', 'before text', '', '', 'ch01.xhtml', 0, 0.5, 'Test Bookmark',
               1000, 1000, 'dev-1', 'dev-1', 0, 0)"""
            )
        }
        helper.runMigrationsAndValidate(TEST_DB, 64, true, RiffleDatabase.MIGRATION_63_64).use { db ->
            val cursor = db.query("SELECT fragmentAnchor FROM annotations WHERE id='bm-1'")
            cursor.moveToFirst()
            assertNull(
                "pre-existing bookmark must have null fragmentAnchor after migration",
                cursor.getString(cursor.getColumnIndexOrThrow("fragmentAnchor")),
            )
            cursor.close()
        }
    }

    @Test
    fun migration64To65_addsEpubVersionToPublicationMetrics() {
        helper.createDatabase(TEST_DB, 64).use { db ->
            db.execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('src1', 'http://localhost', 1, 0, '', 'AUDIOBOOKSHELF', NULL, 'ABS')"
            )
            db.execSQL(
                "INSERT INTO publication_metrics_cache " +
                    "(sourceId, itemId, ebookFileIno, totalPositions, pageCount, cachedAt) " +
                    "VALUES ('src1', 'epub1', 'ino-1', 480, NULL, 1000)"
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, 65, true, RiffleDatabase.MIGRATION_64_65).use { db ->
            db.query(
                "SELECT epubVersion FROM publication_metrics_cache WHERE itemId = 'epub1'"
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertNull(
                    "pre-existing row must have null epubVersion after migration",
                    cursor.getString(cursor.getColumnIndexOrThrow("epubVersion")),
                )
            }
        }
    }

    @Test
    fun migration65To66_addsBookComicFormattingPreferences() {
        helper.createDatabase(TEST_DB, 65).use { db ->
            // Insert a source row (required for FK in book_comic_formatting_preferences)
            db.execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('src1', 'http://test', 1, 0, '', 'AUDIOBOOKSHELF', NULL, 'ABS')"
            )
        }
        helper.runMigrationsAndValidate(TEST_DB, 66, true, RiffleDatabase.MIGRATION_65_66).use { db ->
            // Table should exist and be empty
            db.query("SELECT * FROM book_comic_formatting_preferences").use { cursor ->
                assertEquals(0, cursor.count)
            }
            // Insert a row to verify columns and FK
            db.execSQL(
                "INSERT INTO book_comic_formatting_preferences " +
                    "(source_id, item_id, panel_view_on, panel_overflow) " +
                    "VALUES ('src1', 'item1', 1, 'SMART_SPLIT')"
            )
            db.query("SELECT * FROM book_comic_formatting_preferences").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("src1", cursor.getString(cursor.getColumnIndexOrThrow("source_id")))
                assertEquals("item1", cursor.getString(cursor.getColumnIndexOrThrow("item_id")))
                assertEquals(1, cursor.getInt(cursor.getColumnIndexOrThrow("panel_view_on")))
                assertEquals("SMART_SPLIT", cursor.getString(cursor.getColumnIndexOrThrow("panel_overflow")))
            }
        }
    }

    @Test
    fun migration66To67_addsAnimationSpeedToComicFormatting() {
        helper.createDatabase(TEST_DB, 66).use { db ->
            db.execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('src1', 'http://test', 1, 0, '', 'AUDIOBOOKSHELF', NULL, 'ABS')"
            )
            // Pre-existing row without panel_animation_speed_ms
            db.execSQL(
                "INSERT INTO book_comic_formatting_preferences " +
                    "(source_id, item_id, panel_view_on, panel_overflow) " +
                    "VALUES ('src1', 'item1', 1, 'SPLIT')"
            )
        }
        helper.runMigrationsAndValidate(TEST_DB, 67, true, RiffleDatabase.MIGRATION_66_67).use { db ->
            db.query("SELECT * FROM book_comic_formatting_preferences WHERE item_id = 'item1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                // Pre-existing row: panel_animation_speed_ms defaults to NULL (follow global)
                val col = cursor.getColumnIndexOrThrow("panel_animation_speed_ms")
                assertTrue(cursor.isNull(col))
            }
            // New row can store a speed override
            db.execSQL(
                "INSERT INTO book_comic_formatting_preferences " +
                    "(source_id, item_id, panel_view_on, panel_overflow, panel_animation_speed_ms) " +
                    "VALUES ('src1', 'item2', 1, 'SPLIT', 400)"
            )
            db.query("SELECT panel_animation_speed_ms FROM book_comic_formatting_preferences WHERE item_id = 'item2'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(400, cursor.getInt(cursor.getColumnIndexOrThrow("panel_animation_speed_ms")))
            }
        }
    }

    @Test
    fun migration67To68_addsBackgroundThemeToComicFormatting() {
        helper.createDatabase(TEST_DB, 67).use { db ->
            db.execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('src1', 'http://test', 1, 0, '', 'AUDIOBOOKSHELF', NULL, 'ABS')"
            )
            db.execSQL(
                "INSERT INTO book_comic_formatting_preferences " +
                    "(source_id, item_id, panel_view_on, panel_overflow, panel_animation_speed_ms) " +
                    "VALUES ('src1', 'item1', 1, 'SPLIT', 400)"
            )
        }
        helper.runMigrationsAndValidate(TEST_DB, 68, true, RiffleDatabase.MIGRATION_67_68).use { db ->
            db.query("SELECT * FROM book_comic_formatting_preferences WHERE item_id = 'item1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(1, cursor.getInt(cursor.getColumnIndexOrThrow("panel_view_on")))
                assertEquals("SPLIT", cursor.getString(cursor.getColumnIndexOrThrow("panel_overflow")))
                assertEquals(400, cursor.getInt(cursor.getColumnIndexOrThrow("panel_animation_speed_ms")))
                val col = cursor.getColumnIndexOrThrow("background_theme")
                assertTrue(cursor.isNull(col))
            }
            db.execSQL(
                "INSERT INTO book_comic_formatting_preferences " +
                    "(source_id, item_id, panel_view_on, panel_overflow, panel_animation_speed_ms, background_theme) " +
                    "VALUES ('src1', 'item2', 0, 'OFF', 0, 'Sepia')"
            )
            db.query("SELECT background_theme FROM book_comic_formatting_preferences WHERE item_id = 'item2'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("Sepia", cursor.getString(cursor.getColumnIndexOrThrow("background_theme")))
            }
        }
    }

    @Test
    fun migration68To69_addsDictionaryAndLookupHistoryTables() {
        helper.createDatabase(TEST_DB, 68).use { db ->
            db.execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('src', 'http://test', 1, 0, '', 'AUDIOBOOKSHELF', NULL, 'ABS')"
            )
        }
        helper.runMigrationsAndValidate(
            TEST_DB, 69, true, RiffleDatabase.MIGRATION_68_69
        ).use { db ->
            db.query("SELECT * FROM dictionary_packs").use { c ->
                assertEquals(0, c.count)
            }
            db.query("SELECT * FROM lookup_history").use { c ->
                assertEquals(0, c.count)
            }
            db.execSQL(
                "INSERT INTO dictionary_packs (languageTag, packVersion, installedAt, sizeBytes, attributionHtml, licenseUrl, state) " +
                    "VALUES ('fr', '2026-08-18', 0, 120000000, '<a>Wiktionary</a>', 'https://cc.org', 'INSTALLED')"
            )
            db.query("SELECT state FROM dictionary_packs WHERE languageTag = 'fr'").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("INSTALLED", c.getString(0))
            }
        }
    }

    @Test
    fun migration72To73_addsDeletedColumnToPositionTables() {
        helper.createDatabase(TEST_DB, 72).use { db ->
            db.execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('src1', 'http://test', 1, 0, '', 'AUDIOBOOKSHELF', NULL, 'ABS')"
            )
            db.execSQL(
                "INSERT INTO reading_positions (sourceId, itemId, cfi, localUpdatedAt, lastSyncedAt) " +
                    "VALUES ('src1', 'book1', 'epubcfi(/6/2)', 1000, 1000)"
            )
            db.execSQL(
                "INSERT INTO audiobook_positions (sourceId, itemId, positionSec, localUpdatedAt, lastSyncedAt) " +
                    "VALUES ('src1', 'audio1', 120.5, 2000, 2000)"
            )
        }

        helper.runMigrationsAndValidate(
            TEST_DB, 73, true, RiffleDatabase.MIGRATION_72_73
        ).use { db ->
            // reading_positions: pre-existing row defaults to deleted = 0
            db.query("SELECT deleted FROM reading_positions WHERE sourceId = 'src1' AND itemId = 'book1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(0, cursor.getInt(0))
            }
            // audiobook_positions: pre-existing row defaults to deleted = 0
            db.query("SELECT deleted FROM audiobook_positions WHERE sourceId = 'src1' AND itemId = 'audio1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(0, cursor.getInt(0))
            }
        }
    }

    @Test
    fun migration71To72_createsCoverGridScaleTable() {
        helper.createDatabase(TEST_DB, 71).use { db ->
            db.execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('src1', 'http://test', 1, 0, '', 'AUDIOBOOKSHELF', NULL, 'ABS')"
            )
        }

        helper.runMigrationsAndValidate(
            TEST_DB, 72, true, RiffleDatabase.MIGRATION_71_72
        ).use { db ->
            // Table must exist and accept a row.
            db.execSQL(
                "INSERT INTO cover_grid_scale (sourceId, libraryId, screenDimensionBucket, scale) " +
                    "VALUES ('src1', 'lib1', 'Compact_Medium', 1.3)"
            )
            db.query(
                "SELECT scale FROM cover_grid_scale WHERE sourceId = 'src1' AND libraryId = 'lib1' AND screenDimensionBucket = 'Compact_Medium'"
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(1.3f, cursor.getFloat(0), 0.001f)
            }
        }
    }

    @Test
    fun migration69To70_addsScreenDimensionBucketColumn() {
        helper.createDatabase(TEST_DB, 69).use { db ->
            db.execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('src', 'http://test', 1, 0, '', 'AUDIOBOOKSHELF', NULL, 'ABS')"
            )
            db.execSQL(
                "INSERT INTO book_formatting_preferences (sourceId, itemId, scope, fontSize, theme) " +
                    "VALUES ('src', 'book1', 'FullBook', 1.5, 'Dark')"
            )
        }

        helper.runMigrationsAndValidate(
            TEST_DB, 70, true, RiffleDatabase.MIGRATION_69_70
        ).use { db ->
            // Pre-existing rows are dropped; table must be empty after migration.
            db.query("SELECT COUNT(*) FROM book_formatting_preferences").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(0, cursor.getInt(0))
            }

            // The 4-column PK must be enforced: new rows with screenDimensionBucket are accepted.
            db.execSQL(
                "INSERT INTO book_formatting_preferences (sourceId, itemId, scope, screenDimensionBucket, fontSize) " +
                    "VALUES ('src', 'book1', 'FullBook', 'Compact_Medium', 1.5)"
            )
            db.execSQL(
                "INSERT INTO book_formatting_preferences (sourceId, itemId, scope, screenDimensionBucket, fontSize) " +
                    "VALUES ('src', 'book1', 'FullBook', 'Compact_Compact', 1.0)"
            )
            db.query("SELECT COUNT(*) FROM book_formatting_preferences WHERE itemId = 'book1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(2, cursor.getInt(0))
            }
        }
    }

    @Test
    fun migration70To71_dropsScopeColumnAndPreservesFullBookRows() {
        helper.createDatabase(TEST_DB, 70).use { db ->
            db.execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('src', 'http://test', 1, 0, '', 'AUDIOBOOKSHELF', NULL, 'ABS')"
            )
            // One FullBook row and one Highlights row for the same (sourceId, itemId, bucket).
            db.execSQL(
                "INSERT INTO book_formatting_preferences (sourceId, itemId, scope, screenDimensionBucket, fontSize, theme) " +
                    "VALUES ('src', 'book1', 'FullBook', 'Compact_Medium', 1.5, 'Dark')"
            )
            db.execSQL(
                "INSERT INTO book_formatting_preferences (sourceId, itemId, scope, screenDimensionBucket, fontSize, theme) " +
                    "VALUES ('src', 'book1', 'Highlights', 'Compact_Medium', 1.2, 'Light')"
            )
            // A second FullBook row under a different dimension.
            db.execSQL(
                "INSERT INTO book_formatting_preferences (sourceId, itemId, scope, screenDimensionBucket, fontSize, theme) " +
                    "VALUES ('src', 'book1', 'FullBook', 'Compact_Compact', 1.0, NULL)"
            )
        }

        helper.runMigrationsAndValidate(
            TEST_DB, 71, true, RiffleDatabase.MIGRATION_70_71
        ).use { db ->
            // Only the FullBook rows survive (via INSERT OR IGNORE); Highlights rows are dropped.
            db.query("SELECT COUNT(*) FROM book_formatting_preferences").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(2, cursor.getInt(0))
            }

            // The FullBook row for Compact_Medium must carry its data through.
            db.query(
                "SELECT fontSize, theme FROM book_formatting_preferences WHERE itemId = 'book1' AND screenDimensionBucket = 'Compact_Medium'"
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(1.5f, cursor.getFloat(0))
                assertEquals("Dark", cursor.getString(1))
            }

            // The scope column must no longer exist: new inserts work without it.
            db.execSQL(
                "INSERT INTO book_formatting_preferences (sourceId, itemId, screenDimensionBucket, fontSize) " +
                    "VALUES ('src', 'book2', 'Compact_Medium', 2.0)"
            )
            db.query("SELECT COUNT(*) FROM book_formatting_preferences WHERE itemId = 'book2'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(1, cursor.getInt(0))
            }
        }
    }

    @Test
    fun migration73To74_decrementsStoredPdfiumPagePositions() {
        helper.createDatabase(TEST_DB, 73).use { db ->
            db.execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('src1', 'http://test', 1, 0, '', 'AUDIOBOOKSHELF', NULL, 'ABS')"
            )
            // PDF locator: position 5 (was stored as page 5 but actually page 4 due to the
            // Readium 3.3.x off-by-one bug; after migration should be 4).
            db.execSQL(
                "INSERT INTO reading_positions (sourceId, itemId, cfi, localUpdatedAt, lastSyncedAt, deleted) " +
                    """VALUES ('src1', 'pdf1', '{"href":"/book.pdf","type":"application/pdf","locations":{"position":5,"progression":0.04}}', 1000, 1000, 0)"""
            )
            // EPUB CFI: must be left unchanged.
            db.execSQL(
                "INSERT INTO reading_positions (sourceId, itemId, cfi, localUpdatedAt, lastSyncedAt, deleted) " +
                    "VALUES ('src1', 'epub1', 'epubcfi(/6/2[chap01]!/4/2/1:0)', 1000, 1000, 0)"
            )
            // PDF locator at position 1: no correction (already minimal; decrementing to 0 is invalid).
            db.execSQL(
                "INSERT INTO reading_positions (sourceId, itemId, cfi, localUpdatedAt, lastSyncedAt, deleted) " +
                    """VALUES ('src1', 'pdf2', '{"href":"/book.pdf","type":"application/pdf","locations":{"position":1,"progression":0.01}}', 1000, 1000, 0)"""
            )
        }

        helper.runMigrationsAndValidate(
            TEST_DB, 74, true, RiffleDatabase.MIGRATION_73_74
        ).use { db ->
            // PDF position 5 → 4
            db.query("SELECT cfi FROM reading_positions WHERE itemId = 'pdf1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                val cfi = cursor.getString(0)
                assertTrue("position should be decremented to 4", cfi.contains("\"position\": 4"))
            }
            // EPUB CFI unchanged
            db.query("SELECT cfi FROM reading_positions WHERE itemId = 'epub1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("epubcfi(/6/2[chap01]!/4/2/1:0)", cursor.getString(0))
            }
            // PDF position 1 unchanged (no decrement below 1)
            db.query("SELECT cfi FROM reading_positions WHERE itemId = 'pdf2'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                val cfi = cursor.getString(0)
                assertTrue("position 1 must not be decremented", cfi.contains("\"position\":1"))
            }
        }
    }

    @Test
    fun migration74To75_addsProgressServerUpdatedAtDefaultingToZero() {
        helper.createDatabase(TEST_DB, 74).use { db ->
            db.execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('src1', 'http://test', 1, 0, '', 'AUDIOBOOKSHELF', NULL, 'ABS')"
            )
            db.execSQL(
                "INSERT INTO library_items " +
                    "(sourceId, id, libraryId, title, author, readingProgress, ebookFormat, hasAudio, audioDurationSec, genres, addedAt) " +
                    "VALUES ('src1', 'item1', 'lib1', 'Book', 'Author', 0.42, 'EPUB', 0, 0.0, '', 1000)"
            )
        }

        helper.runMigrationsAndValidate(
            TEST_DB, 75, true, RiffleDatabase.MIGRATION_74_75
        ).use { db ->
            db.query("SELECT readingProgress, progressServerUpdatedAt FROM library_items WHERE id = 'item1'").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(0.42f, c.getFloat(0), 0.0001f)
                assertEquals("new column defaults to 0", 0L, c.getLong(1))
            }
        }
    }

    @Test
    fun migration75To76_addsShowChapterMapAndShowPageProgressToComicFormatting() {
        helper.createDatabase(TEST_DB, 75).use { db ->
            db.execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('src1', 'http://test', 1, 0, '', 'AUDIOBOOKSHELF', NULL, 'ABS')"
            )
            db.execSQL(
                "INSERT INTO book_comic_formatting_preferences (source_id, item_id, panel_view_on, panel_overflow, panel_animation_speed_ms, " +
                    "background_theme) " +
                    "VALUES ('src1', 'item1', 1, 'SPLIT', 250, 'Dark')"
            )
        }

        helper.runMigrationsAndValidate(
            TEST_DB, 76, true, RiffleDatabase.MIGRATION_75_76
        ).use { db ->
            db.query(
                "SELECT panel_view_on, show_chapter_map, show_page_progress FROM book_comic_formatting_preferences WHERE source_id = 'src1' AND item_id = 'item1'"
            ).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1, c.getInt(0))
                assertEquals("show_chapter_map defaults to null", true, c.isNull(1))
                assertEquals("show_page_progress defaults to null", true, c.isNull(2))
            }
        }
    }

    @Test
    fun migration76To77_addsAutoScrollCadenceAndLandscapeColumnsToBookFormatting() {
        helper.createDatabase(TEST_DB, 76).use { db ->
            db.execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('src1', 'http://test', 1, 0, '', 'AUDIOBOOKSHELF', NULL, 'ABS')"
            )
            db.execSQL(
                "INSERT INTO book_formatting_preferences (sourceId, itemId, screenDimensionBucket, fontSize) " +
                    "VALUES ('src1', 'item1', 'bucket1', 1.5)"
            )
        }

        helper.runMigrationsAndValidate(
            TEST_DB, 77, true, RiffleDatabase.MIGRATION_76_77
        ).use { db ->
            db.query(
                "SELECT fontSize, autoScrollWpm, cadenceWpm, forcePaginatedInLandscape FROM book_formatting_preferences WHERE itemId = 'item1'"
            ).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1.5f, c.getFloat(0), 0.0001f)
                assertTrue("autoScrollWpm defaults to null", c.isNull(1))
                assertTrue("cadenceWpm defaults to null", c.isNull(2))
                assertTrue("forcePaginatedInLandscape defaults to null", c.isNull(3))
            }
        }
    }

    @Test
    fun migration77To78_addsPaginatedColumnCountOverride() {
        helper.createDatabase(TEST_DB, 77).use { db ->
            db.execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('src1', 'http://test', 1, 0, '', 'AUDIOBOOKSHELF', NULL, 'ABS')"
            )
            db.execSQL(
                "INSERT INTO book_formatting_preferences (sourceId, itemId, screenDimensionBucket, fontSize) " +
                    "VALUES ('src1', 'item1', 'bucket1', 1.5)"
            )
        }

        helper.runMigrationsAndValidate(
            TEST_DB, 78, true, RiffleDatabase.MIGRATION_77_78
        ).use { db ->
            db.query(
                "SELECT fontSize, paginatedColumnCount FROM book_formatting_preferences WHERE itemId = 'item1'"
            ).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1.5f, c.getFloat(0), 0.0001f)
                assertTrue("existing books follow the global column count", c.isNull(1))
            }
        }
    }

    @Test
    fun migration78To79_addsComicLookColumnPreservingExistingRows() {
        helper.createDatabase(TEST_DB, 78).use { db ->
            db.execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('src1', 'http://test', 1, 0, '', 'AUDIOBOOKSHELF', NULL, 'ABS')"
            )
            db.execSQL(
                "INSERT INTO book_comic_formatting_preferences (source_id, item_id, panel_view_on) " +
                    "VALUES ('src1', 'item1', 1)"
            )
        }

        helper.runMigrationsAndValidate(
            TEST_DB, 79, true, RiffleDatabase.MIGRATION_78_79
        ).use { db ->
            db.query(
                "SELECT panel_view_on, comic_look FROM book_comic_formatting_preferences WHERE item_id = 'item1'"
            ).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1, c.getInt(0))
                assertTrue("existing books follow the global comic look", c.isNull(1))
            }
        }
    }

    @Test
    fun migration79To80_addsComicEffectIntensityColumnPreservingExistingRows() {
        helper.createDatabase(TEST_DB, 79).use { db ->
            db.execSQL(
                "INSERT INTO sources (id, url, isActive, insecureConnectionAllowed, username, serverType, absUserId, type) " +
                    "VALUES ('src1', 'http://test', 1, 0, '', 'AUDIOBOOKSHELF', NULL, 'ABS')"
            )
            db.execSQL(
                "INSERT INTO book_comic_formatting_preferences (source_id, item_id, panel_view_on, comic_look) " +
                    "VALUES ('src1', 'item1', 1, 'HALFTONE')"
            )
        }

        helper.runMigrationsAndValidate(
            TEST_DB, 80, true, RiffleDatabase.MIGRATION_79_80
        ).use { db ->
            db.query(
                "SELECT comic_look, comic_effect_intensity FROM book_comic_formatting_preferences WHERE item_id = 'item1'"
            ).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("HALFTONE", c.getString(0))
                assertTrue("existing books follow the global effect intensity", c.isNull(1))
            }
        }
    }
}
