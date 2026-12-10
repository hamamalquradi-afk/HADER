package com.hader.attendance
import org.junit.Assert.*
import org.junit.Test
class SubjectCandidateRulesTest{
 @Test fun membershipTypesNeverBecomeGroupRosterKinds(){
  assertEquals("REGULAR",SubjectCandidateRules.type(SubjectCandidateRules.kind("REGULAR")))
  assertEquals("CARRYOVER",SubjectCandidateRules.type(SubjectCandidateRules.kind("CARRYOVER")))
  assertThrows(IllegalArgumentException::class.java){SubjectCandidateRules.type("STUDENT_CANDIDATES")}
  assertThrows(IllegalArgumentException::class.java){SubjectCandidateRules.kind("ALL_GROUP")}
 }
 @Test fun explicitDraftSelectionKeepsOriginalRowsAndIds(){
  val r=StudentReview(ImportScope("a","g"),listOf(ReviewRow(2,"طالب","00042",true),ReviewRow(3,"مرشح","٠٠٠٤٢"),ReviewRow(4,"مستبعد","00043")),emptySet())
  val chosen=setOf(3)
  val drafts=CandidateRules.eligible(r).filter{it.sourceRow in chosen}
  assertEquals(listOf(ReviewRow(3,"مرشح","٠٠٠٤٢")),drafts)
  assertEquals("00042",StudentReviewRules.idKey(drafts.single().number))
  assertEquals(listOf(ImportRow("طالب","00042")),r.plan())
 }
}
