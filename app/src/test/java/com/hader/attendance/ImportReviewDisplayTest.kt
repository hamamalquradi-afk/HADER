package com.hader.attendance

import org.junit.Assert.*
import org.junit.Test

class ImportReviewDisplayTest {
 private val scope=ImportScope("actor","group")
 private fun roster()=StudentReview(scope,listOf(
  ReviewRow(2,"أحمد","00042"),ReviewRow(3,"طالب ثان","٠٠٠٤٢"),
  ReviewRow(4,"مُحَمَّد","00043",true),ReviewRow(5,"","00044"),ReviewRow(6,"طالب أخير","00045")
 ),emptySet())
 private fun show(r:StudentReview,f:ReviewFilter=ReviewFilter.ALL,q:String="")=ImportReviewDisplay.filter(ImportReviewDisplay.students(r),ReviewViewState(f,q))
 @Test fun actualStatusFiltersAndCounts(){
  val r=roster()
  assertEquals(setOf(2,3),show(r,ReviewFilter.DUPLICATE).ids)
  assertEquals(setOf(2,3,5),show(r,ReviewFilter.ISSUES).ids)
  assertEquals(setOf(4,6),show(r,ReviewFilter.VALID).ids)
  assertEquals(setOf(4),show(r,ReviewFilter.SELECTED).ids)
  val d=show(r,ReviewFilter.UNSELECTED)
  assertEquals(setOf(2,3,5,6),d.ids);assertEquals(5,d.total);assertEquals(1,d.selected);assertEquals(4,d.unselected);assertEquals(1,d.hidden)
 }
 @Test fun arabicSearchAndLeadingZerosAreDisplayOnly(){
  val r=roster()
  assertEquals(setOf(2),show(r,q="احمد").ids)
  assertEquals(setOf(4),show(r,q="محمد").ids)
  assertEquals(setOf(2,3),show(r,q="٠٠٠٤٢").ids)
  assertTrue(show(r,q="000042").ids.isEmpty())
  assertEquals("٠٠٠٤٢",r.rows[1].number)
 }
 @Test fun combinedFilterAndSourceRowSearch(){
  val r=roster()
  assertEquals(setOf(3),show(r,ReviewFilter.DUPLICATE,"صف ٣").ids)
  assertTrue(show(r,ReviewFilter.SELECTED,"row:3").ids.isEmpty())
  assertTrue(show(r,q="not present").visible.isEmpty())
 }
 @Test fun visibleBulkNeverChangesHiddenSelectionsOrSelectsHiddenDuplicate(){
  val r=roster()
  val a=ImportReviewDisplay.selectVisible(r,setOf(2,5,6))
  assertEquals(setOf(4,6),show(a,ReviewFilter.SELECTED).ids)
  assertEquals(listOf("00043","00045"),a.plan().map{it.number})
  val b=ImportReviewDisplay.clearVisible(a,setOf(6))
  assertEquals(setOf(4),show(b,ReviewFilter.SELECTED).ids)
  assertEquals(setOf(4),show(r,ReviewFilter.SELECTED).ids)
 }
 @Test fun editsRecomputeDuplicateAndPreserveOtherSelections(){
  val r=roster().edit(3,"طالب ثان","00046")
  assertTrue(show(r,ReviewFilter.DUPLICATE).ids.isEmpty())
  assertEquals(setOf(4),show(r,ReviewFilter.SELECTED).ids)
  assertEquals(setOf(2),show(r,ReviewFilter.VALID,"00042").ids)
  assertThrows(IllegalArgumentException::class.java){r.toggle(5).plan()}
 }
 @Test fun catalogFieldsAndBulkWorkForEveryKind(){
  for(kind in DraftKind.entries){
   val fields=CatalogDraftReader.fields(kind).associateWith{"مادة ٠٠٧"}
   val rows=listOf(CatalogCandidate(2,fields,issues=listOf("صف مكرر")),CatalogCandidate(3,fields,selected=true))
   val review=CatalogReview(CatalogDraft(kind,CatalogContext(scope),rows))
   val all=ImportReviewDisplay.catalog(review)
   assertEquals(setOf(2,3),ImportReviewDisplay.filter(all,ReviewViewState(query="007")).ids)
   assertEquals(setOf(2),ImportReviewDisplay.filter(all,ReviewViewState(ReviewFilter.DUPLICATE)).ids)
   assertEquals(listOf(false,true),ImportReviewDisplay.clearVisible(review,setOf(2)).rows.map{it.selected})
  }
  val review=CatalogReview(CatalogDraftReader.read("teacher\nدكتور أول\nدكتور ثان\nدكتور ثان\nدكتور ثالث".byteInputStream(),"csv",DraftKind.TEACHERS,CatalogContext(scope),true)).toggle(5)
  val selected=ImportReviewDisplay.selectVisible(review,setOf(2,3))
  assertEquals(setOf(2,5),selected.rows.filter{it.selected}.map{it.sourceRow}.toSet())
  assertEquals(2,selected.plan().size)
 }
 @Test fun fiveHundredSyntheticRowsRemainStableAcrossFilters(){
  val r=StudentReview(scope,(1..500).map{ReviewRow(it+1,"طالب اصطناعي "+it,it.toString().padStart(6,'0'),it%2==0)},emptySet())
  val start=System.nanoTime()
  val snapshot=ImportReviewDisplay.students(r)
  repeat(20){
   assertEquals(250,ImportReviewDisplay.filter(snapshot,ReviewViewState(ReviewFilter.SELECTED,"طالب")).visible.size)
   assertEquals(1,ImportReviewDisplay.filter(snapshot,ReviewViewState(query="000500")).visible.size)
  }
  val ms=(System.nanoTime()-start)/1000000
  println("Synthetic roster 500 rows; 40 filters elapsed ms="+ms)
  assertEquals(500,r.rows.size);assertEquals(250,r.rows.count{it.selected})
 }
}
