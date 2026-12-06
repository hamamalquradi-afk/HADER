package com.hader.attendance

// A temporary, allowlisted student projection. No exam fields, paths or source file
// contents are held in this review model; it is never serialized to disk or Bundle.
internal data class ReviewRow(val sourceRow:Int,val name:String,val number:String,val selected:Boolean=false)
internal data class ImportScope(val actorId:String,val groupId:String)
internal data class StudentReview(val scope:ImportScope,val rows:List<ReviewRow>,val existing:Set<String>,val source:ImportSourceMeta?=null){
 init{require(rows.size<=5000&&rows.map{it.sourceRow}.distinct().size==rows.size)}
 fun edit(row:Int,name:String,number:String)=copy(rows=rows.map{if(it.sourceRow==row)it.copy(name=name,number=number,selected=false) else it})
 fun toggle(row:Int)=copy(rows=rows.map{if(it.sourceRow==row)it.copy(selected=!it.selected) else it})
 fun clearSelection()=copy(rows=rows.map{it.copy(selected=false)})
 fun issues():Map<Int,List<String>> = StudentReviewRules.issues(rows,existing)
 fun selectValid():StudentReview {
  // Select only unambiguous rows; every duplicate is left for explicit review.
  val proposed=rows.map{it.copy(selected=true)}
  val invalid=StudentReviewRules.issues(proposed,existing)
  return copy(rows=proposed.map{if(invalid[it.sourceRow].orEmpty().isNotEmpty())it.copy(selected=false)else it})
 }
 fun plan():List<ImportRow>{
  val chosen=rows.filter{it.selected}
  require(chosen.isNotEmpty()){"حدد صفًا واحدًا على الأقل"}
  val invalid=StudentReviewRules.issues(chosen,existing)
  require(invalid.values.all{it.isEmpty()}){"صحح الصفوف المحددة أو استبعدها قبل الحفظ"}
  return chosen.map{ImportRow(Rules.name(it.name),Rules.universityId(it.number))}
 }
}
internal object StudentReviewRules{
 // Preserve the supplied ID exactly, including zeros. For duplicate detection,
 // equivalent decimal digits are compared across scripts; no guessing missing IDs.
 fun idKey(value:String):String=buildString{
  for(c in value.trim()){val d=Character.digit(c,10);append(if(d>=0)('0'.code+d).toChar() else c)}
 }
 fun issues(rows:List<ReviewRow>,existing:Set<String>):Map<Int,List<String>>{
  val occupied=existing.map(::idKey).toSet()
  val selectedCounts=rows.filter{it.selected}.groupingBy{idKey(it.number)}.eachCount()
  val allCounts=rows.groupingBy{idKey(it.number)}.eachCount()
  return rows.associate{r->
   val errors=mutableListOf<String>()
   val n=r.name.trim();val id=r.number.trim();val key=idKey(id)
   if(n.isEmpty()||n.length>200||n.any{it.isISOControl()||Character.getType(it)==Character.FORMAT.toInt()})errors.add("اسم ناقص أو غير صالح")
   // Numeric identifiers or explicit ASCII alphanumeric identifiers (must contain a digit).
   // Unsupported formats require manual correction, never truncation.
   if(id.isEmpty()||id.length>80||id.none{Character.digit(it,10)>=0}||
      id.any{Character.digit(it,10)<0&&it !in 'A'..'Z'&&it !in 'a'..'z'&&it!='-'&&it!='_'})errors.add("رقم جامعي ناقص أو غير صالح")
   if(key.isNotEmpty()&&key in occupied)errors.add("رقم موجود في المجموعة")
   val duplicates=if(r.selected)selectedCounts[key]?:0 else allCounts[key]?:0
   if(key.isNotEmpty()&&duplicates>1)errors.add("رقم مكرر في الكشف")
   r.sourceRow to errors.toList()
  }
 }
}
