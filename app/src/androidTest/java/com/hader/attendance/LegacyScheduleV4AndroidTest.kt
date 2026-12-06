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

    @Test fun membershipPeriodsAreHalfOpenAndCannotOverlap() = usingV3 { db, adapter ->
        seed(db)
        db.beginTransaction()
        try {
            LegacyScheduleV4.applyInTransaction(adapter)
            db.execSQL("INSERT INTO Subgroups VALUES ('subgroup','term','أ','أ',1,0)")
            db.execSQL("INSERT INTO StudentSubgroups VALUES ('s','subgroup',0,10),('s','subgroup',10,NULL)")
            val insert = runCatching { db.execSQL("INSERT INTO StudentSubgroups VALUES ('s','subgroup',11,20)") }
            assertTrue(insert.exceptionOrNull() is android.database.sqlite.SQLiteConstraintException)
            val update = runCatching { db.execSQL("UPDATE StudentSubgroups SET validUntil=11 WHERE validFrom=0") }
            assertTrue(update.exceptionOrNull() is android.database.sqlite.SQLiteConstraintException)
            // Updating an existing non-overlapping interval does not collide with itself.
            db.execSQL("UPDATE StudentSubgroups SET validUntil=20 WHERE validFrom=10")
            assertEquals(2L, adapter.number("SELECT count(*) FROM StudentSubgroups"))
            assertEquals(1L, adapter.number("SELECT count(*) FROM StudentSubgroups WHERE validFrom=10 AND validUntil=20"))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Test fun subjectMembershipRejectsOtherGroupsAndUnknownEnrollmentTypes() = usingV3 { db, adapter ->
        seed(db)
        db.execSQL("INSERT INTO StudyGroups VALUES ('g2','أخرى','synthetic-2',1)")
        db.execSQL("INSERT INTO Users VALUES ('s2-user','g2','طالب آخر','STUDENT',NULL,1,1)")
        db.execSQL("INSERT INTO Students VALUES ('s2','s2-user','g2','طالب آخر','00018',1)")
        db.beginTransaction()
        try {
            LegacyScheduleV4.applyInTransaction(adapter)
            val outOfScope = runCatching { db.execSQL("INSERT INTO SubjectMemberships VALUES ('s2','subject',0,NULL,'REGULAR')") }
            val invalidType = runCatching { db.execSQL("INSERT INTO SubjectMemberships VALUES ('s','subject',0,NULL,'UNKNOWN')") }
            val invalidRange = runCatching { db.execSQL("INSERT INTO SubjectMemberships VALUES ('s','subject',7,7,'REGULAR')") }
            assertTrue(outOfScope.exceptionOrNull() is android.database.sqlite.SQLiteConstraintException)
            assertTrue(invalidType.exceptionOrNull() is android.database.sqlite.SQLiteConstraintException)
            assertTrue(invalidRange.exceptionOrNull() is android.database.sqlite.SQLiteConstraintException)
            db.execSQL("INSERT INTO SubjectMemberships VALUES ('s','subject',0,NULL,'CARRYOVER')")
            assertEquals(1L, adapter.number("SELECT count(*) FROM SubjectMemberships"))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }


    @Test fun importHistoryRejectsDuplicateConfirmedPlanAndKeepsLeadingZeros() = usingV3 { db, adapter ->
        seed(db)
        db.beginTransaction()
        try {
            LegacyScheduleV4.applyInTransaction(adapter)
            val batch = "INSERT INTO ImportBatches VALUES (?,?,?,?,?,?,'v1','target','term',NULL,?,1,1,1,0,'CONFIRMED',1,2)"
            db.execSQL(batch, arrayOf("b","g","u1","STUDENTS","CSV","a".repeat(64),"b".repeat(64)))
            assertTrue(runCatching {
                db.execSQL(batch, arrayOf("b2","g","u1","STUDENTS","CSV","c".repeat(64),"b".repeat(64)))
            }.exceptionOrNull() is android.database.sqlite.SQLiteConstraintException)
            assertTrue(runCatching {
                db.execSQL(batch, arrayOf("b3","g","u1","STUDENTS","CSV","A".repeat(64),"d".repeat(64)))
            }.exceptionOrNull() is android.database.sqlite.SQLiteConstraintException)
            db.execSQL("INSERT INTO ImportItems(id,batchId,resolution,candidateNumber,studentId) VALUES ('i','b','LINKED','00017','s')")
            assertEquals(1L, adapter.number("SELECT count(*) FROM ImportItems WHERE candidateNumber='00017' AND studentId='s'"))
            assertEquals(1L, adapter.number("SELECT count(*) FROM ImportBatches"))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Test fun importHistoryRejectsOutOfScopeActorAndAmbiguousTargets() = usingV3 { db, adapter ->
        seed(db)
        db.execSQL("INSERT INTO StudyGroups VALUES ('g2','أخرى','synthetic-2',1)")
        db.execSQL("INSERT INTO Users VALUES ('other','g2','طالب آخر','STUDENT',NULL,1,1)")
        db.execSQL("INSERT INTO AcademicTerms VALUES ('another-term','g','فصل آخر','ARCHIVED',2)")
        db.beginTransaction()
        try {
            LegacyScheduleV4.applyInTransaction(adapter)
            val batch = "INSERT INTO ImportBatches VALUES (?,'g',?,'STUDENTS','CSV',?,'v1','target','term',NULL,?,1,1,1,0,'CONFIRMED',1,2)"
            assertTrue(runCatching {
                db.execSQL(batch, arrayOf("bad","other","a".repeat(64),"b".repeat(64)))
            }.exceptionOrNull() is android.database.sqlite.SQLiteConstraintException)
            db.execSQL(batch, arrayOf("ok","u1","a".repeat(64),"b".repeat(64)))
            assertTrue(runCatching {
                db.execSQL("INSERT INTO ImportItems(id,batchId,resolution,userId) VALUES ('out','ok','LINKED','other')")
            }.exceptionOrNull() is android.database.sqlite.SQLiteConstraintException)
            assertTrue(runCatching {
                db.execSQL("INSERT INTO ImportItems(id,batchId,resolution,studentId,teacherId) VALUES ('two','ok','LINKED','s','teacher1')")
            }.exceptionOrNull() is android.database.sqlite.SQLiteConstraintException)
            assertTrue(runCatching {
                db.execSQL("INSERT INTO ImportItems(id,batchId,resolution,termId) VALUES ('term-mismatch','ok','LINKED','another-term')")
            }.exceptionOrNull() is android.database.sqlite.SQLiteConstraintException)
            assertEquals(0L, adapter.number("SELECT count(*) FROM ImportItems"))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }


    @Test fun migratedTablesMatchFreshRoomSchemaOnAndroid() = usingV3 { db, adapter ->
        seed(db)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val probe = Schema4ProbeDatabase.freshInMemory(context)
        try {
            val fresh = probe.openHelper.writableDatabase
            db.beginTransaction()
            try {
                LegacyScheduleV4.applyInTransaction(adapter)
                val tables = applicationTables(fresh)
                assertEquals(26, tables.size)
                assertEquals(tables, applicationTables(db))
                val triggerSql = "SELECT name,sql FROM sqlite_master WHERE type='trigger' ORDER BY name"
                val freshGuards = readPragma(fresh, triggerSql, listOf(0,1))
                assertEquals(schema4GuardNames, freshGuards.map { it.first() }.toSet())
                assertEquals(freshGuards, readPragma(db, triggerSql, listOf(0,1)))
                for (table in tables) {
                    assertEquals("Column mismatch for $table",
                        readPragma(fresh, "PRAGMA table_info($table)", listOf(1,2,3,4,5)).toSet(),
                        readPragma(db, "PRAGMA table_info($table)", listOf(1,2,3,4,5)).toSet())
                    assertEquals("Foreign-key mismatch for $table",
                        readPragma(fresh, "PRAGMA foreign_key_list($table)", listOf(1,2,3,4,5,6,7)).toSet(),
                        readPragma(db, "PRAGMA foreign_key_list($table)", listOf(1,2,3,4,5,6,7)).toSet())
                    val indexes = readPragma(fresh, "PRAGMA index_list($table)", listOf(1,2,3,4)).toSet()
                    assertEquals("Index mismatch for $table", indexes, readPragma(db, "PRAGMA index_list($table)", listOf(1,2,3,4)).toSet())
                    for (row in indexes) {
                        val index = safeIdentifier(checkNotNull(row.first()))
                        assertEquals("Index columns mismatch for $index",
                            readPragma(fresh, "PRAGMA index_xinfo($index)", listOf(0,2,3,4,5)),
                            readPragma(db, "PRAGMA index_xinfo($index)", listOf(0,2,3,4,5)))
                    }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } finally {
            probe.close()
        }
    }

    @Test fun freshRoomAppliesImportAndMembershipGuards() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val probe = Schema4ProbeDatabase.freshInMemory(context)
        try {
            val db = probe.openHelper.writableDatabase
            db.execSQL("INSERT INTO StudyGroups(id,name,ownerKey,createdAt) VALUES ('g','test','synthetic',1)")
            db.execSQL("INSERT INTO Roles VALUES ('STUDENT')")
            db.execSQL("INSERT INTO Users VALUES ('u','g','student','STUDENT',NULL,1,1)")
            db.execSQL("INSERT INTO Students VALUES ('s','u','g','student','00017',1)")
            db.execSQL("INSERT INTO AcademicTerms VALUES ('t','g','term','ACTIVE',1)")
            db.execSQL("INSERT INTO Subgroups VALUES ('sg','t','A','A',1,0)")
            db.execSQL("INSERT INTO StudentSubgroups VALUES ('s','sg',10,NULL)")
            assertTrue(runCatching {
                db.execSQL("INSERT INTO StudentSubgroups VALUES ('s','sg',11,20)")
            }.exceptionOrNull() is android.database.sqlite.SQLiteConstraintException)
            assertTrue(runCatching {
                db.execSQL("INSERT INTO ImportBatches VALUES ('b','g','u','STUDENTS','CSV','bad-sha','v1','target','t',NULL,NULL,0,0,0,0,'DRAFT',1,NULL)")
            }.exceptionOrNull() is android.database.sqlite.SQLiteConstraintException)
            val guard = LegacyScheduleAndroidDatabase(db)
            assertEquals(1L, guard.number("SELECT count(*) FROM StudentSubgroups"))
            assertEquals(0L, guard.number("SELECT count(*) FROM ImportBatches"))
        } finally {
            probe.close()
        }
    }

    @Test fun roomOpensAndReopensExistingV3FileAfterMigration() = withLegacyRoomFile { context, name ->
        val candidate = Schema4ProbeDatabase.openMigratingProbe(context, name, Schema4TestOpenHelperFactory())
        try {
            val sql = candidate.openHelper.writableDatabase
            val db = LegacyScheduleAndroidDatabase(sql)
            assertEquals(4L, db.number("PRAGMA user_version"))
            assertEquals(1L, db.number("PRAGMA foreign_keys"))
            assertEquals(1, candidate.probe().subjectCount())
            assertEquals(1L, db.number("SELECT count(*) FROM AttendanceRecords WHERE id='r' AND sessionId='session'"))
            assertEquals(1L, db.number("SELECT count(*) FROM Students WHERE universityId='00017'"))
            assertEquals(1L, db.number("SELECT count(*) FROM LectureAssignments WHERE lectureId='lecture' AND teacherId='teacher2'"))
            assertEquals(schema4GuardNames, guardNames(sql))
        } finally {
            candidate.close()
        }
        val reopened = Schema4ProbeDatabase.openMigratingProbe(context, name, Schema4TestOpenHelperFactory())
        try {
            assertEquals(1, reopened.probe().subjectCount())
            val sql = reopened.openHelper.writableDatabase
            val db = LegacyScheduleAndroidDatabase(sql)
            assertEquals(schema4GuardNames, guardNames(sql))
            val mutation = runCatching { sql.execSQL("UPDATE Lectures SET startMinute=560 WHERE id='lecture'") }
            assertTrue(mutation.exceptionOrNull()?.message?.contains("protected schedule history") == true)
            assertEquals(1L, db.number("SELECT count(*) FROM AttendanceRecords WHERE id='r' AND status='PRESENT'"))
        } finally {
            reopened.close()
        }
    }

    @Test fun rejectedRoomMigrationLeavesTheOriginalFileReadable() = withLegacyRoomFile(invalidRoom = true) { context, name ->
        val candidate = Schema4ProbeDatabase.openMigratingProbe(context, name, Schema4TestOpenHelperFactory())
        try {
            val failure = runCatching { candidate.openHelper.writableDatabase }.exceptionOrNull()
            assertTrue(failure != null && generateSequence(failure) { it.cause }.any {
                it is IllegalArgumentException && it.message?.contains("room label") == true
            })
        } finally {
            candidate.close()
        }
        val original = androidx.room.Room.databaseBuilder(context, HaderDatabase::class.java, name).build()
        try {
            val db = LegacyScheduleAndroidDatabase(original.openHelper.writableDatabase)
            assertEquals(3L, db.number("PRAGMA user_version"))
            assertEquals(1L, db.number("SELECT count(*) FROM Lectures WHERE id='lecture' AND length(room)=101"))
            assertEquals(1L, db.number("SELECT count(*) FROM AttendanceRecords WHERE id='r' AND status='PRESENT'"))
            assertEquals(0L, db.number("SELECT count(*) FROM sqlite_master WHERE name='LectureAssignments'"))
        } finally {
            original.close()
        }
    }

    private fun withLegacyRoomFile(
        invalidRoom: Boolean = false,
        block: (android.content.Context, String) -> Unit,
    ) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "schema4-probe-" + java.util.UUID.randomUUID() + ".db"
        try {
            val original = androidx.room.Room.databaseBuilder(context, HaderDatabase::class.java, name).build()
            try {
                val db = original.openHelper.writableDatabase
                seed(db)
                if (invalidRoom) db.execSQL("UPDATE Lectures SET room=? WHERE id='lecture'", arrayOf("أ".repeat(101)))
            } finally {
                original.close()
            }
            block(context, name)
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test fun v4PreviewPreservesLegacyFieldsAndRejectsOtherGroups() = withLegacyRoomFile { context, name ->
        val candidate = Schema4ProbeDatabase.openMigratingProbe(context, name, Schema4TestOpenHelperFactory())
        try {
            val dao = candidate.legacySchedule()
            val preview = dao.preview("g", "term", "w", 42L) as LegacySchedulePreview.Representable
            assertEquals("teacher1", preview.subjects.single().teacherId)
            assertEquals("teacher2", preview.lectures.single().teacherId)
            assertEquals(" قاعة ١ ", preview.lectures.single().room)
            assertEquals("slot", preview.lectures.single().logicalId)
            assertEquals(LegacySchedulePreview.NoSuchSchedule, dao.preview("another-group", "term", "w", 42L))
        } finally {
            candidate.close()
        }
    }

    @Test fun v4PreviewDoesNotDiscardAdditionalTeachersOrMembershipRules() = withLegacyRoomFile { context, name ->
        val candidate = Schema4ProbeDatabase.openMigratingProbe(context, name, Schema4TestOpenHelperFactory())
        try {
            val db = candidate.openHelper.writableDatabase
            seedDraftForApproval(db)
            val dao = candidate.legacySchedule()
            db.execSQL("INSERT INTO LectureAssignments VALUES ('extra','x','teacher2',NULL,NULL,'أول',NULL,NULL)")
            assertEquals(LegacySchedulePreview.UpgradeRequired, dao.preview("g", "term", "draft", 42L))
            db.execSQL("DELETE FROM LectureAssignments WHERE id='extra'")
            db.execSQL("INSERT INTO SubjectMemberships VALUES ('s','subject',0,NULL,'REGULAR')")
            assertEquals(LegacySchedulePreview.UpgradeRequired, dao.preview("g", "term", "draft", 42L))
        } finally {
            candidate.close()
        }
    }

    @Test fun assignmentTuplesCannotRepeatEvenWithNullResources() = withLegacyRoomFile { context, name ->
        val candidate = Schema4ProbeDatabase.openMigratingProbe(context, name, Schema4TestOpenHelperFactory())
        try {
            val db = candidate.openHelper.writableDatabase
            seedDraftForApproval(db)
            val adapter = LegacyScheduleAndroidDatabase(db)
            db.execSQL("INSERT INTO LectureAssignments(id,lectureId,teacherId) VALUES ('another','x','teacher1')")
            assertTrue(runCatching {
                db.execSQL("INSERT INTO LectureAssignments(id,lectureId,teacherId) VALUES ('duplicate','x','teacher1')")
            }.exceptionOrNull()?.message?.contains("duplicate assignment resources") == true)
            db.execSQL("UPDATE LectureAssignments SET teacherLabelSnapshot='snapshot' WHERE id='another'")
            assertEquals(2L, adapter.number("SELECT count(*) FROM LectureAssignments WHERE lectureId='x'"))
            assertEquals(1L, adapter.number("SELECT count(*) FROM LectureAssignments WHERE teacherLabelSnapshot='snapshot'"))
        } finally {
            candidate.close()
        }
    }

    @Test fun assignmentResourcesCannotCrossGroupOrTerm() = withLegacyRoomFile { context, name ->
        val candidate = Schema4ProbeDatabase.openMigratingProbe(context, name, Schema4TestOpenHelperFactory())
        try {
            val db = candidate.openHelper.writableDatabase
            seedDraftForApproval(db)
            val adapter = LegacyScheduleAndroidDatabase(db)
            db.execSQL("INSERT INTO StudyGroups(id,name,ownerKey,createdAt) VALUES ('other','other','synthetic-other',1)")
            db.execSQL("INSERT INTO Rooms VALUES ('outside','other','outside','outside',1,0)")
            db.execSQL("INSERT INTO AcademicTerms VALUES ('another-term','g','another term','ARCHIVED',1)")
            db.execSQL("INSERT INTO Subgroups VALUES ('elsewhere','another-term','other','other',1,0)")
            assertTrue(runCatching {
                db.execSQL("INSERT INTO LectureAssignments(id,lectureId,teacherId,roomId) VALUES ('bad','x','teacher1','outside')")
            }.exceptionOrNull()?.message?.contains("assignment resource is outside the schedule scope") == true)
            assertTrue(runCatching {
                db.execSQL("UPDATE LectureAssignments SET subgroupId='elsewhere' WHERE lectureId='x'")
            }.exceptionOrNull()?.message?.contains("assignment resource is outside the schedule scope") == true)
            assertEquals(1L, adapter.number("SELECT count(*) FROM LectureAssignments WHERE lectureId='x' AND subgroupId IS NULL"))
        } finally {
            candidate.close()
        }
    }

    @Test fun approvalChecksRejectStaleBaseAndOverlappingResources() = withLegacyRoomFile { context, name ->
        val candidate = Schema4ProbeDatabase.openMigratingProbe(context, name, Schema4TestOpenHelperFactory())
        try {
            val db = candidate.openHelper.writableDatabase
            val checks = candidate.approvalChecks()
            seedDraftForApproval(db)
            db.execSQL("UPDATE WeeklySchedules SET baseScheduleId=NULL WHERE id='draft'")
            db.execSQL("DELETE FROM LectureAssignments WHERE lectureId='x'")
            val incomplete = checks.inspect("g","draft",10)
            assertTrue(ScheduleApprovalIssue.STALE_BASE in incomplete)
            assertTrue(ScheduleApprovalIssue.ASSIGNMENT_REQUIRED in incomplete)
            db.execSQL("UPDATE WeeklySchedules SET baseScheduleId='w' WHERE id='draft'")
            db.execSQL("INSERT INTO LectureAssignments(id,lectureId,teacherId,roomId) VALUES ('x-a','x','teacher1','r1')")
            assertTrue(checks.inspect("g","draft",10).isEmpty())
            db.execSQL("UPDATE Lectures SET startMinute=590 WHERE id='y'")
            assertTrue(ScheduleApprovalIssue.RESOURCE_CONFLICT in checks.inspect("g","draft",10))
            assertEquals(setOf(ScheduleApprovalIssue.NOT_AN_ACTIVE_DRAFT), checks.inspect("other","draft",10))
            assertEquals(1L, LegacyScheduleAndroidDatabase(db).number("SELECT count(*) FROM WeeklySchedules WHERE id='w' AND status='APPROVED'"))
        } finally {
            candidate.close()
        }
    }

    @Test fun approvalChecksRespectStudentMembershipPeriodsAndHalfOpenTimes() = withLegacyRoomFile { context, name ->
        val candidate = Schema4ProbeDatabase.openMigratingProbe(context, name, Schema4TestOpenHelperFactory())
        try {
            val db = candidate.openHelper.writableDatabase
            val checks = candidate.approvalChecks()
            seedDraftForApproval(db)
            db.execSQL("INSERT INTO Subgroups VALUES ('sg1','term','A','A',1,0),('sg2','term','B','B',1,0)")
            db.execSQL("UPDATE LectureAssignments SET subgroupId='sg1' WHERE lectureId='x'")
            db.execSQL("UPDATE LectureAssignments SET subgroupId='sg2' WHERE lectureId='y'")
            db.execSQL("INSERT INTO StudentSubgroups VALUES ('s','sg1',0,NULL),('s','sg2',0,20)")
            assertTrue(checks.inspect("g","draft",19).isEmpty())
            db.execSQL("UPDATE Lectures SET startMinute=599 WHERE id='y'")
            assertEquals(setOf(ScheduleApprovalIssue.STUDENT_CONFLICT), checks.inspect("g","draft",19))
            assertTrue(checks.inspect("g","draft",20).isEmpty())
        } finally {
            candidate.close()
        }
    }

    @Test fun approvalUsesBoundManagerAndPreservesHistoricalAttendance() =
        withApprovalProbe { candidate, db, identity ->
            val adapter = LegacyScheduleAndroidDatabase(db)
            val checks = candidate.approvalChecks()
            db.execSQL("INSERT INTO Delegations VALUES ('scope','manager','SCHEDULES','subject',1,0)")
            assertTrue(runCatching { checks.approve(identity, "draft", 50) }.exceptionOrNull() is IllegalArgumentException)
            db.execSQL("UPDATE Delegations SET subjectId=NULL WHERE id='scope'")
            db.execSQL("UPDATE DeviceBindings SET active=0 WHERE userId='manager'")
            assertTrue(runCatching { checks.approve(identity, "draft", 50) }.exceptionOrNull() is IllegalArgumentException)
            db.execSQL("UPDATE DeviceBindings SET active=1 WHERE userId='manager'")
            assertEquals(0L, adapter.number("SELECT count(*) FROM AuditLogs"))
            assertEquals(1L, adapter.number("SELECT count(*) FROM WeeklySchedules WHERE id='w' AND status='APPROVED'"))
            checks.approve(identity, "draft", 50)
            assertEquals(1L, adapter.number("SELECT count(*) FROM WeeklySchedules WHERE id='draft' AND status='APPROVED' AND approvedAt=50 AND actorId='manager'"))
            assertEquals(1L, adapter.number("SELECT count(*) FROM WeeklySchedules WHERE id='w' AND status='SUPERSEDED' AND approvedAt IS NULL"))
            assertEquals(1L, adapter.number("SELECT count(*) FROM Lectures WHERE id='x' AND subjectLabelSnapshot='مادة'"))
            assertEquals(1L, adapter.number("SELECT count(*) FROM LectureAssignments WHERE id='x-a' AND roomLabelSnapshot='room 1' AND teacherLabelSnapshot='أول'"))
            assertEquals(1L, adapter.number("SELECT count(*) FROM AttendanceRecords WHERE id='r' AND sessionId='session'"))
            assertEquals(1L, adapter.number("SELECT count(*) FROM AuditLogs WHERE actorId='manager' AND operation='APPROVE_SCHEDULE' AND targetId='draft'"))
        }

    @Test fun approvalRollsBackSnapshotsAndRevisionWhenAuditFails() =
        withApprovalProbe { candidate, db, identity ->
            val adapter = LegacyScheduleAndroidDatabase(db)
            db.execSQL("INSERT INTO Delegations VALUES ('all','manager','SCHEDULES',NULL,1,0)")
            db.execSQL("""CREATE TRIGGER fail_approval_audit BEFORE INSERT ON AuditLogs
                BEGIN SELECT RAISE(ABORT,'synthetic audit failure'); END""")
            val result = runCatching { candidate.approvalChecks().approve(identity, "draft", 50) }
            assertTrue(result.exceptionOrNull()?.message?.contains("synthetic audit failure") == true)
            assertEquals(1L, adapter.number("SELECT count(*) FROM WeeklySchedules WHERE id='w' AND status='APPROVED'"))
            assertEquals(1L, adapter.number("SELECT count(*) FROM WeeklySchedules WHERE id='draft' AND status='DRAFT' AND approvedAt IS NULL"))
            assertEquals(1L, adapter.number("SELECT count(*) FROM Lectures WHERE id='x' AND subjectLabelSnapshot IS NULL"))
            assertEquals(1L, adapter.number("SELECT count(*) FROM LectureAssignments WHERE id='x-a' AND roomLabelSnapshot IS NULL"))
            assertEquals(0L, adapter.number("SELECT count(*) FROM AuditLogs"))
        }

    @Test fun revisionCopiesAssignmentsAndDoesNotCopyAttendance() =
        withApprovalProbe { candidate, db, identity ->
            val adapter = LegacyScheduleAndroidDatabase(db)
            val checks = candidate.approvalChecks()
            db.execSQL("INSERT INTO Delegations VALUES ('all','manager','SCHEDULES',NULL,1,0)")
            db.execSQL("INSERT INTO LectureAssignments(id,lectureId,teacherId,roomId) VALUES ('co','x','teacher2','r1')")
            checks.approve(identity, "draft", 50)
            val first = checks.reviseApproved(identity, "draft", 51)
            val second = checks.reviseApproved(identity, "draft", 52)
            assertEquals(3, first.revision) // The pre-existing fixture already uses revision 2.
            assertEquals(4, second.revision)
            assertEquals("draft", second.baseScheduleId)
            assertEquals("DRAFT", second.status)
            assertTrue(second.approvedAt == null)
            assertEquals(1L, adapter.number("SELECT count(*) FROM Lectures WHERE scheduleId=? AND id<>'x' AND logicalId='slot-x'", second.id))
            assertEquals(2L, adapter.number("SELECT count(*) FROM LectureAssignments a JOIN Lectures l ON l.id=a.lectureId WHERE l.scheduleId=? AND a.id<>'co' AND a.lectureId<>'x' AND l.logicalId='slot-x'", second.id))
            assertEquals(1L, adapter.number("SELECT count(*) FROM AttendanceSessions WHERE lectureId='lecture'"))
            assertEquals(1L, adapter.number("SELECT count(*) FROM AttendanceSessions"))
            assertEquals(2L, adapter.number("SELECT count(*) FROM AuditLogs WHERE operation='REVISE_SCHEDULE' AND reason='draft'"))
            checks.approve(identity, first.id, 53)
            assertTrue(ScheduleApprovalIssue.STALE_BASE in checks.inspect("g", second.id, 54))
            assertTrue(runCatching { checks.reviseApproved(identity, "draft", 54) }.exceptionOrNull() is IllegalArgumentException)
            assertEquals(1L, adapter.number("SELECT count(*) FROM AttendanceRecords WHERE id='r' AND sessionId='session'"))
        }

    @Test fun approvedAndSupersededEventsRejectChangesAndReplacements() =
        withApprovalProbe { candidate, db, identity ->
            val adapter = LegacyScheduleAndroidDatabase(db)
            val checks = candidate.approvalChecks()
            db.execSQL("INSERT INTO Delegations VALUES ('all','manager','SCHEDULES',NULL,1,0)")
            fun rejected(sql: String) {
                val failure = runCatching { db.execSQL(sql) }.exceptionOrNull()
                assertTrue(failure?.message?.contains("protected schedule history") == true)
            }
            rejected("UPDATE Lectures SET startMinute=560 WHERE id='lecture'")
            rejected("UPDATE WeeklySchedules SET status='DRAFT' WHERE id='w'")
            rejected("INSERT OR REPLACE INTO Lectures VALUES ('lecture','draft','subject','2026-12-05',500,540,'SCHEDULED','other','LECTURE',NULL,NULL)")
            rejected("INSERT OR REPLACE INTO WeeklySchedules VALUES ('replacement','term','2026-12-05',1,'DRAFT','u1',3,NULL,NULL)")
            rejected("DELETE FROM LectureAssignments WHERE lectureId='lecture'")
            db.execSQL("UPDATE Lectures SET startMinute=550 WHERE id='x'")
            checks.approve(identity, "draft", 50)
            rejected("UPDATE Lectures SET startMinute=560 WHERE id='x'")
            rejected("UPDATE LectureAssignments SET teacherLabelSnapshot='changed' WHERE lectureId='x'")
            rejected("UPDATE WeeklySchedules SET updatedAt=90 WHERE id='w'")
            assertEquals(1L, adapter.number("SELECT count(*) FROM Lectures WHERE id='x' AND startMinute=550"))
            assertEquals(1L, adapter.number("SELECT count(*) FROM Lectures WHERE id='lecture' AND startMinute=540"))
            assertEquals(1L, adapter.number("SELECT count(*) FROM AttendanceRecords WHERE id='r' AND sessionId='session'"))
        }

    private fun withApprovalProbe(block: (Schema4ProbeDatabase, SupportSQLiteDatabase, DeviceIdentity) -> Unit) =
        withLegacyRoomFile { context, name ->
            val alias = "hader.schema4.qa." + java.util.UUID.randomUUID()
            val candidate = Schema4ProbeDatabase.openMigratingProbe(context, name, Schema4TestOpenHelperFactory())
            try {
                val db = candidate.openHelper.writableDatabase
                val identity = DeviceIdentity(alias)
                seedDraftForApproval(db)
                db.execSQL("INSERT INTO Roles VALUES ('DEPUTY')")
                db.execSQL("INSERT INTO Permissions VALUES ('SCHEDULES')")
                db.execSQL("INSERT INTO Users VALUES ('manager','g','نائب','DEPUTY',?,1,1)", arrayOf(identity.publicKey))
                db.execSQL("INSERT INTO DeviceBindings VALUES ('manager-binding','manager',?,1,1,1)", arrayOf(identity.publicKey))
                block(candidate, db, identity)
            } finally {
                candidate.close()
                java.security.KeyStore.getInstance("AndroidKeyStore").apply {
                    load(null)
                    deleteEntry(alias)
                    deleteEntry(alias + ".encryption")
                }
            }
        }

    private fun seedDraftForApproval(db: SupportSQLiteDatabase) {
        db.execSQL("INSERT INTO WeeklySchedules VALUES ('draft','term','2026-12-05',2,'DRAFT','u1',5,'w',NULL)")
        db.execSQL("INSERT INTO Lectures VALUES ('x','draft','subject','2026-12-05',540,600,'SCHEDULED','slot-x','LECTURE',NULL,NULL)")
        db.execSQL("INSERT INTO Lectures VALUES ('y','draft','subject','2026-12-05',600,660,'SCHEDULED','slot-y','LECTURE',NULL,NULL)")
        db.execSQL("INSERT INTO Rooms VALUES ('r1','g','room 1','room 1',1,0),('r2','g','room 2','room 2',1,0)")
        db.execSQL("INSERT INTO LectureAssignments(id,lectureId,teacherId,roomId) VALUES ('x-a','x','teacher1','r1'),('y-a','y','teacher2','r2')")
    }

    @Test fun signedV2TeacherEnrollmentSurvivesSchema4WithoutBroadeningScope() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val run = java.util.UUID.randomUUID().toString()
        val name = "schema4-probe-enrolled-$run.db"
        val ownerAlias = "hader.schema4.qa.owner.$run"
        val teacherAlias = "hader.schema4.qa.teacher.$run"
        val ownerDb = androidx.room.Room.inMemoryDatabaseBuilder(context, HaderDatabase::class.java).build()
        try {
            val owner = Administration(ownerDb, DeviceIdentity(ownerAlias))
            val teacherKey = DeviceIdentity(teacherAlias)
            val groupOwner = owner.createGroup("Synthetic class", "Owner")
            val term = owner.createTerm("Term")
            val teacher = owner.addTeacher("Teacher A")
            val other = owner.addTeacher("Teacher B")
            val visible = owner.addSubject(term.id, teacher.id, "المادة الأولى")
            val hidden = owner.addSubject(term.id, other.id, "غير مكلف بها")
            owner.addStudent("Synthetic student", "00017")
            val week = Rules.week(java.time.LocalDate.now())
            val schedule = owner.newSchedule(term.id, week, false)
            owner.putLecture(schedule.id, null, visible.id, week, 480, 540, " قاعة ١ ", "SCHEDULED")
            owner.putLecture(schedule.id, null, hidden.id, week, 540, 600, "", "SCHEDULED")
            owner.approve(schedule.id)
            val historical = owner.lectures(schedule.id).single { it.subjectId == visible.id }

            val old = androidx.room.Room.databaseBuilder(context, HaderDatabase::class.java, name).build()
            try {
                val recipient = Administration(old, teacherKey)
                val p = recipient.proof(owner.challengeText(teacher.userId)).split("|")
                val signedGrant = owner.approveDevice(p[0], p[1], p[2], p[3], false)
                val fingerprint = owner.ownerFingerprint()
                fun rejects(challenge: String, pin: String, clock: () -> Long): Boolean =
                    runCatching { VerifiedLegacyEnrollment.verify(teacherKey, signedGrant, challenge, pin, clock) }
                        .exceptionOrNull() is IllegalArgumentException
                assertTrue(rejects(p[0], "00", System::currentTimeMillis))
                assertTrue(rejects("not-the-expected-challenge", fingerprint, System::currentTimeMillis))
                assertTrue(rejects(p[0], fingerprint, { Long.MAX_VALUE }))
                val verified = VerifiedLegacyEnrollment.verify(teacherKey, signedGrant, p[0], fingerprint)
                verified.payload().put("group", "not-the-authenticated-group")
                assertEquals(groupOwner.groupId, verified.payload().getString("group"))
                recipient.acceptGrant(signedGrant, p[0], fingerprint)
                assertEquals(listOf(visible.id), recipient.subjects(term.id).map { it.id })
                assertEquals(listOf(historical.id), recipient.lectures(schedule.id).map { it.id })
            } finally {
                old.close()
            }

            val v4 = Schema4ProbeDatabase.openMigratingProbe(context, name, Schema4TestOpenHelperFactory())
            try {
                val sql = v4.openHelper.writableDatabase
                val d = LegacyScheduleAndroidDatabase(sql)
                val preview = v4.legacySchedule().preview(groupOwner.groupId, term.id, schedule.id, 42)
                    as LegacySchedulePreview.Representable
                assertEquals(listOf(visible.id), preview.subjects.map { it.id })
                assertEquals(listOf(historical.id), preview.lectures.map { it.id })
                assertEquals(historical.logicalId, preview.lectures.single().logicalId)
                assertEquals(teacher.id, preview.lectures.single().teacherId)
                assertEquals(historical.room, preview.lectures.single().room)
                assertEquals(1L, d.number("SELECT count(*) FROM Rooms WHERE groupId=? AND labelKey=?", groupOwner.groupId, "قاعة ١"))
                assertEquals(1L, d.number("SELECT count(*) FROM Subjects WHERE id=? AND membershipMode='UNVERIFIED'", visible.id))
                assertEquals(1L, d.number("SELECT count(*) FROM WeeklySchedules WHERE id=? AND status='APPROVED' AND approvedAt IS NULL", schedule.id))
                assertEquals(0L, d.number("SELECT count(*) FROM Students"))
                assertEquals(0L, d.number("SELECT count(*) FROM Teachers WHERE id=?", other.id))
                assertEquals(1L, d.number("SELECT count(*) FROM DeviceBindings WHERE active=1 AND userId=? AND publicKey=?", teacher.userId, teacherKey.publicKey))
                val message = "HADER-SCHEMA4-SYNTHETIC-KEY-CHECK"
                assertTrue(DeviceIdentity.verify(teacherKey.publicKey, message, DeviceIdentity(teacherAlias).sign(message)))
            } finally {
                v4.close()
            }
        } finally {
            ownerDb.close()
            context.deleteDatabase(name)
            java.security.KeyStore.getInstance("AndroidKeyStore").apply {
                load(null)
                for (alias in listOf(ownerAlias, teacherAlias)) {
                    deleteEntry(alias)
                    deleteEntry(alias + ".encryption")
                }
            }
        }
    }

    @Test fun legacyEnrollmentDecodesScopedTimetableBeforeWriting() {
        val term = AcademicTerm("term", "g", "Term", "ACTIVE", 0)
        val course = Subject("subject", term.id, "allowed", "مادة", true)
        val manager = User("u", "g", "Owner", Rules.OWNER, null, true, 0)
        val allowed = Teacher("allowed", "recipient", "g", "Teacher", true)
        val other = Teacher("other", "another", "outside", "Other", true)
        fun decode(input: org.json.JSONObject): EnrollmentSchedulePlan = EnrollmentSchedulePlan.decode(
            input, "g", Rules.TEACHER, allowed.id,
            term = { term.takeIf { row -> row.id == it } },
            actor = { manager.takeIf { row -> row.id == it } },
            subject = { course.takeIf { row -> row.id == it } },
            teacher = { id -> listOf(allowed, other).singleOrNull { row -> row.id == id } },
        )
        val catalog = org.json.JSONObject("""{
          "schedules":[{"id":"week","termId":"term","weekStart":"2026-12-05","revision":2,"actorId":"u","updatedAt":9}],
          "lectures":[{"id":"event","scheduleId":"week","subjectId":"subject","teacherId":"allowed",
            "date":"2026-12-05","start":480,"end":540,"room":" قاعة ١ ","status":"CANCELLED"}]
        }""")
        val good = decode(catalog).lectures.single()
        assertEquals("event", good.logicalId)
        assertEquals(" قاعة ١ ", good.room)
        assertEquals("CANCELLED", good.status)
        val lectures = catalog.getJSONArray("lectures")
        val row = lectures.getJSONObject(0)
        row.put("teacherId", "other")
        assertTrue(runCatching { decode(catalog) }.exceptionOrNull() is IllegalArgumentException)
        row.put("teacherId", "allowed")
        lectures.put(org.json.JSONObject(row.toString()).put("id", "event2").put("logicalId", "event"))
        assertTrue(runCatching { decode(catalog) }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun legacyEnrollmentStagesV4WithoutApprovingOrReplacingExistingWeeks() =
        withLegacyRoomFile { context, name ->
            val candidate = Schema4ProbeDatabase.openMigratingProbe(context, name, Schema4TestOpenHelperFactory())
            try {
                val sql = candidate.openHelper.writableDatabase
                val db = LegacyScheduleAndroidDatabase(sql)
                val plan = EnrollmentSchedulePlan.decode(org.json.JSONObject("""{
                  "schedules":[{"id":"new-week","termId":"term","weekStart":"2026-12-12","revision":1,"actorId":"u1","updatedAt":8}],
                  "lectures":[{"id":"new-event","scheduleId":"new-week","subjectId":"subject","teacherId":"teacher1",
                    "date":"2026-12-12","start":540,"end":600,"room":" قاعة ١ ","status":"MAKEUP"}]
                }"""), "g", Rules.TEACHER, "teacher1",
                    term = { AcademicTerm(it, "g", "فصل", "ACTIVE", 1) },
                    actor = { User(it, "g", "أول", Rules.TEACHER, null, true, 1) },
                    subject = { Subject(it, "term", "teacher1", "مادة", true) },
                    teacher = { Teacher(it, "u1", "g", "أول", true) },
                )
                assertTrue(runCatching { Schema4EnrollmentStager.stageInTransaction(db, plan) }.exceptionOrNull() is IllegalStateException)
                sql.execSQL("""CREATE TRIGGER fail_synthetic_stage BEFORE INSERT ON LectureAssignments
                    WHEN NEW.lectureId='new-event' BEGIN SELECT RAISE(ABORT,'synthetic staging failure'); END""")
                val failed = runCatching {
                    candidate.runInTransaction(Runnable { Schema4EnrollmentStager.stageInTransaction(db, plan) })
                }
                assertTrue(failed.exceptionOrNull()?.message?.contains("synthetic staging failure") == true)
                assertEquals(0L, db.number("SELECT count(*) FROM WeeklySchedules WHERE id='new-week'"))
                assertEquals(0L, db.number("SELECT count(*) FROM Lectures WHERE id='new-event'"))
                sql.execSQL("DROP TRIGGER fail_synthetic_stage")
                candidate.runInTransaction(Runnable { Schema4EnrollmentStager.stageInTransaction(db, plan) })
                assertEquals(1L, db.number("SELECT count(*) FROM WeeklySchedules WHERE id='new-week' AND status='DRAFT' AND approvedAt IS NULL"))
                assertEquals(1L, db.number("SELECT count(*) FROM Lectures WHERE id='new-event' AND logicalId='new-event' AND status='MAKEUP'"))
                assertEquals(1L, db.number("SELECT count(*) FROM LectureAssignments WHERE lectureId='new-event' AND teacherId='teacher1' AND roomLabelSnapshot=' قاعة ١ '"))
                assertEquals(1L, db.number("SELECT count(*) FROM Rooms WHERE groupId='g' AND labelKey='قاعة ١'"))
                assertTrue(runCatching {
                    candidate.runInTransaction(Runnable { Schema4EnrollmentStager.stageInTransaction(db, plan) })
                }.exceptionOrNull() is IllegalStateException)
                assertEquals(1L, db.number("SELECT count(*) FROM WeeklySchedules WHERE id='w' AND status='APPROVED'"))
            } finally {
                candidate.close()
            }
        }

    private val schema4GuardNames = buildSet {
        add("ImportBatches_immutable_scope")
        for (operation in listOf("INSERT", "UPDATE")) {
            add("StudentSubgroups_guard_$operation")
            add("SubjectMemberships_guard_$operation")
            add("ImportBatches_scope_$operation")
            add("ImportItems_scope_$operation")
            add("LectureAssignments_scope_$operation")
        }
        for (operation in listOf("INSERT", "UPDATE", "DELETE")) {
            add("WeeklySchedules_history_$operation")
            add("Lectures_history_$operation")
            add("LectureAssignments_history_$operation")
        }
    }

    private fun guardNames(db: SupportSQLiteDatabase): Set<String?> =
        readPragma(db, "SELECT name FROM sqlite_master WHERE type='trigger'", listOf(0))
            .map { it.single() }.toSet()

    private fun applicationTables(db: SupportSQLiteDatabase): Set<String> =
        readPragma(db, "SELECT name FROM sqlite_master WHERE type='table' AND name NOT IN ('android_metadata','room_master_table')", listOf(0))
            .map { safeIdentifier(checkNotNull(it.single())) }.toSet()

    private fun safeIdentifier(value: String): String {
        check(value.matches(Regex("[A-Za-z_][A-Za-z0-9_]*")))
        return value
    }

    private fun readPragma(db: SupportSQLiteDatabase, sql: String, columns: List<Int>): List<List<String?>> =
        db.query(sql).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(columns.map { cursor.getString(it) })
            }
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
