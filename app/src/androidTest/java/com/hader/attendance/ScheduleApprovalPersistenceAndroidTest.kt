package com.hader.attendance

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyStore
import java.time.LocalDate
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ScheduleApprovalPersistenceAndroidTest {
    private data class ApprovedSnapshot(
        val schedule: WeeklySchedule,
        val lecture: Lecture,
        val assignment: LectureAssignment,
    )

    @Test fun approvedLabelsAndFirstApprovalSurviveTwoDatabaseReopens() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val suffix = UUID.randomUUID().toString()
        val databaseName = "hader-schedule-persistence-$suffix.db"
        val alias = "hader.qa.schedule.$suffix"
        fun <T> withDisk(block: (HaderDatabase, Administration) -> T): T {
            val disk = Room.databaseBuilder(context, HaderDatabase::class.java, databaseName)
                .addCallback(SchemaFour.CALLBACK).build()
            try { return block(disk, Administration(disk, DeviceIdentity(alias))) }
            finally { disk.close() }
        }

        val weekStart = LocalDate.of(2026, 12, 5)
        val room = "  مدرج  ألف  "
        try {
            val before = withDisk { disk, admin ->
                admin.createGroup("Synthetic persisted group", "Synthetic owner")
                val term = admin.createTerm("Synthetic semester")
                val teacher = admin.addTeacher("مدرّس تجريبي أول")
                val subject = admin.addSubject(term.id, teacher.id, "مقرر تجريبي أول")
                val schedule = admin.newSchedule(term.id, weekStart, false)
                val lecture = admin.putLecture(schedule.id, null, subject.id, weekStart,
                    480, 540, room, "SCHEDULED")
                val dao = disk.dao()
                assertNull(dao.schedule(schedule.id)!!.approvedAt)
                admin.approve(schedule.id)
                val snapshot = ApprovedSnapshot(dao.schedule(schedule.id)!!, dao.lecture(lecture.id)!!,
                    dao.lectureAssignments(lecture.id).single())
                assertEquals("APPROVED", snapshot.schedule.status)
                assertNotNull(snapshot.schedule.approvedAt)
                assertTrue(snapshot.schedule.approvedAt!! > 0)
                assertEquals(snapshot.schedule.updatedAt, snapshot.schedule.approvedAt)
                assertEquals("مقرر تجريبي أول", snapshot.lecture.subjectLabelSnapshot)
                assertEquals("مدرّس تجريبي أول", snapshot.assignment.teacherLabelSnapshot)
                assertEquals(room, snapshot.lecture.room)
                assertEquals(room, snapshot.assignment.roomLabelSnapshot)
                snapshot
            }

            val scheduleId = before.schedule.id
            val lectureId = before.lecture.id
            fun assertUnchanged(disk: HaderDatabase, admin: Administration) {
                val dao = disk.dao()
                val actor = admin.actor()!!
                assertEquals(before.schedule, dao.schedule(scheduleId))
                assertEquals(listOf(before.schedule), dao.approvedForGroup(actor.groupId, weekStart.toString()))
                assertEquals(before.lecture, admin.lectures(scheduleId).single())
                assertEquals(listOf(before.assignment), dao.lectureAssignments(lectureId))
            }

            withDisk { disk, admin ->
                assertUnchanged(disk, admin)
                admin.updateTeacher(before.lecture.teacherId, "مدرّس تجريبي معدّل")
                admin.updateSubject(before.lecture.subjectId, before.lecture.teacherId, "مقرر تجريبي معدّل", true)
                assertUnchanged(disk, admin)
                assertEquals(0, disk.dao().freezeLectureSubject(lectureId, scheduleId, "not a draft"))
                assertEquals(0, disk.dao().freezeAssignmentLabels(before.assignment.id, lectureId,
                    "not a draft", "not a draft"))
            }

            withDisk { disk, admin ->
                assertEquals("مدرّس تجريبي معدّل", disk.dao().teacher(before.lecture.teacherId)!!.name)
                assertEquals("مقرر تجريبي معدّل", disk.dao().subject(before.lecture.subjectId)!!.name)
                assertUnchanged(disk, admin)
            }
        } finally {
            context.deleteDatabase(databaseName)
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            store.deleteEntry(alias)
            store.deleteEntry("$alias.encryption")
        }
    }
}
