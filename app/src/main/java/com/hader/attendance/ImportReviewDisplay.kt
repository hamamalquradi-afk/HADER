package com.hader.attendance

import java.text.Normalizer
import java.util.Locale

// Display-only state. Never put query, rows or selection into a Bundle or logs.
internal enum class ReviewFilter(val label:String){
 ALL("جميع الصفوف"),VALID("الصفوف الصالحة"),ISSUES("غير الصالحة / تحتاج مراجعة"),
 DUPLICATE("الصفوف المكررة"),SELECTED("الصفوف المحددة"),UNSELECTED("الصفوف غير المحددة")
}
internal data class ReviewViewState(val filter:ReviewFilter=ReviewFilter.ALL,val query:String="")
internal data class ReviewDisplayRow(val sourceRow:Int,val fields:List<String>,val selected:Boolean,
 val issues:List<String>,val duplicate:Boolean)
internal data class ReviewDisplay(val visible:List<ReviewDisplayRow>,val total:Int,val selected:Int,val invalid:Int){
 val hidden get()=total-visible.size
 val unselected get()=total-selected
 val selectedVisible get()=visible.count{it.selected}
 val ids get()=visible.map{it.sourceRow}.toSet()
}
internal object ImportReviewDisplay {
 private val duplicateReasons=setOf("رقم مكرر في الكشف","اسم دكتور مكرر في الكشف","اسم مادة مكرر في الكشف","صف مكرر")
 // Only search keys are normalized. Source spelling/IDs and commit validation stay unchanged.
 internal fun searchKey(value:String):String=buildString{
  for(c in Normalizer.normalize(value,Normalizer.Form.NFKD).lowercase(Locale.ROOT)){
   val kind=Character.getType(c)
   if(kind==Character.NON_SPACING_MARK.toInt()||kind==Character.COMBINING_SPACING_MARK.toInt()||kind==Character.ENCLOSING_MARK.toInt()||c=='ـ')continue
   val digit=Character.digit(c,10)
   append(if(digit>=0)('0'.code+digit).toChar() else c)
  }
 }.trim()
 fun filter(rows:List<ReviewDisplayRow>,state:ReviewViewState):ReviewDisplay{
  val query=searchKey(state.query)
  val rowQuery=Regex("^(?:صف|row)\\s*:?\\s*([0-9]+)$").matchEntire(query)?.groupValues?.get(1)?.toIntOrNull()
  val visible=rows.filter{r->
   val status=when(state.filter){
    ReviewFilter.ALL->true
    ReviewFilter.VALID->r.issues.isEmpty()
    ReviewFilter.ISSUES->r.issues.isNotEmpty()
    ReviewFilter.DUPLICATE->r.duplicate
    ReviewFilter.SELECTED->r.selected
    ReviewFilter.UNSELECTED->!r.selected
   }
   status&&(query.isEmpty()||if(rowQuery!=null)r.sourceRow==rowQuery else
    r.sourceRow.toString()==query||r.fields.any{searchKey(it).contains(query)})
  }
  return ReviewDisplay(visible,rows.size,rows.count{it.selected},rows.count{it.issues.isNotEmpty()})
 }
 fun students(review:StudentReview):List<ReviewDisplayRow>{
  val issues=review.issues()
  val all=review.rows.groupingBy{StudentReviewRules.idKey(it.number)}.eachCount()
  return review.rows.map{r->
   val key=StudentReviewRules.idKey(r.number)
   ReviewDisplayRow(r.sourceRow,listOf(r.name,r.number),r.selected,issues[r.sourceRow].orEmpty(),key.isNotEmpty()&&(all[key]?:0)>1)
  }
 }
 fun catalog(review:CatalogReview):List<ReviewDisplayRow> = review.rows.map{
  ReviewDisplayRow(it.sourceRow,CatalogDraftReader.fields(review.draft.kind).map{key->it.fields[key].orEmpty()},it.selected,it.issues,it.issues.any{reason->reason in duplicateReasons})
 }
 // Conservative bulk selection: validate all candidates first; never silently select duplicates
 // by hiding their counterpart. Only visible IDs may change; final plan still validates all selected rows.
 fun selectVisible(review:StudentReview,ids:Set<Int>):StudentReview{
  val valid=review.selectValid().rows.filter{it.selected}.map{it.sourceRow}.toSet()
  return review.copy(rows=review.rows.map{if(it.sourceRow in ids)it.copy(selected=it.sourceRow in valid)else it})
 }
 fun selectVisible(review:CatalogReview,ids:Set<Int>):CatalogReview{
  val valid=review.selectValid().rows.filter{it.selected}.map{it.sourceRow}.toSet()
  return review.copy(draft=review.draft.copy(rows=review.rows.map{if(it.sourceRow in ids)it.copy(selected=it.sourceRow in valid)else it}))
 }
 fun clearVisible(review:StudentReview,ids:Set<Int>)=review.copy(rows=review.rows.map{if(it.sourceRow in ids)it.copy(selected=false)else it})
 fun clearVisible(review:CatalogReview,ids:Set<Int>)=review.copy(draft=review.draft.copy(rows=review.rows.map{if(it.sourceRow in ids)it.copy(selected=false)else it}))
}
