package com.hader.attendance
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
class CatalogDraftTest{
 private val c=CatalogContext(ImportScope("a","g"),"term",LocalDate.of(2026,12,5),listOf(CatalogRef("t","دكتور نموذج")),listOf(CatalogRef("s","مادة نموذج","t")))
 private fun read(kind:DraftKind,s:String,context:CatalogContext=c)=CatalogDraftReader.read(s.byteInputStream(),"csv",kind,context)
 @Test fun catalogTeacherExactAndUnknown(){
  val d=read(DraftKind.TEACHERS,"اسم الدكتور,grade\nدكتور نموذج,IGNORE\nدكتور آخر,IGNORE")
  assertEquals("t",d.rows[0].teacherId);assertTrue(d.rows[0].issues.isEmpty())
  assertNull(d.rows[1].teacherId);assertTrue(d.rows[1].issues.isNotEmpty());assertEquals(setOf("teacher"),d.rows[0].fields.keys)
 }
 @Test fun subjectAmbiguityAndMismatch(){
  val d=read(DraftKind.SUBJECTS,"subject,teacher\nمادة نموذج,دكتور نموذج\nمادة جديدة,دكتور نموذج")
  assertEquals("s",d.rows[0].subjectId);assertNull(d.rows[1].subjectId)
  val dup=c.copy(teachers=c.teachers+CatalogRef("t2","دكتور نموذج"))
  assertTrue(read(DraftKind.SUBJECTS,"subject,teacher\nمادة نموذج,دكتور نموذج",dup).rows.single().issues.isNotEmpty())
 }
 @Test fun timetableChecksWeekAndOverlap(){
  val d=read(DraftKind.TIMETABLE,"date,start,end,subject,teacher,room\n2026-12-05,08:00,10:00,مادة نموذج,دكتور نموذج,A\n2026-12-05,09:00,11:00,مادة نموذج,دكتور نموذج,B\n2026-12-11,12:00,13:00,مادة نموذج,دكتور نموذج,A")
  assertTrue(d.rows[0].issues.any{it.contains("تعارض")});assertTrue(d.rows[1].issues.any{it.contains("تعارض")})
  assertTrue(d.rows[2].issues.any{it.contains("تاريخ")})
 }
 @Test fun nonoverlappingSlotsAndLeadingZeros(){
  val d=read(DraftKind.TIMETABLE,"date,start,end,subject,teacher,room\n2026-12-05,08:00,09:00,مادة نموذج,دكتور نموذج,001\n2026-12-05,09:00,10:00,مادة نموذج,دكتور نموذج,002")
  assertTrue(d.rows.all{it.issues.isEmpty()});assertEquals("001",d.rows.first().fields["room"])
 }
 @Test fun missingOrAmbiguousHeaderBlocked(){
  assertThrows(IllegalArgumentException::class.java){read(DraftKind.TEACHERS,"teacher,الدكتور\nA,B")}
  assertThrows(IllegalArgumentException::class.java){read(DraftKind.SUBJECTS,"subject\nA")}
 }
}
