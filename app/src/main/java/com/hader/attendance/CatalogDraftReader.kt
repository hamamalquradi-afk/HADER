package com.hader.attendance

import java.io.InputStream
import java.time.LocalDate
import java.util.Locale

/** Read-only staging for future catalog/timetable review. No database, user creation,
 * role grants, inferred identities or write/approval API. The caller must supply
 * an authorized group/term catalog; a future UI must recheck it at confirmation. */
internal enum class DraftKind { TEACHERS,SUBJECTS,TIMETABLE }
internal data class CatalogRef(val id:String,val name:String,val teacherId:String?=null)
internal data class CatalogContext(val scope:ImportScope,val termId:String?=null,val weekStart:LocalDate?=null,
 val teachers:List<CatalogRef> = emptyList(),val subjects:List<CatalogRef> = emptyList(),
 val schedule:WeeklySchedule?=null,val existingLectures:List<Lecture> = emptyList(),
 val allTeachers:List<CatalogRef> = teachers,val allSubjects:List<CatalogRef> = subjects,
 val teacherLinks:Map<String,Set<String>> = emptyMap(),val ownerCanPropose:Boolean=false,val activeRooms:List<CatalogRef> = emptyList()){
 fun teacherLinked(subject:CatalogRef,teacherId:String)=subject.teacherId==teacherId||teacherId in teacherLinks[subject.id].orEmpty()
}
internal data class CatalogCandidate(val sourceRow:Int,val fields:Map<String,String>,
 val teacherId:String?=null,val subjectId:String?=null,val issues:List<String> = emptyList(),val selected:Boolean=false)
