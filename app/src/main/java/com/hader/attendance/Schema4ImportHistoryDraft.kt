package com.hader.attendance

/** Import history schema for the unregistered Schema 4 migration draft. */
internal object Schema4ImportHistoryDraft {
    fun installInTransaction(db: LegacyScheduleV4.Database) {
        check(db.inTransaction() && db.number("PRAGMA foreign_keys") == 1L) {
            "Import history installation requires an outer transaction with foreign keys"
        }
        db.execute(
            """CREATE TABLE ImportBatches (
                id TEXT NOT NULL PRIMARY KEY, groupId TEXT NOT NULL, actorId TEXT NOT NULL,
                kind TEXT NOT NULL, format TEXT NOT NULL, sourceSha256 TEXT NOT NULL,
                profileVersion TEXT NOT NULL, targetKey TEXT NOT NULL, termId TEXT, scheduleId TEXT,
                planSha256 TEXT, totalCount INTEGER NOT NULL, selectedCount INTEGER NOT NULL,
                savedCount INTEGER NOT NULL, rejectedCount INTEGER NOT NULL, status TEXT NOT NULL,
                createdAt INTEGER NOT NULL, confirmedAt INTEGER,
                FOREIGN KEY(groupId) REFERENCES StudyGroups(id), FOREIGN KEY(actorId) REFERENCES Users(id),
                FOREIGN KEY(termId) REFERENCES AcademicTerms(id), FOREIGN KEY(scheduleId) REFERENCES WeeklySchedules(id)
            )""".trimIndent(),
        )
        db.execute("CREATE INDEX index_ImportBatches_groupId_createdAt ON ImportBatches(groupId,createdAt)")
        db.execute("CREATE INDEX index_ImportBatches_actorId ON ImportBatches(actorId)")
        db.execute("CREATE INDEX index_ImportBatches_termId ON ImportBatches(termId)")
        db.execute("CREATE INDEX index_ImportBatches_scheduleId ON ImportBatches(scheduleId)")
        db.execute(
            "CREATE UNIQUE INDEX index_ImportBatches_groupId_kind_targetKey_planSha256 " +
                "ON ImportBatches(groupId,kind,targetKey,planSha256)",
        )
        db.execute(
            """CREATE TABLE ImportItems (
                id TEXT NOT NULL PRIMARY KEY, batchId TEXT NOT NULL, sourcePage INTEGER, sourceRow INTEGER,
                sourceCell TEXT, resolution TEXT NOT NULL, reasonCode TEXT, candidateName TEXT, candidateNumber TEXT,
                studentId TEXT, teacherId TEXT, subjectId TEXT, lectureId TEXT, subgroupId TEXT, termId TEXT, userId TEXT,
                FOREIGN KEY(batchId) REFERENCES ImportBatches(id),
                FOREIGN KEY(studentId) REFERENCES Students(id), FOREIGN KEY(teacherId) REFERENCES Teachers(id),
                FOREIGN KEY(subjectId) REFERENCES Subjects(id), FOREIGN KEY(lectureId) REFERENCES Lectures(id),
                FOREIGN KEY(subgroupId) REFERENCES Subgroups(id), FOREIGN KEY(termId) REFERENCES AcademicTerms(id),
                FOREIGN KEY(userId) REFERENCES Users(id)
            )""".trimIndent(),
        )
        for (column in listOf("batchId", "studentId", "teacherId", "subjectId", "lectureId", "subgroupId", "termId", "userId")) {
            db.execute("CREATE INDEX index_ImportItems_$column ON ImportItems($column)")
        }
        installGuards(db)
    }

