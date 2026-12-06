package com.hader.attendance

import java.security.MessageDigest
import java.text.Normalizer
import java.time.DayOfWeek
import java.time.LocalDate

/** Schema 3 -> 4 scheduling slice. Intentionally not registered with Room yet. */
internal object LegacyScheduleV4 {
    /** Implemented by the SQLite / Room adapter. The caller owns the write transaction. */
    interface Database {
        fun inTransaction(): Boolean
        fun execute(sql: String, vararg bindings: Any?)
        fun number(sql: String, vararg bindings: String): Long
        fun forEach(sql: String, bindings: List<String> = emptyList(), visit: (Row) -> Unit)
    }

    interface Row {
        fun text(index: Int): String
    }

    private val copyOrder = listOf("Subjects", "Delegations", "Lectures", "AttendanceSessions", "AttendanceRecords")
    private val unchanged = listOf("Delegations", "AttendanceSessions", "AttendanceRecords")

    private data class Lecture(
        val id: String,
        val teacher: String,
        val group: String,
        val room: String,
        val teacherLabel: String,
    )

    fun roomKey(label: String): String {
        val result = Normalizer.normalize(label.trim { it.isWhitespace() || it == '\u0085' }, Normalizer.Form.NFC)
        require(result.codePointCount(0, result.length) <= 100) { "Legacy room label exceeds the migration limit" }
        return result
    }

    fun roomId(group: String, key: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        for (part in listOf(group, key)) {
            val bytes = part.toByteArray(Charsets.UTF_8)
            digest.update((bytes.size ushr 24).toByte())
            digest.update((bytes.size ushr 16).toByte())
            digest.update((bytes.size ushr 8).toByte())
            digest.update(bytes.size.toByte())
            digest.update(bytes)
        }
        val hex = "0123456789abcdef"
        return buildString {
            append("legacy-room-")
            for (byte in digest.digest()) {
                append(hex[(byte.toInt() ushr 4) and 15])
                append(hex[byte.toInt() and 15])
            }
        }
    }

