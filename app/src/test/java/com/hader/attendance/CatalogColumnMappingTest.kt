package com.hader.attendance

import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class CatalogColumnMappingTest {
 private val scope=ImportScope("actor","group")
 private val context=CatalogContext(scope,"term",LocalDate.of(2026,12,5),
  listOf(CatalogRef("t","دكتور نموذج")),listOf(CatalogRef("s","مادة نموذج","t")))
 private fun mapped(kind:DraftKind,csv:String,columns:Map<String,Int>,c:CatalogContext=context)=
  CatalogMappingDraft.read(kind,c,csv.byteInputStream(),"csv").project(CatalogColumnMapping(columns))
 @Test fun teacherMappingProjectsOnlyAuthorizedFieldsAndRetainsSourceRows(){
  val r=mapped(DraftKind.TEACHERS,"grade,مدرس مسجل,signature\n98,دكتور جديد,PRIVATE_SIGNATURE\n99,,PRIVATE_ONLY\n77,دكتور آخر,PRIVATE_OTHER",mapOf("teacher" to 1),CatalogContext(scope))
  assertEquals(listOf(2,4),r.rows.map{it.sourceRow})
  assertEquals(listOf(mapOf("teacher" to "دكتور جديد"),mapOf("teacher" to "دكتور آخر")),r.rows.map{it.fields})
  assertTrue(r.rows.none{it.selected})
  assertEquals("structured-mapped-v1",r.source?.profileVersion)
  assertEquals(2,r.selectValid().plan().size)
 }
 @Test fun subjectsRequireExactUnambiguousTeacherAndRejectExistingSubject(){
  val csv="responsible,course\nدكتور نموذج,مادة جديدة\nدكتور مجهول,مادة أخرى\nدكتور نموذج,مادة نموذج"
  val cols=mapOf("teacher" to 0,"subject" to 1)
  val r=mapped(DraftKind.SUBJECTS,csv,cols)
  assertEquals(listOf(2),r.selectValid().plan().map{it.sourceRow})
  assertEquals("t",r.rows[0].teacherId)
  assertTrue(r.rows[1].issues.isNotEmpty());assertTrue(r.rows[2].issues.isNotEmpty())
  val ambiguous=mapped(DraftKind.SUBJECTS,csv,cols,context.copy(teachers=context.teachers+CatalogRef("t2","دكتور نموذج")))
  assertTrue(ambiguous.selectValid().rows.none{it.selected})
  assertThrows(IllegalArgumentException::class.java){ambiguous.toggle(2).plan()}
 }
 @Test fun timetableArabicDatesAndTimesNormalizeWithoutChangingRoomAndNames(){
  val cols=mapOf("room" to 0,"teacher" to 1,"subject" to 2,"end" to 3,"date" to 4,"start" to 5)
  val csv="مكان,محاضر,مقرر,إلى,يوم,من\n٠٠١,دكتور نموذج,مادة نموذج,٠٩:٠٠,٢٠٢٦-١٢-٠٥,٠٨:٠٠\n002,دكتور نموذج,مادة نموذج,25:00,2026-12-05,09:00"
  val r=mapped(DraftKind.TIMETABLE,csv,cols)
  val valid=r.selectValid().plan().single()
  assertEquals("2026-12-05",valid.fields["date"]);assertEquals("08:00",valid.fields["start"])
  assertEquals("09:00",valid.fields["end"]);assertEquals("٠٠١",valid.fields["room"])
  assertEquals("t",valid.teacherId);assertEquals("s",valid.subjectId)
  assertTrue(r.rows[1].issues.any{it.contains("وقت")})
  val fixed=r.edit(3,r.rows[1].fields+("end" to "١٠:٠٠"))
  assertEquals(2,fixed.selectValid().plan().size)
 }
 @Test fun missingRepeatedBlockedAndExtraColumnsRejected(){
  val h=listOf("مدرس","مقرر","grade","التوقيع")
  val maps=listOf(mapOf("teacher" to 0),mapOf("teacher" to 0,"subject" to 0),
   mapOf("teacher" to 0,"subject" to 2),mapOf("teacher" to 3,"subject" to 1),
   mapOf("teacher" to 0,"subject" to 5),mapOf("teacher" to 0,"subject" to 1,"term" to 2))
  for(m in maps)assertThrows(IllegalArgumentException::class.java){CatalogColumnMapping(m).checked(DraftKind.SUBJECTS,h)}
 }
 @Test fun mappedXlsxSkipsUnselectedNumericGradeAndPreservesSourceRow(){
  val out=ByteArrayOutputStream()
  ZipInputStream(blankStudentXlsxTemplate().inputStream()).use{input->
   ZipOutputStream(out).use{zip->
    while(true){
     val e=input.nextEntry?:break
     val bytes=input.readBytes()
     val content=if(e.name=="xl/worksheets/sheet1.xml")bytes.toString(Charsets.UTF_8)
      .replace("الاسم الكامل","عنوان المدرس").replace("الرقم الجامعي","grade")
      .replace("</sheetData>","<row r=\"3\"><c r=\"A3\" t=\"inlineStr\"><is><t>دكتور جديد</t></is></c><c r=\"B3\"><v>98.5</v></c></row></sheetData>").toByteArray()else bytes
     zip.putNextEntry(ZipEntry(e.name));zip.write(content);zip.closeEntry();input.closeEntry()
    }
   }
  }
  val d=CatalogMappingDraft.read(DraftKind.TEACHERS,CatalogContext(scope),out.toByteArray().inputStream(),"xlsx")
  assertEquals(listOf("عنوان المدرس","grade"),d.headers)
  val r=d.project(CatalogColumnMapping(mapOf("teacher" to 0)))
  assertEquals(3,r.rows.single().sourceRow);assertEquals(mapOf("teacher" to "دكتور جديد"),r.rows.single().fields)
 }
 @Test fun mappedDuplicatesAndAmbiguousSubjectsCannotSilentlyCommit(){
  val teacher=mapped(DraftKind.TEACHERS,"مدرس\nدكتور جديد\nدكتور جديد",mapOf("teacher" to 0),CatalogContext(scope))
  assertTrue(teacher.selectValid().rows.none{it.selected})
  assertThrows(IllegalArgumentException::class.java){teacher.toggle(2).toggle(3).plan()}
  val c=context.copy(subjects=context.subjects+CatalogRef("s2","مادة نموذج","t"))
  val r=mapped(DraftKind.TIMETABLE,"d,s,e,m,t,r\n2026-12-05,08:00,09:00,مادة نموذج,دكتور نموذج,001",
   mapOf("date" to 0,"start" to 1,"end" to 2,"subject" to 3,"teacher" to 4,"room" to 5),c)
  assertTrue(r.rows.single().issues.any{it.contains("المادة")})
  assertThrows(IllegalArgumentException::class.java){r.toggle(2).plan()}
 }
}
