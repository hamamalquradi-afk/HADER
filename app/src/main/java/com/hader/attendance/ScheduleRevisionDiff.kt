package com.hader.attendance

/** A read-only comparison of two revisions of the same timetable, never an approval plan. */
internal object ScheduleRevisionDiff {
    enum class Kind { ADDED, CHANGED, UNCHANGED, PROPOSED_REMOVAL }

    data class Row(val lecture: Lecture, val assignments: List<LectureAssignment>)
    data class Change(val kind: Kind, val before: Row?, val after: Row?)
    data class Preview(
        val baseScheduleId: String,
        val draftScheduleId: String,
        val changes: List<Change>,
        val conflicts: ScheduleDraftConflicts.Summary,
    )

    private data class AssignmentKey(val teacher: String?, val room: String?, val subgroup: String?)

    private fun Row.assignmentKeys() = assignments.groupingBy {
        AssignmentKey(it.teacherId, it.roomId, it.subgroupId)
    }.eachCount()

    private fun Row.event() = lecture.copy(id = "", scheduleId = "", subjectLabelSnapshot = null)

    private fun index(rows: List<Row>, scheduleId: String): Map<String, Row> = buildMap {
        rows.forEach { row ->
            val lecture = row.lecture
            require(lecture.scheduleId == scheduleId && lecture.logicalId.isNotBlank()) {
                "هوية المحاضرة غير معروفة؛ راجع الجدول قبل المقارنة"
            }
            require(row.assignments.all { it.lectureId == lecture.id }) {
                "تعيين المحاضرة لا يطابق الجدول"
            }
            require(put(lecture.logicalId, row) == null) {
                "هوية محاضرة مكررة؛ راجع الجدول قبل المقارنة"
            }
        }
    }

    fun compare(baseId: String, draftId: String, base: List<Row>, draft: List<Row>, resolvedAudiences: Map<String,Set<String>?>?=null): Preview {
        require(baseId != draftId)
        val previous = index(base, baseId)
        val proposed = index(draft, draftId)
        val changes = (previous.keys + proposed.keys).map { id ->
            val before = previous[id]
            val after = proposed[id]
            val kind = when {
                before == null -> Kind.ADDED
                after == null -> Kind.PROPOSED_REMOVAL
                before.event() == after.event() && before.assignmentKeys() == after.assignmentKeys() ->
                    Kind.UNCHANGED
                else -> Kind.CHANGED
            }
            Change(kind, before, after)
        }.sortedWith(compareBy(
            { (it.after ?: requireNotNull(it.before)).lecture.date },
            { (it.after ?: requireNotNull(it.before)).lecture.startMinute },
            { (it.after ?: requireNotNull(it.before)).lecture.logicalId },
        ))
        return Preview(baseId, draftId, changes, ScheduleDraftConflicts.summarize(draft,resolvedAudiences))
    }
}
