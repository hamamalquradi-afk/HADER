package com.hader.attendance

/** Academic eligibility only. Device authentication and attendance acceptance remain separate. */
internal object StudentEligibility{
 const val GROUP_REGULAR="GROUP_REGULAR"
 const val SUBJECT_ONLY="SUBJECT_ONLY"
 fun effective(from:Long,until:Long?,at:Long)=from>=0&&at>=from&&(until==null||until>from&&at<until)
 fun eligible(student:Student,user:User?,subject:Subject,term:AcademicTerm,at:Long,
  memberships:List<SubjectMembership>,subgroups:List<Subgroup> =emptyList(),subgroupMemberships:List<StudentSubgroup> =emptyList()):Boolean{
  if(at<0||!student.active||user==null||!user.active||user.role!=Rules.STUDENT||user.id!=student.userId||
    user.groupId!=student.groupId||student.groupId!=term.groupId||subject.termId!=term.id||
    !subject.active||term.status!="ACTIVE"||subject.membershipMode !in setOf("EXPLICIT","ALL_GROUP")||
    student.enrollmentScope !in setOf(GROUP_REGULAR,SUBJECT_ONLY))return false
  val matching=memberships.filter{it.studentId==student.id&&it.subjectId==subject.id&&effective(it.validFrom,it.validUntil,at)}
  if(matching.size>1||matching.any{it.enrollmentType !in setOf("REGULAR","CARRYOVER")})return false
  if((student.enrollmentScope==SUBJECT_ONLY||subject.membershipMode=="EXPLICIT")&&matching.size!=1)return false
  if(subgroups.any{!it.active||it.termId!=term.id})return false
  return subgroups.isEmpty()||subgroups.any{g->
   subgroupMemberships.count{it.studentId==student.id&&it.subgroupId==g.id&&effective(it.validFrom,it.validUntil,at)}==1
  }
 }
}
