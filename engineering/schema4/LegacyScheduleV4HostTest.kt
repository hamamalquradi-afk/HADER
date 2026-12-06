package com.hader.attendance

import java.sql.Connection
import java.sql.DriverManager
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

private class Jdbc(private val connection: Connection) : LegacyScheduleV4.Database {
    override fun inTransaction(): Boolean = !connection.autoCommit
    override fun execute(sql: String, vararg bindings: Any?) {
        connection.prepareStatement(sql).use { statement ->
            bindings.forEachIndexed { i, value -> statement.setObject(i + 1, value) }
            statement.execute()
        }
    }
    override fun number(sql: String, vararg bindings: String): Long =
        connection.prepareStatement(sql).use { statement ->
            bindings.forEachIndexed { i, v -> statement.setString(i + 1, v) }
            statement.executeQuery().use { rows ->
                check(rows.next())
                rows.getLong(1)
            }
        }
    override fun forEach(sql: String, bindings: List<String>, visit: (LegacyScheduleV4.Row) -> Unit) {
        connection.prepareStatement(sql).use { statement ->
            bindings.forEachIndexed { i, v -> statement.setString(i + 1, v) }
            statement.executeQuery().use { rows ->
                while (rows.next()) {
                    visit(object : LegacyScheduleV4.Row {
                        override fun text(index: Int): String = checkNotNull(rows.getString(index + 1))
                    })
                }
            }
        }
    }
}

fun main(args: Array<String>) {
    check(args.size == 1) { "Pass the synthetic v3 fixture created with exported_v3() and seed()." }
    Class.forName("org.sqlite.JDBC")
    fun fixture(block: (Connection, Jdbc) -> Unit) {
        val path = Files.createTempFile("hader-schema4-host-", ".db")
        try {
            Files.copy(Path.of(args.single()), path, StandardCopyOption.REPLACE_EXISTING)
            DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
                val db = Jdbc(connection)
                db.execute("PRAGMA foreign_keys=ON")
                block(connection, db)
            }
        } finally {
            Files.deleteIfExists(path)
        }
    }
    fixture { connection, db ->
        connection.autoCommit = false
        LegacyScheduleV4.applyInTransaction(db)
        check(db.number("SELECT count(*) FROM AttendanceRecords WHERE id='r' AND sessionId='ss' AND status='PRESENT'") == 1L)
        check(db.number("SELECT count(*) FROM LectureAssignments WHERE lectureId='l2' AND teacherId='teacher2' AND subgroupId IS NULL") == 1L)
        check(db.number("SELECT count(*) FROM SubjectTeachers WHERE subjectId='subject' AND teacherId='teacher1' AND validFrom=0") == 1L)
        check(db.number("SELECT count(*) FROM WeeklySchedules WHERE approvedAt IS NOT NULL") == 0L)
        check(db.number("SELECT count(*) FROM Students WHERE universityId='00017'") == 1L)
        check(db.number("SELECT count(*) FROM LectureAssignments WHERE lectureId='l1' AND roomId IS NULL") == 1L)
        connection.commit()
    }
    fixture { connection, db ->
        db.execute("UPDATE Lectures SET room=? WHERE id='l2'", "أ".repeat(101))
        connection.autoCommit = false
        val failure = runCatching { LegacyScheduleV4.applyInTransaction(db) }.exceptionOrNull()
        check(failure is IllegalArgumentException && failure.message?.contains("label") == true)
        connection.rollback()
        check(db.number("SELECT count(*) FROM sqlite_master WHERE name='Rooms'") == 0L)
        check(db.number("SELECT count(*) FROM Lectures WHERE id='l2' AND teacherId='teacher2' AND length(room)=101") == 1L)
        check(db.number("SELECT count(*) FROM AttendanceRecords WHERE id='r' AND sessionId='ss'") == 1L)
    }
    fixture { _, db ->
        check(runCatching { LegacyScheduleV4.applyInTransaction(db) }.exceptionOrNull() is IllegalStateException)
        check(db.number("SELECT count(*) FROM Lectures") == 2L)
    }
    fixture { connection, db ->
        db.execute("UPDATE Lectures SET date='2026-12-13' WHERE id='l2'")
        connection.autoCommit = false
        val failure = runCatching { LegacyScheduleV4.applyInTransaction(db) }.exceptionOrNull()
        check(failure is IllegalStateException && failure.message?.contains("outside") == true)
        connection.rollback()
        check(db.number("SELECT count(*) FROM sqlite_master WHERE name='LectureAssignments'") == 0L)
    }
    check(LegacyScheduleV4.roomKey("  Salle e\u0301 ") == "Salle é")
    check(LegacyScheduleV4.roomKey("قاعة ١") != LegacyScheduleV4.roomKey("قاعة 1"))
    check(LegacyScheduleV4.roomId("ab", "c") != LegacyScheduleV4.roomId("a", "bc"))
    println("5 Kotlin/JDBC host scenarios passed")
}
