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
}
