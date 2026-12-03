package com.star.schedule.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.star.schedule.core.database.converter.Converters
import com.star.schedule.core.database.dao.CourseDao
import com.star.schedule.core.database.dao.DayNoteDao
import com.star.schedule.core.database.dao.HolidayDao
import com.star.schedule.core.database.dao.LessonTimeDao
import com.star.schedule.core.database.dao.LessonTimeTemplateDao
import com.star.schedule.core.database.dao.PreferenceDao
import com.star.schedule.core.database.dao.ReminderDao
import com.star.schedule.core.database.dao.TimetableDao
import com.star.schedule.core.database.entity.CourseEntity
import com.star.schedule.core.database.entity.CourseSessionEntity
import com.star.schedule.core.database.entity.DayNoteEntity
import com.star.schedule.core.database.entity.HolidayEntity
import com.star.schedule.core.database.entity.LessonTimeEntity
import com.star.schedule.core.database.entity.LessonTimeTemplateEntity
import com.star.schedule.core.database.entity.LessonTimeTemplateItemEntity
import com.star.schedule.core.database.entity.PreferenceEntity
import com.star.schedule.core.database.entity.ReminderEntity
import com.star.schedule.core.database.entity.TimetableEntity

@Database(
    entities = [
        PreferenceEntity::class,
        TimetableEntity::class,
        LessonTimeEntity::class,
        LessonTimeTemplateEntity::class,
        LessonTimeTemplateItemEntity::class,
        CourseEntity::class,
        CourseSessionEntity::class,
        ReminderEntity::class,
        DayNoteEntity::class,
        HolidayEntity::class,
    ],
    version = 14,
    exportSchema = false,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun preferenceDao(): PreferenceDao
    abstract fun timetableDao(): TimetableDao
    abstract fun lessonTimeDao(): LessonTimeDao
    abstract fun lessonTimeTemplateDao(): LessonTimeTemplateDao
    abstract fun courseDao(): CourseDao
    abstract fun reminderDao(): ReminderDao
    abstract fun dayNoteDao(): DayNoteDao
    abstract fun holidayDao(): HolidayDao

    companion object {
        // 从版本3迁移到版本4，添加rowHeight字段
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE timetable ADD COLUMN rowHeight INTEGER NOT NULL DEFAULT 60")
            }
        }

        // 从版本4迁移到版本5，添加reminderTime字段
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE timetable ADD COLUMN reminderTime INTEGER NOT NULL DEFAULT 15")
            }
        }

        // 从版本5迁移到版本6，添加teacher字段
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE course ADD COLUMN teacher TEXT NOT NULL DEFAULT ''")
            }
        }

        // 从版本6迁移到版本7，新增日便签表
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS day_note (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        timetableId INTEGER NOT NULL,
                        date TEXT NOT NULL,
                        content TEXT NOT NULL,
                        FOREIGN KEY(timetableId) REFERENCES timetable(id) ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_day_note_timetableId_date ON day_note(timetableId, date)")
            }
        }

        // 从版本7迁移到版本8，新增课程时间模板表
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS lesson_time_template (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        name TEXT NOT NULL,
                        createdAt INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_lesson_time_template_name ON lesson_time_template(name)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS lesson_time_template_item (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        templateId INTEGER NOT NULL,
                        period INTEGER NOT NULL,
                        startTime TEXT NOT NULL,
                        endTime TEXT NOT NULL,
                        FOREIGN KEY(templateId) REFERENCES lesson_time_template(id) ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_lesson_time_template_item_templateId ON lesson_time_template_item(templateId)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_lesson_time_template_item_templateId_period ON lesson_time_template_item(templateId, period)")
            }
        }

        // 从版本8迁移到版本9：在课程表中新增自动更新配置字段（JSON）
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE timetable ADD COLUMN autoUpdateJson TEXT")
            }
        }

        // 从版本9迁移到版本10：历史占位迁移
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) = Unit
        }

        // 从版本10迁移到版本11：新增法定节假日缓存表
        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS holiday (
                        date TEXT NOT NULL PRIMARY KEY,
                        name TEXT NOT NULL,
                        isOffDay INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
            }
        }

        // 从版本11迁移到版本12：移除废弃的自动更新配置列 autoUpdateJson。
        // minSdk=33 的系统 SQLite 尚未支持 ALTER TABLE DROP COLUMN，采用重建表方式保留原有数据与外键目标。
        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `_new_timetable` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `showWeekend` INTEGER NOT NULL,
                        `startDate` TEXT NOT NULL,
                        `showFuture` INTEGER NOT NULL,
                        `rowHeight` INTEGER NOT NULL,
                        `reminderTime` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    INSERT INTO `_new_timetable` (`id`, `name`, `showWeekend`, `startDate`, `showFuture`, `rowHeight`, `reminderTime`)
                    SELECT `id`, `name`, `showWeekend`, `startDate`, `showFuture`, `rowHeight`, `reminderTime` FROM `timetable`
                    """.trimIndent(),
                )
                db.execSQL("DROP TABLE `timetable`")
                db.execSQL("ALTER TABLE `_new_timetable` RENAME TO `timetable`")
            }
        }

        // 从版本12迁移到版本13：将课程本体数据与上课时间安排拆分为 course + course_session 两张表。
        // 按 (timetableId, TRIM(name)) 归并主表记录，并保留原 course.id 作为 course_session.id 以兼容提醒 requestCode。
        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `course` RENAME TO `_legacy_course`")
                db.execSQL("DROP INDEX IF EXISTS `index_course_timetableId`")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `course` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `timetableId` INTEGER NOT NULL,
                        `name` TEXT NOT NULL,
                        FOREIGN KEY(`timetableId`) REFERENCES `timetable`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_course_timetableId` ON `course` (`timetableId`)")
                db.execSQL(
                    """
                    INSERT INTO `course` (`id`, `timetableId`, `name`)
                    SELECT MIN(`id`), `timetableId`, TRIM(`name`)
                    FROM `_legacy_course`
                    GROUP BY `timetableId`, TRIM(`name`)
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `course_session` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `courseId` INTEGER NOT NULL,
                        `teacher` TEXT NOT NULL,
                        `location` TEXT NOT NULL,
                        `dayOfWeek` INTEGER NOT NULL,
                        `periods` TEXT NOT NULL,
                        `weeks` TEXT NOT NULL,
                        FOREIGN KEY(`courseId`) REFERENCES `course`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_course_session_courseId` ON `course_session` (`courseId`)")
                db.execSQL(
                    """
                    INSERT INTO `course_session` (`id`, `courseId`, `teacher`, `location`, `dayOfWeek`, `periods`, `weeks`)
                    SELECT lc.`id`, c.`id`, lc.`teacher`, lc.`location`, lc.`dayOfWeek`, lc.`periods`, lc.`weeks`
                    FROM `_legacy_course` AS lc
                    INNER JOIN `course` AS c
                        ON c.`timetableId` = lc.`timetableId` AND c.`name` = TRIM(lc.`name`)
                    """.trimIndent(),
                )
                db.execSQL("DROP TABLE `_legacy_course`")
            }
        }

        // 从版本13迁移到版本14：移除废弃的 showWeekend 列（界面已改为按课程自动判断是否显示周末）。
        // minSdk=33 的系统 SQLite 尚未支持 ALTER TABLE DROP COLUMN，采用重建表方式保留原有数据与外键目标。
        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `_new_timetable` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `startDate` TEXT NOT NULL,
                        `showFuture` INTEGER NOT NULL,
                        `rowHeight` INTEGER NOT NULL,
                        `reminderTime` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    INSERT INTO `_new_timetable` (`id`, `name`, `startDate`, `showFuture`, `rowHeight`, `reminderTime`)
                    SELECT `id`, `name`, `startDate`, `showFuture`, `rowHeight`, `reminderTime` FROM `timetable`
                    """.trimIndent(),
                )
                db.execSQL("DROP TABLE `timetable`")
                db.execSQL("ALTER TABLE `_new_timetable` RENAME TO `timetable`")
            }
        }
    }
}
