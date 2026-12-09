package com.hader.attendance
internal data class SubjectMappingDraft(val subject:Subject,val type:String,val draft:StudentMappingDraft)
internal data class SubjectCandidateReview(val subject:Subject,val type:String,val review:StudentReview)
internal data class SubjectCandidate(val scope:ImportScope,val subject:Subject,val item:ImportItem,val type:String)
internal object SubjectCandidateRules{
 fun kind(type:String)=when(type){"REGULAR"->"SUBJECT_REGULAR_CANDIDATES";"CARRYOVER"->"SUBJECT_CARRYOVER_CANDIDATES";else->throw IllegalArgumentException("نوع عضوية غير صالح")}
 fun type(kind:String)=when(kind){"SUBJECT_REGULAR_CANDIDATES"->"REGULAR";"SUBJECT_CARRYOVER_CANDIDATES"->"CARRYOVER";else->throw IllegalArgumentException("نوع كشف غير صالح")}
}
