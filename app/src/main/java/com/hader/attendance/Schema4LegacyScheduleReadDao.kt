package com.hader.attendance

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction

/** Read-only compatibility preview. Do not use for grants without the normal role/device checks. */
internal sealed interface LegacySchedulePreview {
    data object NoSuchSchedule : LegacySchedulePreview
    data object UpgradeRequired : LegacySchedulePreview
    data class Representable(val subjects: List<Subject>, val lectures: List<Lecture>) : LegacySchedulePreview
}

internal data class PreviewTeacher(val subjectId: String, val teacherId: String)
internal data class PreviewAssignment(
    val lectureId: String,
    val teacherId: String?,
    val subgroupId: String?,
    val roomId: String?,
    val roomLabelSnapshot: String?,
    val canonicalRoomLabel: String?,
)

@Dao
internal abstract class Schema4LegacyScheduleReadDao {
    @Query(
        "SELECT count(*) FROM WeeklySchedules w JOIN AcademicTerms t ON t.id=w.termId " +
            "WHERE w.id=:schedule AND t.id=:term AND t.groupId=:group",
    )
    protected abstract fun matchingSchedule(group: String, term: String, schedule: String): Int

    @Query("SELECT * FROM Subjects WHERE termId=:term ORDER BY id")
    protected abstract fun subjects(term: String): List<V4Subject>

    @Query(
        "SELECT st.subjectId,st.teacherId FROM SubjectTeachers st " +
            "JOIN Subjects s ON s.id=st.subjectId JOIN Teachers t ON t.id=st.teacherId " +
            "WHERE s.termId=:term AND t.groupId=:group AND st.validFrom<=:at " +
            "AND (st.validUntil IS NULL OR :at<st.validUntil) ORDER BY st.subjectId,st.teacherId",
    )
    protected abstract fun teachers(group: String, term: String, at: Long): List<PreviewTeacher>

    @Query(
        "SELECT count(*) FROM SubjectTeachers st JOIN Subjects s ON s.id=st.subjectId " +
            "WHERE s.termId=:term AND st.validFrom<=:at AND (st.validUntil IS NULL OR :at<st.validUntil)",
    )
    protected abstract fun totalTeachers(term: String, at: Long): Int

    @Query("SELECT * FROM Lectures WHERE scheduleId=:schedule ORDER BY id")
    protected abstract fun events(schedule: String): List<V4Lecture>

    @Query(
        "SELECT a.lectureId,a.teacherId,a.subgroupId,a.roomId,a.roomLabelSnapshot,r.label AS canonicalRoomLabel " +
            "FROM LectureAssignments a JOIN Lectures l ON l.id=a.lectureId " +
            "LEFT JOIN Teachers t ON t.id=a.teacherId LEFT JOIN Rooms r ON r.id=a.roomId " +
            "WHERE l.scheduleId=:schedule AND (t.groupId=:group OR a.teacherId IS NULL) " +
            "AND (r.groupId=:group OR a.roomId IS NULL) ORDER BY a.lectureId,a.id",
    )
    protected abstract fun assignments(group: String, schedule: String): List<PreviewAssignment>

    @Query("SELECT count(*) FROM LectureAssignments a JOIN Lectures l ON l.id=a.lectureId WHERE l.scheduleId=:schedule")
    protected abstract fun totalAssignments(schedule: String): Int

    @Query("SELECT count(*) FROM SubjectMemberships sm JOIN Subjects s ON s.id=sm.subjectId WHERE s.termId=:term")
    protected abstract fun totalMemberships(term: String): Int

    @Transaction
    open fun preview(group: String, term: String, schedule: String, at: Long): LegacySchedulePreview {
        require(at >= 0L)
        if (matchingSchedule(group, term, schedule) != 1) return LegacySchedulePreview.NoSuchSchedule
        if (totalMemberships(term) != 0) return LegacySchedulePreview.UpgradeRequired
        val permittedTeachers = teachers(group, term, at)
        if (permittedTeachers.size != totalTeachers(term, at)) return LegacySchedulePreview.UpgradeRequired
        val bySubject = permittedTeachers.groupBy { it.subjectId }
        val oldSubjects = ArrayList<Subject>()
        for (s in subjects(term)) {
            if (s.membershipMode != "UNVERIFIED") return LegacySchedulePreview.UpgradeRequired
            val teacher = bySubject[s.id]?.singleOrNull() ?: return LegacySchedulePreview.UpgradeRequired
            oldSubjects.add(Subject(s.id, s.termId, teacher.teacherId, s.name, s.active))
        }
        val subjectIds = oldSubjects.mapTo(HashSet()) { it.id }
        val permittedAssignments = assignments(group, schedule)
        if (permittedAssignments.size != totalAssignments(schedule)) return LegacySchedulePreview.UpgradeRequired
        val byEvent = permittedAssignments.groupBy { it.lectureId }
        val oldLectures = ArrayList<Lecture>()
        for (event in events(schedule)) {
            val subject = event.subjectId ?: return LegacySchedulePreview.UpgradeRequired
            if (event.eventType != "LECTURE" || event.title != null || subject !in subjectIds) return LegacySchedulePreview.UpgradeRequired
            val assignment = byEvent[event.id]?.singleOrNull() ?: return LegacySchedulePreview.UpgradeRequired
            val teacher = assignment.teacherId ?: return LegacySchedulePreview.UpgradeRequired
            if (assignment.subgroupId != null) return LegacySchedulePreview.UpgradeRequired
            val room = assignment.roomLabelSnapshot ?: assignment.canonicalRoomLabel ?: ""
            oldLectures.add(
                Lecture(event.id, event.scheduleId, subject, teacher, event.date, event.startMinute,
                    event.endMinute, room, event.status, event.logicalId),
            )
        }
        return LegacySchedulePreview.Representable(oldSubjects, oldLectures)
    }
}
