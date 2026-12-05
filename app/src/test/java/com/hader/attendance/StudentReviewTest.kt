package com.hader.attendance
import org.junit.Assert.*
import org.junit.Test
class StudentReviewTest {
 private fun review(csv:String,existing:Set<String> = emptySet())=StudentReview(ImportScope("actor","group"),StudentImport.candidates(csv.byteInputStream(),"csv"),existing)
 @Test fun allowlistedProjectionAndExplicitSelection(){
  val p=review("الاسم,الرقم الجامعي,الدرجة,التوقيع\nطالب نموذج,00007,98,IGNORE")
  assertEquals(ReviewRow(2,"طالب نموذج","00007"),p.rows.single())
  assertThrows(IllegalArgumentException::class.java){p.plan()}
  assertEquals(listOf(ImportRow("طالب نموذج","00007")),p.selectValid().plan())
 }
 @Test fun missingFieldsRemainEditableAndRequireReselection(){
  val p=review("name,university_id\n,00007\nطالب آخر,")
  assertTrue(p.issues().values.all{it.isNotEmpty()})
  val fixed=p.edit(2,"طالب نموذج","00007").edit(3,"طالب آخر","00008")
  assertTrue(fixed.rows.none{it.selected})
  assertEquals(2,fixed.selectValid().plan().size)
 }
 @Test fun duplicateRowsNotSilentlyChosen(){
  val p=review("name,university_id\nطالب ألف,00007\nطالب باء,٠٠٠٠٧")
  assertTrue(p.selectValid().rows.none{it.selected})
  assertEquals("00007",p.toggle(2).plan().single().number)
  assertThrows(IllegalArgumentException::class.java){p.toggle(2).toggle(3).plan()}
 }
 @Test fun existingAndContaminatedIdRejected(){
  val p=review("name,university_id\nطالب ألف,00007\nطالب باء,98 00008\nطالب جيم,ABC",setOf("٠٠٠٠٧"))
  assertTrue(p.selectValid().rows.none{it.selected})
 }
 @Test fun ambiguousHeadersRejected(){
  assertThrows(IllegalArgumentException::class.java){review("name,الاسم,university_id\nA,B,01")}
 }
 @Test fun selectionAndEditDoNotMutateOriginal(){
  val p=review("name,university_id\nطالب ألف,00007\nطالب باء,00008").selectValid()
  val fixed=p.edit(2,"طالب معدل","00009")
  assertEquals(2,p.plan().size)
  assertEquals(listOf(ImportRow("طالب باء","00008")),fixed.plan())
  assertEquals(0,fixed.clearSelection().rows.count{it.selected})
 }
}
