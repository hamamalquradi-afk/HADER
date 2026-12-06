package com.hader.attendance

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LegacyScheduleV4AndroidTest {
    private fun usingV3(block: (SupportSQLiteDatabase, LegacyScheduleAndroidDatabase) -> Unit) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(instrumentation.targetContext)
                .name(null)
                .callback(object : SupportSQLiteOpenHelper.Callback(3) {
                    override fun onConfigure(db: SupportSQLiteDatabase) {
                        db.setForeignKeyConstraintsEnabled(true)
                    }

                    override fun onCreate(db: SupportSQLiteDatabase) {
                        instrumentation.context.assets.open("schema-v1.sql").bufferedReader().useLines { lines ->
                            lines.filter { it.isNotBlank() && !it.startsWith("--") }.forEach { db.execSQL(it) }
                        }
                        HaderDatabase.MIGRATION_1_2.migrate(db)
                        HaderDatabase.MIGRATION_2_3.migrate(db)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        error("Tests require an isolated in-memory V3 database")
                    }
                }).build(),
        )
        helper.use {
            val db = it.writableDatabase
            block(db, LegacyScheduleAndroidDatabase(db))
        }
    }

    @Test fun schedulesAndAttendanceArePreservedOnAndroid() = usingV3 { db, adapter ->
        seed(db)
        db.beginTransaction()
        try {
            LegacyScheduleV4.applyInTransaction(adapter)
            assertEquals(1L, adapter.number("SELECT count(*) FROM AttendanceRecords WHERE id='r' AND sessionId='session' AND status='PRESENT'"))
            assertEquals(1L, adapter.number("SELECT count(*) FROM LectureAssignments WHERE lectureId='lecture' AND teacherId='teacher2' AND subgroupId IS NULL"))
            assertEquals(1L, adapter.number("SELECT count(*) FROM SubjectTeachers WHERE subjectId='subject' AND teacherId='teacher1' AND validFrom=0"))
            assertEquals(1L, adapter.number("SELECT count(*) FROM Rooms WHERE labelKey=?", "قاعة ١"))
            assertEquals(1L, adapter.number("SELECT count(*) FROM Students WHERE universityId='00017'"))
            assertEquals(0L, adapter.number("SELECT count(*) FROM WeeklySchedules WHERE approvedAt IS NOT NULL"))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        assertEquals(1L, adapter.number("PRAGMA foreign_keys"))
    }

    @Test fun invalidLegacyRoomRollsBackOnAndroid() = usingV3 { db, adapter ->
        seed(db)
        db.execSQL("UPDATE Lectures SET room=? WHERE id='lecture'", arrayOf("أ".repeat(101)))
        db.beginTransaction()
        try {
            val failure = runCatching { LegacyScheduleV4.applyInTransaction(adapter) }.exceptionOrNull()
            assertTrue(failure is IllegalArgumentException && failure.message?.contains("room label") == true)
        } finally {
            // Do not mark the failed transaction successful.
            db.endTransaction()
        }
        assertEquals(0L, adapter.number("SELECT count(*) FROM sqlite_master WHERE name='LectureAssignments'"))
        assertEquals(1L, adapter.number("SELECT count(*) FROM Lectures WHERE id='lecture' AND teacherId='teacher2' AND length(room)=101"))
        assertEquals(1L, adapter.number("SELECT count(*) FROM AttendanceRecords WHERE id='r'"))
        assertEquals(0L, adapter.number("SELECT count(*) FROM sqlite_temp_master"))
    }

    @Test fun requiresTransactionAndEnabledForeignKeysOnAndroid() = usingV3 { db, adapter ->
        assertTrue(runCatching { LegacyScheduleV4.applyInTransaction(adapter) }.exceptionOrNull() is IllegalStateException)
        db.setForeignKeyConstraintsEnabled(false)
        db.beginTransaction()
        try {
            assertTrue(runCatching { LegacyScheduleV4.applyInTransaction(adapter) }.exceptionOrNull() is IllegalStateException)
        } finally {
            db.endTransaction()
        }
        assertEquals(0L, adapter.number("SELECT count(*) FROM sqlite_master WHERE name='Rooms'"))
    }

    private fun seed(db: SupportSQLiteDatabase) {
        val statements = listOf(
            "INSERT INTO StudyGroups VALUES ('g','مجموعة اختبار','synthetic',1)",
            "INSERT INTO Roles VALUES ('STUDENT'),('TEACHER')",
            "INSERT INTO Users VALUES ('student','g','طالب','STUDENT','synthetic-s',1,1)",
            "INSERT INTO Users VALUES ('u1','g','أول','TEACHER',NULL,1,1),('u2','g','ثان','TEACHER',NULL,1,1)",
            "INSERT INTO Students VALUES ('s','student','g','طالب','00017',1)",
            "INSERT INTO Teachers VALUES ('teacher1','u1','g','أول',1),('teacher2','u2','g','ثان',1)",
            "INSERT INTO AcademicTerms VALUES ('term','g','فصل','ACTIVE',1)",
            "INSERT INTO Subjects VALUES ('subject','term','teacher1','مادة',1)",
            "INSERT INTO WeeklySchedules VALUES ('w','term','2026-12-05',1,'APPROVED','u1',2,NULL)",
            "INSERT INTO Lectures VALUES ('lecture','w','subject','teacher2','2026-12-05',540,600,' قاعة ١ ','SCHEDULED','slot')",
            "INSERT INTO AttendanceSessions VALUES ('session','lecture',3,'CLOSED')",
            "INSERT INTO AttendanceRecords VALUES ('r','session','s','PRESENT',4)",
        )
        statements.forEach { db.execSQL(it) }
    }
}
