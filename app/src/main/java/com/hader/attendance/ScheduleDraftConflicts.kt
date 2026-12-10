package com.hader.attendance

/** Estimates conflicts within one draft, without deciding whether it can be approved. */
internal object ScheduleDraftConflicts {
    enum class Reason { AUDIENCE, TEACHER, ROOM, UNKNOWN_AUDIENCE, UNKNOWN_ROOM, UNKNOWN_TEACHER }

    data class Collision(val firstId: String, val secondId: String, val reasons: List<Reason>)
    data class Summary(val total: Long, val details: List<Collision>)

    private const val MAX_DETAILS = 12

    private data class Slot(
        val row: ScheduleRevisionDiff.Row,
        val groups: Set<String>,
        val wholeGroup: Boolean,
        val unknownAudience: Boolean,
        val teachers: Set<String>,
        val rooms: Set<String>,
        val unknownRoom: Boolean,
        val unknownTeacher: Boolean,
    ) {
        val lecture get() = row.lecture
    }

    private fun slot(row: ScheduleRevisionDiff.Row): Slot {
        val assignments = row.assignments
        require(assignments.all { it.lectureId == row.lecture.id })
        fun present(value: String?) = value?.takeIf { it.isNotBlank() }
        return Slot(
            row,
            assignments.mapNotNull { present(it.subgroupId) }.toSet(),
            // Schema 4's compatibility assignment uses null subgroup for the whole group.
            assignments.any { it.subgroupId == null },
            assignments.isEmpty() || assignments.any { it.subgroupId?.isBlank() == true },
            assignments.mapNotNull { present(it.teacherId) }.toSet(),
            assignments.mapNotNull { present(it.roomId) }.toSet(),
            assignments.isEmpty() || assignments.any { present(it.roomId) == null },
            row.lecture.eventType == "LECTURE" &&
                (assignments.isEmpty() || assignments.any { present(it.teacherId) == null }),
        )
    }

    fun summarize(rows: List<ScheduleRevisionDiff.Row>, resolvedAudiences: Map<String, Set<String>?>? = null): Summary {
        require(rows.map { it.lecture.scheduleId }.distinct().size <= 1)
        require(rows.map { it.lecture.id }.distinct().size == rows.size)
        val slots = rows.filter { it.lecture.status != "CANCELLED" }.map(::slot).onEach {
            require(it.lecture.startMinute in 0..1439 && it.lecture.endMinute in 1..1440 &&
                it.lecture.startMinute < it.lecture.endMinute) { "وقت غير صالح لفحص التداخل" }
        }.sortedWith(compareBy({ it.lecture.date }, { it.lecture.startMinute }, { it.lecture.id }))
        var count = 0L
        val details = ArrayList<Collision>(MAX_DETAILS)
        for ((i, left) in slots.withIndex()) {
            for (j in i + 1 until slots.size) {
                val right = slots[j]
                if (left.lecture.date != right.lecture.date ||
                    right.lecture.startMinute >= left.lecture.endMinute) break
                val leftMembers=resolvedAudiences?.get(left.lecture.id)
                val rightMembers=resolvedAudiences?.get(right.lecture.id)
                val knownOverlap=leftMembers!=null&&rightMembers!=null&&leftMembers.any{it in rightMembers}
                val audience = knownOverlap || (left.wholeGroup && (right.wholeGroup || right.groups.isNotEmpty())) ||
                    (right.wholeGroup && left.groups.isNotEmpty()) || left.groups.any { it in right.groups }
                val teacher = left.teachers.any { it in right.teachers }
                val room = left.rooms.any { it in right.rooms }
                val unknownAudience = left.unknownAudience || right.unknownAudience ||
                    (resolvedAudiences!=null&&(!left.wholeGroup&&leftMembers==null||!right.wholeGroup&&rightMembers==null))
                val unknownRoom = left.unknownRoom || right.unknownRoom
                val unknownTeacher = left.unknownTeacher || right.unknownTeacher
                if (!audience && !teacher && !room && !unknownAudience && !unknownRoom && !unknownTeacher) continue
                count++
                if (details.size == MAX_DETAILS) continue
                val reasons = buildList {
                    if (audience) add(Reason.AUDIENCE)
                    if (teacher) add(Reason.TEACHER)
                    if (room) add(Reason.ROOM)
                    if (unknownAudience) add(Reason.UNKNOWN_AUDIENCE)
                    if (unknownRoom) add(Reason.UNKNOWN_ROOM)
                    if (unknownTeacher) add(Reason.UNKNOWN_TEACHER)
                }
                details.add(Collision(left.lecture.id, right.lecture.id, reasons))
            }
        }
        return Summary(count, details)
    }
}