    fun applyInTransaction(db: Database) {
        check(db.inTransaction()) { "Legacy scheduling migration requires an outer write transaction" }
        check(db.number("PRAGMA foreign_keys") == 1L) { "Foreign keys must remain enabled" }
        check(db.number("PRAGMA user_version") == 3L) { "Expected a Schema 3 database" }
        checkForeignKeys(db)
        for (sql in preflightQueries) {
            check(db.number(sql) == 0L) { "Legacy scheduling preflight failed" }
        }
        db.forEach("SELECT weekStart FROM WeeklySchedules") {
            check(legacyDate(it.text(0)).dayOfWeek == DayOfWeek.SATURDAY) { "Invalid legacy schedule week" }
        }
        db.forEach("SELECT w.weekStart,l.date FROM Lectures l JOIN WeeklySchedules w ON w.id=l.scheduleId") {
            val start = legacyDate(it.text(0))
            val event = legacyDate(it.text(1))
            check(!event.isBefore(start) && event.isBefore(start.plusDays(7))) { "Legacy lecture is outside its week" }
        }
        for (table in copyOrder) db.execute("CREATE TEMP TABLE old_$table AS SELECT * FROM main.$table")
        for (table in copyOrder.asReversed()) db.execute("DROP TABLE main.$table")
        for (statement in ddl) db.execute(statement)
        db.execute("ALTER TABLE StudyGroups ADD COLUMN program TEXT")
        db.execute("ALTER TABLE StudyGroups ADD COLUMN level TEXT")
        db.execute("ALTER TABLE WeeklySchedules ADD COLUMN approvedAt INTEGER")
        db.execute("CREATE INDEX index_WeeklySchedules_baseScheduleId ON WeeklySchedules(baseScheduleId)")
        db.execute(
            "INSERT INTO Subjects(id,termId,name,active,membershipMode) " +
                "SELECT id,termId,name,active,'UNVERIFIED' FROM temp.old_Subjects",
        )
        db.execute(
            "INSERT INTO SubjectTeachers(subjectId,teacherId,validFrom,validUntil,origin) " +
                "SELECT id,teacherId,0,NULL,'LEGACY_UNKNOWN' FROM temp.old_Subjects",
        )
        db.execute(
            "INSERT INTO Lectures(id,scheduleId,subjectId,date,startMinute,endMinute,status,logicalId,eventType,title,subjectLabelSnapshot) " +
                "SELECT l.id,l.scheduleId,l.subjectId,l.date,l.startMinute,l.endMinute,l.status,l.logicalId,'LECTURE',NULL,s.name " +
                "FROM temp.old_Lectures l JOIN temp.old_Subjects s ON s.id=l.subjectId",
        )
        for (table in unchanged) {
            db.execute("INSERT INTO main.$table SELECT * FROM temp.old_$table")
        }

        // Stream immutable staging rows. Writes are to separate target tables.
        db.forEach(
            "SELECT l.id,l.teacherId,term.groupId,l.room,t.name " +
                "FROM temp.old_Lectures l JOIN Teachers t ON t.id=l.teacherId " +
                "JOIN WeeklySchedules w ON w.id=l.scheduleId JOIN AcademicTerms term ON term.id=w.termId ORDER BY l.id",
        ) {
            val lecture = Lecture(it.text(0), it.text(1), it.text(2), it.text(3), it.text(4))
            val key = roomKey(lecture.room)
            val room = if (key.isEmpty()) null else roomId(lecture.group, key)
            if (room != null) {
                if (db.number("SELECT count(*) FROM Rooms WHERE id=?", room) == 0L) {
                    // Unknown creation time, rather than a fabricated historical date.
                    db.execute("INSERT INTO Rooms VALUES (?,?,?,?,1,0)", room, lecture.group, key, key)
                }
                check(db.number("SELECT count(*) FROM Rooms WHERE id=? AND groupId=? AND labelKey=?", room, lecture.group, key) == 1L) {
                    "Legacy room identity does not match its scoped label"
                }
            }
            db.execute(
                "INSERT INTO LectureAssignments VALUES (?,?,?,?,?,?,?,NULL)",
                "legacy-assignment-" + lecture.id, lecture.id, lecture.teacher, room, null,
                lecture.teacherLabel, if (room == null) null else lecture.room,
            )
        }
        for (table in unchanged) compare(db, "SELECT * FROM main.$table", "SELECT * FROM temp.old_$table")
        val subjectColumns = "id,termId,name,active"
        val lectureColumns = "id,scheduleId,subjectId,date,startMinute,endMinute,status,logicalId"
        compare(db, "SELECT $subjectColumns FROM Subjects", "SELECT $subjectColumns FROM temp.old_Subjects")
        compare(db, "SELECT $lectureColumns FROM Lectures", "SELECT $lectureColumns FROM temp.old_Lectures")
        compare(db, "SELECT subjectId,teacherId FROM SubjectTeachers", "SELECT id,teacherId FROM temp.old_Subjects")
        compare(db, "SELECT lectureId,teacherId FROM LectureAssignments", "SELECT id,teacherId FROM temp.old_Lectures")
        Schema4MembershipDraft.installInTransaction(db)
        Schema4ImportHistoryDraft.installInTransaction(db)
        Schema4ScheduleAssignmentGuards.install(db)
        Schema4ScheduleHistoryGuards.install(db)
        checkForeignKeys(db)
        for (table in copyOrder) db.execute("DROP TABLE temp.old_$table")
    }

    private fun legacyDate(value: String): LocalDate =
        try {
            LocalDate.parse(value).also {
                check(value.length == 10 && it.toString() == value) { "Invalid legacy date" }
            }
        } catch (_: java.time.DateTimeException) {
            throw IllegalStateException("Invalid legacy date")
        }

    private fun checkForeignKeys(db: Database) {
        db.forEach("PRAGMA foreign_key_check") { throw IllegalStateException("Database foreign-key check failed") }
    }

