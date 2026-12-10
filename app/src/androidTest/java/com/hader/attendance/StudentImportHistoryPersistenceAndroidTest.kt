package com.hader.attendance

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.security.KeyStore
import java.security.MessageDigest
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StudentImportHistoryPersistenceAndroidTest {
    @Test fun confirmedRosterHistoryAndAuditSurviveTwoDiskReopens() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val alias = "hader.qa.import.reopen." + UUID.randomUUID()
        val dbName = "$alias.db"
        fun open() = Room.databaseBuilder(context, HaderDatabase::class.java, dbName)
            .addCallback(SchemaFour.CALLBACK).build()
        val bytes = (
            "name,university_id,grade,signature\r\n" +
                "طالب نموذج,00042,97.5,UNUSED_SIGNATURE\r\n" +
                "طالب غير محدد,00043,86.0,UNUSED_SECOND\r\n"
            ).toByteArray(Charsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

        data class Checkpoint(val owner: User, val student: Student, val batch: ImportBatch,
                              val item: ImportItem, val audit: AuditLog)
        try {
            val first = open()
            val expected = try {
                val svc = Administration(first, DeviceIdentity(alias))
                val owner = svc.createGroup("Synthetic roster", "Synthetic owner")
                val preview = svc.prepareStudentReview(bytes.inputStream(), "csv")
                assertEquals(0, svc.studentCount())
                assertTrue(svc.importHistory().isEmpty())
                assertEquals(listOf(2, 3), preview.rows.map { it.sourceRow })
                assertTrue(preview.rows.none { it.selected })
                assertEquals(1, svc.commitStudentReview(preview.toggle(2)))
                val batch = svc.importHistory().single()
                val student = svc.students().single()
                val item = first.dao().importItems(batch.id).single()
                val audit = svc.auditLogs().single { it.operation == "IMPORT_BATCH" }
                val exportScope = svc.importHistoryExportScope(owner.id)
                val summary = svc.redactedImportHistoryCsv(exportScope).toString(Charsets.UTF_8)
                assertEquals("\"type\",\"format\",\"day\",\"total_count\",\"selected_count\",\"saved_count\",\"rejected_count\"", summary.split("\r\n").first())
                assertEquals(2, summary.split("\r\n").count { it.isNotEmpty() })
                assertTrue(summary.contains("\"students\""))
                assertTrue(summary.contains("\"csv\""))
                assertTrue(summary.contains("\"2\",\"1\",\"1\",\"1\""))
                assertFalse(summary.contains(batch.id))
                assertFalse(summary.contains(batch.groupId))
                assertFalse(summary.contains(batch.actorId))
                assertFalse(summary.contains(batch.profileVersion))
                assertFalse(summary.contains(batch.targetKey))
                batch.planSha256?.let { assertFalse(summary.contains(it)) }
                assertFalse(summary.contains(owner.id))
                assertFalse(summary.contains(student.id))
                assertFalse(summary.contains(item.id))
                assertFalse(summary.contains(digest))
                assertFalse(summary.contains("00042"))
                assertFalse(summary.contains("طالب نموذج"))
                assertFalse(summary.contains("UNUSED_SIGNATURE"))
                assertFalse(summary.contains(":"))
                assertTrue(runCatching { svc.importHistoryExportScope("synthetic-wrong-owner") }.exceptionOrNull() is IllegalArgumentException)
                assertTrue(runCatching { svc.redactedImportHistoryCsv(exportScope.copy(actorId = "synthetic-wrong-owner")) }.exceptionOrNull() is IllegalArgumentException)
                assertTrue(runCatching { svc.redactedImportHistoryCsv(exportScope.copy(groupId = "synthetic-wrong-group")) }.exceptionOrNull() is IllegalArgumentException)
                assertEquals(digest, batch.sourceSha256)
                assertEquals("csv", batch.format)
                assertEquals("STUDENTS", batch.kind)
                assertEquals("COMMITTED", batch.status)
                assertEquals(owner.id, batch.actorId)
                assertEquals(owner.groupId, batch.groupId)
                assertEquals(listOf(2, 1, 1, 1),
                    listOf(batch.totalCount, batch.selectedCount, batch.savedCount, batch.rejectedCount))
                assertNotNull(batch.confirmedAt)
                assertEquals("00042", student.universityId)
                assertEquals(batch.id, item.batchId)
                assertEquals(2, item.sourceRow)
                assertEquals(student.id, item.studentId)
                assertEquals("CREATED", item.resolution)
                assertNull(item.candidateName)
                assertNull(item.candidateNumber)
                assertNull(item.sourceCell)
                assertEquals(batch.id, audit.targetId)
                assertEquals(owner.id, audit.actorId)
                Checkpoint(owner, student, batch, item, audit)
            } finally { first.close() }

            assertTrue("Test used a real SQLite file", context.getDatabasePath(dbName).length() > 0)

            fun assertHistory(db: HaderDatabase, svc: Administration) {
                assertEquals(expected.owner.id, svc.actor()?.id)
                assertEquals(listOf(expected.batch), svc.importHistory())
                assertEquals(listOf(expected.item), db.dao().importItems(expected.batch.id))
                assertEquals(listOf(expected.audit), svc.auditLogs().filter { it.operation == "IMPORT_BATCH" })
                assertEquals(1, svc.studentCount())
                assertTrue(svc.students("00043").isEmpty())
                db.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use {
                    assertFalse("No dangling import references", it.moveToFirst())
                }
            }

            val second = open()
            try {
                val svc = Administration(second, DeviceIdentity(alias))
                assertHistory(second, svc)
                assertEquals(expected.student, svc.students().single())
                val repeated = svc.prepareStudentReview(bytes.inputStream(), "csv").selectValid()
                assertTrue(repeated.rows.none { it.sourceRow == 2 && it.selected })
                svc.updateStudent(expected.student.id, "طالب بعد التعديل", "00042", false)
                assertHistory(second, svc)
            } finally { second.close() }

            val third = open()
            try {
                val svc = Administration(third, DeviceIdentity(alias))
                assertHistory(third, svc)
                val student = svc.students("00042").single()
                assertEquals(expected.student.id, student.id)
                assertEquals("طالب بعد التعديل", student.name)
                assertFalse(student.active)
            } finally { third.close() }
        } finally {
            context.deleteDatabase(dbName)
            KeyStore.getInstance("AndroidKeyStore").apply {
                load(null)
                deleteEntry(alias)
                deleteEntry("$alias.encryption")
            }
        }
    }
}
