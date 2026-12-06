package com.hader.attendance

import androidx.room.Insert
import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import java.time.LocalDate
import java.util.UUID

/** Schedule approval for the isolated V4 probe; not wired to app entry points. */
internal enum class ScheduleApprovalIssue {
    NOT_AN_ACTIVE_DRAFT,
    STALE_BASE,
    NO_ACTIVE_EVENTS,
    ASSIGNMENT_REQUIRED,
    MIXED_AUDIENCE,
    INACTIVE_RESOURCE,
    RESOURCE_CONFLICT,
    STUDENT_CONFLICT,
}

@Dao
internal abstract class Schema4ApprovalCheckDao {
    @Query(
        "SELECT count(*) FROM WeeklySchedules w JOIN AcademicTerms t ON t.id=w.termId " +
            "WHERE w.id=:schedule AND w.status='DRAFT' AND t.groupId=:group AND t.status='ACTIVE'",
    )
    protected abstract fun activeDraft(group: String, schedule: String): Int

    @Query(
        """SELECT CASE
          WHEN w.baseScheduleId IS NULL THEN COUNT(b.id)=0
          ELSE COUNT(b.id)=1 AND MAX(b.id)=w.baseScheduleId
          END FROM WeeklySchedules w JOIN AcademicTerms t ON t.id=w.termId
          LEFT JOIN WeeklySchedules b ON b.weekStart=w.weekStart AND b.status='APPROVED'
           AND EXISTS (SELECT 1 FROM AcademicTerms bt WHERE bt.id=b.termId AND bt.groupId=t.groupId)
          WHERE w.id=:schedule GROUP BY w.id""",
    )
    protected abstract fun currentBase(schedule: String): Boolean

    @Query("SELECT count(*) FROM Lectures WHERE scheduleId=:schedule AND status<>'CANCELLED'")
    protected abstract fun activeEvents(schedule: String): Int

    @Query(
        """SELECT count(*) FROM Lectures l WHERE l.scheduleId=:schedule AND l.status<>'CANCELLED'
          AND (NOT EXISTS (SELECT 1 FROM LectureAssignments a WHERE a.lectureId=l.id)
            OR (l.eventType='LECTURE' AND EXISTS (
                SELECT 1 FROM LectureAssignments a WHERE a.lectureId=l.id AND (a.teacherId IS NULL OR a.roomId IS NULL))))""",
    )
    protected abstract fun missingAssignment(schedule: String): Int

    @Query(
        """SELECT count(*) FROM Lectures l WHERE l.scheduleId=:schedule AND l.status<>'CANCELLED'
          AND EXISTS (SELECT 1 FROM LectureAssignments a WHERE a.lectureId=l.id AND a.subgroupId IS NULL)
          AND EXISTS (SELECT 1 FROM LectureAssignments a WHERE a.lectureId=l.id AND a.subgroupId IS NOT NULL)""",
    )
    protected abstract fun mixedAudience(schedule: String): Int

    @Query(
        """SELECT count(*) FROM Lectures l LEFT JOIN Subjects s ON s.id=l.subjectId
          WHERE l.scheduleId=:schedule AND l.status<>'CANCELLED'
          AND ((l.subjectId IS NOT NULL AND s.active<>1) OR EXISTS (
            SELECT 1 FROM LectureAssignments a
            LEFT JOIN Teachers t ON t.id=a.teacherId LEFT JOIN Rooms r ON r.id=a.roomId
            LEFT JOIN Subgroups g ON g.id=a.subgroupId WHERE a.lectureId=l.id
              AND ((a.teacherId IS NOT NULL AND t.active<>1)
                OR (a.roomId IS NOT NULL AND r.active<>1)
                OR (a.subgroupId IS NOT NULL AND g.active<>1))))""",
    )
    protected abstract fun inactiveResources(schedule: String): Int

    @Query(
        """SELECT EXISTS (
          SELECT 1 FROM Lectures x JOIN Lectures y ON y.scheduleId=x.scheduleId AND y.date=x.date
          AND y.id>x.id AND x.startMinute<y.endMinute AND y.startMinute<x.endMinute
          JOIN LectureAssignments a ON a.lectureId=x.id JOIN LectureAssignments b ON b.lectureId=y.id
          WHERE x.scheduleId=:schedule AND x.status<>'CANCELLED' AND y.status<>'CANCELLED'
          AND (a.subgroupId IS NULL OR b.subgroupId IS NULL OR a.subgroupId=b.subgroupId
             OR (a.teacherId IS NOT NULL AND a.teacherId=b.teacherId)
             OR (a.roomId IS NOT NULL AND a.roomId=b.roomId))
        )""",
    )
    protected abstract fun conflictingResources(schedule: String): Boolean

