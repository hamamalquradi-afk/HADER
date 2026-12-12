package com.hader.attendance
/** Explicit selection, no writes from parsing, editing or rendering. */
internal data class CatalogReview(val draft:CatalogDraft,val source:ImportSourceMeta?=null){
 val rows get()=draft.rows
 private fun validated(rows:List<CatalogCandidate>)=CatalogDraftReader.validate(draft.kind,draft.context,rows,true)
 fun edit(sourceRow:Int,fields:Map<String,String>):CatalogReview{
  require(fields.keys==CatalogDraftReader.fields(draft.kind).toSet())
  return copy(draft=draft.copy(rows=validated(rows.map{
   if(it.sourceRow==sourceRow)it.copy(fields=if(source?.profileVersion=="structured-mapped-v1")CatalogColumnMapping.canonicalFields(fields)else fields.mapValues{v->v.value.trim()},selected=false)else it
  })))
 }
 fun toggle(sourceRow:Int)=copy(draft=draft.copy(rows=rows.map{if(it.sourceRow==sourceRow)it.copy(selected=!it.selected)else it}))
 fun clear()=copy(draft=draft.copy(rows=rows.map{it.copy(selected=false)}))
 fun selectValid()=copy(draft=draft.copy(rows=validated(rows).map{it.copy(selected=it.issues.isEmpty())}))
 fun plan(allowJoint:Boolean=false):List<CatalogCandidate>{
  val chosen=rows.filter{it.selected}
  require(chosen.size in 1..5000){"حدد صفًا واحدًا على الأقل"}
  val checked=CatalogDraftReader.validate(draft.kind,draft.context,chosen,true,allowJoint)
  require(checked.all{it.issues.isEmpty()}){"صحح الصفوف المحددة أو استبعدها"}
  return checked
 }
}
