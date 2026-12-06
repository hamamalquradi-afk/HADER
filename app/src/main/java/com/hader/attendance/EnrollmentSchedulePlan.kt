package com.hader.attendance

import org.json.JSONObject
import java.time.LocalDate

/** Typed timetable slice of an already authenticated legacy enrollment catalog. */
internal class EnrollmentSchedulePlan private constructor(
    val groupId: String,
    val schedules: List<WeeklySchedule>,
    val lectures: List<Lecture>,
) {
    companion object {
        fun decode(
            catalog: JSONObject,
            group: String,
            recipientRole: String,
            recipientTeacherId: String?,
            term: (String) -> AcademicTerm?,
            actor: (String) -> User?,
            subject: (String) -> Subject?,
            teacher: (String) -> Teacher?,
        ): EnrollmentSchedulePlan {
            val schedulesJson = catalog.getJSONArray("schedules")
            val lecturesJson = catalog.getJSONArray("lectures")
            require(schedulesJson.length() <= 300 && lecturesJson.length() <= 5000)
            val schedules = (0 until schedulesJson.length()).map { i ->
                val row = schedulesJson.getJSONObject(i)
                val termId = row.getString("termId")
                val actorId = row.getString("actorId")
                val revision = row.getInt("revision")
                val week = LocalDate.parse(row.getString("weekStart"))
                require(term(termId)?.groupId == group && actor(actorId)?.groupId == group)
                require(revision > 0 && Rules.week(week) == week)
                val id = row.getString("id")
                require(id.isNotBlank())
                WeeklySchedule(id, termId, week.toString(), revision, "APPROVED", actorId, row.getLong("updatedAt"))
            }
            val byId = schedules.associateBy { it.id }
            require(byId.size == schedules.size && schedules.distinctBy { it.weekStart }.size == schedules.size)
            val lectures = (0 until lecturesJson.length()).map { i ->
                val row = lecturesJson.getJSONObject(i)
                val schedule = requireNotNull(byId[row.getString("scheduleId")])
                val course = requireNotNull(subject(row.getString("subjectId")))
                val teacherId = row.getString("teacherId")
                val date = LocalDate.parse(row.getString("date"))
                val start = row.getInt("start")
                val end = row.getInt("end")
                val status = row.getString("status")
                require(course.termId == schedule.termId && teacher(teacherId)?.groupId == group)
                require(recipientRole != Rules.TEACHER || teacherId == recipientTeacherId)
                require(Rules.validDay(LocalDate.parse(schedule.weekStart), date))
                require(start in 0..1439 && end in 1..1440 && start < end)
                require(status in listOf("SCHEDULED", "MAKEUP", "CANCELLED"))
                val id = row.getString("id")
                val logical = row.optString("logicalId", id)
                val room = row.getString("room")
                require(id.isNotBlank() && logical.isNotBlank() && room.length <= 100)
                Lecture(id, schedule.id, course.id, teacherId, date.toString(), start, end,
                    room, status, logical)
            }
            require(lectures.distinctBy { it.id }.size == lectures.size)
            require(lectures.distinctBy { it.scheduleId to it.logicalId }.size == lectures.size)
            return EnrollmentSchedulePlan(group, schedules, lectures)
        }
    }
}