    private fun compare(db: Database, actual: String, legacy: String) {
        check(db.number("SELECT count(*) FROM ($actual)") == db.number("SELECT count(*) FROM ($legacy)") &&
            db.number("SELECT count(*) FROM ($actual EXCEPT $legacy)") == 0L &&
            db.number("SELECT count(*) FROM ($legacy EXCEPT $actual)") == 0L) { "Legacy projection differs" }
    }

    private val preflightQueries = listOf(
        "SELECT count(*) FROM (SELECT scheduleId,logicalId FROM Lectures GROUP BY scheduleId,logicalId HAVING count(*) > 1)",
        "SELECT count(*) FROM Lectures WHERE trim(logicalId)='' OR startMinute < 0 OR endMinute > 1440 OR startMinute >= endMinute",
        "SELECT count(*) FROM Subjects s JOIN AcademicTerms a ON a.id=s.termId JOIN Teachers t ON t.id=s.teacherId WHERE t.groupId<>a.groupId",
        "SELECT count(*) FROM Lectures l JOIN WeeklySchedules w ON w.id=l.scheduleId JOIN AcademicTerms a ON a.id=w.termId " +
            "JOIN Subjects s ON s.id=l.subjectId JOIN Teachers t ON t.id=l.teacherId WHERE s.termId<>w.termId OR t.groupId<>a.groupId",
        "SELECT count(*) FROM Delegations d JOIN Users u ON u.id=d.userId JOIN Subjects s ON s.id=d.subjectId " +
            "JOIN AcademicTerms a ON a.id=s.termId WHERE a.groupId<>u.groupId",
        "SELECT count(*) FROM AttendanceRecords r JOIN Students s ON s.id=r.studentId JOIN AttendanceSessions a ON a.id=r.sessionId " +
            "JOIN Lectures l ON l.id=a.lectureId JOIN WeeklySchedules w ON w.id=l.scheduleId JOIN AcademicTerms t ON t.id=w.termId " +
            "WHERE t.groupId<>s.groupId",
    )

