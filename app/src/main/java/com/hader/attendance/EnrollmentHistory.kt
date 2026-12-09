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
 fun export(d:HaderDao,g:String,lectures:List<Lecture>,j:JSONObject){
  val assignments=lectures.map{l->
   val a=requireNotNull(d.lectureAssignments(l.id).singleOrNull()){"التعيينات المتعددة تحتاج إسقاط تسجيل متوافقًا"}
   require(l.eventType=="LECTURE"&&l.title==null&&a.id==l.id&&a.teacherId==l.teacherId&&a.subgroupId==null&&a.subgroupLabelSnapshot==null){"تعيين أو جمهور غير مدعوم في التسجيل؛ لم يصدر تفويض ناقص"}
   a
  }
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
 fun installAssignments(d:HaderDao,g:String,j:JSONObject,lectureIds:Set<String>){
  val assignments=rows(j,"assignments")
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
}
