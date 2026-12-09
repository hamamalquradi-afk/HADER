package com.hader.attendance

import android.app.Activity
import android.app.AlertDialog
import android.view.View
import java.util.Locale

internal object ScheduleRevisionPreviewDialog {
    fun show(activity: Activity, preview: ScheduleRevisionDiff.Preview) {
        val counts = preview.changes.groupingBy { it.kind }.eachCount()
        fun count(kind: ScheduleRevisionDiff.Kind) = counts[kind] ?: 0
        val text = buildString {
            appendLine(activity.getString(R.string.schedule_diff_read_only))
            appendLine(activity.getString(
                R.string.schedule_diff_counts, count(ScheduleRevisionDiff.Kind.ADDED),
                count(ScheduleRevisionDiff.Kind.CHANGED), count(ScheduleRevisionDiff.Kind.UNCHANGED),
                count(ScheduleRevisionDiff.Kind.PROPOSED_REMOVAL),
            ))
            if (preview.conflicts.timeOnlyCount > 0) {
                appendLine(activity.getString(R.string.schedule_diff_time_only, preview.conflicts.timeOnlyCount))
            }
            if (preview.conflicts.total > 0) {
                appendLine(activity.getString(R.string.schedule_diff_conflicts, preview.conflicts.total))
                val draftRows = preview.changes.mapNotNull { it.after }.associateBy { it.lecture.id }
                preview.conflicts.details.forEachIndexed { index, collision ->
                    val first = draftRows.getValue(collision.firstId)
                    val second = draftRows.getValue(collision.secondId)
                    val reasons = collision.reasons.joinToString("، ") { activity.getString(reasonLabel(it)) }
                    appendLine()
                    appendLine(activity.getString(R.string.schedule_diff_conflict_pair, index + 1, reasons))
                    appendLine(activity.getString(R.string.schedule_diff_conflict_first, describe(activity, first)))
                    appendLine(activity.getString(R.string.schedule_diff_conflict_second, describe(activity, second)))
                }
                val remaining = preview.conflicts.total - preview.conflicts.details.size
                if (remaining > 0) appendLine(activity.getString(R.string.schedule_diff_conflict_remaining, remaining))
                appendLine()
            }
            if (preview.changes.isEmpty()) appendLine(activity.getString(R.string.schedule_diff_no_rows))
            preview.changes.forEach { change ->
                val title = when (change.kind) {
                    ScheduleRevisionDiff.Kind.ADDED -> R.string.schedule_diff_added
                    ScheduleRevisionDiff.Kind.CHANGED -> R.string.schedule_diff_changed
                    ScheduleRevisionDiff.Kind.UNCHANGED -> R.string.schedule_diff_unchanged
                    ScheduleRevisionDiff.Kind.PROPOSED_REMOVAL -> R.string.schedule_diff_proposed_removal
                }
                appendLine()
                appendLine(activity.getString(title))
                if (change.kind != ScheduleRevisionDiff.Kind.UNCHANGED) {
                    change.before?.let {
                        appendLine(activity.getString(R.string.schedule_diff_before, describe(activity, it)))
                    }
                }
                change.after?.let {
                    appendLine(activity.getString(R.string.schedule_diff_after, describe(activity, it)))
                }
            }
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.schedule_diff_title)
            .setMessage(text.trimEnd())
            .setPositiveButton(R.string.schedule_diff_close, null)
            .show()
        dialog.window?.decorView?.layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    private fun reasonLabel(reason: ScheduleDraftConflicts.Reason): Int = when (reason) {
        ScheduleDraftConflicts.Reason.AUDIENCE -> R.string.schedule_diff_conflict_audience
        ScheduleDraftConflicts.Reason.TEACHER -> R.string.schedule_diff_conflict_teacher
        ScheduleDraftConflicts.Reason.ROOM -> R.string.schedule_diff_conflict_room
        ScheduleDraftConflicts.Reason.UNKNOWN_AUDIENCE -> R.string.schedule_diff_conflict_unknown_audience
        ScheduleDraftConflicts.Reason.UNKNOWN_ROOM -> R.string.schedule_diff_conflict_unknown_room
        ScheduleDraftConflicts.Reason.UNKNOWN_TEACHER -> R.string.schedule_diff_conflict_unknown_teacher
    }

    private fun time(minute: Int) = String.format(Locale.ROOT, "%02d:%02d", minute / 60, minute % 60)

    private fun describe(activity: Activity, row: ScheduleRevisionDiff.Row): String {
        val lecture = row.lecture
        val subject = lecture.subjectLabelSnapshot?.takeIf { it.isNotBlank() }
            ?: activity.getString(R.string.schedule_diff_unknown_subject)
        val status = activity.getString(when (lecture.status) {
            "SCHEDULED" -> R.string.schedule_diff_status_scheduled
            "CANCELLED" -> R.string.schedule_diff_status_cancelled
            "MAKEUP" -> R.string.schedule_diff_status_makeup
            else -> R.string.schedule_diff_status_unknown
        })
        val assignments = row.assignments.map { assignment ->
            listOfNotNull(assignment.teacherLabelSnapshot, assignment.roomLabelSnapshot,
                assignment.subgroupLabelSnapshot).filter { it.isNotBlank() }.joinToString("، ")
        }.filter { it.isNotEmpty() }.joinToString(" ؛ ")
        return listOf(subject, "${lecture.date} ${time(lecture.startMinute)}–${time(lecture.endMinute)}",
            lecture.room, status, assignments).filter { it.isNotBlank() }.joinToString(" • ")
    }
}
