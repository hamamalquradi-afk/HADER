package com.hader.attendance

import org.junit.Assert.*
import org.junit.Test

class ScheduleDraftConflictsTest {
    private fun row(
        id: String, group: String?, teacher: String?, room: String?, start: Int = 690,
        end: Int = 760, date: String = "2026-12-05", status: String = "SCHEDULED",
        type: String = "LECTURE",
    ) = ScheduleRevisionDiff.Row(
        Lecture(id, "draft", "subject-$id", "legacy-$id", date, start, end, "", status, eventType = type),
        listOf(LectureAssignment("assignment-$id", id, teacher, room, group, null, null, null)),
    )

    private fun find(rows: List<ScheduleRevisionDiff.Row>) = ScheduleDraftConflicts.summarize(rows).details

    @Test fun crowdedScheduleCountsEveryPairButRetainsOnlyTwelveOrderedDetails() {
        val rows = (0 until 500).map { index ->
            row("slot-" + index.toString().padStart(3, '0'), null, "t1", "r1")
        }
        val summary = ScheduleDraftConflicts.summarize(rows.reversed())
        assertEquals(124750L, summary.total)
        assertEquals(12, summary.details.size)
        assertEquals((1..12).map { "slot-" + it.toString().padStart(3, '0') },
            summary.details.map { it.secondId })
        assertTrue(summary.details.all { it.firstId == "slot-000" && it.reasons == listOf(
            ScheduleDraftConflicts.Reason.AUDIENCE, ScheduleDraftConflicts.Reason.TEACHER,
            ScheduleDraftConflicts.Reason.ROOM) })
        assertEquals(summary, ScheduleDraftConflicts.summarize(rows))
        assertEquals(ScheduleDraftConflicts.Summary(0, emptyList()), ScheduleDraftConflicts.summarize(emptyList()))
    }

    @Test fun disjointSubgroupsRemainTimeOnlyOverlapsWithSeparateResolvedResources() {
        val left = row("a", "s1", "t1", "r1")
        val right = row("b", "s2", "t2", "r2")
        assertEquals(ScheduleDraftConflicts.Summary(0, emptyList(), 1),
            ScheduleDraftConflicts.summarize(listOf(left, right)))
        assertEquals(listOf(ScheduleDraftConflicts.Reason.ROOM), find(listOf(left,
            row("b", "s2", "t2", "r1"))).single().reasons)
        assertEquals(listOf(ScheduleDraftConflicts.Reason.TEACHER), find(listOf(left,
            row("b", "s2", "t1", "r2"))).single().reasons)
        assertEquals(listOf(ScheduleDraftConflicts.Reason.AUDIENCE), find(listOf(left,
            row("b", "s1", "t2", "r2"))).single().reasons)
    }

    @Test fun wholeGroupAndAllSplitAssignmentsAreCompared() {
        val left = row("a", "s1", "t1", "r1", start = 690, end = 742)
        val right = row("b", "s2", "t2", "r2", start = 721)
        val split = left.copy(assignments = left.assignments +
            LectureAssignment("second", "a", "t2", "r2", null, null, null, null))
        val reasons = find(listOf(right, split)).single().reasons
        assertEquals(listOf(ScheduleDraftConflicts.Reason.AUDIENCE,ScheduleDraftConflicts.Reason.TEACHER,
            ScheduleDraftConflicts.Reason.ROOM),reasons)
    }

    @Test fun cancelledOtherDaysAndTouchingEndpointsDoNotConflict() {
        val left = row("a", null, "t1", "r1", end = 742)
        val rows = listOf(left, row("b", null, "t1", "r1", start = 742),
            row("c", null, "t1", "r1", status = "CANCELLED"),
            row("d", null, "t1", "r1", date = "2026-12-06"))
        assertEquals(ScheduleDraftConflicts.Summary(0, emptyList()), ScheduleDraftConflicts.summarize(rows))
    }

    @Test fun missingDataRemainsUnknownAndAnActivityMayHaveNoTeacher() {
        val left = row("a", "s1", "t1", "r1")
        val unresolved = row("b", "s2", null, null).copy(assignments = emptyList())
        assertEquals(listOf(ScheduleDraftConflicts.Reason.UNKNOWN_AUDIENCE,
            ScheduleDraftConflicts.Reason.UNKNOWN_ROOM,ScheduleDraftConflicts.Reason.UNKNOWN_TEACHER),
            find(listOf(left,unresolved)).single().reasons)
        val activity = row("b", "s2", null, "r2", type = "CULTURAL")
        assertTrue(find(listOf(left,activity)).isEmpty())
    }

    @Test fun timeOnlyOverlapsDoNotReplaceOrDoubleCountClassifiedConflicts() {
        val a = row("a", "s1", "t1", "r1")
        val b = row("b", "s2", "t2", "r2")
        val c = row("c", "s3", "t1", "r3")
        val summary = ScheduleDraftConflicts.summarize(listOf(c, b, a))
        assertEquals(2L, summary.timeOnlyCount)
        assertEquals(1L, summary.total)
        assertEquals(listOf(ScheduleDraftConflicts.Reason.TEACHER), summary.details.single().reasons)
    }

    @Test fun inconsistentScheduleAndInvalidActiveTimesAreRejected() {
        val left = row("a", "s1", "t1", "r1")
        val right = row("b", "s2", "t2", "r2", end = 690)
        assertThrows(IllegalArgumentException::class.java) {
            find(listOf(left,right))
        }
        assertThrows(IllegalArgumentException::class.java) {
            find(listOf(left,row("b","s2","t2","r2").let {
                it.copy(lecture=it.lecture.copy(scheduleId="other"))
            }))
        }
    }
}
