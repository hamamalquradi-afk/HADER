package com.hader.attendance

internal data class AcademicAssignmentChoice(val teacherId:String,val roomId:String,val subgroupId:String?)

/** Only explicitly resolved academic assignments. Nonacademic events need
 * nullable academic references in a later additive schema; never fabricate them. */
internal data class AcademicEditorState(val actorId:String,val lecture:Lecture,val weekStart:String,val teachers:List<Teacher>,val rooms:List<RoomRecord>,val groups:List<Subgroup>,val assignments:List<LectureAssignment>)
internal object AcademicAssignments {
 fun isLegacy(l:Lecture,rows:List<LectureAssignment>)=
  l.eventType=="LECTURE"&&l.title==null&&rows.singleOrNull()?.let{it.id==l.id&&it.teacherId==l.teacherId&&it.subgroupId==null&&it.subgroupLabelSnapshot==null}==true
 fun validate(d:HaderDao,l:Lecture,s:WeeklySchedule,g:String,rows:List<LectureAssignment>,active:Boolean):List<LectureAssignment>{
  val fail="تعيين المحاضرة غير مدعوم"
  require(rows.size in 1..32&&rows.all{it.lectureId==l.id}&&rows.map{it.id}.distinct().size==rows.size){fail}
  if(isLegacy(l,rows))return rows
  require(l.eventType in setOf("LECTURE","EXAM")&&rows.any{it.teacherId==l.teacherId}&&
   rows.map{Triple(it.teacherId,it.roomId,it.subgroupId)}.distinct().size==rows.size&&
   (rows.all{it.subgroupId==null}||rows.all{it.subgroupId!=null})){fail}
  require(rows.any{it.teacherId==l.teacherId&&it.roomId?.let{r->d.room(r)?.labelKey}==l.room.trim(' ')}){fail}
  rows.forEach{a->
   val teacher=requireNotNull(a.teacherId?.let{d.teacher(it)}){fail}
   val room=requireNotNull(a.roomId?.let{d.room(it)}){fail}
   require(teacher.groupId==g&&room.groupId==g){fail}
   val group=a.subgroupId?.let{requireNotNull(d.subgroup(it)){fail}}
   require(group==null||group.termId==s.termId){fail}
   if(active){
    require(teacher.active&&room.active&&(group==null||group.active)){fail}
    require(d.subjectTeachers(l.subjectId).any{it.teacherId==teacher.id&&it.validUntil==null}){fail}
   }
  }
  return rows
 }
 /** Distinct subgroup IDs do not prove distinct audiences. Resolve the known
  * effective regular students and fail conservatively on empty/unknown sets. */
 fun audience(d:HaderDao,term:AcademicTerm,rows:List<ScheduleRevisionDiff.Row>,at:Long):Map<String,Set<String>?>{
  val students=d.students(term.groupId).filter{it.active&&d.user(it.userId)?.let{u->u.active&&u.role==Rules.STUDENT}==true}.associateBy{it.id}
  val cache=mutableMapOf<String,Set<String>?>()
  fun members(id:String):Set<String>?{
   if(cache.containsKey(id))return cache[id]
   val group=d.subgroup(id)
   val result=if(group==null||!group.active||group.termId!=term.id)null else d.subgroupHistory(id).filter{
    StudentEligibility.effective(it.validFrom,it.validUntil,at)&&students[it.studentId]?.enrollmentScope==StudentEligibility.GROUP_REGULAR
   }.map{it.studentId}.toSet().takeIf{it.isNotEmpty()}
   cache[id]=result;return result
  }
  return rows.associate{row->
   val groups=row.assignments.map{it.subgroupId}
   val resolved=if(groups.isEmpty()||groups.any{it==null})null else groups.filterNotNull().distinct().map{members(it)}
   row.lecture.id to if(resolved==null||resolved.any{it==null})null else resolved.filterNotNull().flatten().toSet()
  }
 }
}