    fun installGuards(db: LegacyScheduleV4.Database) {
        check(db.inTransaction()) { "Import guards require an outer transaction" }
        for (operation in listOf("INSERT", "UPDATE")) {
            db.execute(
                """CREATE TRIGGER ImportBatches_scope_$operation BEFORE $operation ON ImportBatches BEGIN
                    SELECT CASE WHEN NEW.totalCount < 0 OR NEW.selectedCount NOT BETWEEN 0 AND NEW.totalCount OR
                        NEW.savedCount NOT BETWEEN 0 AND NEW.selectedCount OR NEW.rejectedCount NOT BETWEEN 0 AND NEW.totalCount OR
                        length(NEW.sourceSha256) <> 64 OR NEW.sourceSha256 GLOB '*[^0-9a-f]*' OR
                        (NEW.planSha256 IS NOT NULL AND (length(NEW.planSha256) <> 64 OR NEW.planSha256 GLOB '*[^0-9a-f]*')) OR
                        (NEW.status='CONFIRMED' AND (NEW.planSha256 IS NULL OR NEW.confirmedAt IS NULL))
                        THEN RAISE(ABORT,'invalid import batch metadata') END;
                    SELECT CASE WHEN NOT EXISTS (
                        SELECT 1 FROM Users u WHERE u.id=NEW.actorId AND u.groupId=NEW.groupId
                    ) OR (NEW.termId IS NOT NULL AND NOT EXISTS (
                        SELECT 1 FROM AcademicTerms t WHERE t.id=NEW.termId AND t.groupId=NEW.groupId
                    )) OR (NEW.scheduleId IS NOT NULL AND NOT EXISTS (
                        SELECT 1 FROM WeeklySchedules w JOIN AcademicTerms t ON t.id=w.termId
                        WHERE w.id=NEW.scheduleId AND t.groupId=NEW.groupId AND (NEW.termId IS NULL OR NEW.termId=t.id)
                    )) THEN RAISE(ABORT,'import batch scope does not match') END;
                END""".trimIndent(),
            )
            db.execute(
                """CREATE TRIGGER ImportItems_scope_$operation BEFORE $operation ON ImportItems BEGIN
                    SELECT CASE WHEN (NEW.studentId IS NOT NULL)+(NEW.teacherId IS NOT NULL)+(NEW.subjectId IS NOT NULL)+
                        (NEW.lectureId IS NOT NULL)+(NEW.subgroupId IS NOT NULL)+(NEW.termId IS NOT NULL)+(NEW.userId IS NOT NULL)>1 OR
                        coalesce(length(NEW.sourceCell),0)>128 OR coalesce(length(NEW.reasonCode),0)>64 OR
                        coalesce(length(NEW.candidateName),0)>200 OR coalesce(length(NEW.candidateNumber),0)>80
                        THEN RAISE(ABORT,'invalid import item metadata') END;
                    SELECT CASE WHEN NOT EXISTS (
                        SELECT 1 FROM ImportBatches b WHERE b.id=NEW.batchId
                        AND b.groupId=COALESCE(
                            (SELECT s.groupId FROM Students s WHERE s.id=NEW.studentId),
                            (SELECT x.groupId FROM Teachers x WHERE x.id=NEW.teacherId),
                            (SELECT t.groupId FROM Subjects s JOIN AcademicTerms t ON t.id=s.termId WHERE s.id=NEW.subjectId),
                            (SELECT t.groupId FROM Lectures l JOIN WeeklySchedules w ON w.id=l.scheduleId
                             JOIN AcademicTerms t ON t.id=w.termId WHERE l.id=NEW.lectureId),
                            (SELECT t.groupId FROM Subgroups s JOIN AcademicTerms t ON t.id=s.termId WHERE s.id=NEW.subgroupId),
                            (SELECT t.groupId FROM AcademicTerms t WHERE t.id=NEW.termId),
                            (SELECT u.groupId FROM Users u WHERE u.id=NEW.userId),
                            b.groupId
                        )
                        AND (b.termId IS NULL OR b.termId=COALESCE(
                            (SELECT termId FROM Subjects WHERE id=NEW.subjectId),
                            (SELECT w.termId FROM Lectures l JOIN WeeklySchedules w ON w.id=l.scheduleId WHERE l.id=NEW.lectureId),
                            (SELECT termId FROM Subgroups WHERE id=NEW.subgroupId),
                            NEW.termId,
                            b.termId
                        ))
                        AND (b.scheduleId IS NULL OR NEW.lectureId IS NULL OR EXISTS (
                            SELECT 1 FROM Lectures l WHERE l.id=NEW.lectureId AND l.scheduleId=b.scheduleId
                        ))
                    ) THEN RAISE(ABORT,'import item scope does not match') END;
                END""".trimIndent(),
            )
        }
        // A validated batch's identity cannot change and invalidate previously scoped items.
        db.execute(
            """CREATE TRIGGER ImportBatches_immutable_scope BEFORE UPDATE OF groupId,termId,scheduleId,actorId ON ImportBatches
                WHEN OLD.groupId IS NOT NEW.groupId OR OLD.termId IS NOT NEW.termId OR
                     OLD.scheduleId IS NOT NEW.scheduleId OR OLD.actorId IS NOT NEW.actorId
                BEGIN SELECT RAISE(ABORT,'import batch scope is immutable'); END""".trimIndent(),
        )
    }
}
