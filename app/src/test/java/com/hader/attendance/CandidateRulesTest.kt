package com.hader.attendance

import org.junit.Assert.*
import org.junit.Test

class CandidateRulesTest{
 @Test fun candidateNamesAndProposedIdsAreMinimized(){
  assertEquals("طالب اصطناعي",CandidateRules.nameOrNull(" طالب اصطناعي "))
  assertNull(CandidateRules.nameOrNull("اسم\nخاص"))
  assertNull(CandidateRules.nameOrNull(" "))
  assertEquals("٠٠٠٤٢",CandidateRules.proposedId("٠٠٠٤٢"))
  assertNull(CandidateRules.proposedId("98 00042"))
  assertNull(CandidateRules.proposedId("=PRIVATE"))
  assertNull(CandidateRules.proposedId(""))
 }
 @Test fun fixedReasonCodesDoNotLeakValues(){
  assertEquals("MISSING_ID",CandidateRules.reason("",emptySet()))
  assertEquals("INVALID_ID",CandidateRules.reason("PRIVATE_GRADE",emptySet()))
  assertEquals("EXISTING_ID",CandidateRules.reason("٠٠٠٤٢",setOf("00042")))
  assertEquals("DUPLICATE_ID",CandidateRules.reason("00042",emptySet(),true))
  assertEquals("UNVERIFIED_ID",CandidateRules.reason("00042",emptySet()))
 }
 @Test fun onlyUnselectedNamedRowsCanBeSavedAsDrafts(){
  val r=StudentReview(ImportScope("a","g"),listOf(ReviewRow(2,"طالب أول","00042",true),
   ReviewRow(3,"طالب ثان",""),ReviewRow(4,"","00043"),ReviewRow(5,"طالب آخر","00042")),emptySet())
  assertEquals(listOf(3,5),CandidateRules.eligible(r).map{it.sourceRow})
  assertEquals(listOf(2),r.rows.filter{it.selected}.map{it.sourceRow})
 }
 @Test fun verifiedIdentityIsNotInferredAndSearchPreservesOriginalDigits(){
  assertThrows(IllegalArgumentException::class.java){CandidateRules.verified("طالب","")}
  assertThrows(IllegalArgumentException::class.java){CandidateRules.verified("طالب","unknown")}
  assertEquals(ImportRow("طالب","00042"),CandidateRules.verified("طالب","00042"))
  val i=ImportItem("i","b",null,2,null,"UNRESOLVED","UNVERIFIED_ID","مُحَمَّد","00042",null,null,null,null,null,null,null)
  assertTrue(CandidateRules.matches(i,"محمد",null));assertTrue(CandidateRules.matches(i,"٠٠٠٤٢","UNVERIFIED_ID"))
  assertFalse(CandidateRules.matches(i,"000042",null));assertFalse(CandidateRules.matches(i,"","MISSING_ID"))
 }
}
