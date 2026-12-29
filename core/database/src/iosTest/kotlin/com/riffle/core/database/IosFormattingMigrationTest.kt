package com.riffle.core.database

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalForeignApi::class)
class IosFormattingMigrationTest {

    @Test
    fun migration77To78AddsColumnOverrideWithoutChangingExistingValue() {
        val path = NSTemporaryDirectory() + "formatting_migration_${NSUUID().UUIDString}.db"
        val connection = BundledSQLiteDriver().open(path)
        try {
            connection.execSQL(
                "CREATE TABLE book_formatting_preferences (itemId TEXT NOT NULL, fontSize REAL NOT NULL)"
            )
            connection.execSQL(
                "INSERT INTO book_formatting_preferences (itemId, fontSize) VALUES ('item1', 1.5)"
            )

            RiffleDatabase.MIGRATION_77_78.migrate(connection)

            val statement = connection.prepare(
                "SELECT fontSize, paginatedColumnCount FROM book_formatting_preferences WHERE itemId = 'item1'"
            )
            try {
                assertTrue(statement.step())
                assertEquals(1.5, statement.getDouble(0), 0.0001)
                assertTrue(statement.isNull(1))
            } finally {
                statement.close()
            }
        } finally {
            connection.close()
            NSFileManager.defaultManager.removeItemAtPath(path, error = null)
        }
    }

    @Test
    fun migration78To79AddsComicLookColumnWithoutChangingExistingValue() {
        val path = NSTemporaryDirectory() + "comic_migration_${NSUUID().UUIDString}.db"
        val connection = BundledSQLiteDriver().open(path)
        try {
            connection.execSQL(
                "CREATE TABLE book_comic_formatting_preferences (" +
                    "source_id TEXT NOT NULL, item_id TEXT NOT NULL, panel_view_on INTEGER)"
            )
            connection.execSQL(
                "INSERT INTO book_comic_formatting_preferences (source_id, item_id, panel_view_on) " +
                    "VALUES ('src1', 'item1', 1)"
            )

            RiffleDatabase.MIGRATION_78_79.migrate(connection)

            val statement = connection.prepare(
                "SELECT panel_view_on, comic_look FROM book_comic_formatting_preferences WHERE item_id = 'item1'"
            )
            try {
                assertTrue(statement.step())
                assertEquals(1L, statement.getLong(0))
                assertTrue(statement.isNull(1))
            } finally {
                statement.close()
            }
        } finally {
            connection.close()
            NSFileManager.defaultManager.removeItemAtPath(path, error = null)
        }
    }

    @Test
    fun migration79To80AddsComicEffectIntensityColumnWithoutChangingExistingValue() {
        val path = NSTemporaryDirectory() + "intensity_migration_${NSUUID().UUIDString}.db"
        val connection = BundledSQLiteDriver().open(path)
        try {
            connection.execSQL(
                "CREATE TABLE book_comic_formatting_preferences (" +
                    "source_id TEXT NOT NULL, item_id TEXT NOT NULL, panel_view_on INTEGER, comic_look TEXT)"
            )
            connection.execSQL(
                "INSERT INTO book_comic_formatting_preferences (source_id, item_id, panel_view_on, comic_look) " +
                    "VALUES ('src1', 'item1', 1, 'HALFTONE')"
            )

            RiffleDatabase.MIGRATION_79_80.migrate(connection)

            val statement = connection.prepare(
                "SELECT comic_look, comic_effect_intensity FROM book_comic_formatting_preferences WHERE item_id = 'item1'"
            )
            try {
                assertTrue(statement.step())
                assertEquals("HALFTONE", statement.getText(0))
                assertTrue(statement.isNull(1))
            } finally {
                statement.close()
            }
        } finally {
            connection.close()
            NSFileManager.defaultManager.removeItemAtPath(path, error = null)
        }
    }
}
