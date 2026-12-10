package com.hader.attendance

import org.json.JSONArray
import org.json.JSONObject

/** V5 preserves exact historical labels and room identity for the supported
 * single-assignment projection. Advanced audience/assignment layouts fail closed
 * until role-aware projection and readers are implemented. */
internal object EnrollmentHistory {
 fun nullableString(v:JSONObject,k:String):String? {
  require(v.has(k))
  return if(v.isNull(k))null else v.getString(k).also{require(it.length<=200)}
 }
 fun nullableLong(v:JSONObject,k:String):Long? {
  require(v.has(k))
  return if(v.isNull(k))null else v.getLong(k)
 }
 private fun obj(vararg values:Pair<String,Any?>)=JSONObject().apply{values.forEach{(k,v)->put(k,v?:JSONObject.NULL)}}
 private fun rows(j:JSONObject,k:String):List<JSONObject>{
  val a=j.getJSONArray(k);require(a.length()<=5000);return (0 until a.length()).map{a.getJSONObject(it)}
 }
 fun export(d:HaderDao,g:String,lectures:List<Lecture>,j:JSONObject,projected:Map<String,List<LectureAssignment>>?=null){
  val assignments=if(projected!=null)lectures.flatMap{requireNotNull(projected[it.id])}else lectures.map{l->
   val a=requireNotNull(d.lectureAssignments(l.id).singleOrNull()){"التعيينات المتعددة تحتاج إسقاط تسجيل متوافقًا"}
   require(l.eventType=="LECTURE"&&l.title==null&&a.id==l.id&&a.teacherId==l.teacherId&&a.subgroupId==null&&a.subgroupLabelSnapshot==null){"تعيين أو جمهور غير مدعوم في التسجيل؛ لم يصدر تفويض ناقص"}
   a
  }
  require(assignments.size<=5000){"بيانات التعيينات كبيرة"}
  val rooms=assignments.mapNotNull{it.roomId}.distinct().map{requireNotNull(d.room(it)).also{r->require(r.groupId==g)}}
  j.put("rooms",JSONArray(rooms.map{obj("id" to it.id,"label" to it.label,"labelKey" to it.labelKey,"active" to it.active,"createdAt" to it.createdAt)}))
  j.put("assignments",JSONArray(assignments.map{obj("id" to it.id,"lectureId" to it.lectureId,"teacherId" to it.teacherId,"roomId" to it.roomId,"subgroupId" to it.subgroupId,"teacherLabelSnapshot" to it.teacherLabelSnapshot,"roomLabelSnapshot" to it.roomLabelSnapshot,"subgroupLabelSnapshot" to it.subgroupLabelSnapshot)}))
 }
 fun installRooms(d:HaderDao,g:String,j:JSONObject){
  rows(j,"rooms").forEach{v->
   val label=Rules.name(v.getString("label"))
   require(label==v.getString("labelKey")&&v.getLong("createdAt")>=0)
   d.room(RoomRecord(v.getString("id"),g,label,label,v.getBoolean("active"),v.getLong("createdAt")))
  }
 }
 fun installAssignments(d:HaderDao,g:String,j:JSONObject,lectureIds:Set<String>,recipient:User?=null,at:Long=System.currentTimeMillis()){
  val assignments=rows(j,"assignments")
  if(recipient!=null){
   installAdvanced(d,g,j,lectureIds,recipient,at);return
  }
  require(assignments.size==lectureIds.size&&assignments.map{it.getString("lectureId")}.toSet()==lectureIds)
  val roomIds=rows(j,"rooms").map{it.getString("id")}.toSet()
  require(assignments.mapNotNull{nullableString(it,"roomId")}.toSet()==roomIds)
  assignments.forEach{v->
   val l=requireNotNull(d.lecture(v.getString("lectureId")))
   val room=nullableString(v,"roomId")
   require(v.getString("id")==l.id&&v.getString("teacherId")==l.teacherId&&nullableString(v,"subgroupId")==null&&nullableString(v,"subgroupLabelSnapshot")==null)
   require(room==null||d.room(room)?.groupId==g)
   val generated=d.lectureAssignments(l.id).single()
   d.deleteEnrollmentAssignment(generated)
   d.enrollmentAssignment(LectureAssignment(l.id,l.id,l.teacherId,room,null,nullableString(v,"teacherLabelSnapshot"),nullableString(v,"roomLabelSnapshot"),null))
  }
  // Compatibility insertion may generate rooms from legacy display text. Keep
  // only signed resource identities, not synthetic unreferenced aliases.
  d.rooms(g).filter{it.id !in roomIds}.forEach{require(d.deleteUnusedEnrollmentRoom(it.id)==1)}
 }
 private fun installAdvanced(d:HaderDao,g:String,j:JSONObject,lectureIds:Set<String>,u:User,at:Long){
  val supplied=rows(j,"assignments")
  require(supplied.map{it.getString("id")}.distinct().size==supplied.size&&supplied.map{it.getString("lectureId")}.toSet()==lectureIds)
  val roomIds=rows(j,"rooms").map{it.getString("id")}.toSet()
  require(supplied.mapNotNull{nullableString(it,"roomId")}.toSet()==roomIds)
  val byLecture=supplied.groupBy{it.getString("lectureId")}
  byLecture.forEach{(id,wire)->
   val l=requireNotNull(d.lecture(id));val schedule=requireNotNull(d.schedule(l.scheduleId));val term=requireNotNull(d.term(schedule.termId));val subject=requireNotNull(d.subject(l.subjectId))
   val assignments=wire.map{v->LectureAssignment(v.getString("id"),id,nullableString(v,"teacherId"),nullableString(v,"roomId"),nullableString(v,"subgroupId"),nullableString(v,"teacherLabelSnapshot"),nullableString(v,"roomLabelSnapshot"),nullableString(v,"subgroupLabelSnapshot"))}
   require(l.title==null)
   AcademicAssignments.validate(d,l,schedule,g,assignments,false)
   require(assignments.all{row->
    (row.teacherId==null||d.teacher(row.teacherId)?.groupId==g)&&(row.roomId==null||row.roomId in roomIds&&d.room(row.roomId)?.groupId==g)&&
    (row.subgroupId==null||d.subgroup(row.subgroupId)?.termId==term.id)
   })
   require(u.role!=Rules.TEACHER||assignments.all{it.teacherId==d.teacherForUser(u.id)?.id})
   if(u.role==Rules.STUDENT){
    val student=requireNotNull(d.studentForUser(u.id))
    val legacy=AcademicAssignments.isLegacy(l,assignments)
    if(!(legacy&&student.enrollmentScope==StudentEligibility.GROUP_REGULAR&&subject.membershipMode=="UNVERIFIED")){
     require(assignments.all{row->
      val groups=row.subgroupId?.let{listOf(requireNotNull(d.subgroup(it)))}.orEmpty()
      StudentEligibility.eligible(student,u,subject,term,at,d.membershipHistory(subject.id),groups,groups.flatMap{d.subgroupHistory(it.id)})
     }){"جمهور التسجيل غير مصرح به"}
    }
   }
   d.lectureAssignments(l.id).forEach{d.deleteEnrollmentAssignment(it)}
   assignments.forEach{d.enrollmentAssignment(it)}
  }
  d.rooms(g).filter{it.id !in roomIds}.forEach{require(d.deleteUnusedEnrollmentRoom(it.id)==1)}
 }

}