internal data class CatalogDraft(val kind:DraftKind,val context:CatalogContext,val rows:List<CatalogCandidate>)
internal object CatalogDraftReader {
 private val aliases=mapOf(
  "teacher" to setOf("teacher","teacher_name","اسم الدكتور","الدكتور"),
  "subject" to setOf("subject","subject_name","اسم المادة","المادة"),
  "date" to setOf("date","التاريخ"),"start" to setOf("start","البداية"),
  "end" to setOf("end","النهاية"),"room" to setOf("room","القاعة"))
 fun read(input:InputStream,format:String,kind:DraftKind,context:CatalogContext,allowCreate:Boolean=false,mapping:CatalogColumnMapping?=null):CatalogDraft{
  val table=if(mapping==null)StudentImport.readTable(input,format) else StudentImport.readMappedCatalogTable(input,format){mapping.checked(kind,it).values.toSet()}
  val fields=fields(kind)
  if(kind!=DraftKind.TEACHERS)require(!context.termId.isNullOrBlank()){"حدد الفصل الدراسي"}
  if(kind==DraftKind.TIMETABLE){val w=requireNotNull(context.weekStart);require(Rules.week(w)==w){"حدد تاريخ السبت"}}
  val header=table.first().map{it.trim().lowercase(Locale.ROOT)}
  val columns=mapping?.checked(kind,table.first())?:fields.associateWith{field->
   val matches=header.indices.filter{header[it] in aliases.getValue(field)}
   require(matches.size==1){"عمود ناقص أو ملتبس: "+field};matches.single()
  }
  val raw=table.drop(1).mapIndexedNotNull{i,line->
   val values=columns.mapValues{(_,col)->line.getOrElse(col){""}.trim()}
   if(if(mapping==null)line.all{it.isBlank()} else values.values.all{it.isBlank()})null
   else CatalogCandidate(i+2,if(mapping==null)values else CatalogColumnMapping.canonicalFields(values))
  }
  return CatalogDraft(kind,context,validate(kind,context,raw,allowCreate))
 }
 fun fields(kind:DraftKind)=when(kind){DraftKind.TEACHERS->listOf("teacher");DraftKind.SUBJECTS->listOf("subject","teacher")
   DraftKind.TIMETABLE->listOf("date","start","end","subject","teacher","room")}
 private fun exact(refs:List<CatalogRef>,name:String)=refs.filter{it.name.trim()==name}
 private fun validName(value:String)=value.isNotBlank()&&value.length<=200&&value.none{it.isISOControl()||Character.getType(it)==Character.FORMAT.toInt()}
 private fun minute(s:String):Int?=try{
  if(!s.matches(Regex("[0-9]{2}:[0-9]{2}")))null else Rules.minute(s)
 }catch(_:IllegalArgumentException){null}
 private fun date(s:String):LocalDate?=try{LocalDate.parse(s)}catch(_:java.time.DateTimeException){null}
 internal fun validate(kind:DraftKind,c:CatalogContext,raw:List<CatalogCandidate>,allowCreate:Boolean=false,allowJoint:Boolean=false):List<CatalogCandidate>{
  val counts=raw.groupingBy{it.fields}.eachCount()
  val names=raw.groupingBy{Rules.normalized(it.fields[if(kind==DraftKind.TEACHERS)"teacher" else "subject"].orEmpty())}.eachCount()
  val rows=raw.map{r->
   val errors=mutableListOf<String>()
   val teacher=r.fields["teacher"].orEmpty()
   val subject=r.fields["subject"].orEmpty()
   val ts=exact(c.teachers,teacher)
   val teacherId=ts.singleOrNull()?.id
   if(!validName(teacher))errors.add("اسم الدكتور ناقص أو غير صالح")
   if(ts.size>1)errors.add("أكثر من دكتور مطابق؛ اختر الهوية")
   if(ts.isEmpty()&&!(allowCreate&&kind==DraftKind.TEACHERS))errors.add("الدكتور غير مرتبط؛ يلزم تأكيد مستقل")
   if(allowCreate&&kind==DraftKind.TEACHERS){
    if(c.teachers.any{Rules.normalized(it.name)==Rules.normalized(teacher)})errors.add("اسم دكتور موجود أو مشابه؛ راجع الهوية")
    if((names[Rules.normalized(teacher)]?:0)>1)errors.add("اسم دكتور مكرر في الكشف")
   }
   var subjectId:String?=null
   if(kind!=DraftKind.TEACHERS){
    if(!validName(subject))errors.add("اسم المادة ناقص أو غير صالح")
    val ss=exact(c.subjects,subject)
    if(allowCreate&&kind==DraftKind.SUBJECTS){
     if(c.subjects.any{Rules.normalized(it.name)==Rules.normalized(subject)})errors.add("مادة موجودة أو مشابهة في الفصل")
     if((names[Rules.normalized(subject)]?:0)>1)errors.add("اسم مادة مكرر في الكشف")
     if(teacherId==null)errors.add("اختر اسم دكتور موجود ومطابق")
    }else if(ss.size!=1)errors.add("المادة تحتاج ربطًا أو تحديدًا")
    else if(teacherId==null||!c.teacherLinked(ss.single(),teacherId))errors.add("ربط المادة بالدكتور غير مؤكد")
    else subjectId=ss.single().id
   }
   if(kind==DraftKind.TIMETABLE){
    val day=date(r.fields["date"].orEmpty());val start=minute(r.fields["start"].orEmpty());val end=minute(r.fields["end"].orEmpty())
    val week=requireNotNull(c.weekStart)
    if(day==null)errors.add("تاريخ غير صالح؛ استخدم YYYY-MM-DD")
    else if(!Rules.validDay(week,day))errors.add("التاريخ خارج أسبوع المسودة: "+week+" إلى "+week.plusDays(5))
    if(start==null||end==null||start>=end)errors.add("وقت غير صالح؛ استخدم HH:mm")
    val room=r.fields["room"].orEmpty();if(!validName(room)||room.length>100)errors.add("القاعة تحتاج تحديدًا (100 حرف كحد أقصى)")
    if(day!=null&&start!=null&&end!=null&&c.existingLectures.any{
      it.status!="CANCELLED"&&it.date==day.toString()&&Rules.overlap(start,end,it.startMinute,it.endMinute)
    })errors.add("تعارض مع محاضرة موجودة في المسودة")
   }
   if((counts[r.fields]?:0)>1)errors.add("صف مكرر")
   r.copy(teacherId=teacherId,subjectId=subjectId,issues=errors)
  }
  if(kind!=DraftKind.TIMETABLE)return rows
  // Schema 3 does not model subgroup assignments. Conservatively flag every
  // intersecting interval on the same day, with no auto-approval or merging.
  val conflicts=mutableSetOf<Int>()
  val eventRows=if(allowJoint)rows.groupBy{it.fields-"teacher"}.values else rows.map{listOf(it)}
  val members=eventRows.associate{it.first().sourceRow to it.map(CatalogCandidate::sourceRow)}
  val dated=eventRows.map{it.first()}.groupBy{it.fields["date"]}
  for(group in dated.values){
   val sorted=group.mapNotNull{r->
    val s=minute(r.fields["start"].orEmpty());val e=minute(r.fields["end"].orEmpty())
    if(s==null||e==null||s>=e)null else Triple(r,s,e)
   }.sortedBy{it.second}
   var maxEnd=-1;var maxRow:Int?=null
   for((r,s,e) in sorted){
    if(s<maxEnd){conflicts.add(r.sourceRow);maxRow?.let{conflicts.add(it)}}
    if(e>maxEnd){maxEnd=e;maxRow=r.sourceRow}
   }
  }
  val conflictingRows=conflicts.flatMap{members.getValue(it)}.toSet()
  return rows.map{if(it.sourceRow in conflictingRows)it.copy(issues=it.issues+"تعارض وقت؛ يحتاج مراجعة")else it}
 }
}
