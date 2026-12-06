package com.hader.attendance

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** One-time encrypted enrollment snapshot; not a synchronization engine. */
internal object EnrollmentCatalog {
 private fun array(list:List<JSONObject>)=JSONArray(list)
 private fun obj(vararg pairs:Pair<String,Any?>)=JSONObject().apply{pairs.forEach{(k,v)->put(k,v?:JSONObject.NULL)}}
 private fun rows(j:JSONObject,key:String,max:Int=5000):List<JSONObject>{
  val a=j.getJSONArray(key);require(a.length()<=max){"بيانات التسجيل كبيرة"};return (0 until a.length()).map{a.getJSONObject(it)}
 }
 fun export(d:HaderDao,groupId:String,u:User):JSONObject{
  val grants=d.delegations(u.id)
  val teacherId=d.teacherForUser(u.id)?.id
  val week=Rules.week(LocalDate.now())
  // Include current active term and any scoped term, not arbitrary student data for student/teacher.
  val scope=grants.mapNotNull{it.subjectId}.toSet()
  val scopedTerms=scope.mapNotNull{d.subject(it)?.termId}.toSet()
  val terms=d.terms(groupId).filter{it.status=="ACTIVE"||it.id in scopedTerms}
  val subjects=terms.flatMap{d.subjects(it.id)}.filter{
   when(u.role){
    Rules.TEACHER->d.subjectTeachers(it.id).any{link->link.teacherId==teacherId&&link.validUntil==null}||d.schedules(it.termId).filter{s->s.status=="APPROVED"}.any{s->d.lectures(s.id).any{l->l.subjectId==it.id&&l.teacherId==teacherId}}
    Rules.DEPUTY->scope.isEmpty()||grants.any{g->g.permissionId in listOf("SUBJECTS","SCHEDULES")&&(g.subjectId==null||g.subjectId==it.id)}
    else->true
   }
  }
  require(subjects.none{it.membershipMode!="UNVERIFIED"||d.membershipHistory(it.id).any{m->m.validUntil==null}||d.subjectTeachers(it.id).count{link->link.validUntil==null}!=1} &&
   terms.none{term->d.subgroups(term.id).any{g->d.subgroupHistory(g.id).any{m->m.validUntil==null}}}){
   "بيانات العضوية الجديدة تحتاج بروتوكول تسجيل متوافق؛ لا يمكن إرسال تفويض ناقص"
  }
  val subIds=subjects.map{it.id}.toSet()
  val schedules=terms.flatMap{d.schedules(it.id)}.filter{it.status=="APPROVED"&&it.weekStart>=week.minusWeeks(1).toString()&&it.weekStart<=week.plusWeeks(1).toString()}
  val lectures=schedules.flatMap{d.lectures(it.id)}.filter{it.subjectId in subIds&&(u.role!=Rules.TEACHER||it.teacherId==teacherId)}
  val requiredTeachers=(subjects.map{it.teacherId}+lectures.map{it.teacherId}).toSet()
  val teachers=d.teachers(groupId).filter{it.id in requiredTeachers||it.userId==u.id||u.role==Rules.DEPUTY&&grants.any{g->g.permissionId=="TEACHERS"&&g.subjectId==null}}
  val students=if(u.role==Rules.DEPUTY&&grants.any{it.permissionId=="STUDENTS"&&it.subjectId==null})d.students(groupId) else emptyList()
  val users=(teachers.map{it.userId}+students.map{it.userId}+schedules.map{it.actorId}).distinct().filter{it!=u.id}.map{requireNotNull(d.user(it))}
  return obj(
   "users" to array(users.map{obj("id" to it.id,"name" to it.name,"role" to it.role,"active" to it.active,"createdAt" to it.createdAt)}),
   "teachers" to array(teachers.map{obj("id" to it.id,"userId" to it.userId,"name" to it.name,"active" to it.active)}),
   "students" to array(students.map{obj("id" to it.id,"userId" to it.userId,"name" to it.name,"number" to it.universityId,"active" to it.active)}),
   "terms" to array(terms.map{obj("id" to it.id,"name" to it.name,"status" to it.status,"createdAt" to it.createdAt)}),
   "subjects" to array(subjects.map{obj("id" to it.id,"termId" to it.termId,"teacherId" to it.teacherId,"name" to it.name,"active" to it.active)}),
   "schedules" to array(schedules.map{obj("id" to it.id,"termId" to it.termId,"weekStart" to it.weekStart,"revision" to it.revision,"actorId" to it.actorId,"updatedAt" to it.updatedAt)}),
   "lectures" to array(lectures.map{obj("id" to it.id,"scheduleId" to it.scheduleId,"subjectId" to it.subjectId,"teacherId" to it.teacherId,"date" to it.date,"start" to it.startMinute,"end" to it.endMinute,"room" to it.room,"status" to it.status,"logicalId" to it.logicalId)})
  )
 }
 fun install(d:HaderDao,g:String,u:User,j:JSONObject){
  val users=rows(j,"users",10000);val teachers=rows(j,"teachers");val students=rows(j,"students")
  val terms=rows(j,"terms",100);val subjects=rows(j,"subjects");val schedules=rows(j,"schedules",300);val lectures=rows(j,"lectures")
  require(u.role==Rules.DEPUTY||students.isEmpty()){"بيانات طلاب غير مصرح بها"}
  users.forEach{v->
   val role=v.getString("role");require(role in Rules.roles)
   d.user(User(v.getString("id"),g,Rules.name(v.getString("name")),role,null,v.getBoolean("active"),v.getLong("createdAt")))
  }
  teachers.forEach{v->val uid=v.getString("userId");require(d.user(uid)?.role==Rules.TEACHER)
   if(d.teacherForUser(uid)==null)d.teacher(Teacher(v.getString("id"),uid,g,Rules.name(v.getString("name")),v.getBoolean("active")))
  }
  students.forEach{v->val uid=v.getString("userId");require(d.user(uid)?.role==Rules.STUDENT)
   d.student(Student(v.getString("id"),uid,g,Rules.name(v.getString("name")),Rules.universityId(v.getString("number")),v.getBoolean("active")))
  }
  require(terms.count{it.getString("status")=="ACTIVE"}<=1)
  terms.forEach{v->val status=v.getString("status");require(status in listOf("ACTIVE","CLOSED","ARCHIVED"));d.term(AcademicTerm(v.getString("id"),g,Rules.name(v.getString("name")),status,v.getLong("createdAt")))}
  subjects.forEach{v->
   val tid=v.getString("teacherId");require(d.teacher(tid)!=null)
   d.subject(Subject(v.getString("id"),v.getString("termId"),tid,Rules.name(v.getString("name")),v.getBoolean("active")))
  }
  schedules.forEach{v->val week=LocalDate.parse(v.getString("weekStart"));require(Rules.week(week)==week)
   val rev=v.getInt("revision");require(rev>0)
   d.schedule(WeeklySchedule(v.getString("id"),v.getString("termId"),week.toString(),rev,"APPROVED",v.getString("actorId"),v.getLong("updatedAt")))
  }
  lectures.forEach{v->
   val s=requireNotNull(d.schedule(v.getString("scheduleId")));val sub=requireNotNull(d.subject(v.getString("subjectId")))
   val date=LocalDate.parse(v.getString("date"));val start=v.getInt("start");val end=v.getInt("end");val status=v.getString("status");val teacher=v.getString("teacherId")
   require(sub.termId==s.termId&&Rules.validDay(LocalDate.parse(s.weekStart),date)&&start in 0..1439&&end in 1..1440&&start<end&&status in listOf("SCHEDULED","MAKEUP","CANCELLED"))
   require(u.role!=Rules.TEACHER||teacher==d.teacherForUser(u.id)?.id)
   d.lecture(Lecture(v.getString("id"),s.id,sub.id,teacher,date.toString(),start,end,v.getString("room").take(100),status,v.optString("logicalId",v.getString("id"))))
  }
 }
}