    private val ddl = listOf(
        "CREATE TABLE Subjects ( id TEXT NOT NULL PRIMARY KEY, termId TEXT NOT NULL, name TEXT NOT NULL, active INTEGER NOT NULL, membershipMode TEXT NOT NULL, FOREIGN KEY(termId) REFERENCES AcademicTerms(id))",
        "CREATE INDEX index_Subjects_termId ON Subjects(termId)",
        "CREATE UNIQUE INDEX index_Subjects_termId_name ON Subjects(termId, name)",
        "CREATE TABLE Lectures ( id TEXT NOT NULL PRIMARY KEY, scheduleId TEXT NOT NULL, subjectId TEXT, date TEXT NOT NULL, startMinute INTEGER NOT NULL, endMinute INTEGER NOT NULL, status TEXT NOT NULL, logicalId TEXT NOT NULL, eventType TEXT NOT NULL, title TEXT, subjectLabelSnapshot TEXT, FOREIGN KEY(scheduleId) REFERENCES WeeklySchedules(id), FOREIGN KEY(subjectId) REFERENCES Subjects(id))",
        "CREATE INDEX index_Lectures_scheduleId_date_startMinute ON Lectures(scheduleId, date, startMinute)",
        "CREATE INDEX index_Lectures_subjectId ON Lectures(subjectId)",
        "CREATE UNIQUE INDEX index_Lectures_scheduleId_logicalId ON Lectures(scheduleId, logicalId)",
        "CREATE TABLE SubjectTeachers ( subjectId TEXT NOT NULL, teacherId TEXT NOT NULL, validFrom INTEGER NOT NULL, validUntil INTEGER, origin TEXT NOT NULL, PRIMARY KEY(subjectId, teacherId, validFrom), FOREIGN KEY(subjectId) REFERENCES Subjects(id), FOREIGN KEY(teacherId) REFERENCES Teachers(id))",
        "CREATE INDEX index_SubjectTeachers_teacherId_validUntil ON SubjectTeachers(teacherId, validUntil)",
        "CREATE INDEX index_SubjectTeachers_subjectId_validUntil ON SubjectTeachers(subjectId, validUntil)",
        "CREATE TABLE Rooms ( id TEXT NOT NULL PRIMARY KEY, groupId TEXT NOT NULL, label TEXT NOT NULL, labelKey TEXT NOT NULL, active INTEGER NOT NULL, createdAt INTEGER NOT NULL, FOREIGN KEY(groupId) REFERENCES StudyGroups(id))",
        "CREATE INDEX index_Rooms_groupId ON Rooms(groupId)",
        "CREATE UNIQUE INDEX index_Rooms_groupId_labelKey ON Rooms(groupId, labelKey)",
        "CREATE TABLE Subgroups ( id TEXT NOT NULL PRIMARY KEY, termId TEXT NOT NULL, label TEXT NOT NULL, labelKey TEXT NOT NULL, active INTEGER NOT NULL, createdAt INTEGER NOT NULL, FOREIGN KEY(termId) REFERENCES AcademicTerms(id))",
        "CREATE INDEX index_Subgroups_termId ON Subgroups(termId)",
        "CREATE UNIQUE INDEX index_Subgroups_termId_labelKey ON Subgroups(termId, labelKey)",
        "CREATE TABLE LectureAssignments ( id TEXT NOT NULL PRIMARY KEY, lectureId TEXT NOT NULL, teacherId TEXT, roomId TEXT, subgroupId TEXT, teacherLabelSnapshot TEXT, roomLabelSnapshot TEXT, subgroupLabelSnapshot TEXT, FOREIGN KEY(lectureId) REFERENCES Lectures(id), FOREIGN KEY(teacherId) REFERENCES Teachers(id), FOREIGN KEY(roomId) REFERENCES Rooms(id), FOREIGN KEY(subgroupId) REFERENCES Subgroups(id))",
        "CREATE INDEX index_LectureAssignments_lectureId ON LectureAssignments(lectureId)",
        "CREATE INDEX index_LectureAssignments_teacherId ON LectureAssignments(teacherId)",
        "CREATE INDEX index_LectureAssignments_roomId ON LectureAssignments(roomId)",
        "CREATE INDEX index_LectureAssignments_subgroupId ON LectureAssignments(subgroupId)",
        "CREATE TABLE IF NOT EXISTS `Delegations` (`id` TEXT NOT NULL, `userId` TEXT NOT NULL, `permissionId` TEXT NOT NULL, `subjectId` TEXT, `active` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`userId`) REFERENCES `Users`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION , FOREIGN KEY(`permissionId`) REFERENCES `Permissions`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION , FOREIGN KEY(`subjectId`) REFERENCES `Subjects`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION )",
        "CREATE INDEX IF NOT EXISTS `index_Delegations_userId` ON `Delegations` (`userId`)",
        "CREATE INDEX IF NOT EXISTS `index_Delegations_permissionId` ON `Delegations` (`permissionId`)",
        "CREATE INDEX IF NOT EXISTS `index_Delegations_subjectId` ON `Delegations` (`subjectId`)",
        "CREATE TABLE IF NOT EXISTS `AttendanceSessions` (`id` TEXT NOT NULL, `lectureId` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `status` TEXT NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`lectureId`) REFERENCES `Lectures`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION )",
        "CREATE INDEX IF NOT EXISTS `index_AttendanceSessions_lectureId` ON `AttendanceSessions` (`lectureId`)",
        "CREATE TABLE IF NOT EXISTS `AttendanceRecords` (`id` TEXT NOT NULL, `sessionId` TEXT NOT NULL, `studentId` TEXT NOT NULL, `status` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`sessionId`) REFERENCES `AttendanceSessions`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION , FOREIGN KEY(`studentId`) REFERENCES `Students`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION )",
        "CREATE INDEX IF NOT EXISTS `index_AttendanceRecords_studentId` ON `AttendanceRecords` (`studentId`)",
        "CREATE UNIQUE INDEX IF NOT EXISTS `index_AttendanceRecords_sessionId_studentId` ON `AttendanceRecords` (`sessionId`, `studentId`)",
    )
}
