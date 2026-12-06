package com.hader.attendance

/** Membership tables and write guards for the unregistered Schema 4 draft. */
internal object Schema4MembershipDraft {
    fun installInTransaction(db: LegacyScheduleV4.Database) {
        check(db.inTransaction() && db.number("PRAGMA foreign_keys") == 1L) {
            "Membership schema installation requires an outer transaction with foreign keys"
        }
        createMembership(db, "StudentSubgroups", "subgroupId", "Subgroups", false)
        createMembership(db, "SubjectMemberships", "subjectId", "Subjects", true)
        installGuards(db)
    }

    fun installGuards(db: LegacyScheduleV4.Database) {
        check(db.inTransaction()) { "Membership guards require an outer transaction" }
        createGuards(db, "StudentSubgroups", "subgroupId", "Subgroups", false)
        createGuards(db, "SubjectMemberships", "subjectId", "Subjects", true)
    }

    // All table and column names are fixed schema constants supplied above.
    private fun createMembership(
        db: LegacyScheduleV4.Database,
        table: String,
        target: String,
        targetTable: String,
        hasEnrollmentType: Boolean,
    ) {
        val enrollmentColumn = if (hasEnrollmentType) ", enrollmentType TEXT NOT NULL" else ""
        db.execute(
            "CREATE TABLE $table (studentId TEXT NOT NULL, $target TEXT NOT NULL, " +
                "validFrom INTEGER NOT NULL, validUntil INTEGER$enrollmentColumn, " +
                "PRIMARY KEY(studentId,$target,validFrom), " +
                "FOREIGN KEY(studentId) REFERENCES Students(id), FOREIGN KEY($target) REFERENCES $targetTable(id))",
        )
        db.execute("CREATE INDEX index_${table}_${target}_validUntil ON $table($target,validUntil)")
        db.execute("CREATE INDEX index_${table}_studentId_validUntil ON $table(studentId,validUntil)")
    }

    private fun createGuards(
        db: LegacyScheduleV4.Database,
        table: String,
        target: String,
        targetTable: String,
        hasEnrollmentType: Boolean,
    ) {
        for ((event, exclusion) in listOf("INSERT" to "", "UPDATE" to " AND m.rowid <> OLD.rowid")) {
            val enrollmentCheck = if (hasEnrollmentType) " OR NEW.enrollmentType NOT IN ('REGULAR','CARRYOVER')" else ""
            db.execute(
                "CREATE TRIGGER ${table}_guard_$event BEFORE $event ON $table BEGIN " +
                    "SELECT CASE WHEN NEW.validFrom < 0 OR " +
                    "(NEW.validUntil IS NOT NULL AND NEW.validUntil <= NEW.validFrom)$enrollmentCheck " +
                    "THEN RAISE(ABORT,'invalid membership period or type') END; " +
                    "SELECT CASE WHEN NOT EXISTS (" +
                    "SELECT 1 FROM Students s JOIN $targetTable v ON v.id=NEW.$target " +
                    "JOIN AcademicTerms t ON t.id=v.termId WHERE s.id=NEW.studentId AND s.groupId=t.groupId" +
                    ") THEN RAISE(ABORT,'membership group does not match') END; " +
                    "SELECT CASE WHEN EXISTS (" +
                    "SELECT 1 FROM $table m WHERE m.studentId=NEW.studentId AND m.$target=NEW.$target$exclusion " +
                    "AND (NEW.validUntil IS NULL OR m.validFrom < NEW.validUntil) " +
                    "AND (m.validUntil IS NULL OR NEW.validFrom < m.validUntil)" +
                    ") THEN RAISE(ABORT,'overlapping membership periods') END; END",
            )
        }
    }
}
