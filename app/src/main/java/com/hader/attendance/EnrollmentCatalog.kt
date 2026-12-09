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
 fun export(d:HaderDao,groupId:String,u:User,advanced:Boolean=false):JSONObject{
  val grants=d.delegations(u.id)
  // v2/v3 receivers cannot represent SUBJECT_ONLY; fail closed rather than widen access.
  require(d.studentForUser(u.id)?.enrollmentScope.let{it==null||it==StudentEligibility.GROUP_REGULAR}){"تسجيل جهاز الطالب المقيد بمادة يحتاج بروتوكولًا متوافقًا"}
  if(u.role==Rules.DEPUTY&&grants.any{it.permissionId=="STUDENTS"&&it.subjectId==null})require(d.students(groupId).all{it.enrollmentScope==StudentEligibility.GROUP_REGULAR}){"تفويض دليل الطلاب يتطلب صيغة تحفظ نطاق التسجيل"}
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
  if(!advanced)require(subjects.none{it.membershipMode!="UNVERIFIED"||d.membershipHistory(it.id).any{m->m.validUntil==null}||d.subjectTeachers(it.id).count{link->link.validUntil==null}!=1} &&
   terms.none{term->d.subgroups(term.id).any{g->d.subgroupHistory(g.id).any{m->m.validUntil==null}}}){
   "بيانات العضوية الجديدة تحتاج بروتوكول تسجيل متوافق؛ لا يمكن إرسال تفويض ناقص"
  }
  val subIds=subjects.map{it.id}.toSet()
  val schedules=terms.flatMap{d.schedules(it.id)}.filter{it.status=="APPROVED"&&it.weekStart>=week.minusWeeks(1).toString()&&it.weekStart<=week.plusWeeks(1).toString()}
  val lectures=schedules.flatMap{d.lectures(it.id)}.filter{it.subjectId in subIds&&(u.role!=Rules.TEACHER||it.teacherId==teacherId)}
  val activeLinks=if(advanced)subjects.flatMap{s->d.subjectTeachers(s.id).filter{it.validUntil==null}}else emptyList()
  val requiredTeachers=(subjects.map{it.teacherId}+lectures.map{it.teacherId}+activeLinks.map{it.teacherId}).toSet()
  val teachers=d.teachers(groupId).filter{it.id in requiredTeachers||it.userId==u.id||u.role==Rules.DEPUTY&&grants.any{g->g.permissionId=="TEACHERS"&&g.subjectId==null}}
  val students=if(u.role==Rules.DEPUTY&&grants.any{it.permissionId=="STUDENTS"&&it.subjectId==null})d.students(groupId) else emptyList()
  val users=(teachers.map{it.userId}+students.map{it.userId}+schedules.map{it.actorId}).distinct().filter{it!=u.id}.map{requireNotNull(d.user(it))}
  val base=obj(
   "users" to array(users.map{obj("id" to it.id,"name" to it.name,"role" to it.role,"active" to it.active,"createdAt" to it.createdAt)}),
   "teachers" to array(teachers.map{obj("id" to it.id,"userId" to it.userId,"name" to it.name,"active" to it.active)}),
   "students" to array(students.map{obj("id" to it.id,"userId" to it.userId,"name" to it.name,"number" to it.universityId,"active" to it.active)}),
   "terms" to array(terms.map{obj("id" to it.id,"name" to it.name,"status" to it.status,"createdAt" to it.createdAt)}),
   "subjects" to array(subjects.map{obj("id" to it.id,"termId" to it.termId,"teacherId" to it.teacherId,"name" to it.name,"active" to it.active)}),
   "schedules" to array(schedules.map{obj("id" to it.id,"termId" to it.termId,"weekStart" to it.weekStart,"revision" to it.revision,"actorId" to it.actorId,"updatedAt" to it.updatedAt)}),
   "lectures" to array(lectures.map{obj("id" to it.id,"scheduleId" to it.scheduleId,"subjectId" to it.subjectId,"teacherId" to it.teacherId,"date" to it.date,"start" to it.startMinute,"end" to it.endMinute,"room" to it.room,"status" to it.status,"logicalId" to it.logicalId)})
  )
  if(advanced){
   // Export a current, role-filtered enrollment projection; not a full history
   // or a synchronization protocol. Students see only their own membership.
   val visibleStudentIds=(students.map{it.id}+listOfNotNull(d.studentForUser(u.id)?.id)).toSet()
   val groups=terms.flatMap{d.subgroups(it.id)}.filter{it.active}
   val groupMembers=groups.flatMap{g->d.subgroupHistory(g.id).filter{it.validUntil==null&&it.studentId in visibleStudentIds}}
   val fullRoster=u.role==Rules.DEPUTY&&grants.any{it.permissionId=="STUDENTS"&&it.subjectId==null}
   val groupIds=groupMembers.map{it.subgroupId}.toSet()
   val visibleGroups=groups.filter{fullRoster||it.id in groupIds}
   val memberships=subjects.flatMap{s->d.membershipHistory(s.id).filter{it.validUntil==null&&it.studentId in visibleStudentIds}}
   base.put("relationshipVersion",3)
   base.put("subjectModes",array(subjects.map{obj("subjectId" to it.id,"mode" to it.membershipMode)}))
   base.put("subjectTeachers",array(activeLinks.map{obj("subjectId" to it.subjectId,"teacherId" to it.teacherId,"validFrom" to it.validFrom,"origin" to it.origin)}))
   base.put("subgroups",array(visibleGroups.map{obj("id" to it.id,"termId" to it.termId,"label" to it.label,"labelKey" to it.labelKey,"createdAt" to it.createdAt)}))
   base.put("subgroupMembers",array(groupMembers.map{obj("studentId" to it.studentId,"subgroupId" to it.subgroupId,"validFrom" to it.validFrom)}))
   base.put("subjectMembers",array(memberships.map{obj("studentId" to it.studentId,"subjectId" to it.subjectId,"validFrom" to it.validFrom,"type" to it.enrollmentType)}))
  }
  return base
 }
 fun install(d:HaderDao,g:String,u:User,j:JSONObject,advanced:Boolean=false,fullRoster:Boolean=false){
  val users=rows(j,"users",10000);val teachers=rows(j,"teachers");val students=rows(j,"students")
  val terms=rows(j,"terms",100);val subjects=rows(j,"subjects");val schedules=rows(j,"schedules",300);val lectures=rows(j,"lectures")
  require((u.role==Rules.DEPUTY&&(!advanced||fullRoster))||students.isEmpty()){"بيانات طلاب غير مصرح بها"}
  users.forEach{v->
   val role=v.getString("role");require(role in Rules.roles)
   d.user(User(v.getString("id"),g,Rules.name(v.getString("name")),role,null,v.getBoolean("active"),v.getLong("createdAt")))
  }
  teachers.forEach{v->val uid=v.getString("userId");require(d.user(uid)?.role==Rules.TEACHER)
   if(d.teacherForUser(uid)==null)d.teacher(Teacher(v.getString("id"),uid,g,Rules.name(v.getString("name")),v.getBoolean("active")))
  }
  students.forEach{v->val uid=v.getString("userId");require(d.user(uid)?.role==Rules.STUDENT&&!v.has("enrollmentScope")){"صيغة التسجيل لا تدعم نطاق الهوية"}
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
  if(advanced)installRelationships(d,g,u,j,fullRoster)
  else require(!j.has("relationshipVersion")){"نسخة علاقات غير مدعومة"}
 }
 private fun installRelationships(d:HaderDao,g:String,u:User,j:JSONObject,fullRoster:Boolean){
  require(j.getInt("relationshipVersion")==3)
  val allowedStudents=if(u.role==Rules.DEPUTY&&fullRoster)d.students(g).map{it.id}.toSet()else setOfNotNull(d.studentForUser(u.id)?.id)
  fun subject(id:String)=requireNotNull(d.subject(id)).also{require(d.term(it.termId)?.groupId==g)}
  val modes=rows(j,"subjectModes")
  val expected=d.terms(g).flatMap{d.subjects(it.id)}.map{it.id}.toSet()
  require(modes.size==expected.size&&modes.map{it.getString("subjectId")}.toSet()==expected)
  modes.forEach{v->val s=subject(v.getString("subjectId"));val mode=v.getString("mode");require(mode in listOf("UNVERIFIED","ALL_GROUP","EXPLICIT"));d.updateSubject(s.copy(membershipMode=mode))}
  val links=rows(j,"subjectTeachers")
  require(links.map{it.getString("subjectId") to it.getString("teacherId")}.distinct().size==links.size)
  require(expected.all{id->links.any{it.getString("subjectId")==id&&it.getString("teacherId")==subject(id).teacherId}})
  links.forEach{v->
   val s=subject(v.getString("subjectId"));val teacher=v.getString("teacherId");val from=v.getLong("validFrom");val origin=v.getString("origin")
   require(d.teacher(teacher)?.groupId==g&&from>=0&&origin in listOf("LEGACY_UNKNOWN","PRIMARY_COMPAT","CONFIRMED"))
   // The legacy compatibility trigger creates a primary projection on subject
   // insert. Replace its synthetic timestamp with the signed source metadata.
   if(s.teacherId==teacher){
    val primary=d.subjectTeachers(s.id).single{it.teacherId==teacher&&it.validUntil==null}
    if(primary.validFrom!=from){d.deleteSubjectTeacher(primary);d.subjectTeacher(SubjectTeacher(s.id,teacher,from,null,origin))}
    else d.updateSubjectTeacher(primary.copy(origin=origin))
   }else d.subjectTeacher(SubjectTeacher(s.id,teacher,from,null,origin))
  }
  val groups=rows(j,"subgroups")
  require(u.role!=Rules.TEACHER||groups.isEmpty())
  groups.forEach{v->
   val tid=v.getString("termId");require(d.term(tid)?.groupId==g)
   val label=Rules.name(v.getString("label"));require(label==v.getString("labelKey")&&v.getLong("createdAt")>=0)
   d.subgroup(Subgroup(v.getString("id"),tid,label,label,true,v.getLong("createdAt")))
  }
  rows(j,"subgroupMembers").forEach{v->
   val st=v.getString("studentId");val sub=v.getString("subgroupId");val from=v.getLong("validFrom")
   require(st in allowedStudents&&d.subgroup(sub)!=null&&from>=0)
   d.studentSubgroup(StudentSubgroup(st,sub,from,null))
  }
  rows(j,"subjectMembers").forEach{v->
   val st=v.getString("studentId");val sid=v.getString("subjectId");val from=v.getLong("validFrom");val type=v.getString("type")
   require(st in allowedStudents&&from>=0&&type in listOf("REGULAR","CARRYOVER"));subject(sid)
   d.subjectMembership(SubjectMembership(st,sid,from,null,type))
  }
  if(!(u.role==Rules.DEPUTY&&fullRoster))require(groups.all{d.subgroupHistory(it.getString("id")).isNotEmpty()})
 }
}
