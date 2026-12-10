package com.hader.attendance

/** Internal IDs never become university IDs. Candidate records are not Students or Users. */
internal data class UnresolvedCandidate(val scope:ImportScope,val item:ImportItem,val batchCreatedAt:Long)
internal data class CandidateSaveResult(val committed:Int,val drafts:Int)
internal object CandidateRules {
 fun nameOrNull(value:String):String?=value.trim().takeIf{it.isNotEmpty()&&it.length<=200&&it.none{c->c.isISOControl()||Character.getType(c)==Character.FORMAT.toInt()}}
 fun proposedId(value:String):String?{
  val id=value.trim()
  return id.takeIf{StudentReviewRules.issues(listOf(ReviewRow(1,"مرشح",id)),emptySet()).getValue(1).isEmpty()}
 }
 fun reason(number:String,existing:Set<String>,duplicate:Boolean=false):String=when{
  number.isBlank()->"MISSING_ID"
  proposedId(number)==null->"INVALID_ID"
  existing.any{StudentReviewRules.idKey(it)==StudentReviewRules.idKey(number)}->"EXISTING_ID"
  duplicate->"DUPLICATE_ID"
  else->"UNVERIFIED_ID"
 }
 fun label(reason:String?)=when(reason){
  "MISSING_ID"->"رقم جامعي مفقود";"INVALID_ID"->"رقم جامعي غير صالح"
  "EXISTING_ID"->"رقم موجود؛ تحقق من الهوية";"DUPLICATE_ID"->"رقم مكرر في الكشف"
  else->"هوية تحتاج تحققًا"
 }
 fun eligible(review:StudentReview)=review.rows.filter{!it.selected&&nameOrNull(it.name)!=null}
 fun matches(item:ImportItem,query:String,reason:String?):Boolean{
  val q=ImportReviewDisplay.searchKey(query)
  return (reason==null||item.reasonCode==reason)&&(q.isEmpty()||listOf(item.candidateName.orEmpty(),item.candidateNumber.orEmpty(),item.sourceRow?.toString().orEmpty()).any{ImportReviewDisplay.searchKey(it).contains(q)})
 }
 fun verified(name:String,number:String):ImportRow{
  require(nameOrNull(name)!=null&&proposedId(number)!=null){"أدخل اسمًا ورقمًا جامعيًا صالحين بعد التحقق من الهوية"}
  return ImportRow(name.trim(),number.trim())
 }
}
