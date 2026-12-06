package com.hader.attendance

/** Ensures each draft scheduling assignment has one scoped resource tuple. */
internal object Schema4ScheduleAssignmentGuards {
    fun install(db: LegacyScheduleV4.Database) {
        check(db.inTransaction()) { "Assignment guards require an outer transaction" }
        for ((operation, exclusion) in listOf("INSERT" to "", "UPDATE" to "AND a.id <> OLD.id")) {
            db.execute(
                """CREATE TRIGGER LectureAssignments_scope_$operation BEFORE $operation ON LectureAssignments BEGIN
                    SELECT CASE WHEN NOT EXISTS (
                        SELECT 1 FROM Lectures l JOIN WeeklySchedules w ON w.id=l.scheduleId
                        JOIN AcademicTerms t ON t.id=w.termId
                        WHERE l.id=NEW.lectureId
                        AND (NEW.teacherId IS NULL OR EXISTS (
                            SELECT 1 FROM Teachers p WHERE p.id=NEW.teacherId AND p.groupId=t.groupId
                        ))
                        AND (NEW.roomId IS NULL OR EXISTS (
                            SELECT 1 FROM Rooms r WHERE r.id=NEW.roomId AND r.groupId=t.groupId
                        ))
                        AND (NEW.subgroupId IS NULL OR EXISTS (
                            SELECT 1 FROM Subgroups s WHERE s.id=NEW.subgroupId AND s.termId=t.id
                        ))
                    ) THEN RAISE(ABORT,'assignment resource is outside the schedule scope') END;
                    SELECT CASE WHEN EXISTS (
                        SELECT 1 FROM LectureAssignments a WHERE a.lectureId=NEW.lectureId
                        AND a.teacherId IS NEW.teacherId AND a.roomId IS NEW.roomId
                        AND a.subgroupId IS NEW.subgroupId $exclusion
                    ) THEN RAISE(ABORT,'duplicate assignment resources') END;
                END""".trimIndent(),
            )
        }
    }
}
