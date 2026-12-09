package com.hader.attendance

import org.junit.Assert.*
import org.junit.Test

class ScheduleRevisionDiffTest {
    private fun row(
        id: String, schedule: String, logical: String = id, minute: Int = 480,
        status: String = "SCHEDULED", room: String = "قاعة أولى",
    ) = ScheduleRevisionDiff.Row(
        Lecture(id, schedule, "subject", "teacher", "2026-12-05", minute, minute + 30, room, status, logical),
        listOf(LectureAssignment("assignment-$id", id, "teacher", "room", null, "قديم", room, null)),
    )

    @Test fun reportsProposedRemovalWithoutInferringCancellationAndKeepsDeterministicOrder() {
        val unchanged = row("old1", "base", "same", 480)
        val omitted = row("old2", "base", "missing", 510)
        val oldCancelled = row("old3", "base", "cancelled", 540)
        val added = row("new4", "draft", "added", 570)
        val copy = row("new1", "draft", "same", 480)
        val cancel = row("new3", "draft", "cancelled", 540, "CANCELLED")
        val preview = ScheduleRevisionDiff.compare("base", "draft", listOf(oldCancelled, omitted, unchanged),
            listOf(added, cancel, copy))
        assertEquals(listOf("UNCHANGED", "PROPOSED_REMOVAL", "CHANGED", "ADDED"), preview.changes.map { it.kind.name })
        assertSame(omitted, preview.changes[1].before)
        assertNull(preview.changes[1].after)
        assertEquals("SCHEDULED", omitted.lecture.status)
        assertEquals("CANCELLED", preview.changes[2].after!!.lecture.status)
        assertEquals(preview, ScheduleRevisionDiff.compare("base", "draft",
            listOf(unchanged, omitted, oldCancelled), listOf(copy, cancel, added)))
    }

    @Test fun ignoresStorageIdsAndDisplaySnapshotsButDetectsAssignmentMultiplicityAndResources() {
        val old = row("old", "base", "same")
        val new = row("new", "draft", "same")
        val secondOld = old.assignments.single().copy(id = "second-old", subgroupId = "subgroup")
        val firstNew = new.assignments.single().copy(teacherLabelSnapshot = "جديد")
        val secondNew = firstNew.copy(id = "second-new", subgroupId = "subgroup")
        val before = old.copy(assignments = old.assignments + secondOld)
        val after = new.copy(lecture = new.lecture.copy(subjectLabelSnapshot = "جديد"),
            assignments = listOf(secondNew, firstNew))
        fun kind(r: ScheduleRevisionDiff.Row) =
            ScheduleRevisionDiff.compare("base", "draft", listOf(before), listOf(r)).changes.single().kind
        assertEquals(ScheduleRevisionDiff.Kind.UNCHANGED, kind(after))
        assertEquals(ScheduleRevisionDiff.Kind.CHANGED, kind(after.copy(assignments = listOf(firstNew))))
        assertEquals(ScheduleRevisionDiff.Kind.CHANGED,
            kind(after.copy(assignments = listOf(secondNew.copy(roomId = "other-room"), firstNew))))
        assertEquals(ScheduleRevisionDiff.Kind.CHANGED,
            kind(after.copy(lecture = after.lecture.copy(eventType = "EXAM"))))
    }

    @Test fun failsClosedForMissingDuplicateOrMismatchedIdentity() {
        val before = row("old", "base", "same")
        val after = row("new", "draft", "same")
        assertThrows(IllegalArgumentException::class.java) {
            ScheduleRevisionDiff.compare("base", "draft", listOf(before),
                listOf(after, row("different-row", "draft", "same")))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ScheduleRevisionDiff.compare("base", "draft", listOf(row("old", "base", "")), listOf(after))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ScheduleRevisionDiff.compare("base", "draft", listOf(before), listOf(row("new", "other", "same")))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ScheduleRevisionDiff.compare("base", "draft", listOf(before),
                listOf(after.copy(assignments = before.assignments)))
        }
    }
}
