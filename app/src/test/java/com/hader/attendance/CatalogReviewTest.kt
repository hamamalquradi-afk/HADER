package com.hader.attendance
import org.junit.Assert.*
import org.junit.Test
class CatalogReviewTest {
 private fun review(s:String)=CatalogReview(CatalogDraftReader.read(s.byteInputStream(),"csv",DraftKind.TEACHERS,CatalogContext(ImportScope("a","g")),true))
 @Test fun selectionAndEdit(){
  val p=review("teacher,grade\nدكتور ألف,IGNORE\n,98")
  assertThrows(IllegalArgumentException::class.java){p.plan()}
  assertEquals(1,p.selectValid().plan().size)
  val fixed=p.edit(3,mapOf("teacher" to "دكتور باء"))
  assertEquals(2,fixed.selectValid().plan().size)
  assertEquals(setOf("teacher"),fixed.rows.first().fields.keys)
 }
 @Test fun duplicateRowsRequireExplicitSelection(){
  val p=review("teacher\nدكتور ألف\nدكتور ألف")
  assertTrue(p.selectValid().rows.none{it.selected})
  assertEquals(1,p.toggle(2).plan().size)
  assertThrows(IllegalArgumentException::class.java){p.toggle(2).toggle(3).plan()}
 }
}
