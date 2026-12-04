package com.hader.attendance

import java.time.LocalDate
import java.util.UUID

class Administration(private val db:HaderDatabase, private val identity:DeviceIdentity) {
 private val d=db.dao()
 private fun id()=UUID.randomUUID().toString()
 private fun now()=System.currentTimeMillis()
 fun actor():User?=d.localUser(identity.publicKey)?.takeIf{d.binding(it.id)?.publicKey==identity.publicKey}
 private fun current()=requireNotNull(actor()){"لم يعتمد هذا الجهاز"}
 private fun owner():User=current().also{require(it.role==Rules.OWNER&&d.group(it.groupId)?.ownerKey==identity.publicKey){"هذه صلاحية المندوب فقط"}}
 private fun requireAccess(permission:String,subject:String?=null):User {
  val a=current()
  require(if(a.role==Rules.OWNER)d.group(a.groupId)?.ownerKey==identity.publicKey else Rules.allowed(a.role,permission,d.delegations(a.id).map{it.permissionId to it.subjectId},subject)){"غير مصرح"}
  return a
 }
 private fun audit(a:User,op:String,target:String,reason:String=""){d.audit(AuditLog(id(),a.id,op,target,reason,now()))}
 private fun <T> tx(block:()->T):T=db.runInTransaction(java.util.concurrent.Callable{block()})
 fun createGroup(name:String,ownerName:String)=tx {
  require(d.localUser(identity.publicKey)==null){"يوجد حساب مسجل"}
  val g=StudyGroup(id(),Rules.name(name),identity.publicKey,now())
  d.roles(Rules.roles.map(::Role));d.permissions(Rules.permissions.map(::Permission));d.group(g)
  val u=User(id(),g.id,Rules.name(ownerName),Rules.OWNER,identity.publicKey,true,now())
  d.user(u);d.binding(DeviceBinding(id(),u.id,identity.publicKey,1,now()));audit(u,"CREATE_GROUP",g.id)
  u
 }
 fun groupName():String=d.group(current().groupId)?.name.orEmpty()
 fun students(q:String=""):List<Student>{val a=requireAccess("STUDENTS");return d.students(a.groupId).filter{Rules.matches(it.name,it.universityId,q)}}
 fun myStudent():Student?{val a=current();require(a.role==Rules.STUDENT);return d.studentForUser(a.id)}
 fun bindingStatus(userId:String):Boolean{val a=current();require(a.id==userId||a.role==Rules.OWNER||a.role==Rules.DEPUTY&&Rules.allowed(a.role,"STUDENTS",d.delegations(a.id).map{it.permissionId to it.subjectId}));require(d.user(userId)?.groupId==a.groupId);return d.binding(userId)!=null}
 private fun addStudent(a:User,name:String,number:String,checkDuplicate:Boolean=true):Student {
  val n=Rules.name(name);val no=Rules.universityId(number)
  require(!checkDuplicate||d.students(a.groupId).none{it.universityId==no}){"رقم جامعي مكرر"}
  val u=User(id(),a.groupId,n,Rules.STUDENT,null,true,now());d.user(u)
  return Student(id(),u.id,a.groupId,n,no,true).also{d.student(it);audit(a,"CREATE_STUDENT",it.id)}
 }
 fun addStudent(name:String,number:String)=tx{addStudent(requireAccess("STUDENTS"),name,number)}
 fun updateStudent(sid:String,name:String,number:String,active:Boolean)=tx{
  val a=requireAccess("STUDENTS");val s=requireNotNull(d.student(sid));require(s.groupId==a.groupId)
  val n=Rules.name(name);val no=Rules.universityId(number)
  require(d.students(a.groupId).none{it.id!=sid&&it.universityId==no}){"رقم جامعي مكرر"}
  d.updateStudent(s.copy(name=n,universityId=no,active=active))
  val u=requireNotNull(d.user(s.userId));d.updateUser(u.copy(name=n,active=active));audit(a,"UPDATE_STUDENT",sid)
 }
 fun importStudents(rows:List<ImportRow>)=tx{
  val a=requireAccess("STUDENTS");require(rows.size in 1..5000)
  val used=d.students(a.groupId).map{it.universityId}.toMutableSet()
  rows.forEach{Rules.name(it.name);require(used.add(Rules.universityId(it.number))){"رقم جامعي مكرر"}}
  rows.forEach{addStudent(a,it.name,it.number,false)};rows.size
 }
 fun teachers(q:String=""):List<Teacher>{val a=requireAccess("TEACHERS");return d.teachers(a.groupId).filter{Rules.matches(it.name,"",q)}}
 fun addTeacher(name:String)=tx{
  val a=requireAccess("TEACHERS");val n=Rules.name(name);val u=User(id(),a.groupId,n,Rules.TEACHER,null,true,now());d.user(u)
  Teacher(id(),u.id,a.groupId,n,true).also{d.teacher(it);audit(a,"CREATE_TEACHER",it.id)}
 }
 fun updateTeacher(tid:String,name:String)=tx{
  val a=requireAccess("TEACHERS");val t=requireNotNull(d.teacher(tid));require(t.groupId==a.groupId)
  val n=Rules.name(name);d.updateTeacher(t.copy(name=n));d.updateUser(requireNotNull(d.user(t.userId)).copy(name=n));audit(a,"UPDATE_TEACHER",tid)
 }
 fun terms():List<AcademicTerm>{val a=current();return d.terms(a.groupId)}
 fun activeTerm()=terms().firstOrNull{it.status=="ACTIVE"}
 fun createTerm(name:String)=tx{
  val a=owner();require(d.terms(a.groupId).none{it.status=="ACTIVE"}){"أغلق الفصل النشط أولًا"}
  AcademicTerm(id(),a.groupId,Rules.name(name),"ACTIVE",now()).also{d.term(it);audit(a,"CREATE_TERM",it.id)}
 }
 fun archiveTerm(tid:String)=tx{
  val a=owner();val t=requireNotNull(d.term(tid));require(t.groupId==a.groupId&&t.status!="ARCHIVED")
  d.updateTerm(t.copy(status="ARCHIVED"));audit(a,"ARCHIVE_TERM",tid)
 }
 private fun termFor(a:User,tid:String,write:Boolean=false)=requireNotNull(d.term(tid)).also{require(it.groupId==a.groupId&&(!write||it.status=="ACTIVE")){"الفصل غير متاح للتعديل"}}
 fun subjects(tid:String):List<Subject>{
  val a=current();termFor(a,tid)
  return when(a.role){
   Rules.OWNER->d.subjects(tid)
   Rules.DEPUTY->d.subjects(tid).filter{Rules.allowed(a.role,"SUBJECTS",d.delegations(a.id).map{it.permissionId to it.subjectId},it.id)||Rules.allowed(a.role,"SCHEDULES",d.delegations(a.id).map{it.permissionId to it.subjectId},it.id)}
   Rules.TEACHER->d.subjects(tid).filter{it.teacherId==d.teacherForUser(a.id)?.id}
   else->d.subjects(tid)
  }
 }
 fun addSubject(tid:String,teacherId:String,name:String)=tx{
  val a=requireAccess("SUBJECTS");termFor(a,tid,true);require(d.teacher(teacherId)?.groupId==a.groupId)
  Subject(id(),tid,teacherId,Rules.name(name),true).also{d.subject(it);audit(a,"CREATE_SUBJECT",it.id)}
 }
 fun updateSubject(sid:String,teacherId:String,name:String,active:Boolean)=tx{
  val a=requireAccess("SUBJECTS",sid);val s=requireNotNull(d.subject(sid));termFor(a,s.termId,true);require(d.teacher(teacherId)?.groupId==a.groupId)
  d.updateSubject(s.copy(teacherId=teacherId,name=Rules.name(name),active=active));audit(a,"UPDATE_SUBJECT",sid)
 }
 fun admins():List<User>{val a=owner();return d.users(a.groupId).filter{it.role==Rules.DEPUTY}}
 fun createDeputy(name:String,permissions:Set<String>)=tx{
  val a=owner();require(permissions.isNotEmpty()&&permissions.all{it in Rules.permissions})
  val u=User(id(),a.groupId,Rules.name(name),Rules.DEPUTY,null,true,now());d.user(u)
  permissions.forEach{d.delegation(Delegation(id(),u.id,it,null,true,now()))};audit(a,"GRANT_DEPUTY",u.id);u
 }
 fun revokeDeputy(uid:String)=tx{
  val a=owner();val u=requireNotNull(d.user(uid));require(u.groupId==a.groupId&&u.role==Rules.DEPUTY)
  d.delegations(uid).forEach{d.updateDelegation(it.copy(active=false))};d.updateUser(u.copy(active=false));audit(a,"REVOKE_DEPUTY",uid)
 }
 fun auditLogs():List<AuditLog>{val a=owner();return d.audit(a.groupId)}
 fun schedules(tid:String):List<WeeklySchedule>{val a=current();termFor(a,tid);return d.schedules(tid).filter{it.status=="APPROVED"||a.role==Rules.OWNER||a.role==Rules.DEPUTY&&Rules.allowed(a.role,"SCHEDULES",d.delegations(a.id).map{it.permissionId to it.subjectId})}}
 fun newSchedule(tid:String,week:LocalDate,copyPrevious:Boolean)=tx{
  val a=requireAccess("SCHEDULES");termFor(a,tid,true);require(Rules.week(week)==week)
  val all=d.schedules(tid);val rev=(all.filter{it.weekStart==week.toString()}.maxOfOrNull{it.revision}?:0)+1
  val s=WeeklySchedule(id(),tid,week.toString(),rev,"DRAFT",a.id,now());d.schedule(s)
  if(copyPrevious)all.firstOrNull{it.weekStart==week.minusDays(7).toString()&&it.status=="APPROVED"}?.let{old->
   d.lectures(old.id).filter{it.status!="CANCELLED"&&d.subject(it.subjectId)?.active==true}.forEach{l->d.lecture(l.copy(id=id(),scheduleId=s.id,date=LocalDate.parse(l.date).plusDays(7).toString(),teacherId=requireNotNull(d.subject(l.subjectId)).teacherId))}
  };audit(a,"CREATE_SCHEDULE",s.id);s
 }
 fun lectures(scheduleId:String):List<Lecture>{
  val a=current();val s=requireNotNull(d.schedule(scheduleId));termFor(a,s.termId)
  require(s.status=="APPROVED"||a.role==Rules.OWNER||a.role==Rules.DEPUTY&&Rules.allowed(a.role,"SCHEDULES",d.delegations(a.id).map{it.permissionId to it.subjectId}))
  return d.lectures(scheduleId).filter{a.role!=Rules.TEACHER||it.teacherId==d.teacherForUser(a.id)?.id}
 }
 fun putLecture(scheduleId:String,lectureId:String?,subjectId:String,date:LocalDate,start:Int,end:Int,room:String,status:String)=tx{
  val a=requireAccess("SCHEDULES",subjectId);val s=requireNotNull(d.schedule(scheduleId));termFor(a,s.termId,true);require(s.status=="DRAFT")
  val sub=requireNotNull(d.subject(subjectId));require(sub.termId==s.termId&&sub.active)
  require(Rules.validDay(LocalDate.parse(s.weekStart),date)&&start in 0..1439&&end in 1..1440&&end>start){"تاريخ أو وقت غير صالح"}
  require(status in listOf("SCHEDULED","CANCELLED","MAKEUP"))
  val l=Lecture(lectureId?:id(),s.id,sub.id,sub.teacherId,date.toString(),start,end,room.take(100),status)
  if(lectureId==null)d.lecture(l) else {val old=requireNotNull(d.lecture(lectureId));require(old.scheduleId==s.id);requireAccess("SCHEDULES",old.subjectId);d.updateLecture(l)}
  d.updateSchedule(s.copy(actorId=a.id,updatedAt=now()));audit(a,if(status=="CANCELLED")"CANCEL_LECTURE" else "EDIT_LECTURE",l.id)
 }
 fun approve(scheduleId:String)=tx{
  val a=requireAccess("SCHEDULES");val s=requireNotNull(d.schedule(scheduleId));termFor(a,s.termId,true);require(s.status=="DRAFT")
  val list=d.lectures(s.id).filter{it.status!="CANCELLED"}
  require(list.isNotEmpty()){"الجدول فارغ"}
  for(i in list.indices)for(j in i+1 until list.size){val x=list[i];val y=list[j];require(x.date!=y.date||!Rules.overlap(x.startMinute,x.endMinute,y.startMinute,y.endMinute)){"تعارض المحاضرات"}}
  d.schedules(s.termId).filter{it.weekStart==s.weekStart&&it.status=="APPROVED"}.forEach{d.updateSchedule(it.copy(status="SUPERSEDED"))}
  d.updateSchedule(s.copy(status="APPROVED",actorId=a.id,updatedAt=now()));audit(a,"APPROVE_SCHEDULE",s.id)
 }
 fun challenge(userId:String)=tx {
  val a=owner();val u=requireNotNull(d.user(userId));require(u.groupId==a.groupId&&u.active&&u.role!=Rules.OWNER)
  EnrollmentChallenge(id(),userId,DeviceIdentity.nonce(),now()+600000,false).also{d.challenge(it);audit(a,"ISSUE_ENROLLMENT_CHALLENGE",userId)}
 }
 // Owner-side proof validation. No remote account installation or ownership activation yet.
 fun approveDevice(challengeId:String,key:String,proof:String,allowReplacement:Boolean,expectedUser:String?=null)=tx{
  val a=owner();val c=requireNotNull(d.challenge(challengeId));val u=requireNotNull(d.user(c.userId))
  require((expectedUser==null||expectedUser==u.id)&&u.groupId==a.groupId&&u.active&&u.role!=Rules.OWNER&&!c.consumed&&now()<c.expiresAt)
  val message="HADER-ENROLL-v1|"+a.groupId+"|"+u.id+"|"+c.id+"|"+c.nonce+"|"+key
  require(DeviceIdentity.verify(key,message,proof)){"إثبات الجهاز غير صالح"}
  val old=d.binding(u.id);require(old==null||allowReplacement){"يلزم اعتماد تغيير الجهاز"}
  val revision=(old?.revision?:0)+1
  val payload=org.json.JSONObject().apply{
   put("kind","HADER-GRANT-v1");put("group",a.groupId);put("groupName",requireNotNull(d.group(a.groupId)).name)
   put("ownerKey",identity.publicKey);put("user",u.id);put("name",u.name);put("role",u.role);put("key",key)
   put("revision",revision);put("challenge",c.id);put("expires",now()+600000)
   d.studentForUser(u.id)?.let{put("profileId",it.id);put("number",it.universityId)}
   d.teacherForUser(u.id)?.let{put("profileId",it.id)}
   put("permissions",org.json.JSONArray(d.delegations(u.id).filter{it.subjectId==null}.map{it.permissionId}))
  }
  val grant=java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(payload.toString().toByteArray(Charsets.UTF_8))
  val signed=identity.sign(grant)
  if(old==null)d.binding(DeviceBinding(id(),u.id,key,revision,now()))else d.updateBinding(old.copy(publicKey=key,revision=revision,updatedAt=now()))
  d.updateUser(u.copy(publicKey=key));d.updateChallenge(c.copy(consumed=true));audit(a,if(old==null)"BIND_DEVICE" else "CHANGE_DEVICE",u.id)
  grant+"|"+signed
 }
 fun ownerFingerprint():String {owner();return fingerprint(identity.publicKey)}
 fun challengeText(userId:String):String{
  val c=challenge(userId);val a=owner()
  return listOf(a.groupId,c.userId,c.id,c.nonce).joinToString("|")
 }
 fun proof(challenge:String):String {
  require(actor()==null&&challenge.length<1000);val p=challenge.trim().split("|");require(p.size==4&&p.all{it.isNotBlank()})
  val msg="HADER-ENROLL-v1|"+p.joinToString("|")+"|"+identity.publicKey
  return p[2]+"|"+identity.publicKey+"|"+identity.sign(msg)
 }
 fun acceptGrant(token:String,expectedChallenge:String,expectedFingerprint:String)=tx{
  require(actor()==null&&token.length<16000)
  val parts=token.trim().split("|");require(parts.size==2)
  val j=org.json.JSONObject(String(java.util.Base64.getUrlDecoder().decode(parts[0]),Charsets.UTF_8))
  val key=j.getString("ownerKey")
  require(fingerprint(key).equals(expectedFingerprint.replace(" ","").trim(),true)&&DeviceIdentity.verify(key,parts[0],parts[1])){"توقيع المندوب أو بصمته غير صحيح"}
  require(j.getString("kind")=="HADER-GRANT-v1"&&j.getString("key")==identity.publicKey&&j.getString("challenge")==expectedChallenge&&now()<j.getLong("expires")){"التفويض غير صالح لهذا الجهاز"}
  val role=j.getString("role");require(role in listOf(Rules.STUDENT,Rules.TEACHER,Rules.DEPUTY))
  val g=StudyGroup(j.getString("group"),Rules.name(j.getString("groupName")),key,now())
  d.roles(Rules.roles.map(::Role));d.permissions(Rules.permissions.map(::Permission));d.group(g)
  val u=User(j.getString("user"),g.id,Rules.name(j.getString("name")),role,identity.publicKey,true,now());d.user(u)
  d.binding(DeviceBinding(id(),u.id,identity.publicKey,j.getLong("revision"),now()))
  when(role){
   Rules.STUDENT->d.student(Student(j.getString("profileId"),u.id,g.id,u.name,Rules.universityId(j.getString("number")),true))
   Rules.TEACHER->d.teacher(Teacher(j.getString("profileId"),u.id,g.id,u.name,true))
   Rules.DEPUTY->{val perms=j.getJSONArray("permissions");for(i in 0 until perms.length()){val perm=perms.getString(i);require(perm in Rules.permissions);d.delegation(Delegation(id(),u.id,perm,null,true,now()))}}
  }
  audit(u,"ACCEPT_ENROLLMENT",u.id);u
 }
 private fun fingerprint(key:String)=java.security.MessageDigest.getInstance("SHA-256").digest(java.util.Base64.getDecoder().decode(key)).joinToString(""){"%02x".format(it.toInt() and 255)}
 fun pendingTransfer(candidateId:String)=tx{
  val a=owner();val candidate=requireNotNull(d.user(candidateId));require(candidate.groupId==a.groupId&&candidate.role==Rules.DEPUTY&&candidate.active)
  val key=requireNotNull(d.binding(candidateId)).publicKey;val transferId=id()
  val offer="HADER-TRANSFER-v1|"+a.groupId+"|"+candidateId+"|"+key+"|"+transferId+"|"+now()
  OwnershipTransfer(transferId,a.groupId,candidateId,offer+"|"+identity.sign(offer),"PENDING",now()).also{d.transfer(it);audit(a,"OFFER_TRANSFER",it.id)}
 }
}
