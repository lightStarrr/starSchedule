package com.star.schedule.core.database

import androidx.sqlite.db.SupportSQLiteDatabase
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppDatabaseMigration13To14Test {

    @Test
    fun migration13To14RebuildsTimetableWithoutShowWeekend() {
        assertEquals(13, AppDatabase.MIGRATION_13_14.startVersion)
        assertEquals(14, AppDatabase.MIGRATION_13_14.endVersion)

        val executedSql = mutableListOf<String>()
        val fakeDb = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java),
        ) { _, method, args ->
            if (method.name == "execSQL" && args != null && args.isNotEmpty()) {
                executedSql += args[0] as String
                Unit
            } else {
                error("Unexpected SupportSQLiteDatabase call: ${method.name}")
            }
        } as SupportSQLiteDatabase

        AppDatabase.MIGRATION_13_14.migrate(fakeDb)

        assertEquals(4, executedSql.size)
        assertTrue(executedSql[0].contains("CREATE TABLE IF NOT EXISTS `_new_timetable`"))
        assertFalse(executedSql[0].contains("showWeekend"))
        listOf("id", "name", "startDate", "showFuture", "rowHeight", "reminderTime").forEach { col ->
            assertTrue("Missing column `$col` in CREATE TABLE", executedSql[0].contains("`$col`"))
            assertTrue("Missing column `$col` in INSERT/SELECT", executedSql[1].contains("`$col`"))
        }
        assertTrue(executedSql[1].contains("INSERT INTO `_new_timetable`"))
        assertTrue(executedSql[1].contains("FROM `timetable`"))
        assertFalse(executedSql[1].contains("showWeekend"))
        assertEquals("DROP TABLE `timetable`", executedSql[2])
        assertEquals("ALTER TABLE `_new_timetable` RENAME TO `timetable`", executedSql[3])
    }
}
