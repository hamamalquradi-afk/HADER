package com.hader.attendance

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction

/** Readiness checks to run inside the eventual authenticated approval transaction. */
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
