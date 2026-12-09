package com.hader.attendance
import org.junit.Assert.*
import org.junit.Test

class StudentEligibilityTest{
 private val user=User("u","g","طالب",Rules.STUDENT,null,true,0)
 private val regular=Student("st","u","g","طالب","00042",true)
 private val restricted=regular.copy(enrollmentScope=StudentEligibility.SUBJECT_ONLY)
 private val term=AcademicTerm("term","g","Term","ACTIVE",0)
 private val subject=Subject("sub","term","teacher","Subject",true,"EXPLICIT")
 private val member=SubjectMembership("st","sub",10,20,"CARRYOVER")
 private fun eligible(s:Student=restricted,u:User?=user,sub:Subject=subject,t:AcademicTerm=term,at:Long=15,m:List<SubjectMembership> =listOf(member),groups:List<Subgroup> =emptyList(),groupMembers:List<StudentSubgroup> =emptyList())=
  StudentEligibility.eligible(s,u,sub,t,at,m,groups,groupMembers)
 @Test fun subjectOnlyRequiresCurrentExplicitMembershipEvenForAllGroup(){
  assertTrue(eligible());assertFalse(eligible(m=emptyList()))
  val unrelated=subject.copy(id="other",membershipMode="ALL_GROUP")
  assertFalse(eligible(sub=unrelated));assertTrue(eligible(s=regular,sub=unrelated))
  assertTrue(eligible(sub=subject.copy(membershipMode="ALL_GROUP")))
  assertTrue(eligible(sub=unrelated,m=listOf(member.copy(subjectId="other"))))
  assertFalse(eligible(sub=subject.copy(membershipMode="UNVERIFIED")))
 }
 @Test fun membershipPeriodsAreHalfOpenAndAmbiguityFailsClosed(){
  assertFalse(eligible(at=9));assertTrue(eligible(at=10));assertTrue(eligible(at=19));assertFalse(eligible(at=20))
  assertFalse(eligible(m=listOf(member,member.copy(validFrom=11))))
  assertFalse(eligible(m=listOf(member.copy(enrollmentType="UNKNOWN"))))
  assertFalse(eligible(s=regular,m=emptyList()))
 }
 @Test fun scopeActivityAndTermMustMatch(){
  assertFalse(eligible(s=restricted.copy(active=false)))
  assertFalse(eligible(s=restricted.copy(enrollmentScope="UNKNOWN")))
  assertFalse(eligible(u=user.copy(active=false)));assertFalse(eligible(u=user.copy(role=Rules.TEACHER)))
  assertFalse(eligible(u=user.copy(groupId="other")));assertFalse(eligible(u=null))
  assertFalse(eligible(t=term.copy(groupId="other")));assertFalse(eligible(t=term.copy(status="CLOSED")))
  assertFalse(eligible(sub=subject.copy(termId="other")));assertFalse(eligible(sub=subject.copy(active=false)))
 }
 @Test fun subgroupRestrictionRequiresMatchingEffectiveMembership(){
  val g=Subgroup("g1","term","Group","Group",true,0)
  val m=StudentSubgroup("st","g1",10,20)
  assertFalse(eligible(groups=listOf(g)));assertTrue(eligible(groups=listOf(g),groupMembers=listOf(m)))
  assertFalse(eligible(groups=listOf(g),groupMembers=listOf(m.copy(validUntil=15))))
  assertFalse(eligible(groups=listOf(g.copy(termId="other")),groupMembers=listOf(m)))
  assertFalse(eligible(groups=listOf(g.copy(active=false)),groupMembers=listOf(m)))
 }
}
