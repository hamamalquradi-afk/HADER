package com.hader.attendance

import android.os.SystemClock
import android.util.Log
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.security.KeyStore
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic diagnostics: this measures a DB transaction, not end-to-end UI time. */
@RunWith(AndroidJUnit4::class)
class MappedRosterDiskTimingAndroidTest {
    @Test fun mappedRoster500First() = measure(1)
    @Test fun mappedRoster500Second() = measure(2)
    @Test fun mappedRoster500Third() = measure(3)

    @Test fun mappedXlsxRoster500First() = measure(1, "xlsx")
    @Test fun mappedXlsxRoster500Second() = measure(2, "xlsx")
    @Test fun mappedXlsxRoster500Third() = measure(3, "xlsx")

    private fun syntheticWorkbook(): ByteArray {
        val rows = buildString {
            fun row(position: Int, name: String, identifier: String) {
                append("""<row r="$position"><c r="A$position" t="inlineStr"><is><t>$name</t></is></c>""")
                append("""<c r="B$position" t="inlineStr"><is><t>$identifier</t></is></c></row>""")
            }
            row(1, "اسم مسجل", "رمز التسجيل")
            for (i in 1..500) row(i + 1, "طالب اصطناعي $i", i.toString().padStart(6, '0'))
        }
        val files = mapOf(
            "xl/workbook.xml" to """<workbook xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Synthetic" r:id="rId1"/></sheets></workbook>""",
            "xl/_rels/workbook.xml.rels" to """<Relationships><Relationship Id="rId1" Target="worksheets/sheet1.xml"/></Relationships>""",
            "xl/worksheets/sheet1.xml" to "<worksheet><sheetData>$rows</sheetData></worksheet>"
        )
        return ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zip ->
                files.forEach { (name, xml) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(xml.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
            }
        }.toByteArray()
    }

    private fun measure(iteration: Int, format: String = "csv") {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val tag = "hader.qa.mapped.disk." + UUID.randomUUID()
        val dbName = "$tag.db"
        fun open() = Room.databaseBuilder(context, HaderDatabase::class.java, dbName)
            .addMigrations(HaderDatabase.MIGRATION_1_2, HaderDatabase.MIGRATION_2_3, HaderDatabase.MIGRATION_3_4, HaderDatabase.MIGRATION_4_5)
            .addCallback(SchemaFour.CALLBACK).build()
        val csv = buildString {
            append("اسم مسجل,رمز التسجيل\n")
            for (i in 1..500) append("طالب اصطناعي $i,${i.toString().padStart(6, '0')}\n")
        }
        val input = if (format == "xlsx") syntheticWorkbook() else csv.toByteArray(Charsets.UTF_8)
        try {
            val first = open()
            val batchId: String
            val commitMs: Long
            val previewMs: Long
            val journalMode: String
            try {
                val service = Administration(first, DeviceIdentity(tag))
                service.createGroup("Synthetic disk roster", "Synthetic owner")
                journalMode = first.openHelper.readableDatabase.query("PRAGMA journal_mode").use {
                    assertTrue(it.moveToFirst()); it.getString(0)
                }
                assertFalse("Must exercise a file-backed database", journalMode.equals("memory", true))
                val start = SystemClock.elapsedRealtime()
                val draft = service.prepareStudentMapping(input.inputStream(), format)
                val preview = service.projectStudentMapping(draft, StudentColumnMapping(0, 1))
                previewMs = SystemClock.elapsedRealtime() - start
                assertEquals(500, preview.rows.size)
                assertTrue(preview.rows.none { it.selected })
                assertEquals(0, service.studentCount())
                assertTrue(service.importHistory().isEmpty())
                val selected = preview.selectValid()
                val saveStart = SystemClock.elapsedRealtime()
                assertEquals(500, service.commitStudentReview(selected))
                commitMs = SystemClock.elapsedRealtime() - saveStart
                val batch = service.importHistory().single()
                assertEquals("structured-mapped-v1", batch.profileVersion)
                assertEquals(500, batch.savedCount)
                batchId = batch.id
            } finally { first.close() }
            val bytes = context.getDatabasePath(dbName).length()
            assertTrue("Database file must contain data after close", bytes > 0)
            val reopenStart = SystemClock.elapsedRealtime()
            val reopened = open()
            val openMs: Long
            val readMs: Long
            val foreignKeysMs: Long
            try {
                val sql = reopened.openHelper.readableDatabase
                openMs = SystemClock.elapsedRealtime() - reopenStart
                val readStart = SystemClock.elapsedRealtime()
                val service = Administration(reopened, DeviceIdentity(tag))
                assertEquals(500, service.studentCount())
                assertEquals("000001", service.students("000001").single().universityId)
                assertEquals("000500", service.students("000500").single().universityId)
                assertEquals(batchId, service.importHistory().single().id)
                val items = reopened.dao().importItems(batchId)
                assertEquals((2..501).toList(), items.map { requireNotNull(it.sourceRow) }.sorted())
                assertTrue(items.all { it.studentId != null && it.candidateName == null && it.candidateNumber == null })
                readMs = SystemClock.elapsedRealtime() - readStart
                val foreignKeysStart = SystemClock.elapsedRealtime()
                sql.query("PRAGMA foreign_key_check").use {
                    assertFalse("No dangling relationships", it.moveToFirst())
                }
                foreignKeysMs = SystemClock.elapsedRealtime() - foreignKeysStart
            } finally { reopened.close() }
            val marker = if (format == "xlsx") "mappedXlsx500" else "mapped500"
            Log.i("HADER-QA-DISK", "$marker iteration=$iteration previewMs=$previewMs atomicCommitMs=$commitMs openMs=$openMs readMs=$readMs foreignKeysMs=$foreignKeysMs dbBytes=$bytes journal=$journalMode")
        } finally {
            context.deleteDatabase(dbName)
            KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(tag); deleteEntry("$tag.encryption") }
        }
    }
}