    @Query(
        """SELECT EXISTS (
          SELECT 1 FROM Lectures x JOIN Lectures y ON y.scheduleId=x.scheduleId AND y.date=x.date
          AND y.id>x.id AND x.startMinute<y.endMinute AND y.startMinute<x.endMinute
          JOIN LectureAssignments a ON a.lectureId=x.id JOIN LectureAssignments b ON b.lectureId=y.id
          JOIN StudentSubgroups sa ON sa.subgroupId=a.subgroupId
          JOIN StudentSubgroups sb ON sb.subgroupId=b.subgroupId AND sb.studentId=sa.studentId
          JOIN Students s ON s.id=sa.studentId AND s.active=1
          WHERE x.scheduleId=:schedule AND x.status<>'CANCELLED' AND y.status<>'CANCELLED'
            AND sa.validFrom<=:at AND (sa.validUntil IS NULL OR :at<sa.validUntil)
            AND sb.validFrom<=:at AND (sb.validUntil IS NULL OR :at<sb.validUntil)
        )""",
    )
    protected abstract fun conflictingStudents(schedule: String, at: Long): Boolean

    @Query("""SELECT u.* FROM Users u JOIN DeviceBindings b ON b.userId=u.id
          JOIN StudyGroups g ON g.id=u.groupId
          WHERE u.active=1 AND b.active=1 AND b.publicKey=:key AND u.publicKey=:key
            AND ((u.role='OWNER' AND g.ownerKey=:key) OR (u.role='DEPUTY' AND EXISTS (
              SELECT 1 FROM Delegations d WHERE d.userId=u.id AND d.active=1
              AND d.permissionId='SCHEDULES' AND d.subjectId IS NULL)))""")
    protected abstract fun scheduleManagerForDevice(key: String): V4User?

    @Query("SELECT * FROM WeeklySchedules WHERE id=:schedule")
    protected abstract fun revision(schedule: String): V4WeeklySchedule

    @Query("SELECT * FROM Lectures WHERE scheduleId=:schedule")
    protected abstract fun events(schedule: String): List<V4Lecture>

    @Query("""SELECT count(*) FROM Lectures l JOIN Subjects s ON s.id=l.subjectId
          JOIN WeeklySchedules w ON w.id=l.scheduleId
          WHERE l.scheduleId=:schedule AND s.termId<>w.termId""")
    protected abstract fun foreignTermSubjects(schedule: String): Int

    @Query("""UPDATE Lectures SET subjectLabelSnapshot=(SELECT name FROM Subjects s WHERE s.id=Lectures.subjectId)
          WHERE scheduleId=:schedule AND subjectId IS NOT NULL""")
    protected abstract fun snapshotSubjects(schedule: String)

    @Query("""UPDATE LectureAssignments SET
          teacherLabelSnapshot=COALESCE((SELECT name FROM Teachers t WHERE t.id=LectureAssignments.teacherId),teacherLabelSnapshot),
          roomLabelSnapshot=COALESCE((SELECT label FROM Rooms r WHERE r.id=LectureAssignments.roomId),roomLabelSnapshot),
          subgroupLabelSnapshot=COALESCE((SELECT label FROM Subgroups g WHERE g.id=LectureAssignments.subgroupId),subgroupLabelSnapshot)
          WHERE lectureId IN (SELECT id FROM Lectures WHERE scheduleId=:schedule)""")
    protected abstract fun snapshotAssignments(schedule: String)

    @Query("UPDATE WeeklySchedules SET status='SUPERSEDED' WHERE id=:base AND status='APPROVED'")
    protected abstract fun supersede(base: String): Int

    @Query("""UPDATE WeeklySchedules SET status='APPROVED', actorId=:actor, updatedAt=:at, approvedAt=:at
          WHERE id=:schedule AND status='DRAFT'""")
    protected abstract fun promote(schedule: String, actor: String, at: Long): Int

    @Insert
    protected abstract fun addScheduleAudit(row: V4AuditLog)

    @Query("""SELECT w.* FROM WeeklySchedules w JOIN AcademicTerms t ON t.id=w.termId
          WHERE w.id=:base AND w.status='APPROVED' AND t.groupId=:group AND t.status='ACTIVE'
          AND NOT EXISTS (
            SELECT 1 FROM WeeklySchedules other JOIN AcademicTerms ot ON ot.id=other.termId
            WHERE other.id<>w.id AND other.status='APPROVED' AND other.weekStart=w.weekStart AND ot.groupId=t.groupId
          )""")
    protected abstract fun revisableBase(group: String, base: String): V4WeeklySchedule?

