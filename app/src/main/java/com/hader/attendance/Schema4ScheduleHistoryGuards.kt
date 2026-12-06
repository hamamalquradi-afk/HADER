package com.hader.attendance

/** Protects approved and superseded schedules even if a future DAO uses a raw UPDATE. */
internal object Schema4ScheduleHistoryGuards {
    fun install(db: LegacyScheduleV4.Database) {
        check(db.inTransaction()) { "Schedule history guards require an outer transaction" }
        fun guard(table: String, operation: String, condition: String) {
            db.execute(
                """CREATE TRIGGER ${table}_history_$operation BEFORE $operation ON $table
                   WHEN $condition
                   BEGIN SELECT RAISE(ABORT,'protected schedule history'); END""".trimIndent(),
            )
        }
        guard("WeeklySchedules", "INSERT", """NEW.status IS NOT 'DRAFT'
            OR NEW.approvedAt IS NOT NULL
            OR EXISTS (SELECT 1 FROM WeeklySchedules w WHERE w.status<>'DRAFT'
                AND (w.id=NEW.id OR (w.termId=NEW.termId AND w.weekStart=NEW.weekStart AND w.revision=NEW.revision)))""")
        guard("WeeklySchedules", "DELETE", "OLD.status IS NOT 'DRAFT'")
        guard("WeeklySchedules", "UPDATE", """NEW.id IS NOT OLD.id OR NEW.termId IS NOT OLD.termId
            OR NEW.weekStart IS NOT OLD.weekStart OR NEW.revision IS NOT OLD.revision
            OR NOT (
                (OLD.status='DRAFT' AND (
                    (NEW.status='DRAFT' AND NEW.approvedAt IS NULL)
                    OR (NEW.status='APPROVED' AND NEW.approvedAt IS NOT NULL
                       AND NEW.baseScheduleId IS OLD.baseScheduleId)
                ))
                OR (OLD.status='APPROVED' AND NEW.status='SUPERSEDED'
                    AND NEW.baseScheduleId IS OLD.baseScheduleId AND NEW.approvedAt IS OLD.approvedAt
                    AND NEW.actorId IS OLD.actorId AND NEW.updatedAt IS OLD.updatedAt)
            )""")
        fun children(table: String, parent: String, scope: (String) -> String) {
            val immutableId = "NEW.id IS NOT OLD.id OR NEW.$parent IS NOT OLD.$parent"
            val collision = "EXISTS (SELECT 1 FROM $table existing WHERE existing.id=NEW.id AND NOT ${scope("existing")})"
            guard(table, "INSERT", "NOT ${scope("NEW")} OR $collision")
            guard(table, "UPDATE", "$immutableId OR NOT ${scope("OLD")}")
            guard(table, "DELETE", "NOT ${scope("OLD")}")
        }
        children("Lectures", "scheduleId") { row ->
            "EXISTS (SELECT 1 FROM WeeklySchedules w WHERE w.id=$row.scheduleId AND w.status='DRAFT')"
        }
        children("LectureAssignments", "lectureId") { row ->
            """EXISTS (SELECT 1 FROM Lectures l JOIN WeeklySchedules w ON w.id=l.scheduleId
                WHERE l.id=$row.lectureId AND w.status='DRAFT')"""
        }
    }
}
