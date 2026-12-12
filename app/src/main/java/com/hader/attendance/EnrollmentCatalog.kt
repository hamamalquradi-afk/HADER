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
 fun export(d:HaderDao,groupId:String,u:User,advanced:Boolean=false,scoped:Boolean=false,at:Long=System.currentTimeMillis(),historical:Boolean=false,assignmentWire:Boolean=false):JSONObject{
  val grants=d.delegations(u.id)
  require(assignmentWire||grants.none{it.permissionId==Rules.ATTENDANCE}){"تفويض الحضور يحتاج تسجيلًا متوافقًا"}
  // v2/v3 receivers cannot represent SUBJECT_ONLY; fail closed rather than widen access.
  val student=d.studentForUser(u.id)
  require(if(scoped)advanced&&u.role==Rules.STUDENT&&student?.let{it.enrollmentScope==StudentEligibility.SUBJECT_ONLY&&it.active&&it.groupId==groupId}==true else student?.enrollmentScope.let{it==null||it==StudentEligibility.GROUP_REGULAR}){"تسجيل جهاز الطالب المقيد بمادة يحتاج بروتوكولًا متوافقًا"}
  if(!historical&&u.role==Rules.DEPUTY&&grants.any{it.permissionId=="STUDENTS"&&it.subjectId==null})require(d.students(groupId).all{it.enrollmentScope==StudentEligibility.GROUP_REGULAR}){"تفويض دليل الطلاب يتطلب صيغة تحفظ نطاق التسجيل"}
  val teacherId=d.teacherForUser(u.id)?.id
  val week=Rules.week(LocalDate.now())
  // Include current active term and any scoped term, not arbitrary student data for student/teacher.
  val scope=grants.mapNotNull{it.subjectId}.toSet()
  val scopedTerms=scope.mapNotNull{d.subject(it)?.termId}.toSet()
  val candidateTerms=d.terms(groupId).filter{it.status=="ACTIVE"||it.id in scopedTerms}
  val subjects=candidateTerms.flatMap{d.subjects(it.id)}.filter{
   when(u.role){
    Rules.TEACHER->d.subjectTeachers(it.id).any{link->link.teacherId==teacherId&&link.validUntil==null}||d.schedules(it.termId).filter{s->s.status=="APPROVED"}.any{s->d.lectures(s.id).any{l->l.subjectId==it.id&&(l.teacherId==teacherId||assignmentWire&&d.lectureAssignments(l.id).any{row->row.teacherId==teacherId})}}
    Rules.DEPUTY->(!historical&&scope.isEmpty())||historical&&grants.any{g->g.permissionId=="STUDENTS"&&g.subjectId==null}||grants.any{g->g.permissionId in Rules.subjectPermissions&&(g.subjectId==null||g.subjectId==it.id)}
    Rules.STUDENT->!scoped&&(!assignmentWire||it.membershipMode=="UNVERIFIED")||StudentEligibility.eligible(requireNotNull(student),u,it,requireNotNull(d.term(it.termId)),at,d.membershipHistory(it.id))
    else->true
   }
  }
  if(scoped)require(subjects.isNotEmpty()){"لا توجد عضوية مادة نافذة ومؤكدة"}
  val terms=if(scoped)candidateTerms.filter{term->subjects.any{it.termId==term.id}}else candidateTerms
  if(!advanced)require(subjects.none{it.membershipMode!="UNVERIFIED"||d.membershipHistory(it.id).any{m->m.validUntil==null}||d.subjectTeachers(it.id).count{link->link.validUntil==null}!=1} &&
   terms.none{term->d.subgroups(term.id).any{g->d.subgroupHistory(g.id).any{m->m.validUntil==null}}}){
   "بيانات العضوية الجديدة تحتاج بروتوكول تسجيل متوافق؛ لا يمكن إرسال تفويض ناقص"
  }
  val subIds=subjects.map{it.id}.toSet()
  val candidateSchedules=terms.flatMap{d.schedules(it.id)}.filter{it.status=="APPROVED"&&it.weekStart>=week.minusWeeks(1).toString()&&it.weekStart<=week.plusWeeks(1).toString()}
  if(!assignmentWire)require(candidateSchedules.flatMap{d.lectures(it.id)}.none{!AcademicAssignments.isLegacy(it,d.lectureAssignments(it.id))}){"الجدول يتضمن تعيينات تحتاج بروتوكول تسجيل متوافقًا"}
  val projected=linkedMapOf<String,List<LectureAssignment>>()
  val lectures=candidateSchedules.flatMap{d.lectures(it.id)}.filter{l->
   l.subjectId in subIds&&(!historical||u.role!=Rules.DEPUTY||grants.any{g->g.permissionId in setOf("SCHEDULES",Rules.ATTENDANCE)&&(g.subjectId==null||g.subjectId==l.subjectId)})
  }.mapNotNull{l->
   val all=d.lectureAssignments(l.id)
   val legacy=AcademicAssignments.isLegacy(l,all)
   if(!assignmentWire){
    if(u.role==Rules.TEACHER&&l.teacherId!=teacherId||!historical&&scoped&&!legacy)return@mapNotNull null
    return@mapNotNull l
   }
   val schedule=requireNotNull(d.schedule(l.scheduleId));val term=requireNotNull(d.term(schedule.termId))
   AcademicAssignments.validate(d,l,schedule,groupId,all,false)
   val sub=requireNotNull(d.subject(l.subjectId))
   val selected=when(u.role){
    Rules.TEACHER->all.filter{it.teacherId==teacherId}
    Rules.STUDENT->if(legacy&&!scoped&&sub.membershipMode=="UNVERIFIED")all else all.filter{row->
     val groups=row.subgroupId?.let{listOf(requireNotNull(d.subgroup(it)))}.orEmpty()
     StudentEligibility.eligible(requireNotNull(student),u,sub,term,at,d.membershipHistory(sub.id),groups,groups.flatMap{d.subgroupHistory(it.id)})
    }
    else->all
   }
   if(selected.isEmpty())return@mapNotNull null
   projected[l.id]=selected
   if(legacy)l else{
    val primary=selected.firstOrNull{it.teacherId==l.teacherId&&it.roomId?.let{r->d.room(r)?.labelKey}==l.room.trim(' ')}?:selected.first()
    l.copy(teacherId=requireNotNull(primary.teacherId),room=requireNotNull(d.room(requireNotNull(primary.roomId))).labelKey)
   }
  }
  val schedules=if(scoped||historical)candidateSchedules.filter{s->lectures.any{it.scheduleId==s.id}}else candidateSchedules
  val activeLinks=if(advanced)subjects.flatMap{s->d.subjectTeachers(s.id).filter{it.validUntil==null}}else emptyList()
  val requiredTeachers=(subjects.map{it.teacherId}+lectures.map{it.teacherId}+activeLinks.map{it.teacherId}+projected.values.flatten().mapNotNull{it.teacherId}).toSet()
  val teachers=d.teachers(groupId).filter{it.id in requiredTeachers||it.userId==u.id||u.role==Rules.DEPUTY&&grants.any{g->g.permissionId=="TEACHERS"&&g.subjectId==null}}
  val students=if(u.role==Rules.DEPUTY&&grants.any{it.permissionId=="STUDENTS"&&it.subjectId==null})d.students(groupId) else emptyList()
  val users=(teachers.map{it.userId}+students.map{it.userId}+schedules.map{it.actorId}).distinct().filter{it!=u.id}.map{requireNotNull(d.user(it))}
  if(scoped)require(users.all{it.groupId==groupId&&it.role in setOf(Rules.OWNER,Rules.DEPUTY,Rules.TEACHER)}){"سياق جدول غير مدعوم"}
  val base=obj(
   "users" to array(users.map{obj("id" to it.id,"name" to it.name,"role" to it.role,"active" to it.active,"createdAt" to it.createdAt)}),
   "teachers" to array(teachers.map{obj("id" to it.id,"userId" to it.userId,"name" to it.name,"active" to it.active)}),
   "students" to array(students.map{obj("id" to it.id,"userId" to it.userId,"name" to it.name,"number" to it.universityId,"active" to it.active).apply{if(historical)put("enrollmentScope",it.enrollmentScope)}}),
   "terms" to array(terms.map{obj("id" to it.id,"name" to it.name,"status" to it.status,"createdAt" to it.createdAt)}),
   "subjects" to array(subjects.map{obj("id" to it.id,"termId" to it.termId,"teacherId" to it.teacherId,"name" to it.name,"active" to it.active)}),
   "schedules" to array(schedules.map{obj("id" to it.id,"termId" to it.termId,"weekStart" to it.weekStart,"revision" to it.revision,"actorId" to it.actorId,"updatedAt" to it.updatedAt).apply{if(historical){put("approvedAt",it.approvedAt?:JSONObject.NULL);put("baseScheduleId",it.baseScheduleId?:JSONObject.NULL)}}}),
   "lectures" to array(lectures.map{obj("id" to it.id,"scheduleId" to it.scheduleId,"subjectId" to it.subjectId,"teacherId" to it.teacherId,"date" to it.date,"start" to it.startMinute,"end" to it.endMinute,"room" to it.room,"status" to it.status,"logicalId" to it.logicalId).apply{if(historical)put("subjectLabelSnapshot",it.subjectLabelSnapshot?:JSONObject.NULL);if(assignmentWire){put("eventType",it.eventType);put("title",it.title?:JSONObject.NULL)}}})
  )
  if(historical)EnrollmentHistory.export(d,groupId,lectures,base,if(assignmentWire)projected else null)
  if(advanced){
   // Export a current, role-filtered enrollment projection; not a full history
   // or a synchronization protocol. Students see only their own membership.
   val visibleStudentIds=(students.map{it.id}+listOfNotNull(d.studentForUser(u.id)?.id)).toSet()
   val referencedGroups=projected.values.flatten().mapNotNull{it.subgroupId}.toSet()
   val groups=if(scoped&&!assignmentWire)emptyList()else terms.flatMap{d.subgroups(it.id)}.filter{it.active||assignmentWire&&it.id in referencedGroups}
   val groupMembers=groups.flatMap{g->d.subgroupHistory(g.id).filter{(historical||it.validUntil==null)&&it.studentId in visibleStudentIds}}
   val fullRoster=u.role==Rules.DEPUTY&&grants.any{it.permissionId=="STUDENTS"&&it.subjectId==null}
   val groupIds=groupMembers.map{it.subgroupId}.toSet()
   val visibleGroups=groups.filter{fullRoster||it.id in groupIds||assignmentWire&&it.id in referencedGroups}
   val memberships=subjects.flatMap{s->d.membershipHistory(s.id).filter{it.studentId in visibleStudentIds&&(if(scoped)StudentEligibility.effective(it.validFrom,it.validUntil,at)else historical||it.validUntil==null)}}
   base.put("relationshipVersion",if(assignmentWire)6 else if(historical)5 else if(scoped)4 else 3)
   base.put("subjectModes",array(subjects.map{obj("subjectId" to it.id,"mode" to it.membershipMode)}))
   base.put("subjectTeachers",array(activeLinks.map{obj("subjectId" to it.subjectId,"teacherId" to it.teacherId,"validFrom" to it.validFrom,"origin" to it.origin)}))
   base.put("subgroups",array(visibleGroups.map{obj("id" to it.id,"termId" to it.termId,"label" to it.label,"labelKey" to it.labelKey,"createdAt" to it.createdAt).apply{if(assignmentWire)put("active",it.active)}}))
   base.put("subgroupMembers",array(groupMembers.map{obj("studentId" to it.studentId,"subgroupId" to it.subgroupId,"validFrom" to it.validFrom).apply{if(historical)put("validUntil",it.validUntil?:JSONObject.NULL)}}))
   base.put("subjectMembers",array(memberships.map{member->
    obj("studentId" to member.studentId,"subjectId" to member.subjectId,"validFrom" to member.validFrom,"type" to member.enrollmentType).apply{
     if(scoped||historical){put("validUntil",member.validUntil?:JSONObject.NULL);put("termId",requireNotNull(d.subject(member.subjectId)).termId)}
    }
   }))
  }
  return base
 }
 fun install(d:HaderDao,g:String,u:User,j:JSONObject,advanced:Boolean=false,fullRoster:Boolean=false,scoped:Boolean=false,at:Long=System.currentTimeMillis(),historical:Boolean=false,permissions:List<Pair<String,String?>> = emptyList(),assignmentWire:Boolean=false){
  val users=rows(j,"users",10000);val teachers=rows(j,"teachers");val students=rows(j,"students")
  val terms=rows(j,"terms",100);val subjects=rows(j,"subjects");val schedules=rows(j,"schedules",300);val lectures=rows(j,"lectures")
  require((u.role==Rules.DEPUTY&&fullRoster)||students.isEmpty()){"بيانات طلاب غير مصرح بها"}
  if(historical){
   require(advanced)
   val expectedUsers=(teachers.map{it.getString("userId")}+students.map{it.getString("userId")}+schedules.map{it.getString("actorId")}).toSet()-u.id
   require(users.size==expectedUsers.size&&users.map{it.getString("id")}.toSet()==expectedUsers)
   val actorIds=schedules.map{it.getString("actorId")}.toSet()
   require(users.all{v->v.getString("id") !in actorIds||v.getString("role") in setOf(Rules.OWNER,Rules.DEPUTY)})
   val requiredTeachers=(subjects.map{it.getString("teacherId")}+lectures.map{it.getString("teacherId")}+rows(j,"subjectTeachers").map{it.getString("teacherId")}+(if(assignmentWire)rows(j,"assignments").mapNotNull{EnrollmentHistory.nullableString(it,"teacherId")}else emptyList())).toSet()
   val suppliedTeachers=teachers.map{it.getString("id")}.toSet()
   require(teachers.size==suppliedTeachers.size&&suppliedTeachers.containsAll(requiredTeachers))
   require(teachers.all{v->v.getString("id") in requiredTeachers||v.getString("userId")==u.id||u.role==Rules.DEPUTY&&permissions.any{(p,s)->p=="TEACHERS"&&s==null}})
   require(schedules.all{v->lectures.any{it.getString("scheduleId")==v.getString("id")}})
   if(u.role==Rules.DEPUTY){
    require(subjects.all{v->fullRoster||permissions.any{(p,s)->p in Rules.subjectPermissions&&(s==null||s==v.getString("id"))}})
    require(lectures.all{v->permissions.any{(p,s)->p in setOf("SCHEDULES",Rules.ATTENDANCE)&&(s==null||s==v.getString("subjectId"))}})
   }
  }
  if(scoped){
   require(advanced&&!fullRoster&&u.role==Rules.STUDENT&&d.studentForUser(u.id)?.enrollmentScope==StudentEligibility.SUBJECT_ONLY&&students.isEmpty())
   require(subjects.isNotEmpty()&&terms.size==1&&terms.single().getString("status")=="ACTIVE"&&subjects.all{it.getBoolean("active")&&it.getString("termId")==terms.single().getString("id")})
   val actorIds=schedules.map{it.getString("actorId")}.toSet()
   val teacherIds=teachers.map{it.getString("userId")}.toSet()
   val expectedUsers=actorIds+teacherIds
   require(u.id !in expectedUsers&&users.size==expectedUsers.size&&users.map{it.getString("id")}.toSet()==expectedUsers)
   require(users.all{v->val uid=v.getString("id");val role=v.getString("role");(uid !in teacherIds||role==Rules.TEACHER)&&(uid !in actorIds||role in setOf(Rules.OWNER,Rules.DEPUTY))})
   require(schedules.all{v->lectures.any{it.getString("scheduleId")==v.getString("id")}})
   val requiredTeachers=(subjects.map{it.getString("teacherId")}+lectures.map{it.getString("teacherId")}+rows(j,"subjectTeachers").map{it.getString("teacherId")}+(if(assignmentWire)rows(j,"assignments").mapNotNull{EnrollmentHistory.nullableString(it,"teacherId")}else emptyList())).toSet()
   require(teachers.size==requiredTeachers.size&&teachers.map{it.getString("id")}.toSet()==requiredTeachers)
  }
  users.forEach{v->
   val role=v.getString("role");require(role in Rules.roles)
   d.user(User(v.getString("id"),g,Rules.name(v.getString("name")),role,null,v.getBoolean("active"),v.getLong("createdAt")))
  }
  teachers.forEach{v->val uid=v.getString("userId");require(d.user(uid)?.role==Rules.TEACHER)
   if(d.teacherForUser(uid)==null)d.teacher(Teacher(v.getString("id"),uid,g,Rules.name(v.getString("name")),v.getBoolean("active")))
  }
  students.forEach{v->val uid=v.getString("userId");require(d.user(uid)?.role==Rules.STUDENT&&(historical==v.has("enrollmentScope"))){"صيغة التسجيل لا تدعم نطاق الهوية"}
   val scope=if(historical)v.getString("enrollmentScope") else StudentEligibility.GROUP_REGULAR
   require(scope in setOf(StudentEligibility.GROUP_REGULAR,StudentEligibility.SUBJECT_ONLY))
   d.student(Student(v.getString("id"),uid,g,Rules.name(v.getString("name")),Rules.universityId(v.getString("number")),v.getBoolean("active"),scope))
  }
  require(terms.count{it.getString("status")=="ACTIVE"}<=1)
  terms.forEach{v->val status=v.getString("status");require(status in listOf("ACTIVE","CLOSED","ARCHIVED"));d.term(AcademicTerm(v.getString("id"),g,Rules.name(v.getString("name")),status,v.getLong("createdAt")))}
  subjects.forEach{v->
   val tid=v.getString("teacherId");require(d.teacher(tid)!=null)
   d.subject(Subject(v.getString("id"),v.getString("termId"),tid,Rules.name(v.getString("name")),v.getBoolean("active")))
  }
  schedules.forEach{v->val week=LocalDate.parse(v.getString("weekStart"));require(Rules.week(week)==week)
   val rev=v.getInt("revision");require(rev>0)
   val approved=if(historical)EnrollmentHistory.nullableLong(v,"approvedAt")else null
   val baseId=if(historical)EnrollmentHistory.nullableString(v,"baseScheduleId")else null
   require(approved==null||approved in 1..v.getLong("updatedAt"))
   require(baseId==null||baseId!=v.getString("id")&&baseId.isNotBlank())
   d.schedule(WeeklySchedule(v.getString("id"),v.getString("termId"),week.toString(),rev,"APPROVED",v.getString("actorId"),v.getLong("updatedAt"),baseId,approved))
  }
  if(historical)EnrollmentHistory.installRooms(d,g,j)
  lectures.forEach{v->
   val s=requireNotNull(d.schedule(v.getString("scheduleId")));val sub=requireNotNull(d.subject(v.getString("subjectId")))
   val date=LocalDate.parse(v.getString("date"));val start=v.getInt("start");val end=v.getInt("end");val status=v.getString("status");val teacher=v.getString("teacherId")
   require(sub.termId==s.termId&&Rules.validDay(LocalDate.parse(s.weekStart),date)&&start in 0..1439&&end in 1..1440&&start<end&&status in listOf("SCHEDULED","MAKEUP","CANCELLED"))
   require(assignmentWire||u.role!=Rules.TEACHER||teacher==d.teacherForUser(u.id)?.id)
   if(historical)require(v.has("logicalId")&&v.getString("logicalId").isNotBlank()&&v.getString("room").length<=100)
   val lecture=Lecture(v.getString("id"),s.id,sub.id,teacher,date.toString(),start,end,v.getString("room").take(100),status,v.optString("logicalId",v.getString("id")),eventType=if(assignmentWire)v.getString("eventType")else "LECTURE",title=if(assignmentWire)EnrollmentHistory.nullableString(v,"title")else null,subjectLabelSnapshot=if(historical)EnrollmentHistory.nullableString(v,"subjectLabelSnapshot")else null)
   d.lecture(lecture)
   if(historical)d.updateLecture(lecture) // compatibility trigger may fill a genuinely unknown label
  }
  if(historical){
   schedules.forEach{v->
    val s=requireNotNull(d.schedule(v.getString("id")))
    s.baseScheduleId?.let{base->d.schedule(base)?.let{prior->require(prior.termId==s.termId&&prior.weekStart==s.weekStart&&prior.revision<s.revision)}}
   }
   if(assignmentWire)installRelationships(d,g,u,j,fullRoster,scoped,at,historical,true)
   EnrollmentHistory.installAssignments(d,g,j,lectures.map{it.getString("id")}.toSet(),if(assignmentWire)u else null,at)
  }
  if(advanced&&!assignmentWire)installRelationships(d,g,u,j,fullRoster,scoped,at,historical,false)
  else if(!advanced)require(!j.has("relationshipVersion")){"نسخة علاقات غير مدعومة"}
 }
 private fun installRelationships(d:HaderDao,g:String,u:User,j:JSONObject,fullRoster:Boolean,scoped:Boolean,at:Long,historical:Boolean,assignmentWire:Boolean){
  require(j.getInt("relationshipVersion")==if(assignmentWire)6 else if(historical)5 else if(scoped)4 else 3)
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
  require(assignmentWire||(u.role!=Rules.TEACHER&&!scoped)||groups.isEmpty())
  if(scoped&&!assignmentWire)require(rows(j,"subgroupMembers").isEmpty())
  groups.forEach{v->
   val tid=v.getString("termId");require(d.term(tid)?.groupId==g)
   val label=Rules.name(v.getString("label"));require(label==v.getString("labelKey")&&v.getLong("createdAt")>=0)
   d.subgroup(Subgroup(v.getString("id"),tid,label,label,if(assignmentWire)v.getBoolean("active")else true,v.getLong("createdAt")))
  }
  rows(j,"subgroupMembers").forEach{v->
   val st=v.getString("studentId");val sub=v.getString("subgroupId");val from=v.getLong("validFrom")
   require(st in allowedStudents&&d.subgroup(sub)!=null&&from>=0)
   val until=if(historical)EnrollmentHistory.nullableLong(v,"validUntil")else null
   require(until==null||until>from)
   d.studentSubgroup(StudentSubgroup(st,sub,from,until))
  }
  val members=rows(j,"subjectMembers")
  if(scoped)require(members.size==expected.size&&members.map{it.getString("subjectId")}.toSet()==expected)
  members.forEach{v->
   val st=v.getString("studentId");val sid=v.getString("subjectId");val from=v.getLong("validFrom");val type=v.getString("type")
   require(st in allowedStudents&&from>=0&&type in listOf("REGULAR","CARRYOVER"));val sub=subject(sid)
   val until=if(scoped||historical){require(v.has("validUntil")&&v.getString("termId")==sub.termId);if(v.isNull("validUntil"))null else v.getLong("validUntil")}else null
   require(until==null||until>from)
   if(scoped)require(StudentEligibility.effective(from,until,at))
   d.subjectMembership(SubjectMembership(st,sid,from,until,type))
  }
  if(scoped){
   val st=requireNotNull(d.studentForUser(u.id))
   require(expected.all{sid->val sub=subject(sid);StudentEligibility.eligible(st,u,sub,requireNotNull(d.term(sub.termId)),at,d.membershipHistory(sid))}){"عضوية التسجيل غير صالحة"}
  }
  if(!(u.role==Rules.DEPUTY&&fullRoster)){
   val referenced=if(assignmentWire)rows(j,"assignments").mapNotNull{EnrollmentHistory.nullableString(it,"subgroupId")}.toSet()else emptySet()
   require(groups.all{d.subgroupHistory(it.getString("id")).isNotEmpty()||it.getString("id") in referenced})
  }
 }
}