    @Query("SELECT MAX(revision) FROM WeeklySchedules WHERE termId=:term AND weekStart=:week")
    protected abstract fun lastRevision(term: String, week: String): Long

    @Query("SELECT * FROM LectureAssignments WHERE lectureId=:lecture")
    protected abstract fun assignments(lecture: String): List<V4LectureAssignment>

    @Insert
    protected abstract fun insertDraft(row: V4WeeklySchedule)

    @Insert
    protected abstract fun insertDraftEvent(row: V4Lecture)

    @Insert
    protected abstract fun insertDraftAssignments(rows: List<V4LectureAssignment>)

    @Transaction
    open fun reviseApproved(identity: DeviceIdentity, base: String, at: Long): V4WeeklySchedule {
        val actor = requireNotNull(scheduleManagerForDevice(identity.publicKey)) { "غير مصرح" }
        require(at >= 0)
        val source = requireNotNull(revisableBase(actor.groupId, base)) { "الجدول ليس النسخة الحالية" }
        val latest = lastRevision(source.termId, source.weekStart)
        check(latest >= source.revision && latest < Int.MAX_VALUE)
        val draft = source.copy(id = UUID.randomUUID().toString(), revision = latest.toInt() + 1,
            status = "DRAFT", actorId = actor.id, updatedAt = at, baseScheduleId = source.id, approvedAt = null)
        insertDraft(draft)
        for (event in events(source.id)) {
            // A same-week revision keeps logical identity, not row/attendance identity.
            val copy = event.copy(id = UUID.randomUUID().toString(), scheduleId = draft.id)
            insertDraftEvent(copy)
            val newAssignments = assignments(event.id).map {
                it.copy(id = UUID.randomUUID().toString(), lectureId = copy.id)
            }
            if (newAssignments.isNotEmpty()) insertDraftAssignments(newAssignments)
        }
        addScheduleAudit(V4AuditLog(UUID.randomUUID().toString(), actor.id, "REVISE_SCHEDULE", draft.id, source.id, at))
        return draft
    }

    @Transaction
    open fun approve(identity: DeviceIdentity, schedule: String, at: Long) {
        // Use the local Keystore identity, never an actor ID supplied by UI/import data.
        val actor = requireNotNull(scheduleManagerForDevice(identity.publicKey)) { "غير مصرح" }
        val issues = inspect(actor.groupId, schedule, at)
        require(issues.isEmpty()) { issues.joinToString() }
        val draft = revision(schedule)
        val week = LocalDate.parse(draft.weekStart)
        require(Rules.week(week) == week && foreignTermSubjects(schedule) == 0)
        require(events(schedule).all {
            (it.eventType != "LECTURE" || it.subjectId != null) &&
                Rules.validDay(week, LocalDate.parse(it.date)) &&
                it.startMinute in 0..1439 && it.endMinute in 1..1440 && it.startMinute < it.endMinute
        })
        snapshotSubjects(schedule)
        snapshotAssignments(schedule)
        draft.baseScheduleId?.let { check(supersede(it) == 1) }
        check(promote(schedule, actor.id, at) == 1)
        addScheduleAudit(V4AuditLog(UUID.randomUUID().toString(), actor.id, "APPROVE_SCHEDULE",
            schedule, draft.baseScheduleId.orEmpty(), at))
    }

    @Transaction
    open fun inspect(group: String, schedule: String, at: Long): Set<ScheduleApprovalIssue> {
        require(at >= 0)
        if (activeDraft(group, schedule) != 1) return setOf(ScheduleApprovalIssue.NOT_AN_ACTIVE_DRAFT)
        return buildSet {
            if (!currentBase(schedule)) add(ScheduleApprovalIssue.STALE_BASE)
            if (activeEvents(schedule) == 0) add(ScheduleApprovalIssue.NO_ACTIVE_EVENTS)
            if (missingAssignment(schedule) != 0) add(ScheduleApprovalIssue.ASSIGNMENT_REQUIRED)
            if (mixedAudience(schedule) != 0) add(ScheduleApprovalIssue.MIXED_AUDIENCE)
            if (inactiveResources(schedule) != 0) add(ScheduleApprovalIssue.INACTIVE_RESOURCE)
            if (conflictingResources(schedule)) add(ScheduleApprovalIssue.RESOURCE_CONFLICT)
            if (conflictingStudents(schedule, at)) add(ScheduleApprovalIssue.STUDENT_CONFLICT)
        }
    }
}
