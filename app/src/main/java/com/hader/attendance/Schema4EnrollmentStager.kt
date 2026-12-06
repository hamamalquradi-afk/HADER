package com.hader.attendance

/** Draft-only writer for the timetable slice of an already authenticated legacy grant. */
internal object Schema4EnrollmentStager {
    fun stageInTransaction(db: LegacyScheduleV4.Database, plan: EnrollmentSchedulePlan) {
        check(db.inTransaction()) { "Legacy enrollment staging requires the caller's transaction" }
        check(db.number("PRAGMA foreign_keys") == 1L) { "Foreign keys must remain enabled" }
        val group = plan.groupId
        for (s in plan.schedules) {
            check(db.number("SELECT count(*) FROM AcademicTerms WHERE id=? AND groupId=?", s.termId, group) == 1L)
            check(db.number("SELECT count(*) FROM Users WHERE id=? AND groupId=?", s.actorId, group) == 1L)
            check(db.number("""SELECT count(*) FROM WeeklySchedules w JOIN AcademicTerms t ON t.id=w.termId
                WHERE t.groupId=? AND w.weekStart=?""", group, s.weekStart) == 0L) {
                "Legacy enrollment cannot replace an existing week"
            }
            db.execute("""INSERT INTO WeeklySchedules
                (id,termId,weekStart,revision,status,actorId,updatedAt,baseScheduleId,approvedAt)
                VALUES (?,?,?,?,'DRAFT',?,?,NULL,NULL)""", s.id, s.termId, s.weekStart, s.revision, s.actorId, s.updatedAt)
        }
        for (l in plan.lectures) {
            val subjectName = readLabel(db, """SELECT s.name FROM Subjects s JOIN WeeklySchedules w ON w.termId=s.termId
                JOIN AcademicTerms t ON t.id=w.termId WHERE s.id=? AND w.id=? AND t.groupId=?""",
                l.subjectId, l.scheduleId, group)
            val teacherName = readLabel(db, "SELECT name FROM Teachers WHERE id=? AND groupId=?", l.teacherId, group)
            val key = LegacyScheduleV4.roomKey(l.room)
            val roomId = key.takeIf { it.isNotEmpty() }?.let { normalized ->
                val id = LegacyScheduleV4.roomId(group, normalized)
                val existing = db.number("SELECT count(*) FROM Rooms WHERE groupId=? AND labelKey=?", group, normalized)
                if (existing == 0L) {
                    db.execute("""INSERT INTO Rooms (id,groupId,label,labelKey,active,createdAt)
                        VALUES (?,?,?,?,1,0)""", id, group, normalized, normalized)
                }
                readLabel(db, "SELECT id FROM Rooms WHERE groupId=? AND labelKey=?", group, normalized)
            }
            db.execute("""INSERT INTO Lectures
                (id,scheduleId,subjectId,date,startMinute,endMinute,status,logicalId,eventType,title,subjectLabelSnapshot)
                VALUES (?,?,?,?,?,?,?,?,'LECTURE',NULL,?)""", l.id, l.scheduleId, l.subjectId, l.date,
                l.startMinute, l.endMinute, l.status, l.logicalId, subjectName)
            db.execute("""INSERT INTO LectureAssignments
                (id,lectureId,teacherId,roomId,subgroupId,teacherLabelSnapshot,roomLabelSnapshot,subgroupLabelSnapshot)
                VALUES (?,?,?,?,NULL,?,?,NULL)""", "legacy-assignment-" + l.id, l.id, l.teacherId, roomId, teacherName,
                l.room.takeIf { roomId != null })
        }
    }

    private fun readLabel(db: LegacyScheduleV4.Database, sql: String, vararg bindings: String): String {
        var value: String? = null
        db.forEach(sql, bindings.toList()) {
            check(value == null) { "Legacy enrollment reference is ambiguous" }
            value = it.text(0)
        }
        return checkNotNull(value) { "Legacy enrollment reference is outside the installed catalog" }
    }
}
