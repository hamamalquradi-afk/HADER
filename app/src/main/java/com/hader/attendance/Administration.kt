package com.hader.attendance

import java.time.LocalDate
import java.util.UUID

class Administration(private val db:HaderDatabase, private val identity:DeviceIdentity, private val clock:java.time.Clock) {
 constructor(db:HaderDatabase,identity:DeviceIdentity):this(db,identity,java.time.Clock.systemDefaultZone())
 private val d=db.dao()
 private fun id()=UUID.randomUUID().toString()
 private fun now()=clock.millis()
 fun actor():User?{
  db.requireCurrentSelection()
  val user=d.localUser(identity.publicKey)?:return null
  if(user.role==Rules.OWNER)db.ownershipFreezeRoot?.let{OwnershipFreezeStore.requireNotFrozen(it,user.groupId)}
  return user.takeIf{u->d.binding(u.id)?.let{it.active&&it.publicKey==identity.publicKey}==true&&
   (u.role!=Rules.OWNER||d.group(u.groupId)?.ownerKey==identity.publicKey)}
 }
 /** Identify a verified outgoing lock without authenticating the former owner's ordinary session. */
 internal fun isCommittedOwnershipSender():Boolean=committedOwnershipSenderId()!=null
 internal fun committedOwnershipSenderId():String?=tx{
  val root=db.ownershipFreezeRoot?:return@tx null
  val key=identity.publicKey
  val sender=d.localUser(key)?.takeIf{it.active&&it.role==Rules.OWNER}?:return@tx null
  val (claim,committedAt)=OwnershipFreezeStore.inspectCommittedSender(root,sender.groupId,sender.id,
   {message,signature->DeviceIdentity.verify(key,message,signature)},::syncOwnershipDirectory)?:return@tx null
  require(d.group(sender.groupId)?.ownerKey==key&&
   d.binding(sender.id)?.let{it.active&&it.publicKey==key}==true)
  val transfer=requireNotNull(d.transfer(claim.transferId))
  val successor=requireNotNull(d.user(claim.successorId))
  val binding=requireNotNull(d.binding(successor.id))
  val offer=transfer.signedOffer.split("|")
  require(transfer.status=="ACCEPTED_PENDING_HANDOVER"&&transfer.groupId==sender.groupId&&
   transfer.candidateId==successor.id&&committedAt-transfer.createdAt in 0L..86400000L&&
   successor.active&&successor.role==Rules.DEPUTY&&successor.groupId==sender.groupId&&
   binding.active&&binding.revision==claim.revision&&
   claim.successorKeyDigest==OwnershipSnapshotReceipt.digest(java.util.Base64.getDecoder().decode(binding.publicKey))&&
   OwnershipOffer.matches(offer,sender.groupId,successor.id,binding.publicKey,transfer.id,committedAt)&&
   DeviceIdentity.verify(key,offer.take(6).joinToString("|"),offer[6])&&
   d.hasOwnershipPreparationReceipt(sender.id,transfer.id,claim.acceptanceDigest)){
   "تعذّر التحقق من حالة نقل الملكية"
  }
  sender.id
 }
 private fun current()=requireNotNull(actor()){"لم يعتمد هذا الجهاز"}
 private fun owner():User=current().also{require(it.role==Rules.OWNER&&d.group(it.groupId)?.ownerKey==identity.publicKey){"هذه صلاحية المندوب فقط"}}
 private fun requireAccess(permission:String,subject:String?=null):User {
  val a=current()
  require(if(a.role==Rules.OWNER)d.group(a.groupId)?.ownerKey==identity.publicKey else Rules.allowed(a.role,permission,d.delegations(a.id).map{it.permissionId to it.subjectId},subject)){"غير مصرح"}
  return a
 }
 fun canManage(permission:String):Boolean {
  val a=current()
  return a.role==Rules.OWNER||a.role==Rules.DEPUTY&&permission in Rules.permissions&&d.delegations(a.id).any{it.permissionId==permission}
 }
 private fun scope(a:User,permission:String,subject:String?=null)=Rules.allowed(a.role,permission,d.delegations(a.id).map{it.permissionId to it.subjectId},subject)
 private fun audit(a:User,op:String,target:String,reason:String=""){d.audit(AuditLog(id(),a.id,op,target,reason,now()))}
 private fun <T> tx(block:()->T):T=DatabaseTransition.exclusive{
  db.requireCurrentSelection()
  db.runInTransaction(java.util.concurrent.Callable{block()})
 }
 // State mutations check the hold under the existing transition lock; read and recovery paths remain separate.
 private fun <T> attendanceWrite(block:()->T):T=stateWrite(
  "تعديلات الحضور معلّقة حتى إتمام أو إلغاء نقل المسؤولية",block)
 private fun <T> stateWrite(reason:String="تعديلات المجموعة معلّقة حتى إتمام أو إلغاء نقل المسؤولية",
  block:()->T):T=tx{
  val root=db.ownershipFreezeRoot
  if(root!=null){
   val hold=OwnershipFreezeStore.readRecipientHold(root,{message,signature->
    DeviceIdentity.verify(identity.publicKey,message,signature)
   },::syncOwnershipDirectory)
   require(hold==null){reason}
  }
  block()
 }
 fun createGroup(name:String,ownerName:String)=stateWrite {
  require(d.localUser(identity.publicKey)==null){"يوجد حساب مسجل"}
  val g=StudyGroup(id(),Rules.name(name),identity.publicKey,now())
  d.roles(Rules.roles.map(::Role));d.permissions(Rules.permissions.map(::Permission));d.group(g)
  val u=User(id(),g.id,Rules.name(ownerName),Rules.OWNER,identity.publicKey,true,now())
  d.user(u);d.binding(DeviceBinding(id(),u.id,identity.publicKey,1,now()));audit(u,"CREATE_GROUP",g.id)
  u
 }
 internal fun authorizeOwner(expectedActor:String){
  require(owner().id==expectedActor){"تغير حساب المندوب"}
 }
 fun studentCount():Int{val a=requireAccess("STUDENTS");return d.studentCount(a.groupId)}
 fun boundUsers():Set<String>{val a=requireAccess("STUDENTS");return d.activeBindingUsers(a.groupId).toSet()}
 fun importHistory():List<ImportBatch>{val a=owner();return d.importBatches(a.groupId)}
 internal fun importHistoryExportScope(expectedActorId:String):ImportScope=tx{
  val a=owner()
  require(a.id==expectedActorId){"تغير الحساب؛ أعد فتح سجل الاستيراد"}
  ImportScope(a.id,a.groupId)
 }
 internal fun redactedImportHistoryCsv(scope:ImportScope):ByteArray=tx{
  val a=owner()
  require(a.id==scope.actorId&&a.groupId==scope.groupId){"تغيرت صلاحية المالك أو المجموعة؛ أعد المحاولة"}
  RedactedImportSummaryCsv.encode(d.importBatches(a.groupId))
 }
 fun canApproveSchedule():Boolean=scope(current(),"SCHEDULES")
 fun groupName():String=d.group(current().groupId)?.name.orEmpty()
 internal fun groupConfiguration():StudyGroup{val a=owner();return requireNotNull(d.group(a.groupId))}
 internal fun setGroupConfiguration(program:String,level:String)=stateWrite{
  val a=owner();val g=requireNotNull(d.group(a.groupId))
  fun optional(v:String)=v.trim().takeIf{it.isNotEmpty()}?.let{Rules.name(it)}
  d.updateGroup(g.copy(program=optional(program),level=optional(level)));audit(a,"UPDATE_GROUP_CONFIGURATION",g.id)
 }
 fun regularStudents():List<Student>{val a=requireAccess("STUDENTS");return d.regularStudents(a.groupId)}
 internal fun regularStudentCount():Int=regularStudents().size
 internal fun eligibleStudentsForLecture(lectureId:String,at:Long):List<Student> =tx{
  val a=owner()
  val lecture=requireNotNull(d.lecture(lectureId));val schedule=requireNotNull(d.schedule(lecture.scheduleId))
  val subject=ownedSubject(a,lecture.subjectId);val term=termFor(a,schedule.termId)
  require(subject.termId==term.id)
  if(schedule.status!="APPROVED"||lecture.status=="CANCELLED"||lecture.eventType!="LECTURE")return@tx emptyList()
  attendanceRoster(a,lecture,subject,term,at)
 }
 private fun attendanceRoster(a:User,lecture:Lecture,subject:Subject,term:AcademicTerm,at:Long):List<Student>{
  val assignments=d.lectureAssignments(lecture.id)
  if(assignments.isEmpty()||assignments.any{it.subgroupId==null}&&assignments.any{it.subgroupId!=null})return emptyList()
  val groups=assignments.mapNotNull{it.subgroupId}.distinct().map{requireNotNull(d.subgroup(it))}
  val membership=d.membershipHistory(subject.id).groupBy{it.studentId}
  val subgroupMembership=groups.flatMap{d.subgroupHistory(it.id)}.groupBy{it.studentId}
  return d.students(a.groupId).filter{student->
   StudentEligibility.eligible(student,d.user(student.userId),subject,term,at,membership[student.id].orEmpty(),groups,subgroupMembership[student.id].orEmpty())
  }
 }
 private fun attendanceLecture(a:User,id:String,opening:Boolean=false):Pair<Lecture,AcademicTerm>{
  val l=requireNotNull(d.lecture(id)){"المحاضرة غير موجودة"}
  val s=requireNotNull(d.schedule(l.scheduleId))
  val term=termFor(a,s.termId,opening)
  require(l.eventType=="LECTURE"&&l.status!="CANCELLED"&&
   (s.status=="APPROVED"||!opening&&s.status=="SUPERSEDED")){"اختر محاضرة من جدول معتمد"}
  require(when(a.role){
   Rules.OWNER->true
   Rules.DEPUTY->scope(a,Rules.ATTENDANCE,l.subjectId)
   Rules.TEACHER->d.teacherForUser(a.id)?.takeIf{it.active&&it.groupId==a.groupId}?.let{teacher->
    // Shared lectures require the representative to manage the common roster.
    val assignments=d.lectureAssignments(l.id)
    assignments.isNotEmpty()&&assignments.all{it.teacherId==teacher.id}
   }==true
   else->false
  }){"لا توجد صلاحية لإدارة حضور هذه المحاضرة"}
  return l to term
 }
 internal fun canManageAttendance(lectureId:String):Boolean=tx{
  val a=current()
  try{attendanceLecture(a,lectureId);true}catch(_:IllegalArgumentException){false}
 }
 internal fun attendanceView(lectureId:String):AttendanceView=tx{
  val a=current();val (l,_)=attendanceLecture(a,lectureId)
  val session=d.attendanceSessions(l.logicalId).firstOrNull{existing->
   val original=d.lecture(existing.lectureId)
   original!=null&&original.subjectId==l.subjectId&&canManageAttendance(original.id)
  }
  val students=d.students(a.groupId).associateBy{it.id}
  val rows=session?.let{d.attendanceRecords(it.id).mapNotNull{r->students[r.studentId]?.let{AttendanceEntry(it,r)}}}.orEmpty()
  AttendanceView(l,session,Rules.sortedNames(rows,{it.student.name},{it.student.universityId}))
 }
 internal fun attendanceReport(lectureId:String,expectedActor:String,status:String?,query:String):AttendanceReport=tx{
  val a=current()
  require(a.id==expectedActor){"تغير الحساب؛ أعد فتح تقرير الحضور"}
  val view=attendanceView(lectureId)
  val session=requireNotNull(view.session){"لم تفتح جلسة لهذه المحاضرة"}
  require(session.status==AttendanceRules.CLOSED){"أغلق الجلسة قبل تصدير التقرير"}
  require(status==null||status in AttendanceRules.finalStates)
  val lecture=requireNotNull(d.lecture(session.lectureId))
  val subject=lecture.subjectLabelSnapshot?:requireNotNull(d.subject(lecture.subjectId)).name
  AttendanceReport(subject,lecture.date,view.rows.filter{(status==null||it.record.status==status)&&Rules.matches(it.student.name,it.student.universityId,query)})
 }
 internal fun openAttendance(lectureId:String):AttendanceSession=attendanceWrite{
  val a=current();val (l,term)=attendanceLecture(a,lectureId,true)
  require(l.date==LocalDate.now(clock).toString()){"يمكن فتح الحضور لمحاضرات اليوم فقط"}
  require(d.attendanceSessions(l.logicalId).isEmpty()){"سجل حضور المحاضرة موجود بالفعل"}
  val subject=ownedSubject(a,l.subjectId);require(subject.termId==term.id)
  val time=now()
  val roster=attendanceRoster(a,l,subject,term,time)
  require(roster.isNotEmpty()){"حدد الطلاب المؤهلين للمادة قبل فتح الحضور"}
  val session=AttendanceSession(id(),l.id,time,AttendanceRules.OPEN)
  d.attendanceSession(session)
  d.attendanceRecords(roster.map{AttendanceRecord(id(),session.id,it.id,AttendanceRules.PENDING,time)})
  audit(a,"OPEN_ATTENDANCE",session.id)
  session
 }
 internal fun markManualAttendance(sessionId:String,studentId:String)=attendanceWrite{
  val a=current();val session=requireNotNull(d.attendanceSession(sessionId))
  val (lecture,term)=attendanceLecture(a,session.lectureId)
  require(session.status==AttendanceRules.OPEN){"جلسة الحضور مغلقة"}
  val row=requireNotNull(d.attendanceRecord(sessionId,studentId)){"الطالب خارج قائمة الجلسة"}
  val student=ownedStudent(a,studentId)
  require(student.active&&d.user(student.userId)?.active==true&&term.status=="ACTIVE"&&d.subject(lecture.subjectId)?.active==true){"الطالب أو المادة غير نشطة"}
  require(row.status==AttendanceRules.PENDING){"سجل حضور الطالب موجود"}
  val time=now()
  d.updateAttendanceRecord(row.copy(status=AttendanceRules.status(session.createdAt,time),createdAt=time))
  audit(a,"MARK_MANUAL_ATTENDANCE",row.id)
 }
 internal fun closeAttendance(sessionId:String)=attendanceWrite{
  val a=current();val session=requireNotNull(d.attendanceSession(sessionId))
  attendanceLecture(a,session.lectureId)
  require(session.status==AttendanceRules.OPEN){"جلسة الحضور مغلقة"}
  val time=now()
  require(time>=session.createdAt){"وقت الجهاز غير صالح"}
  d.attendanceRecords(session.id).filter{it.status==AttendanceRules.PENDING}.forEach{
   d.updateAttendanceRecord(it.copy(status=AttendanceRules.ABSENT,createdAt=time))
  }
  d.updateAttendanceSession(session.copy(status=AttendanceRules.CLOSED))
  audit(a,"CLOSE_ATTENDANCE",session.id)
 }
 internal fun attendanceChallenge(sessionId:String):String=tx{
  val a=owner()
  val session=requireNotNull(d.attendanceSession(sessionId))
  attendanceLecture(a,session.lectureId)
  require(session.status==AttendanceRules.OPEN){"جلسة الحضور مغلقة"}
  val time=now()
  require(time>=session.createdAt){"وقت الجهاز غير صالح"}
  val challenge=listOf("HADER-ATTEND-v1",a.groupId,session.id,session.lectureId,time,time+120_000L,DeviceIdentity.nonce()).joinToString("|")
  challenge+"|"+identity.sign(challenge)
 }
 private fun checkedAttendanceChallenge(parts:List<String>,a:User,time:Long):Lecture{
  require(parts.size==8&&parts[0]=="HADER-ATTEND-v1"&&parts[1]==a.groupId&&parts.none{it.isBlank()}){"تحدي الحضور غير صالح"}
  val issued=requireNotNull(parts[4].toLongOrNull())
  val until=requireNotNull(parts[5].toLongOrNull())
  require(issued in 1..time&&until>time&&until-issued==120_000L){"انتهت صلاحية رمز الحضور أو وقت الجهاز غير متزامن"}
  val ownerKey=requireNotNull(d.group(a.groupId)).ownerKey
  require(DeviceIdentity.verify(ownerKey,parts.take(7).joinToString("|"),parts[7])){"توقيع تحدي الحضور غير صالح"}
  val lecture=requireNotNull(d.lecture(parts[3])){"المحاضرة غير موجودة على هذا الجهاز"}
  val schedule=requireNotNull(d.schedule(lecture.scheduleId))
  termFor(a,schedule.termId,true)
  require(schedule.status=="APPROVED"&&lecture.eventType=="LECTURE"&&lecture.status!="CANCELLED"){"المحاضرة غير متاحة"}
  return lecture
 }
 internal fun respondToAttendance(token:String):String=tx{
  val a=current();require(a.role==Rules.STUDENT)
  val parts=token.trim().also{require(it.length in 1..1400)}.split("|")
  val time=now()
  val lecture=checkedAttendanceChallenge(parts,a,time)
  val student=requireNotNull(d.studentForUser(a.id))
  val subject=ownedSubject(a,lecture.subjectId)
  require(scopedEligible(a,student,subject,termFor(a,subject.termId),time,lecture)){"المحاضرة خارج نطاق الطالب"}
  val binding=requireNotNull(d.binding(a.id))
  val response=(listOf("HADER-ATTEND-PROOF-v1")+parts+listOf(student.id,binding.revision)).joinToString("|")
  response+"|"+identity.sign(response)
 }
 internal fun acceptAttendanceProof(sessionId:String,token:String)=attendanceWrite{
  val a=owner()
  val p=token.trim().also{require(it.length in 1..QrInput.MAX_TEXT)}.split("|")
  require(p.size==12&&p[0]=="HADER-ATTEND-PROOF-v1"&&p[3]==sessionId){"الإثبات لا يخص هذه الجلسة"}
  val time=now()
  val lecture=checkedAttendanceChallenge(p.subList(1,9),a,time)
  val session=requireNotNull(d.attendanceSession(sessionId))
  require(session.lectureId==lecture.id&&session.status==AttendanceRules.OPEN&&p[5].toLong()>=session.createdAt){"الجلسة مغلقة أو غير مطابقة"}
  val student=ownedStudent(a,p[9]);val user=requireNotNull(d.user(student.userId))
  val binding=requireNotNull(d.binding(user.id))
  require(student.active&&user.active&&user.role==Rules.STUDENT&&user.publicKey==binding.publicKey&&binding.active&&binding.revision==p[10].toLongOrNull()){"ارتباط الجهاز غير صالح"}
  require(DeviceIdentity.verify(binding.publicKey,p.take(11).joinToString("|"),p[11])){"توقيع إثبات الحضور غير صالح"}
  val subject=ownedSubject(a,lecture.subjectId)
  require(scopedEligible(user,student,subject,termFor(a,subject.termId),time,lecture)){"الطالب لم يعد مؤهلًا للمحاضرة"}
  val record=requireNotNull(d.attendanceRecord(sessionId,student.id)){"الطالب خارج قائمة الجلسة"}
  require(record.status==AttendanceRules.PENDING){"سجل حضور الطالب موجود"}
  d.updateAttendanceRecord(record.copy(status=AttendanceRules.status(session.createdAt,time),createdAt=time))
  audit(a,"ACCEPT_ATTENDANCE_PROOF",record.id)
 }
 internal fun attendanceReceipt(sessionId:String,studentId:String):String=tx{
  val a=owner()
  val session=requireNotNull(d.attendanceSession(sessionId))
  attendanceLecture(a,session.lectureId)
  val st=ownedStudent(a,studentId)
  val binding=requireNotNull(d.binding(st.userId))
  val row=requireNotNull(d.attendanceRecord(sessionId,studentId))
  require(st.active&&binding.active&&row.status in AttendanceRules.finalStates){"لا توجد حالة مسجلة لجهاز نشط"}
  val message=listOf("HADER-ATTEND-RECEIPT-v1",a.groupId,st.id,binding.revision,sessionId,session.lectureId,row.status,now()).joinToString("|")
  message+"|"+identity.sign(message)
 }
 internal fun importAttendanceReceipt(value:String)=attendanceWrite{
  val a=current();require(a.role==Rules.STUDENT)
  val p=value.trim().also{require(it.length in 1..1400)}.split("|")
  val student=requireNotNull(d.studentForUser(a.id));val binding=requireNotNull(d.binding(a.id))
  require(p.size==9&&p[0]=="HADER-ATTEND-RECEIPT-v1"&&p[1]==a.groupId&&p[2]==student.id&&p[3].toLongOrNull()==binding.revision&&
   p[6] in AttendanceRules.finalStates&&p[4].isNotBlank()){"إيصال الحضور لا يخص هذا الحساب أو الجهاز"}
  val time=requireNotNull(p[7].toLongOrNull())
  require(time>0&&time<=now()+120_000L){"وقت إيصال الحضور غير صالح"}
  val ownerKey=requireNotNull(d.group(a.groupId)).ownerKey
  require(DeviceIdentity.verify(ownerKey,p.take(8).joinToString("|"),p[8])){"إيصال الحضور غير موثق"}
  val lecture=requireNotNull(d.lecture(p[5])){"المحاضرة غير متاحة في الجدول المحلي"}
  val schedule=requireNotNull(d.schedule(lecture.scheduleId))
  termFor(a,schedule.termId)
  require(lecture.eventType=="LECTURE"&&lecture.status!="CANCELLED"&&schedule.status in setOf("APPROVED","SUPERSEDED"))
  val session=d.attendanceSession(p[4])
  if(session==null)d.attendanceSession(AttendanceSession(p[4],lecture.id,time,AttendanceRules.CLOSED))
  else require(session.lectureId==lecture.id)
  val previous=d.attendanceRecord(p[4],student.id)
  if(previous==null)d.attendanceRecords(listOf(AttendanceRecord(id(),p[4],student.id,p[6],time)))
  else{
   require(time>previous.createdAt||time==previous.createdAt&&previous.status==p[6]){"الإيصال قديم أو متعارض"}
   if(time>previous.createdAt)d.updateAttendanceRecord(previous.copy(status=p[6],createdAt=time))
  }
 }
 internal fun requestAttendanceSync(lectureId:String):String=tx{
  val a=current();require(a.role in setOf(Rules.DEPUTY,Rules.TEACHER))
  attendanceLecture(a,lectureId)
  val binding=requireNotNull(d.binding(a.id))
  val wire=listOf("HADER-ATTEND-SYNC-REQUEST-v1",a.groupId,a.id,lectureId,binding.revision,now()+600_000L,DeviceIdentity.nonce(),identity.encryptionKey).joinToString("|")
  wire+"|"+identity.sign(wire)
 }
 internal fun exportAttendanceSync(sessionId:String,request:String):String=tx{
  val a=owner()
  val p=request.trim().also{require(it.length in 1..1800)}.split("|")
  require(p.size==9&&p[0]=="HADER-ATTEND-SYNC-REQUEST-v1"&&p[1]==a.groupId){"طلب المزامنة غير صالح"}
  val user=requireNotNull(d.user(p[2]));val binding=requireNotNull(d.binding(user.id))
  require(user.active&&user.groupId==a.groupId&&user.role in setOf(Rules.TEACHER,Rules.DEPUTY)&&binding.active&&
   binding.publicKey==user.publicKey&&binding.revision==p[4].toLongOrNull()){"الجهاز غير معتمد للمزامنة"}
  val issued=now()
  val expiration=requireNotNull(p[5].toLongOrNull())
  require(expiration>issued&&expiration-issued<=600_000L&&DeviceIdentity.verify(binding.publicKey,p.take(8).joinToString("|"),p[8])){"طلب المزامنة منتهي أو غير موثق"}
  val session=requireNotNull(d.attendanceSession(sessionId))
  require(session.lectureId==p[3]&&session.status==AttendanceRules.CLOSED){"جلسة الحضور لا تطابق الطلب"}
  attendanceLecture(user,session.lectureId)
  val rows=d.attendanceRecords(session.id)
  require(rows.size in 1..5000)
  val payload=org.json.JSONObject().apply{
   put("request",p[6]);put("group",a.groupId);put("recipient",user.id);put("revision",binding.revision)
   put("lecture",session.lectureId);put("session",session.id);put("opened",session.createdAt);put("issued",issued);put("expires",expiration)
   put("rows",org.json.JSONArray(rows.map{row->
    val student=ownedStudent(a,row.studentId)
    org.json.JSONObject().apply{
     put("id",student.id);put("user",student.userId);put("name",student.name);put("number",student.universityId)
     put("status",row.status);put("scope",student.enrollmentScope)
    }
   }))
  }
  val encrypted=DeviceIdentity.encryptGrant(identity.publicKey,binding.publicKey,p[7],payload.toString(),"HADER-ATTEND-SYNC-v1")
  require(encrypted.length<AttendanceSyncWire.MAX_BYTES){"ملف المزامنة كبير جدًا"}
  AttendanceSyncWire.complete(encrypted,identity.sign(encrypted))
 }
 internal fun importAttendanceSync(token:String,request:String):Int=attendanceWrite{
  val a=current();require(a.role in setOf(Rules.TEACHER,Rules.DEPUTY))
  val binding=requireNotNull(d.binding(a.id))
  val q=request.trim().also{require(it.length in 1..1800)}.split("|")
  require(q.size==9&&q[0]=="HADER-ATTEND-SYNC-REQUEST-v1"&&q[1]==a.groupId&&q[2]==a.id&&q[4].toLongOrNull()==binding.revision&&
   q[7]==identity.encryptionKey&&DeviceIdentity.verify(identity.publicKey,q.take(8).joinToString("|"),q[8])){"أنشئ طلب مزامنة من هذا الجهاز"}
  val p=token.trim().also{require(it.length in 1..AttendanceSyncWire.MAX_BYTES)}.split("|")
  val ownerKey=requireNotNull(d.group(a.groupId)).ownerKey
  require(p.size==6&&p[0]=="HADER-ATTEND-SYNC-v1"&&p[1]==ownerKey&&
   DeviceIdentity.verify(ownerKey,p.take(5).joinToString("|"),p[5])){"توقيع ملف الحضور غير موثق"}
  val j=org.json.JSONObject(identity.decryptGrant(ownerKey,p[2],p[3],p[4],p[0]))
  val issued=j.getLong("issued");val expiration=j.getLong("expires");val opened=j.getLong("opened")
  require(j.getString("request")==q[6]&&j.getString("recipient")==a.id&&j.getString("group")==a.groupId&&
   j.getLong("revision")==binding.revision&&j.getString("lecture")==q[3]&&expiration==q[5].toLongOrNull()&&now()<expiration&&issued in opened until expiration){"ملف المزامنة لا يطابق الطلب أو انتهت صلاحيته"}
  val sessionId=j.getString("session")
  val lectureId=j.getString("lecture")
  attendanceLecture(a,lectureId)
  val rows=j.getJSONArray("rows")
  require(rows.length() in 1..5000&&sessionId.isNotBlank())
  val session=d.attendanceSession(sessionId)
  val previous=d.latestAttendanceSync(a.id,sessionId)
  val digest=fingerprint(java.util.Base64.getEncoder().encodeToString(j.toString().toByteArray(Charsets.UTF_8)))
  if(previous!=null){
   if(previous.createdAt==issued&&previous.reason==digest)return@attendanceWrite rows.length()
   require(issued>previous.createdAt){"ملف المزامنة قديم أو متعارض"}
  }
  if(session==null){
   require(previous==null&&d.attendanceSessions(requireNotNull(d.lecture(lectureId)).logicalId).isEmpty()){"يوجد سجل حضور محلي؛ يلزم مراجعته أولًا"}
   d.attendanceSession(AttendanceSession(sessionId,lectureId,opened,AttendanceRules.CLOSED))
  }else require(previous!=null&&session.lectureId==lectureId&&session.createdAt==opened&&session.status==AttendanceRules.CLOSED){"الحضور المحلي يتعارض مع النسخة الموقعة"}
  val studentIds=mutableSetOf<String>()
  val userIds=mutableSetOf<String>()
  val original=d.attendanceRecords(sessionId).associateBy{it.studentId}
  val newRows=ArrayList<AttendanceRecord>()
  val occupied=d.students(a.groupId).associateBy{StudentReviewRules.idKey(it.universityId)}
  for(i in 0 until rows.length()){
   val row=rows.getJSONObject(i)
   val studentId=row.getString("id");val uid=row.getString("user");val status=row.getString("status")
   val name=Rules.name(row.getString("name"));val number=Rules.universityId(row.getString("number"))
   val scope=row.getString("scope")
   require(studentId.isNotBlank()&&uid.isNotBlank()&&studentIds.add(studentId)&&userIds.add(uid)&&
    status in AttendanceRules.finalStates&&scope in setOf(StudentEligibility.GROUP_REGULAR,StudentEligibility.SUBJECT_ONLY)){"بيانات سجل الحضور غير صالحة"}
   val local=d.student(studentId)
   if(local==null){
    require(occupied[StudentReviewRules.idKey(number)]==null&&d.user(uid)==null){"هوية طالب متعارضة؛ راجع بيانات المجموعة"}
    d.user(User(uid,a.groupId,name,Rules.STUDENT,null,false,issued))
    d.student(Student(studentId,uid,a.groupId,name,number,false,scope))
   }else require(local.groupId==a.groupId&&local.userId==uid&&local.universityId==number&&local.enrollmentScope==scope){"هوية طالب متعارضة؛ راجع بيانات المجموعة"}
   val existing=original[studentId]
   if(existing==null)newRows.add(AttendanceRecord(id(),sessionId,studentId,status,issued))
   else d.updateAttendanceRecord(existing.copy(status=status,createdAt=issued))
  }
  require(previous==null||studentIds==original.keys){"تغيرت قائمة الجلسة؛ يلزم مراجعتها"}
  if(newRows.isNotEmpty())d.attendanceRecords(newRows)
  d.audit(AuditLog(id(),a.id,"IMPORT_ATTENDANCE_SYNC",sessionId,digest,issued))
  rows.length()
 }
 internal fun attendanceArchive(filter:String):List<AttendanceArchiveEntry> =tx{
  val a=current()
  val student=if(a.role==Rules.STUDENT)requireNotNull(d.studentForUser(a.id))else null
  d.attendanceSessionsForGroup(a.groupId).mapNotNull{session->
   if(session.status!=AttendanceRules.CLOSED)return@mapNotNull null
   val lecture=d.lecture(session.lectureId)?:return@mapNotNull null
   val label=lecture.subjectLabelSnapshot?:d.subject(lecture.subjectId)?.name?:return@mapNotNull null
   if(!Rules.matches(label,lecture.date,filter))return@mapNotNull null
   if(student!=null){
    val status=d.attendanceRecord(session.id,student.id)?.status?:return@mapNotNull null
    AttendanceArchiveEntry(lecture,label,session,status)
   }else if(canManageAttendance(lecture.id))AttendanceArchiveEntry(lecture,label,session)else null
  }
 }
 internal fun reviseAttendance(sessionId:String,studentId:String,status:String,reason:String)=attendanceWrite{
  val a=current();val session=requireNotNull(d.attendanceSession(sessionId))
  attendanceLecture(a,session.lectureId)
  require(session.status==AttendanceRules.CLOSED){"أغلق جلسة الحضور قبل إعادة التحقق"}
  val row=requireNotNull(d.attendanceRecord(sessionId,studentId))
  require(status in AttendanceRules.finalStates&&status!=row.status){"اختر حالة مختلفة وصالحة"}
  require(status!=AttendanceRules.EXCUSED||row.status==AttendanceRules.ABSENT){"يُقبل العذر لحالة الغياب فقط"}
  val explanation=catalogLabel(reason,200)
  d.updateAttendanceRecord(row.copy(status=status))
  audit(a,"REVIEW_ATTENDANCE",row.id,row.status+" → "+status+": "+explanation)
 }
 internal fun activeStudentSubjects(studentId:String):List<Subject> =tx{
  val a=requireAccess("STUDENTS");val student=ownedStudent(a,studentId);val time=now()
  d.terms(a.groupId).filter{it.status=="ACTIVE"}.flatMap{d.subjects(it.id)}.filter{subject->
   val term=requireNotNull(d.term(subject.termId))
   StudentEligibility.eligible(student,d.user(student.userId),subject,term,time,d.membershipHistory(subject.id))
  }
 }
 fun students(q:String=""):List<Student>{val a=requireAccess("STUDENTS");return Rules.sortedNames(d.students(a.groupId).filter{Rules.matches(it.name,it.universityId,q)},{it.name},{it.universityId})}
 fun myStudent():Student?{val a=current();require(a.role==Rules.STUDENT);return d.studentForUser(a.id)}
 fun bindingStatus(userId:String):Boolean{val a=current();require(a.id==userId||a.role==Rules.OWNER||a.role==Rules.DEPUTY&&Rules.allowed(a.role,"STUDENTS",d.delegations(a.id).map{it.permissionId to it.subjectId}));require(d.user(userId)?.groupId==a.groupId);return d.binding(userId)?.active==true&&d.user(userId)?.active==true}
 private fun addStudent(a:User,name:String,number:String,checkDuplicate:Boolean=true):Student {
  val n=Rules.name(name);val no=Rules.universityId(number)
  require(!checkDuplicate||d.students(a.groupId).none{StudentReviewRules.idKey(it.universityId)==StudentReviewRules.idKey(no)}){"رقم جامعي مكرر"}
  val u=User(id(),a.groupId,n,Rules.STUDENT,null,true,now());d.user(u)
  return Student(id(),u.id,a.groupId,n,no,true).also{d.student(it);audit(a,"CREATE_STUDENT",it.id)}
 }
 fun addStudent(name:String,number:String)=stateWrite{addStudent(requireAccess("STUDENTS"),name,number)}
 fun updateStudent(sid:String,name:String,number:String,active:Boolean)=stateWrite{
  val a=requireAccess("STUDENTS");val s=requireNotNull(d.student(sid));require(s.groupId==a.groupId)
  val n=Rules.name(name);val no=Rules.universityId(number)
  require(d.students(a.groupId).none{it.id!=sid&&StudentReviewRules.idKey(it.universityId)==StudentReviewRules.idKey(no)}){"رقم جامعي مكرر"}
  d.updateStudent(s.copy(name=n,universityId=no,active=active))
  val u=requireNotNull(d.user(s.userId));d.updateUser(u.copy(name=n,active=active))
  // Only the owner may invalidate a device; disabling a bound account requires owner approval.
  if(!active&&u.active&&d.binding(u.id)?.active==true){owner();invalidateBinding(a,u.id,"ACCOUNT_DISABLED")}
  audit(a,"UPDATE_STUDENT",sid)
 }
 internal fun studentCsvTemplateScope(expectedActorId:String):ImportScope=tx{
  val a=requireAccess("STUDENTS")
  require(a.id==expectedActorId){"تغير الحساب؛ أعد فتح شاشة الطلاب"}
  ImportScope(a.id,a.groupId)
 }
 internal fun studentCsvTemplateBytes(expected:ImportScope,format:StudentTemplateFormat=StudentTemplateFormat.CSV):ByteArray=tx{
  val a=requireAccess("STUDENTS")
  require(a.id==expected.actorId&&a.groupId==expected.groupId){"تغير الحساب أو المجموعة؛ أعد حفظ القالب"}
  format.bytes()
 }
 internal fun redactedImportErrors(preview:ImportErrorPreview):ByteArray=tx{
  when(preview){
   is ImportErrorPreview.Students->{
    val a=requireAccess("STUDENTS")
    val review=preview.review
    require(ImportScope(a.id,a.groupId)==review.scope){"تغير الحساب أو المجموعة؛ أعد المعاينة"}
    require(d.students(a.groupId).map{it.universityId}.toSet()==review.existing){"تغيرت سجلات الطلاب؛ أعد المعاينة"}
    RedactedImportErrorsCsv.students(review)
   }
   is ImportErrorPreview.Catalog->{
    val review=preview.review
    val draft=review.draft
    val original=draft.context
    val current=catalogContext(draft.kind,original.termId,original.schedule?.id)
    require(current==original){"تغير الحساب أو بيانات المعاينة؛ أعد الاستيراد"}
    val checked=CatalogDraftReader.validate(draft.kind,current,draft.rows,true)
    RedactedImportErrorsCsv.catalog(checked)
   }
  }
 }
 // Subject membership administration remains owner-only until delegated membership
 // scopes are versioned. No subject-only import creates a whole-group Student.
 private fun subjectCandidateTarget(a:User,sid:String):Subject{
  val s=ownedSubject(a,sid,true)
  require(s.active&&s.membershipMode=="EXPLICIT"){"اختر مادة نشطة بنمط طلاب محددين"}
  return s
 }
 internal fun prepareSubjectCandidateReview(sid:String,type:String,input:java.io.InputStream,format:String):SubjectCandidateReview=tx{
  val a=owner();val subject=subjectCandidateTarget(a,sid)
  require(type in setOf("REGULAR","CARRYOVER"))
  val review=prepareStudentReview(input,format)
  SubjectCandidateReview(subject,type,review)
 }
 internal fun prepareSubjectMapping(sid:String,type:String,input:java.io.InputStream,format:String):SubjectMappingDraft=tx{
  val a=owner();val subject=subjectCandidateTarget(a,sid)
  require(type in setOf("REGULAR","CARRYOVER"))
  SubjectMappingDraft(subject,type,prepareStudentMapping(input,format))
 }
 internal fun projectSubjectMapping(target:SubjectMappingDraft,mapping:StudentColumnMapping):SubjectCandidateReview=tx{
  val a=owner();val subject=subjectCandidateTarget(a,target.subject.id)
  require(target.subject==subject&&target.draft.scope==ImportScope(a.id,a.groupId)&&target.type in setOf("REGULAR","CARRYOVER")){"تغيرت المادة أو الحساب؛ أعد تعيين الأعمدة"}
  SubjectCandidateReview(subject,target.type,projectStudentMapping(target.draft,mapping))
 }
 internal fun saveSubjectCandidates(preview:SubjectCandidateReview,sourceRows:Set<Int>):Int=stateWrite{
  val a=owner();val s=subjectCandidateTarget(a,preview.subject.id)
  require(s==preview.subject&&preview.review.scope==ImportScope(a.id,a.groupId)){"تغيرت المادة أو الحساب؛ أعد المعاينة"}
  val review=preview.review;val source=requireNotNull(review.source)
  val existing=d.students(a.groupId)
  require(existing.map{it.universityId}.toSet()==review.existing){"تغير كشف الطلاب؛ أعد المعاينة"}
  require(review.rows.none{it.selected}){"هذا المسار للمسودات فقط"}
  val rows=CandidateRules.eligible(review).filter{it.sourceRow in sourceRows}
  require(rows.isNotEmpty()&&rows.size==sourceRows.size&&sourceRows.all{it>0}){"حدد المرشحين المراد حفظهم صراحة"}
  require(d.savedSubjectCandidateRows(a.groupId,s.id,source.digest).none{it in sourceRows}){"سبق حفظ الصف لهذه المادة"}
  val prior=d.subjectCandidateItems(a.groupId,s.id)
  val priorKeys=prior.mapNotNull{item->
   if(item.resolution=="UNRESOLVED")item.candidateNumber else item.studentId?.let{d.student(it)?.universityId}
  }.map(StudentReviewRules::idKey).toSet()
  // Reject a repeated known ID in this target even across different files. No name-only
  // matching and no deduplication across different subjects.
  val keys=rows.mapNotNull{CandidateRules.proposedId(it.number)?.let(StudentReviewRules::idKey)}
  require(keys.distinct().size==keys.size&&keys.none{it in priorKeys}){"رقم مكرر في هذه المادة؛ راجع المرشح الموجود أو اختر صفًا واحدًا"}
  val batch=id()
  d.importBatch(ImportBatch(batch,a.groupId,a.id,SubjectCandidateRules.kind(preview.type),source.format,source.digest,source.profileVersion,
   s.id,s.termId,null,null,rows.size,0,0,0,"DRAFT",now(),null))
  d.bulkStudentImportItems(rows.map{r->ImportItem(id(),batch,null,r.sourceRow,null,"UNRESOLVED",
   CandidateRules.reason(r.number,review.existing),requireNotNull(CandidateRules.nameOrNull(r.name)),CandidateRules.proposedId(r.number),
   null,null,s.id,null,null,null,null)})
  audit(a,"SUBJECT_CANDIDATE_SAVE",batch,"COUNT_"+rows.size)
  rows.size
 }
 internal fun subjectCandidates(sid:String,query:String=""):List<SubjectCandidate> =tx{
  val a=owner();val s=subjectCandidateTarget(a,sid)
  val batches=mutableMapOf<String,ImportBatch>()
  d.subjectCandidateItems(a.groupId,sid).filter{it.resolution=="UNRESOLVED"&&CandidateRules.matches(it,query,null)}.map{item->
   val batch=batches.getOrPut(item.batchId){requireNotNull(d.subjectCandidateBatch(a.groupId,item.batchId))}
   require(batch.termId==s.termId&&batch.targetKey==s.id&&item.subjectId==s.id)
   SubjectCandidate(ImportScope(a.id,a.groupId),s,item,SubjectCandidateRules.type(batch.kind))
  }
 }
 private fun checkedSubjectCandidate(a:User,expected:SubjectCandidate):ImportItem{
  val s=subjectCandidateTarget(a,expected.subject.id)
  require(expected.scope==ImportScope(a.id,a.groupId)&&s==expected.subject){"تغير الحساب أو المادة"}
  val item=requireNotNull(d.subjectCandidateItems(a.groupId,s.id).singleOrNull{it.id==expected.item.id&&it.resolution=="UNRESOLVED"})
  val batch=requireNotNull(d.subjectCandidateBatch(a.groupId,item.batchId))
  require(item==expected.item&&batch.termId==s.termId&&batch.targetKey==s.id&&SubjectCandidateRules.type(batch.kind)==expected.type){"تغيرت المسودة؛ أعد فتحها"}
  return item
 }
 internal fun subjectCandidateLinkOptions(expected:SubjectCandidate,number:String):List<Student> =tx{
  val a=owner();checkedSubjectCandidate(a,expected)
  val no=requireNotNull(CandidateRules.proposedId(number)){"أدخل رقمًا جامعيًا متحققًا منه"}
  d.students(a.groupId).filter{StudentReviewRules.idKey(it.universityId)==StudentReviewRules.idKey(no)}
 }
 internal fun promoteSubjectCandidate(expected:SubjectCandidate,name:String,number:String,confirmed:Boolean):Student=stateWrite{
  val a=owner();val item=checkedSubjectCandidate(a,expected)
  require(confirmed){"يلزم تأكيد الهوية والعضوية"}
  val row=CandidateRules.verified(name,number)
  require(d.students(a.groupId).none{StudentReviewRules.idKey(it.universityId)==StudentReviewRules.idKey(row.number)}){"رقم موجود أو ملتبس؛ استخدم الربط بهوية موجودة"}
  require(d.subjectCandidateItems(a.groupId,expected.subject.id).none{it.id!=item.id&&it.resolution=="UNRESOLVED"&&it.candidateNumber?.let{n->StudentReviewRules.idKey(n)==StudentReviewRules.idKey(row.number)}==true}){"الرقم مقترح لمرشح آخر في المادة؛ راجع الالتباس أولًا"}
  val st=insertReviewedStudents(a,expected.scope,listOf(row),StudentEligibility.SUBJECT_ONLY).single()
  setSubjectMember(expected.subject.id,st.id,expected.type)
  require(d.updateCandidateItem(item.copy(resolution="PROMOTED",reasonCode=null,candidateName=null,candidateNumber=null,studentId=st.id))==1)
  audit(a,"SUBJECT_CANDIDATE_PROMOTE",item.id)
  st
 }
 internal fun resolveSubjectCandidate(expected:SubjectCandidate,studentId:String,number:String,confirmed:Boolean)=stateWrite{
  val a=owner();val item=checkedSubjectCandidate(a,expected)
  require(confirmed){"تأكيد الهوية والعضوية مطلوب"}
  val no=requireNotNull(CandidateRules.proposedId(number))
  val matches=d.students(a.groupId).filter{StudentReviewRules.idKey(it.universityId)==StudentReviewRules.idKey(no)}
  val st=requireNotNull(matches.singleOrNull()){"الرقم غير موجود أو ملتبس؛ استخدم الاعتماد الصريح لهوية مقيدة بمادة عند التحقق"}
  require(st.id==studentId&&st.active){"السجل غير صالح للربط"}
  val sid=expected.subject.id
  val open=d.membershipHistory(sid).filter{it.studentId==st.id&&it.validUntil==null}
  require(open.size<=1&&open.all{it.enrollmentType==expected.type}){"عضوية مختلفة موجودة؛ راجعها يدويًا"}
  if(open.isEmpty())setSubjectMember(sid,st.id,expected.type)
  require(d.updateCandidateItem(item.copy(resolution="LINKED",reasonCode=null,candidateName=null,candidateNumber=null,studentId=st.id))==1)
  audit(a,"SUBJECT_CANDIDATE_LINK",item.id)
 }
 internal fun editSubjectCandidate(expected:SubjectCandidate,name:String,number:String)=stateWrite{
  val a=owner();val item=checkedSubjectCandidate(a,expected)
  val n=requireNotNull(CandidateRules.nameOrNull(name))
  val no=CandidateRules.proposedId(number)
  require(number.isBlank()||no!=null){"رقم غير صالح"}
  val duplicate=no!=null&&d.subjectCandidateItems(a.groupId,expected.subject.id).any{it.id!=item.id&&
   (it.candidateNumber?:it.studentId?.let{sid->d.student(sid)?.universityId})?.let{v->StudentReviewRules.idKey(v)==StudentReviewRules.idKey(no)}==true}
  require(!duplicate){"رقم مكرر في مرشحي المادة"}
  require(d.updateCandidateItem(item.copy(candidateName=n,candidateNumber=no,reasonCode=CandidateRules.reason(number,d.students(a.groupId).map{it.universityId}.toSet())))==1)
  audit(a,"SUBJECT_CANDIDATE_EDIT",item.id)
 }
 internal fun rejectSubjectCandidate(expected:SubjectCandidate,confirmed:Boolean)=stateWrite{
  val a=owner();val item=checkedSubjectCandidate(a,expected);require(confirmed)
  require(d.updateCandidateItem(item.copy(resolution="REJECTED",reasonCode=null,candidateName=null,candidateNumber=null))==1)
  audit(a,"SUBJECT_CANDIDATE_REJECT",item.id)
 }
 internal fun saveUnresolvedCandidates(review:StudentReview,sourceRows:Set<Int>,commitSelected:Boolean=false):CandidateSaveResult=stateWrite{
  val a=requireAccess("STUDENTS")
  require(review.scope==ImportScope(a.id,a.groupId)){"تغير الحساب أو المجموعة؛ أعد المعاينة"}
  val source=requireNotNull(review.source)
  val existing=d.students(a.groupId).map{it.universityId}.toSet()
  require(existing==review.existing){"تغيرت سجلات الطلاب؛ أعد المعاينة"}
  val candidates=CandidateRules.eligible(review).filter{it.sourceRow in sourceRows}
  require(candidates.isNotEmpty()&&candidates.size==sourceRows.size&&sourceRows.all{it>0}){"اختر صفوفًا غير محددة ذات أسماء صالحة"}
  require(d.savedCandidateRows(a.groupId,source.digest).none{it in sourceRows}){"سبق حفظ مرشح من صف المصدر نفسه؛ راجع المسودات"}
  val selected=review.rows.count{it.selected}
  require(commitSelected||selected==0){"ألغ تحديد الطلاب أو اختر الحفظ المشترك الصريح"}
  if(commitSelected)require(selected>0){"حدد الطلاب الصالحين أولًا"}
  val committed=if(commitSelected)commitStudentReview(review) else 0
  val batch=id();val time=now()
  d.importBatch(ImportBatch(batch,a.groupId,a.id,"STUDENT_CANDIDATES",source.format,source.digest,source.profileVersion,
   "group",null,null,null,candidates.size,0,0,0,"DRAFT",time,null))
  val priorKeys=d.unresolvedCandidates(a.groupId).mapNotNull{it.candidateNumber}.map(StudentReviewRules::idKey).toSet()
  val counts=review.rows.groupingBy{StudentReviewRules.idKey(it.number)}.eachCount()
  val occupied=d.students(a.groupId).map{it.universityId}.toSet()
  val items=candidates.map{row->
   val reason=CandidateRules.reason(row.number,occupied,(counts[StudentReviewRules.idKey(row.number)]?:0)>1||StudentReviewRules.idKey(row.number) in priorKeys)
   ImportItem(id(),batch,null,row.sourceRow,null,"UNRESOLVED",reason,
    requireNotNull(CandidateRules.nameOrNull(row.name)),CandidateRules.proposedId(row.number),
    null,null,null,null,null,null,null)
  }
  d.bulkStudentImportItems(items)
  audit(a,"CANDIDATE_DRAFT_SAVE",batch,"COUNT_"+items.size)
  CandidateSaveResult(committed,items.size)
 }
 internal fun unresolvedCandidates(query:String="",reason:String?=null):List<UnresolvedCandidate> =tx{
  val a=requireAccess("STUDENTS")
  val scope=ImportScope(a.id,a.groupId)
  val batches=mutableMapOf<String,ImportBatch>()
  d.unresolvedCandidates(a.groupId).filter{CandidateRules.matches(it,query,reason)}.map{item->
   val batch=batches.getOrPut(item.batchId){requireNotNull(d.candidateBatch(a.groupId,item.batchId))}
   UnresolvedCandidate(scope,item,batch.createdAt)
  }
 }
 private fun currentCandidate(a:User,expected:UnresolvedCandidate):ImportItem{
  require(expected.scope==ImportScope(a.id,a.groupId)){"تغير الحساب أو المجموعة"}
  val current=requireNotNull(d.unresolvedCandidate(a.groupId,expected.item.id)){"المسودة لم تعد متاحة"}
  require(current==expected.item){"تغيرت المسودة؛ أعد فتحها"}
  return current
 }
 internal fun editUnresolvedCandidate(expected:UnresolvedCandidate,name:String,number:String)=stateWrite{
  val a=requireAccess("STUDENTS");val item=currentCandidate(a,expected)
  val n=requireNotNull(CandidateRules.nameOrNull(name)){"الاسم غير صالح"}
  val no=CandidateRules.proposedId(number)
  require(number.isBlank()||no!=null){"صحح الرقم الجامعي أو اتركه فارغًا"}
  val existing=d.students(a.groupId).map{it.universityId}.toSet()
  val duplicate=no!=null&&d.unresolvedCandidates(a.groupId).any{it.id!=item.id&&it.candidateNumber?.let{v->StudentReviewRules.idKey(v)==StudentReviewRules.idKey(no)}==true}
  require(d.updateCandidateItem(item.copy(candidateName=n,candidateNumber=no,reasonCode=CandidateRules.reason(number,existing,duplicate)))==1)
  audit(a,"CANDIDATE_EDIT",item.id)
 }
 internal fun promoteUnresolvedCandidate(expected:UnresolvedCandidate,name:String,number:String,confirmed:Boolean):Student=stateWrite{
  val a=requireAccess("STUDENTS");val item=currentCandidate(a,expected)
  require(confirmed){"يلزم تأكيد الهوية صراحة"}
  val row=CandidateRules.verified(name,number)
  val student=insertReviewedStudents(a,expected.scope,listOf(row)).single()
  require(d.updateCandidateItem(item.copy(resolution="PROMOTED",reasonCode=null,candidateName=null,candidateNumber=null,studentId=student.id))==1)
  audit(a,"CANDIDATE_PROMOTE",item.id)
  student
 }
 internal fun candidateLinkOptions(expected:UnresolvedCandidate,number:String):List<Student> =tx{
  val a=requireAccess("STUDENTS");currentCandidate(a,expected)
  val no=requireNotNull(CandidateRules.proposedId(number)){"أدخل الرقم الجامعي المتحقق منه"}
  d.students(a.groupId).filter{StudentReviewRules.idKey(it.universityId)==StudentReviewRules.idKey(no)}
 }
 internal fun linkUnresolvedCandidate(expected:UnresolvedCandidate,studentId:String,number:String,confirmed:Boolean)=stateWrite{
  val a=requireAccess("STUDENTS");val item=currentCandidate(a,expected)
  require(confirmed){"يلزم تأكيد الربط صراحة"}
  val no=requireNotNull(CandidateRules.proposedId(number))
  val matches=d.students(a.groupId).filter{StudentReviewRules.idKey(it.universityId)==StudentReviewRules.idKey(no)}
  require(matches.singleOrNull()?.id==studentId){"لا يوجد سجل فريد مطابق للرقم الجامعي في المجموعة"}
  require(d.updateCandidateItem(item.copy(resolution="LINKED",reasonCode=null,candidateName=null,candidateNumber=null,studentId=studentId))==1)
  audit(a,"CANDIDATE_LINK",item.id)
 }
 internal fun discardUnresolvedCandidate(expected:UnresolvedCandidate,confirmed:Boolean)=stateWrite{
  val a=requireAccess("STUDENTS");val item=currentCandidate(a,expected)
  require(confirmed){"يلزم تأكيد الرفض"}
  require(d.updateCandidateItem(item.copy(resolution="REJECTED",reasonCode=null,candidateName=null,candidateNumber=null))==1)
  audit(a,"CANDIDATE_REJECT",item.id)
 }
 internal fun prepareStudentMapping(input:java.io.InputStream,format:String):StudentMappingDraft=tx{
  val a=requireAccess("STUDENTS")
  StudentMappingDraft.read(ImportScope(a.id,a.groupId),input,format)
 }
 internal fun projectStudentMapping(draft:StudentMappingDraft,mapping:StudentColumnMapping):StudentReview=tx{
  val a=requireAccess("STUDENTS")
  require(draft.scope==ImportScope(a.id,a.groupId)){"تغير الحساب أو المجموعة؛ اختر الكشف مجددًا"}
  draft.project(mapping,d.students(a.groupId).map{it.universityId}.toSet())
 }
 internal fun prepareStudentReview(input:java.io.InputStream,format:String):StudentReview{
  val a=requireAccess("STUDENTS")
  val bytes=StudentImport.bytes(input)
  val rows=StudentImport.candidates(bytes.inputStream(),format)
  return StudentReview(ImportScope(a.id,a.groupId),rows,d.students(a.groupId).map{it.universityId}.toSet(),ImportSourceMeta.from(bytes,format))
 }
 private fun recordBatch(a:User,kind:String,source:ImportSourceMeta,target:String,termId:String?,scheduleId:String?,
  total:Int,plan:List<List<String>>,items:List<ImportItem>):Int{
  val n=items.size;require(n in 1..total&&n==plan.size)
  val batch=id();val time=now()
  d.importBatch(ImportBatch(batch,a.groupId,a.id,kind,source.format,source.digest,source.profileVersion,target,termId,scheduleId,
   ImportHistory.planHash(plan),total,n,n,total-n,"COMMITTED",time,time))
  if(kind=="STUDENTS") d.bulkStudentImportItems(items.map{it.copy(batchId=batch)})
  else items.forEach{d.importItem(it.copy(batchId=batch))}
  audit(a,"IMPORT_BATCH",batch,kind)
  return n
 }
 private fun importedItem(row:Int,student:String?=null,teacher:String?=null,subject:String?=null,lecture:String?=null)=
  ImportItem(id(),"",null,row,null,"CREATED",null,null,null,student,teacher,subject,lecture,null,null,null)
 internal fun commitStudentReview(review:StudentReview)=stateWrite{
  val a=requireAccess("STUDENTS");val source=requireNotNull(review.source)
  val chosen=review.rows.filter{it.selected};val plan=review.plan()
  val students=insertReviewedStudents(a,review.scope,plan)
  require(chosen.size==students.size)
  val items=chosen.zip(students).map{(row,student)->importedItem(row.sourceRow,student=student.id)}
  recordBatch(a,"STUDENTS",source,"group",null,null,review.rows.size,plan.map{listOf(it.name,it.number)},items)
 }
 internal fun commitStudentReview(scope:ImportScope,rows:List<ImportRow>)=stateWrite{
  insertReviewedStudents(requireAccess("STUDENTS"),scope,rows).size
 }
 // Caller owns the enclosing transaction, including batch history and its audit if applicable.
 private fun insertReviewedStudents(a:User,scope:ImportScope,rows:List<ImportRow>,enrollmentScope:String=StudentEligibility.GROUP_REGULAR):List<Student>{
  require(enrollmentScope in setOf(StudentEligibility.GROUP_REGULAR,StudentEligibility.SUBJECT_ONLY))
  require(a.id==scope.actorId&&a.groupId==scope.groupId){"تغير الحساب أو المجموعة؛ أعد المعاينة"}
  require(rows.size in 1..5000)
  val existing=d.students(a.groupId).map{it.universityId}.toSet()
  val candidates=rows.mapIndexed{i,r->ReviewRow(i+1,r.name,r.number,true)}
  require(StudentReviewRules.issues(candidates,existing).values.all{it.isEmpty()}){"تغيرت البيانات أو يوجد صف غير صالح؛ راجع الكشف مجددًا"}
  val users=ArrayList<User>(rows.size)
  val students=ArrayList<Student>(rows.size)
  val audits=ArrayList<AuditLog>(rows.size)
  rows.forEach{ row->
   val name=Rules.name(row.name);val number=Rules.universityId(row.number)
   val user=User(id(),a.groupId,name,Rules.STUDENT,null,true,now())
   val student=Student(id(),user.id,a.groupId,name,number,true,enrollmentScope)
   users.add(user);students.add(student);audits.add(AuditLog(id(),a.id,"CREATE_STUDENT",student.id,"",now()))
  }
  d.bulkStudentUsers(users)
  d.bulkStudents(students)
  d.bulkStudentAudits(audits)
  return students
 }
 fun importStudents(rows:List<ImportRow>)=stateWrite{
  val a=requireAccess("STUDENTS");require(rows.size in 1..5000)
  val used=d.students(a.groupId).map{StudentReviewRules.idKey(it.universityId)}.toMutableSet()
  rows.forEach{Rules.name(it.name);require(used.add(StudentReviewRules.idKey(Rules.universityId(it.number)))){"رقم جامعي مكرر"}}
  rows.forEach{addStudent(a,it.name,it.number,false)};rows.size
 }
 private fun catalogPermission(kind:DraftKind)=when(kind){
  DraftKind.TEACHERS->"TEACHERS";DraftKind.SUBJECTS->"SUBJECTS";DraftKind.TIMETABLE->"SCHEDULES"
 }
 private fun catalogContext(kind:DraftKind,termId:String?,scheduleId:String?):CatalogContext{
  // Bulk operations require full permission; scoped deputies retain manual workflows.
  val a=requireAccess(catalogPermission(kind))
  if(kind==DraftKind.TEACHERS)require(termId==null) else termFor(a,requireNotNull(termId),true)
  if(kind!=DraftKind.TIMETABLE)require(scheduleId==null)
  val teachers=d.teachers(a.groupId).map{CatalogRef(it.id,it.name)}.sortedBy{it.id}
  val activeTeachers=d.teachers(a.groupId).filter{it.active}.map{CatalogRef(it.id,it.name)}.sortedBy{it.id}
  val termSubjects=termId?.let(d::subjects).orEmpty()
  val subjects=termSubjects.filter{it.active}.map{CatalogRef(it.id,it.name,it.teacherId)}.sortedBy{it.id}
  val s=if(kind==DraftKind.TIMETABLE)requireNotNull(d.schedule(requireNotNull(scheduleId))) else null
  if(s!=null){
   require(s.termId==termId&&s.status=="DRAFT"){"اختر مسودة غير معتمدة"}
   val current=d.approvedForGroup(a.groupId,s.weekStart)
   require(if(s.baseScheduleId==null)current.isEmpty() else current.singleOrNull()?.id==s.baseScheduleId){"المسودة قديمة"}
  }
  return CatalogContext(ImportScope(a.id,a.groupId),termId,s?.let{LocalDate.parse(it.weekStart)},
   if(kind==DraftKind.TEACHERS)teachers else activeTeachers,subjects,s,s?.let{d.lectures(it.id).sortedBy{l->l.id}}?:emptyList(),
   if(kind==DraftKind.TIMETABLE&&a.role==Rules.OWNER)teachers else activeTeachers,
   if(kind==DraftKind.TIMETABLE&&a.role==Rules.OWNER)termSubjects.map{CatalogRef(it.id,it.name,it.teacherId)}.sortedBy{it.id} else subjects,
   if(kind==DraftKind.TIMETABLE)subjects.associate{ref->ref.id to d.subjectTeachers(ref.id).filter{it.validUntil==null}.map{it.teacherId}.toSet()} else emptyMap(),kind==DraftKind.TIMETABLE&&a.role==Rules.OWNER,
   if(kind==DraftKind.TIMETABLE&&a.role==Rules.OWNER)d.rooms(a.groupId).filter{it.active}.map{CatalogRef(it.id,it.labelKey)}.sortedBy{it.id} else emptyList())

 }
 internal fun prepareCatalogMapping(input:java.io.InputStream,format:String,kind:DraftKind,termId:String?=null,scheduleId:String?=null):CatalogMappingDraft=tx{
  val c=catalogContext(kind,termId,scheduleId)
  CatalogMappingDraft.read(kind,c,input,format)
 }
 internal fun projectCatalogMapping(draft:CatalogMappingDraft,mapping:CatalogColumnMapping):CatalogReview=tx{
  val c=catalogContext(draft.kind,draft.context.termId,draft.context.schedule?.id)
  require(c==draft.context){"تغير الحساب أو بيانات الكتالوج؛ أعد اختيار الكشف"}
  draft.project(mapping)
 }
 internal fun prepareCatalogReview(input:java.io.InputStream,format:String,kind:DraftKind,termId:String?=null,scheduleId:String?=null):CatalogReview{
  val c=catalogContext(kind,termId,scheduleId)
  val bytes=StudentImport.bytes(input)
  return CatalogReview(CatalogDraftReader.read(bytes.inputStream(),format,kind,c,true),ImportSourceMeta.from(bytes,format))
 }
 internal fun proposeTimetableCatalog(review:CatalogReview):TimetableCatalogProposal=tx{
  val a=owner();val context=review.draft.context
  require(review.draft.kind==DraftKind.TIMETABLE&&a.id==context.scope.actorId)
  require(catalogContext(DraftKind.TIMETABLE,context.termId,context.schedule?.id)==context){"تغير الحساب أو البيانات؛ أعد المعاينة"}
  TimetableCatalogReview.propose(review)
 }
 internal fun commitTimetableCatalog(review:CatalogReview,confirmed:TimetableCatalogProposal):Int=stateWrite{
  val a=owner();val context=review.draft.context
  val proposal=proposeTimetableCatalog(review)
  require(proposal==confirmed&&proposal.hasChanges){"راجع السجلات المقترحة قبل الحفظ"}
  val termId=requireNotNull(context.termId)
  val teacherIds=context.teachers.groupBy{it.name.trim()}.mapNotNull{(name,rows)->rows.singleOrNull()?.let{name to it.id}}.toMap().toMutableMap()
  val subjectIds=context.subjects.groupBy{it.name.trim()}.mapNotNull{(name,rows)->rows.singleOrNull()?.let{name to it.id}}.toMap().toMutableMap()
  for(name in proposal.teachers)teacherIds[name]=addTeacher(name).id
  for((name,teacher) in proposal.subjects)subjectIds[name]=addSubject(termId,teacherIds.getValue(teacher),name).id
  for((subject,teacher) in proposal.additionalLinks)setAdditionalTeacher(subjectIds.getValue(subject),teacherIds.getValue(teacher),true)
  val updated=catalogContext(DraftKind.TIMETABLE,termId,context.schedule?.id)
  require(updated.scope.actorId==a.id)
  commitCatalogReview(review.copy(draft=review.draft.copy(context=updated)),allowJoint=true)
 }
 internal fun commitCatalogReview(review:CatalogReview):Int=commitCatalogReview(review,allowJoint=false)
 private fun commitCatalogReview(review:CatalogReview,allowJoint:Boolean):Int=stateWrite{
  val original=review.draft.context;val kind=review.draft.kind
  val current=catalogContext(kind,original.termId,original.schedule?.id)
  require(current==original){"تغير الحساب أو البيانات؛ أعد المعاينة"}
  val plan=review.plan(allowJoint)
  val a=requireAccess(catalogPermission(kind))
  if(kind==DraftKind.TEACHERS){
   val all=d.teachers(a.groupId).map{Rules.normalized(it.name)}.toSet()
   require(plan.none{Rules.normalized(it.fields.getValue("teacher")) in all}){"دكتور موجود؛ راجع الهوية"}
  }
  if(kind==DraftKind.SUBJECTS){
   val all=d.subjects(requireNotNull(original.termId)).map{Rules.normalized(it.name)}.toSet()
   require(plan.none{Rules.normalized(it.fields.getValue("subject")) in all}){"مادة موجودة؛ راجع الفصل"}
  }
  val source=requireNotNull(review.source)
  // Existing domain methods run inside the enclosing transaction. No approval call.
  val items=if(kind==DraftKind.TIMETABLE&&allowJoint){
   require(a.role==Rules.OWNER)
   plan.groupBy{it.fields-"teacher"}.values.flatMap{rows->
    val first=rows.first()
    val lecture=putLecture(requireNotNull(original.schedule).id,null,requireNotNull(first.subjectId),
     LocalDate.parse(first.fields.getValue("date")),Rules.minute(first.fields.getValue("start")),Rules.minute(first.fields.getValue("end")),
     first.fields.getValue("room"),"SCHEDULED",requireNotNull(first.teacherId))
    if(rows.size>1){
     val room=original.activeRooms.single{it.name==first.fields.getValue("room")}
     configureAcademicAssignments(a.id,lecture.id,rows.map{AcademicAssignmentChoice(requireNotNull(it.teacherId),room.id,null)},"LECTURE")
    }
    rows.map{importedItem(it.sourceRow,lecture=lecture.id)}
   }
  }else plan.map{row->
   when(kind){
    DraftKind.TEACHERS->importedItem(row.sourceRow,teacher=addTeacher(row.fields.getValue("teacher")).id)
    DraftKind.SUBJECTS->importedItem(row.sourceRow,subject=addSubject(requireNotNull(original.termId),requireNotNull(row.teacherId),row.fields.getValue("subject")).id)
    DraftKind.TIMETABLE->importedItem(row.sourceRow,lecture=putLecture(requireNotNull(original.schedule).id,null,requireNotNull(row.subjectId),
     LocalDate.parse(row.fields.getValue("date")),Rules.minute(row.fields.getValue("start")),Rules.minute(row.fields.getValue("end")),
     row.fields.getValue("room"),"SCHEDULED",requireNotNull(row.teacherId)).id)
   }
  }
  recordBatch(a,kind.name,source,original.schedule?.id?:original.termId?:"group",original.termId,original.schedule?.id,
   review.rows.size,plan.map{row->CatalogDraftReader.fields(kind).map{row.fields.getValue(it)}},items)
 }
 fun teachers(q:String=""):List<Teacher>{val a=requireAccess("TEACHERS");return Rules.sortedNames(d.teachers(a.groupId).filter{Rules.matches(it.name,"",q)},{it.name},{it.id})}
 fun teacherChoices():List<Teacher>{val a=current();require(canManage("SUBJECTS")||canManage("TEACHERS")||canManage("SCHEDULES"));return d.teachers(a.groupId).filter{it.active}}
 fun addTeacher(name:String)=stateWrite{
  val a=requireAccess("TEACHERS");val n=Rules.name(name);val u=User(id(),a.groupId,n,Rules.TEACHER,null,true,now());d.user(u)
  Teacher(id(),u.id,a.groupId,n,true).also{d.teacher(it);audit(a,"CREATE_TEACHER",it.id)}
 }
 fun updateTeacher(tid:String,name:String)=stateWrite{
  val a=requireAccess("TEACHERS");val t=requireNotNull(d.teacher(tid));require(t.groupId==a.groupId)
  val n=Rules.name(name);d.updateTeacher(t.copy(name=n));d.updateUser(requireNotNull(d.user(t.userId)).copy(name=n));audit(a,"UPDATE_TEACHER",tid)
 }
 private fun scopedStudent(a:User)=if(a.role==Rules.STUDENT)d.studentForUser(a.id)?.takeIf{it.enrollmentScope==StudentEligibility.SUBJECT_ONLY}else null
 private fun scopedEligible(a:User,st:Student,subject:Subject,term:AcademicTerm,at:Long,lecture:Lecture?=null):Boolean{
  val groups=if(lecture==null)emptyList()else{
   val assignments=d.lectureAssignments(lecture.id)
   if(assignments.isEmpty()||assignments.any{it.subgroupId==null}&&assignments.any{it.subgroupId!=null})return false
   assignments.mapNotNull{it.subgroupId}.distinct().map{d.subgroup(it)?:return false}
  }
  return StudentEligibility.eligible(st,a,subject,term,at,d.membershipHistory(subject.id),groups,groups.flatMap{d.subgroupHistory(it.id)})
 }
 fun terms():List<AcademicTerm>{val a=current();val st=scopedStudent(a);val time=now();return d.terms(a.groupId).filter{term->st==null||d.subjects(term.id).any{scopedEligible(a,st,it,term,time)}}}
 fun activeTerm()=terms().firstOrNull{it.status=="ACTIVE"}
 fun createTerm(name:String)=stateWrite{
  val a=owner();require(d.terms(a.groupId).none{it.status=="ACTIVE"}){"أغلق الفصل النشط أولًا"}
  AcademicTerm(id(),a.groupId,Rules.name(name),"ACTIVE",now()).also{d.term(it);audit(a,"CREATE_TERM",it.id)}
 }
 fun closeTerm(tid:String)=stateWrite{
  val a=owner();val t=requireNotNull(d.term(tid));require(t.groupId==a.groupId&&t.status=="ACTIVE")
  d.updateTerm(t.copy(status="CLOSED"));audit(a,"CLOSE_TERM",tid)
 }
 fun activateTerm(tid:String)=stateWrite{
  val a=owner();val t=requireNotNull(d.term(tid));require(t.groupId==a.groupId&&t.status=="CLOSED"&&d.terms(a.groupId).none{it.status=="ACTIVE"})
  d.updateTerm(t.copy(status="ACTIVE"));audit(a,"ACTIVATE_TERM",tid)
 }
 fun archiveTerm(tid:String)=stateWrite{
  val a=owner();val t=requireNotNull(d.term(tid));require(t.groupId==a.groupId&&t.status!="ARCHIVED")
  d.updateTerm(t.copy(status="ARCHIVED"));audit(a,"ARCHIVE_TERM",tid)
 }
 private fun termFor(a:User,tid:String,write:Boolean=false)=requireNotNull(d.term(tid)).also{require(it.groupId==a.groupId&&(!write||it.status=="ACTIVE")){"الفصل غير متاح للتعديل"}}
 fun subjects(tid:String):List<Subject>{
  val a=current();termFor(a,tid)
  return when(a.role){
   Rules.OWNER->d.subjects(tid)
   Rules.DEPUTY->d.subjects(tid).filter{Rules.allowed(a.role,"SUBJECTS",d.delegations(a.id).map{it.permissionId to it.subjectId},it.id)||Rules.allowed(a.role,"SCHEDULES",d.delegations(a.id).map{it.permissionId to it.subjectId},it.id)||scope(a,Rules.ATTENDANCE,it.id)}
   Rules.TEACHER->d.subjects(tid).filter{subject->val teacher=d.teacherForUser(a.id)?.id;d.subjectTeachers(subject.id).any{it.teacherId==teacher&&it.validUntil==null}||d.schedules(tid).filter{it.status=="APPROVED"}.any{s->d.lectures(s.id).any{l->l.subjectId==subject.id&&d.lectureAssignments(l.id).any{it.teacherId==teacher}}}}
   Rules.STUDENT->{val st=scopedStudent(a);val term=termFor(a,tid);val time=now();d.subjects(tid).filter{st==null||scopedEligible(a,st,it,term,time)}}
   else->d.subjects(tid)
  }
 }
 fun addSubject(tid:String,teacherId:String,name:String)=stateWrite{
  val a=requireAccess("SUBJECTS");termFor(a,tid,true);require(d.teacher(teacherId)?.groupId==a.groupId)
  Subject(id(),tid,teacherId,Rules.name(name),true).also{d.subject(it);audit(a,"CREATE_SUBJECT",it.id)}
 }
 fun updateSubject(sid:String,teacherId:String,name:String,active:Boolean)=stateWrite{
  val a=requireAccess("SUBJECTS",sid);val s=requireNotNull(d.subject(sid));termFor(a,s.termId,true);require(d.teacher(teacherId)?.groupId==a.groupId)
  require(teacherId==s.teacherId||d.subjectTeachers(sid).none{it.teacherId==teacherId&&it.validUntil==null}){"أنه التكليف الإضافي للدكتور أولًا قبل اختياره دكتورًا أساسيًا"}
  d.updateSubject(s.copy(teacherId=teacherId,name=Rules.name(name),active=active));audit(a,"UPDATE_SUBJECT",sid)
 }
 // Advanced local administration; owner only until delegated wire scopes are versioned.
 private fun catalogLabel(value:String,max:Int)=value.trim().also{
  require(it.isNotEmpty()&&it.length<=max&&it.none{c->c.isISOControl()||Character.getType(c)==Character.FORMAT.toInt()}){"اسم غير صالح"}
 }
 private fun ownedSubgroup(a:User,id:String,write:Boolean=false)=requireNotNull(d.subgroup(id)).also{termFor(a,it.termId,write)}
 private fun ownedSubject(a:User,id:String,write:Boolean=false)=requireNotNull(d.subject(id)).also{termFor(a,it.termId,write)}
 private fun ownedStudent(a:User,id:String)=requireNotNull(d.student(id)).also{require(it.groupId==a.groupId){"الطالب خارج المجموعة"}}
 private fun nextBoundary(values:List<Long>):Long=maxOf(now(),(values.maxOrNull()?:0)+1)
 fun subgroups(tid:String):List<Subgroup>{val a=owner();termFor(a,tid);return d.subgroups(tid)}
 fun addSubgroup(tid:String,label:String)=stateWrite{
  val a=owner();termFor(a,tid,true);val name=catalogLabel(label,200)
  require(d.subgroups(tid).none{it.labelKey==name}){"اسم المجموعة الفرعية موجود"}
  Subgroup(id(),tid,name,name,true,now()).also{d.subgroup(it);audit(a,"CREATE_SUBGROUP",it.id)}
 }
 fun archiveSubgroup(gid:String)=stateWrite{
  val a=owner();val g=ownedSubgroup(a,gid,true);require(g.active)
  require(d.subgroupInUse(gid)==0){"المجموعة مرتبطة بجدول؛ لا يمكن أرشفتها الآن"}
  d.subgroupHistory(gid).filter{it.validUntil==null}.forEach{d.updateStudentSubgroup(it.copy(validUntil=nextBoundary(listOf(it.validFrom))))}
  d.updateSubgroup(g.copy(active=false));audit(a,"ARCHIVE_SUBGROUP",gid)
 }
 fun subgroupMembers(gid:String):List<Student>{
  val a=owner();ownedSubgroup(a,gid)
  val ids=d.subgroupHistory(gid).filter{it.validUntil==null}.map{it.studentId}.toSet()
  return d.students(a.groupId).filter{it.id in ids}
 }
 fun setSubgroupMember(gid:String,sid:String,include:Boolean)=stateWrite{
  val a=owner();val g=ownedSubgroup(a,gid,true);val s=ownedStudent(a,sid)
  require(g.active&&(!include||s.active&&s.enrollmentScope==StudentEligibility.GROUP_REGULAR)){"المجموعة الفرعية مخصصة للطلاب المنتظمين"}
  val history=d.subgroupHistory(gid).filter{it.studentId==sid}
  val open=history.singleOrNull{it.validUntil==null}
  if(include){require(open==null){"الطالب مسجل بالفعل"};d.studentSubgroup(StudentSubgroup(sid,gid,nextBoundary(history.map{it.validUntil?:it.validFrom}),null))}
  else{requireNotNull(open);d.updateStudentSubgroup(open.copy(validUntil=nextBoundary(listOf(open.validFrom))))}
  audit(a,if(include)"ADD_SUBGROUP_MEMBER" else "END_SUBGROUP_MEMBER",gid,sid)
 }
 fun assignedTeachers(sid:String):List<Pair<Teacher,Boolean>>{
  val a=owner();val s=ownedSubject(a,sid)
  val ids=d.subjectTeachers(sid).filter{it.validUntil==null}.map{it.teacherId}.toSet()
  return d.teachers(a.groupId).filter{it.id in ids}.map{it to (it.id==s.teacherId)}
 }
 fun setAdditionalTeacher(sid:String,teacherId:String,include:Boolean)=stateWrite{
  val a=owner();val s=ownedSubject(a,sid,true);val teacher=requireNotNull(d.teacher(teacherId))
  require(s.active&&teacher.groupId==a.groupId&&(!include||teacher.active))
  require(s.teacherId!=teacherId){"الدكتور الأساسي يدار من تعديل المادة"}
  val history=d.subjectTeachers(sid).filter{it.teacherId==teacherId};val open=history.singleOrNull{it.validUntil==null}
  if(include){require(open==null){"الدكتور مرتبط بالفعل"};d.subjectTeacher(SubjectTeacher(sid,teacherId,nextBoundary(history.map{it.validUntil?:it.validFrom}),null,"CONFIRMED"))}
  else{requireNotNull(open);d.updateSubjectTeacher(open.copy(validUntil=nextBoundary(listOf(open.validFrom))))}
  audit(a,if(include)"ADD_SUBJECT_TEACHER" else "END_SUBJECT_TEACHER",sid,teacherId)
 }
 fun membershipSubject(sid:String):Subject{val a=owner();return ownedSubject(a,sid)}
 fun subjectMembers(sid:String):List<Pair<Student,String>>{
  val a=owner();ownedSubject(a,sid)
  val rows=d.membershipHistory(sid).filter{it.validUntil==null}.associateBy{it.studentId}
  return d.students(a.groupId).mapNotNull{s->rows[s.id]?.let{s to it.enrollmentType}}
 }
 fun setMembershipMode(sid:String,mode:String)=stateWrite{
  val a=owner();val s=ownedSubject(a,sid,true);require(s.active&&mode in listOf("UNVERIFIED","ALL_GROUP","EXPLICIT"))
  d.updateSubject(s.copy(membershipMode=mode));audit(a,"SET_MEMBERSHIP_MODE",sid,mode)
 }
 fun setSubjectMember(sid:String,studentId:String,type:String?)=stateWrite{
  val a=owner();val s=ownedSubject(a,sid,true);val st=ownedStudent(a,studentId)
  require(s.active&&(type==null||st.active));require(type==null||type in listOf("REGULAR","CARRYOVER"))
  val history=d.membershipHistory(sid).filter{it.studentId==studentId};val open=history.singleOrNull{it.validUntil==null}
  if(type==null){requireNotNull(open);d.updateSubjectMembership(open.copy(validUntil=nextBoundary(listOf(open.validFrom))))}
  else{
   require(open?.enrollmentType!=type){"الطالب مسجل بالفعل"}
   val boundary=nextBoundary(history.map{it.validUntil?:it.validFrom})
   if(open!=null)d.updateSubjectMembership(open.copy(validUntil=boundary))
   d.subjectMembership(SubjectMembership(studentId,sid,boundary,null,type))
  }
  audit(a,if(type==null)"END_SUBJECT_MEMBER" else "SET_SUBJECT_MEMBER",sid,studentId)
 }
 fun rooms():List<RoomRecord>{val a=owner();return d.rooms(a.groupId)}
 fun addRoom(label:String)=stateWrite{
  val a=owner();val name=catalogLabel(label,100);require(d.rooms(a.groupId).none{it.labelKey==name}){"القاعة موجودة"}
  RoomRecord(id(),a.groupId,name,name,true,now()).also{d.room(it);audit(a,"CREATE_ROOM",it.id)}
 }
 fun setRoomActive(rid:String,active:Boolean)=stateWrite{
  val a=owner();val room=requireNotNull(d.room(rid));require(room.groupId==a.groupId)
  require(active||d.roomInUse(rid)==0){"القاعة مرتبطة بجدول قائم"}
  d.updateRoom(room.copy(active=active));audit(a,"SET_ROOM_ACTIVE",rid,active.toString())
 }
 fun admins():List<User>{val a=owner();return d.users(a.groupId).filter{it.role==Rules.DEPUTY}}
 fun createDeputy(name:String,permissions:Set<String>,subjectId:String?=null)=stateWrite{
  val a=owner();require(permissions.isNotEmpty()&&permissions.all{it in Rules.permissions})
  if(subjectId!=null){val sub=requireNotNull(d.subject(subjectId));termFor(a,sub.termId,true);require(permissions.all{it in Rules.subjectPermissions})}
  d.permissions(permissions.map(::Permission))
  val u=User(id(),a.groupId,Rules.name(name),Rules.DEPUTY,null,true,now());d.user(u)
  permissions.forEach{d.delegation(Delegation(id(),u.id,it,subjectId,true,now()))};audit(a,"GRANT_DEPUTY",u.id);u
 }
 fun revokeDeputy(uid:String)=stateWrite{
  val a=owner();val u=requireNotNull(d.user(uid));require(u.groupId==a.groupId&&u.role==Rules.DEPUTY)
  d.delegations(uid).forEach{d.updateDelegation(it.copy(active=false))};d.updateUser(u.copy(active=false));invalidateBinding(a,uid,"DELEGATION_REVOKED");audit(a,"REVOKE_DEPUTY",uid)
 }
 fun auditLogs(offset:Int=0):List<AuditLog>{val a=owner();require(offset>=0);return d.audit(a.groupId,offset)}
 fun schedules(tid:String):List<WeeklySchedule>{val a=current();val term=termFor(a,tid);val st=scopedStudent(a);val time=now();return d.schedules(tid).filter{s->
  (s.status=="APPROVED"||a.role==Rules.OWNER||a.role==Rules.DEPUTY&&canManage("SCHEDULES"))&&(st==null||d.lectures(s.id).any{l->d.subject(l.subjectId)?.let{scopedEligible(a,st,it,term,time,l)}==true})
 }}
 // Legacy inserts regenerate exactly one assignment from the lecture projection.
 private fun requireLegacyAssignment(l:Lecture):LectureAssignment{
  val assignment=requireNotNull(d.lectureAssignments(l.id).singleOrNull()){"تعيين المحاضرة غير مدعوم"}
  require(assignment.id==l.id&&assignment.teacherId==l.teacherId&&assignment.subgroupId==null){"تعيين المحاضرة غير مدعوم"}
  return assignment
 }
 private fun requireCopyableAssignment(l:Lecture,groupId:String){
  val rows=d.lectureAssignments(l.id)
  if(!AcademicAssignments.isLegacy(l,rows)){
   AcademicAssignments.validate(d,l,requireNotNull(d.schedule(l.scheduleId)),groupId,rows,false);return
  }
  val assignment=requireLegacyAssignment(l)
  // SQLite trim() in the compatibility mirror removes ASCII spaces, not all whitespace.
  val roomKey=l.room.trim(' ')
  val room=assignment.roomId?.let{d.room(it)}
  require(assignment.subgroupLabelSnapshot==null&&
   (if(roomKey.isEmpty()) assignment.roomId==null else room!=null&&room.groupId==groupId&&room.labelKey==roomKey)){"تعيين المحاضرة غير مدعوم"}
 }
 fun newSchedule(tid:String,week:LocalDate,copyPrevious:Boolean)=stateWrite{
  val a=current();require(canManage("SCHEDULES"));termFor(a,tid,true);require(Rules.week(week)==week)
  val all=d.schedules(tid);val rev=(all.filter{it.weekStart==week.toString()}.maxOfOrNull{it.revision}?:0)+1
  require(d.approvedForGroup(a.groupId,week.toString()).isEmpty()){"يوجد جدول معتمد؛ انسخه للتعديل"}
  val source=if(copyPrevious)all.firstOrNull{it.weekStart==week.minusDays(7).toString()&&it.status=="APPROVED"} else null
  val copied=source?.let{old->d.lectures(old.id).filter{it.status!="CANCELLED"&&d.subject(it.subjectId)?.active==true&&scope(a,"SCHEDULES",it.subjectId)}}.orEmpty()
  copied.forEach{requireCopyableAssignment(it,a.groupId)}
  val s=WeeklySchedule(id(),tid,week.toString(),rev,"DRAFT",a.id,now());d.schedule(s)
  copied.forEach{l->
   val rows=d.lectureAssignments(l.id);val legacy=AcademicAssignments.isLegacy(l,rows)
   val next=l.copy(id=id(),logicalId=id(),scheduleId=s.id,date=LocalDate.parse(l.date).plusDays(7).toString(),teacherId=if(legacy)requireNotNull(d.subject(l.subjectId)).teacherId else l.teacherId)
   d.lecture(next)
   if(!legacy){d.lectureAssignments(next.id).forEach{d.deleteEnrollmentAssignment(it)};rows.forEach{d.enrollmentAssignment(it.copy(id=id(),lectureId=next.id))}}
  }
  audit(a,"CREATE_SCHEDULE",s.id);s
 }
 fun reviseApproved(scheduleId:String)=stateWrite{
  val a=requireAccess("SCHEDULES");val old=requireNotNull(d.schedule(scheduleId));termFor(a,old.termId,true)
  require(old.status=="APPROVED"&&d.approvedForGroup(a.groupId,old.weekStart).singleOrNull()?.id==old.id){"الجدول ليس النسخة الحالية"}
  val copied=d.lectures(old.id)
  copied.forEach{requireCopyableAssignment(it,a.groupId)}
  val rev=d.schedules(old.termId).filter{it.weekStart==old.weekStart}.maxOf{it.revision}+1
  val draft=WeeklySchedule(id(),old.termId,old.weekStart,rev,"DRAFT",a.id,now(),old.id);d.schedule(draft)
  copied.forEach{l->
   val rows=d.lectureAssignments(l.id);val next=l.copy(id=id(),scheduleId=draft.id);d.lecture(next)
   if(!AcademicAssignments.isLegacy(l,rows)){d.lectureAssignments(next.id).forEach{d.deleteEnrollmentAssignment(it)};rows.forEach{d.enrollmentAssignment(it.copy(id=id(),lectureId=next.id))}}
  }
  audit(a,"REVISE_SCHEDULE",draft.id,old.id);draft
 }
 internal fun scheduleRevisionPreview(draftId:String):ScheduleRevisionDiff.Preview=tx{
  val a=requireAccess("SCHEDULES")
  val draft=requireNotNull(d.schedule(draftId))
  termFor(a,draft.termId,true)
  require(draft.status=="DRAFT"&&draft.baseScheduleId!=null){"المقارنة تتطلب مسودة مراجعة لنفس الأسبوع"}
  val base=d.approvedForGroup(a.groupId,draft.weekStart).singleOrNull()
  require(base!=null&&base.id==draft.baseScheduleId&&base.termId==draft.termId){"المسودة قديمة؛ انسخ الجدول الحالي"}
  fun rows(id:String)=d.lectures(id).map{ScheduleRevisionDiff.Row(it,d.lectureAssignments(it.id))}
  val proposed=rows(draft.id)
  ScheduleRevisionDiff.compare(base.id,draft.id,rows(base.id),proposed,AcademicAssignments.audience(d,termFor(a,draft.termId),proposed,now()))
 }
 fun lectures(scheduleId:String):List<Lecture>{
  val a=current();val s=requireNotNull(d.schedule(scheduleId));termFor(a,s.termId)
  require(s.status=="APPROVED"||a.role==Rules.OWNER||a.role==Rules.DEPUTY&&canManage("SCHEDULES"))
  val st=scopedStudent(a);val term=termFor(a,s.termId);val time=now()
  return d.lectures(scheduleId).filter{
   val assignments=d.lectureAssignments(it.id)
   val legacy=AcademicAssignments.isLegacy(it,assignments)
   val student=if(a.role==Rules.STUDENT)d.studentForUser(a.id)else null
   (a.role!=Rules.TEACHER||assignments.any{row->row.teacherId==d.teacherForUser(a.id)?.id})&&
   (a.role!=Rules.DEPUTY||(legacy&&s.status=="APPROVED")||scope(a,"SCHEDULES",it.subjectId)||s.status=="APPROVED"&&scope(a,Rules.ATTENDANCE,it.subjectId))&&
   (if(a.role==Rules.STUDENT&&!legacy)student!=null&&d.subject(it.subjectId)?.let{sub->scopedEligible(a,student,sub,term,time,it)}==true
    else st==null||d.subject(it.subjectId)?.let{sub->scopedEligible(a,st,sub,term,time,it)}==true)
  }
 }
 internal fun validateLectureEditor(expectedActor:String,scheduleId:String,lectureId:String?,subjectId:String)=tx{
  val a=requireAccess("SCHEDULES",subjectId);require(a.id==expectedActor)
  val s=requireNotNull(d.schedule(scheduleId));termFor(a,s.termId,true);require(s.status=="DRAFT")
  val sub=requireNotNull(d.subject(subjectId));require(sub.termId==s.termId&&sub.active)
  lectureId?.let{val old=requireNotNull(d.lecture(it));require(old.scheduleId==s.id);requireAccess("SCHEDULES",old.subjectId);requireLegacyAssignment(old)}
 }
 fun putLecture(scheduleId:String,lectureId:String?,subjectId:String,date:LocalDate,start:Int,end:Int,room:String,status:String,teacherId:String?=null,expectedActor:String?=null)=stateWrite{
  val a=requireAccess("SCHEDULES",subjectId);require(expectedActor==null||a.id==expectedActor);val s=requireNotNull(d.schedule(scheduleId));termFor(a,s.termId,true);require(s.status=="DRAFT")
  val sub=requireNotNull(d.subject(subjectId));require(sub.termId==s.termId&&sub.active)
  require(Rules.validDay(LocalDate.parse(s.weekStart),date)&&start in 0..1439&&end in 1..1440&&end>start){"تاريخ أو وقت غير صالح"}
  require(status in listOf("SCHEDULED","CANCELLED","MAKEUP"))
  val oldLecture=lectureId?.let{requireNotNull(d.lecture(it))};val teacher=teacherId?:oldLecture?.teacherId?:sub.teacherId
  require(d.teacher(teacher)?.let{it.groupId==a.groupId&&it.active}==true){"الدكتور غير صالح"}
  val chosenRoom=room.take(100)
  require(status=="CANCELLED"||d.rooms(a.groupId).none{it.labelKey==chosenRoom.trim()&&!it.active}){"القاعة مؤرشفة"}
  val rowId=lectureId?:id();val l=Lecture(rowId,s.id,sub.id,teacher,date.toString(),start,end,room.take(100),status,oldLecture?.logicalId?:rowId,subjectLabelSnapshot=sub.name)
  if(lectureId==null)d.lecture(l) else {val old=requireNotNull(d.lecture(lectureId));require(old.scheduleId==s.id);requireAccess("SCHEDULES",old.subjectId);require(AcademicAssignments.isLegacy(old,d.lectureAssignments(old.id))){"تعيين المحاضرة غير مدعوم"};d.updateLecture(l)}
  d.updateSchedule(s.copy(actorId=a.id,updatedAt=now()));audit(a,if(status=="CANCELLED")"CANCEL_LECTURE" else "EDIT_LECTURE",l.id);l
 }
 internal fun academicEditor(lectureId:String):AcademicEditorState=tx{
  val a=owner();val l=requireNotNull(d.lecture(lectureId));val s=requireNotNull(d.schedule(l.scheduleId));termFor(a,s.termId,true)
  require(s.status=="DRAFT")
  val subject=requireNotNull(d.subject(l.subjectId));require(subject.active&&subject.termId==s.termId)
  val linked=d.subjectTeachers(subject.id).filter{it.validUntil==null}.map{it.teacherId}.toSet()
  AcademicEditorState(a.id,l,s.weekStart,d.teachers(a.groupId).filter{it.active&&it.id in linked},d.rooms(a.groupId).filter{it.active},d.subgroups(s.termId).filter{it.active},d.lectureAssignments(l.id))
 }
 internal fun academicDisplayRows(scheduleId:String):Map<String,List<LectureAssignment>> =tx{
  owner();lectures(scheduleId).associate{it.id to d.lectureAssignments(it.id)}
 }
 internal fun configureAcademicAssignments(expectedActor:String,lectureId:String,choices:List<AcademicAssignmentChoice>,eventType:String,date:LocalDate?=null,start:Int?=null,end:Int?=null,status:String?=null)=stateWrite{
  val a=owner();require(a.id==expectedActor);val l=requireNotNull(d.lecture(lectureId));val s=requireNotNull(d.schedule(l.scheduleId))
  termFor(a,s.termId,true);require(s.status=="DRAFT"&&eventType in setOf("LECTURE","EXAM"))
  require(choices.size in 1..32&&choices.distinct().size==choices.size)
  val first=choices.first();val primary=requireNotNull(d.room(first.roomId))
  require(primary.groupId==a.groupId)
  // The compatibility trigger must not flatten existing advanced assignments:
  // change the projection only while a validated legacy row is still present.
  val old=d.lectureAssignments(l.id)
  val changed=l.copy(teacherId=first.teacherId,room=primary.labelKey,eventType=eventType,date=date?.toString()?:l.date,startMinute=start?:l.startMinute,endMinute=end?:l.endMinute,status=status?:l.status)
  require(Rules.validDay(LocalDate.parse(s.weekStart),LocalDate.parse(changed.date))&&changed.startMinute in 0..1439&&changed.endMinute in 1..1440&&changed.startMinute<changed.endMinute&&changed.status in setOf("SCHEDULED","MAKEUP","CANCELLED")){"تاريخ أو وقت غير صالح"}
  require(d.subject(l.subjectId)?.let{it.active&&it.termId==s.termId}==true){"المادة مؤرشفة"}
  val rows=choices.map{c->LectureAssignment(id(),l.id,c.teacherId,c.roomId,c.subgroupId,d.teacher(c.teacherId)?.name,d.room(c.roomId)?.label,c.subgroupId?.let{d.subgroup(it)?.label})}
  AcademicAssignments.validate(d,changed,s,a.groupId,rows,true)
  if(changed.teacherId!=l.teacherId||changed.room!=l.room){
   if(!AcademicAssignments.isLegacy(l,old)){
    AcademicAssignments.validate(d,l,s,a.groupId,old,false)
    val oldPrimary=old.first{it.teacherId==l.teacherId&&it.roomId?.let{r->d.room(r)?.labelKey}==l.room.trim(' ')}
    old.forEach{d.deleteEnrollmentAssignment(it)}
    d.enrollmentAssignment(oldPrimary.copy(id=l.id,subgroupId=null,subgroupLabelSnapshot=null))
   }
   d.updateLecture(changed)
  }else d.updateLecture(changed)
  d.lectureAssignments(l.id).forEach{d.deleteEnrollmentAssignment(it)}
  rows.forEach{d.enrollmentAssignment(it)}
  d.updateSchedule(s.copy(actorId=a.id,updatedAt=now()));audit(a,"CONFIGURE_ACADEMIC_ASSIGNMENTS",l.id)
 }
 fun approve(scheduleId:String)=stateWrite{
  val a=requireAccess("SCHEDULES");val s=requireNotNull(d.schedule(scheduleId));termFor(a,s.termId,true);require(s.status=="DRAFT")
  val allLectures=d.lectures(s.id)
  require(allLectures.isNotEmpty()){"الجدول فارغ"}
  val current=d.approvedForGroup(a.groupId,s.weekStart)
  require(if(s.baseScheduleId==null)current.isEmpty() else current.singleOrNull()?.id==s.baseScheduleId){"المسودة قديمة؛ انسخ الجدول الحالي"}
  val rows=allLectures.map{ScheduleRevisionDiff.Row(it,d.lectureAssignments(it.id))}
  val term=termFor(a,s.termId)
  require(ScheduleDraftConflicts.summarize(rows,AcademicAssignments.audience(d,term,rows,now())).total==0L){"تعارض المحاضرات"}
  // Freeze display data only on this draft, in the same approval transaction.
  val approvedAt=now()
  allLectures.forEach{l->
   val subject=requireNotNull(d.subject(l.subjectId))
   val teacher=requireNotNull(d.teacher(l.teacherId))
   require(subject.termId==s.termId&&teacher.groupId==a.groupId){"علاقة المحاضرة خارج النطاق"}
   // The current editor is single-assignment only; never flatten advanced assignments.
   val assignments=AcademicAssignments.validate(d,l,s,a.groupId,d.lectureAssignments(l.id),l.status!="CANCELLED")
   val legacy=AcademicAssignments.isLegacy(l,assignments)
   // Revalidate the current catalog in this transaction. A cancelled row is historical.
   if(l.status!="CANCELLED"){
    require(subject.active){"المادة مؤرشفة"}
    require(teacher.active){"الدكتور غير صالح"}
    assignments.forEach{assignment->assignment.roomId?.let{roomId->
     val room=requireNotNull(d.room(roomId))
     require(room.groupId==a.groupId){"علاقة المحاضرة خارج النطاق"}
     require(room.active){"القاعة مؤرشفة"}
    }}
   }
   require(d.freezeLectureSubject(l.id,s.id,subject.name)==1)
   if(legacy)require(d.freezeAssignmentLabels(assignments.single().id,l.id,teacher.name,l.room)==1)
   else assignments.forEach{assignment->
    require(d.freezeAdvancedAssignment(assignment.id,l.id,d.teacher(requireNotNull(assignment.teacherId))?.name,d.room(requireNotNull(assignment.roomId))?.label,assignment.subgroupId?.let{d.subgroup(it)?.label})==1)
   }
  }
  current.forEach{d.updateSchedule(it.copy(status="SUPERSEDED"))}
  d.updateSchedule(s.copy(status="APPROVED",actorId=a.id,updatedAt=approvedAt,approvedAt=approvedAt));audit(a,"APPROVE_SCHEDULE",s.id)
 }
 fun challenge(userId:String)=stateWrite {
  val a=owner();val u=requireNotNull(d.user(userId));require(u.groupId==a.groupId&&u.active&&u.role!=Rules.OWNER)
  EnrollmentChallenge(id(),userId,DeviceIdentity.nonce(),now()+600000,false).also{d.challenge(it);audit(a,"ISSUE_ENROLLMENT_CHALLENGE",userId)}
 }
 // Owner-side proof validation and encrypted one-time grant.
 fun approveDevice(challengeId:String,key:String,encryptionKey:String,proof:String,allowReplacement:Boolean,expectedUser:String?=null)=stateWrite{
  val a=owner();val c=requireNotNull(d.challenge(challengeId));val u=requireNotNull(d.user(c.userId))
  require((expectedUser==null||expectedUser==u.id)&&u.groupId==a.groupId&&u.active&&u.role!=Rules.OWNER&&!c.consumed&&now()<c.expiresAt)
  val assignmentWire=proof.startsWith("v6:")
  val historical=assignmentWire||proof.startsWith("v5:")
  require(assignmentWire==c.nonce.startsWith("v6.")&&(!assignmentWire&&historical)==c.nonce.startsWith("v5.")){"إصدار الإثبات لا يطابق التحدي"}
  val student=d.studentForUser(u.id)
  val scoped=proof.startsWith("v4:")||historical&&student?.enrollmentScope==StudentEligibility.SUBJECT_ONLY
  val advanced=historical||scoped||proof.startsWith("v3:")
  require(if(scoped)u.role==Rules.STUDENT&&student?.enrollmentScope==StudentEligibility.SUBJECT_ONLY&&student.active&&student.groupId==a.groupId else student?.enrollmentScope!=StudentEligibility.SUBJECT_ONLY){"نطاق التسجيل يحتاج بروتوكولًا متوافقًا"}
  val message=when{
   assignmentWire->"HADER-ENROLL-v6|"+a.groupId+"|"+u.id+"|"+c.id+"|"+c.nonce+"|"+c.expiresAt+"|"+key+"|"+encryptionKey
   historical->"HADER-ENROLL-v5|"+a.groupId+"|"+u.id+"|"+c.id+"|"+c.nonce+"|"+c.expiresAt+"|"+key+"|"+encryptionKey
   scoped->"HADER-ENROLL-v4|"+a.groupId+"|"+u.id+"|"+c.id+"|"+c.nonce+"|"+c.expiresAt+"|"+key+"|"+encryptionKey
   else->(if(advanced)"HADER-ENROLL-v3|" else "HADER-ENROLL-v1|")+a.groupId+"|"+u.id+"|"+c.id+"|"+c.nonce+"|"+key+"|"+encryptionKey
  }
  require(DeviceIdentity.verify(key,message,when{assignmentWire->proof.removePrefix("v6:");historical->proof.removePrefix("v5:");scoped->proof.removePrefix("v4:");advanced->proof.removePrefix("v3:");else->proof})){"إثبات الجهاز غير صالح"}
  val grantVersion=when{assignmentWire->"HADER-GRANT-v6";historical->"HADER-GRANT-v5";scoped->"HADER-GRANT-v4";advanced->"HADER-GRANT-v3";else->"HADER-GRANT-v2"}
  val issuedAt=now()
  val old=d.binding(u.id);require(old==null||allowReplacement){"يلزم اعتماد تغيير الجهاز"}
  if(c.nonce.startsWith("v6.link.")||c.nonce.startsWith("v6.replace.")){
   require(allowReplacement==c.nonce.startsWith("v6.replace.")&&allowReplacement==(old!=null)&&
    c.nonce.split('.').getOrNull(2)?.toLongOrNull()==(old?.revision?:0L)){"تغير ارتباط الجهاز؛ أنشئ تحديًا جديدًا"}
   require(old?.publicKey!=key){"الجهاز البديل يجب أن يستخدم هوية جهاز مختلفة"}
  }
  val revision=(old?.revision?:0)+1
  val payload=org.json.JSONObject().apply{
   put("kind",grantVersion);put("group",a.groupId);put("groupName",requireNotNull(d.group(a.groupId)).name)
   if(assignmentWire){val group=requireNotNull(d.group(a.groupId));put("program",group.program?:org.json.JSONObject.NULL);put("level",group.level?:org.json.JSONObject.NULL)}
   put("ownerKey",identity.publicKey);put("user",u.id);put("name",u.name);put("role",u.role);put("key",key)
   put("revision",revision);put("challenge",c.id);put("expires",if(scoped||historical)minOf(c.expiresAt,issuedAt+600000)else issuedAt+600000)
   if(scoped||historical){
    if(u.role==Rules.STUDENT)put("enrollmentScope",requireNotNull(student).enrollmentScope)
    put("ownerUser",a.id)
    put("challengeNonce",c.nonce);put("challengeExpires",c.expiresAt);put("recipientEncryptionKey",encryptionKey)
   }
   d.studentForUser(u.id)?.let{put("profileId",it.id);put("number",it.universityId)}
   d.teacherForUser(u.id)?.let{put("profileId",it.id)}
   put("permissions",org.json.JSONArray(d.delegations(u.id).map{g->org.json.JSONObject().apply{put("permission",g.permissionId);put("subject",g.subjectId?:org.json.JSONObject.NULL)}}))
   put("catalog",EnrollmentCatalog.export(d,a.groupId,u,advanced,scoped,issuedAt,historical,assignmentWire))
  }
  val grant=DeviceIdentity.encryptGrant(identity.publicKey,key,encryptionKey,payload.toString(),grantVersion)
  require(grant.length<2_000_000){"ملف التسجيل كبير جدًا"}
  val signed=identity.sign(grant)
  if(old==null)d.binding(DeviceBinding(id(),u.id,key,revision,now()))else{
   if(old.active)recordRevocation(a,old,revision,"DEVICE_REPLACED")
   d.updateBinding(old.copy(publicKey=key,revision=revision,updatedAt=now(),active=true))
  }
  d.updateUser(u.copy(publicKey=key));d.updateChallenge(c.copy(consumed=true));audit(a,if(old==null)"BIND_DEVICE" else "CHANGE_DEVICE",u.id)
  grant+"|"+signed
 }
 fun ownerFingerprint():String {owner();return fingerprint(identity.publicKey)}
 fun challengeText(userId:String,advanced:Boolean=false,scoped:Boolean=false,historical:Boolean=false,assignmentWire:Boolean=false):String=stateWrite{
  val a=owner()
  if(scoped)require(d.studentForUser(userId)?.let{it.groupId==a.groupId&&it.active&&it.enrollmentScope==StudentEligibility.SUBJECT_ONLY}==true){"V4 مخصص للطالب المقيد بمادة"}
  val issued=challenge(userId)
  val c=if(assignmentWire||historical)issued.copy(nonce=(if(assignmentWire)"v6." else "v5.")+issued.nonce).also{d.updateChallenge(it)}else issued
  (listOf(a.groupId,c.userId,c.id,c.nonce)+when{assignmentWire->listOf("CATALOG-v6",c.expiresAt.toString());historical->listOf("CATALOG-v5",c.expiresAt.toString());scoped->listOf("CATALOG-v4",c.expiresAt.toString());advanced->listOf("CATALOG-v3");else->emptyList()}).joinToString("|")
 }
 internal fun issueDeviceLink(userId:String,replace:Boolean):String=stateWrite{
  val a=owner()
  val previous=d.binding(userId)
  require((previous!=null)==replace){"تحقق من حالة ارتباط الجهاز"}
  val issued=challenge(userId)
  // V6 supports both student scopes and preserves assignment and historical data.
  val operation=if(replace)"replace" else "link"
  val c=issued.copy(nonce="v6."+operation+"."+(previous?.revision?:0L)+"."+issued.nonce)
  d.updateChallenge(c)
  listOf(a.groupId,c.userId,c.id,c.nonce,"CATALOG-v6",c.expiresAt).joinToString("|")
 }
 internal fun approveDeviceLink(userId:String,proofText:String,replace:Boolean):String=stateWrite{
  val p=proofText.trim().also{require(it.length in 1..4096)}.split("|")
  require(p.size==4){"نص إثبات الجهاز غير صالح"}
  val challenge=requireNotNull(d.challenge(p[0])){"التحدي غير معروف"}
  val prefix=if(replace)"v6.replace." else "v6.link."
  require(challenge.userId==userId&&challenge.nonce.startsWith(prefix)){"استخدم إثبات التحدي الصادر لهذا الحساب وهذه العملية"}
  approveDevice(p[0],p[1],p[2],p[3],replace,userId)
 }
 fun proof(challenge:String):String {
  require(actor()==null&&challenge.length<1000);val p=challenge.trim().split("|")
  val assignmentWire=p.size==6&&p[4]=="CATALOG-v6"
  val historical=assignmentWire||p.size==6&&p[4]=="CATALOG-v5"
  val scoped=p.size==6&&p[4]=="CATALOG-v4"
  require((p.size==4||p.size==5&&p[4]=="CATALOG-v3"||scoped||historical)&&p.all{it.isNotBlank()}){"صيغة تحدي غير مدعومة"}
  require(assignmentWire==p[3].startsWith("v6.")&&(!assignmentWire&&historical)==p[3].startsWith("v5.")){"إصدار التحدي غير مطابق"}
  if(scoped||historical)require(now()<(p[5].toLongOrNull()?:0L)){"انتهت صلاحية التحدي"}
  val advanced=p.size==5
  val msg=when{assignmentWire->"HADER-ENROLL-v6|"+p.take(4).joinToString("|")+"|"+p[5];historical->"HADER-ENROLL-v5|"+p.take(4).joinToString("|")+"|"+p[5];scoped->"HADER-ENROLL-v4|"+p.take(4).joinToString("|")+"|"+p[5];advanced->"HADER-ENROLL-v3|"+p.take(4).joinToString("|");else->"HADER-ENROLL-v1|"+p.take(4).joinToString("|")}+"|"+identity.publicKey+"|"+identity.encryptionKey
  return p[2]+"|"+identity.publicKey+"|"+identity.encryptionKey+"|"+(when{assignmentWire->"v6:";historical->"v5:";scoped->"v4:";advanced->"v3:";else->""})+identity.sign(msg)
 }
 fun acceptGrant(token:String,expectedChallenge:String,expectedFingerprint:String,expectedContext:String?=null)=stateWrite{
  require(actor()==null&&token.length<2_000_000)
  val parts=token.trim().split("|");require(parts.size==6&&parts[0] in setOf("HADER-GRANT-v2","HADER-GRANT-v3","HADER-GRANT-v4","HADER-GRANT-v5","HADER-GRANT-v6")){"إصدار تسجيل غير مدعوم"}
  val assignmentWire=parts[0]=="HADER-GRANT-v6"
  val historical=assignmentWire||parts[0]=="HADER-GRANT-v5"
  val legacyScoped=parts[0]=="HADER-GRANT-v4"
  val advanced=historical||legacyScoped||parts[0]=="HADER-GRANT-v3"
  val context=expectedContext?.trim()?.split("|")
  require(legacyScoped==(context?.getOrNull(4)=="CATALOG-v4")&&(!assignmentWire&&historical)==(context?.getOrNull(4)=="CATALOG-v5")&&assignmentWire==(context?.getOrNull(4)=="CATALOG-v6")){"إصدار التفويض لا يطابق التحدي"}
  val key=parts[1]
  require(key.length<=512&&fingerprint(key).equals(expectedFingerprint.replace(" ","").trim(),true)&&DeviceIdentity.verify(key,parts.take(5).joinToString("|"),parts[5])){"توقيع المندوب أو بصمته غير صحيح"}
  val j=org.json.JSONObject(identity.decryptGrant(key,parts[2],parts[3],parts[4],parts[0]))
  require(j.getString("kind")==parts[0]&&j.getString("ownerKey")==key&&j.getString("key")==identity.publicKey&&j.getString("challenge")==expectedChallenge&&expectedChallenge.isNotBlank()&&now()<j.getLong("expires")){"التفويض غير صالح لهذا الجهاز"}
  val role=j.getString("role");require(role in listOf(Rules.STUDENT,Rules.TEACHER,Rules.DEPUTY))
  val acceptedAt=now()
  val scoped=legacyScoped||historical&&role==Rules.STUDENT&&j.optString("enrollmentScope")==StudentEligibility.SUBJECT_ONLY
  if(scoped||historical){
   val ctx=requireNotNull(context)
   require(ctx.size==6&&ctx.all{it.isNotBlank()}&&ctx[2]==expectedChallenge&&ctx[0]==j.getString("group")&&ctx[1]==j.getString("user")&&ctx[3]==j.getString("challengeNonce")&&(!assignmentWire&&historical)==ctx[3].startsWith("v5.")&&assignmentWire==ctx[3].startsWith("v6.")&&ctx[5].toLongOrNull()==j.getLong("challengeExpires")&&acceptedAt<j.getLong("challengeExpires")&&j.getLong("expires")<=j.getLong("challengeExpires")){"سياق التسجيل غير مطابق"}
   require((if(legacyScoped)role==Rules.STUDENT&&j.getString("enrollmentScope")==StudentEligibility.SUBJECT_ONLY else if(role==Rules.STUDENT)j.getString("enrollmentScope") in setOf(StudentEligibility.SUBJECT_ONLY,StudentEligibility.GROUP_REGULAR) else !j.has("enrollmentScope"))&&j.getString("ownerUser").isNotBlank()&&j.getString("ownerUser")!=j.getString("user")&&j.getString("recipientEncryptionKey")==identity.encryptionKey&&j.getLong("revision")>0){"نطاق هوية غير مصرح به"}
  }else require(!j.has("enrollmentScope")){"صيغة التسجيل الحالية لا تدعم نطاق الهوية"}
  val g=StudyGroup(j.getString("group"),Rules.name(j.getString("groupName")),key,now(),
   if(assignmentWire)EnrollmentHistory.nullableString(j,"program")else null,if(assignmentWire)EnrollmentHistory.nullableString(j,"level")else null)
  d.roles(Rules.roles.map(::Role));d.permissions(Rules.permissions.map(::Permission));d.group(g)
  val u=User(j.getString("user"),g.id,Rules.name(j.getString("name")),role,identity.publicKey,true,now());d.user(u)
  d.binding(DeviceBinding(id(),u.id,identity.publicKey,j.getLong("revision"),now()))
  when(role){
   Rules.STUDENT->d.student(Student(j.getString("profileId"),u.id,g.id,u.name,Rules.universityId(j.getString("number")),true,if(scoped)StudentEligibility.SUBJECT_ONLY else StudentEligibility.GROUP_REGULAR))
   Rules.TEACHER->d.teacher(Teacher(j.getString("profileId"),u.id,g.id,u.name,true))
   Rules.DEPUTY->Unit
  }
  val perms=j.getJSONArray("permissions")
  require(u.role==Rules.DEPUTY||perms.length()==0)
  require(perms.length()<=5000)
  val fullRoster=(0 until perms.length()).any{i->val x=perms.getJSONObject(i);x.getString("permission")=="STUDENTS"&&x.isNull("subject")}
  val permissionPairs=(0 until perms.length()).map{i->val x=perms.getJSONObject(i);x.getString("permission") to if(x.isNull("subject"))null else x.getString("subject")}
  if(historical)require(permissionPairs.distinct().size==permissionPairs.size&&permissionPairs.all{(p,s)->p in Rules.permissions&&(s==null||p in Rules.subjectPermissions)})
  EnrollmentCatalog.install(d,g.id,u,j.getJSONObject("catalog"),advanced,fullRoster,scoped,acceptedAt,historical,permissionPairs,assignmentWire)
  for(i in 0 until perms.length()){
   val grant=perms.getJSONObject(i);val perm=grant.getString("permission")
   val sub=if(grant.isNull("subject"))null else grant.getString("subject")
   require(perm in Rules.permissions)
   if(sub!=null){require(perm in Rules.subjectPermissions&&d.subject(sub)!=null)}
   d.delegation(Delegation(id(),u.id,perm,sub,true,now()))
  }
  audit(u,"ACCEPT_ENROLLMENT",u.id);u
 }
 private fun fingerprint(key:String)=java.security.MessageDigest.getInstance("SHA-256").digest(java.util.Base64.getDecoder().decode(key)).joinToString(""){"%02x".format(it.toInt() and 255)}
 private fun recordRevocation(a:User,binding:DeviceBinding,revision:Long,reason:String){
  val time=now()
  val notice=listOf("HADER-REVOKE-v1",a.groupId,binding.userId,binding.publicKey,revision,reason,time).joinToString("|")
  d.revocation(DeviceRevocation(id(),binding.userId,binding.publicKey,revision,reason,notice+"|"+identity.sign(notice),time))
 }
 private fun invalidateBinding(a:User,uid:String,reason:String){
  val b=d.binding(uid)?:return
  if(!b.active)return
  val revision=b.revision+1;recordRevocation(a,b,revision,reason)
  d.updateBinding(b.copy(revision=revision,updatedAt=now(),active=false))
  audit(a,"REVOKE_DEVICE",uid,reason)
 }
 internal fun deviceLinkState(uid:String):String=tx{
  val a=owner();val u=requireNotNull(d.user(uid));require(u.groupId==a.groupId&&u.role!=Rules.OWNER)
  val binding=d.binding(uid)
  if(binding==null)"UNLINKED" else if(binding.active)"LINKED" else "REVOKED"
 }
 internal fun revokeDevice(uid:String):String=stateWrite{
  val a=owner();val u=requireNotNull(d.user(uid));require(u.groupId==a.groupId&&u.role!=Rules.OWNER)
  require(d.binding(uid)?.active==true){"الجهاز غير مرتبط"}
  invalidateBinding(a,uid,"DEVICE_REVOKED")
  d.revocations(uid).first().signedNotice
 }
 internal fun applyMyDeviceRevocation(token:String)=stateWrite{
  val a=current();require(a.role!=Rules.OWNER)
  val parts=token.trim().also{require(it.length in 1..4096)}.split("|")
  require(parts.size==8&&parts[0]=="HADER-REVOKE-v1"&&parts[1]==a.groupId&&parts[2]==a.id){"الإلغاء يخص حسابًا آخر"}
  val b=requireNotNull(d.binding(a.id))
  val revision=requireNotNull(parts[4].toLongOrNull())
  val issued=requireNotNull(parts[6].toLongOrNull())
  require(issued>0&&revision>b.revision&&parts[3]==b.publicKey&&parts[5] in setOf("DEVICE_REVOKED","DEVICE_REPLACED","ACCOUNT_DISABLED","DELEGATION_REVOKED")){"الإلغاء قديم أو غير صالح لهذا الجهاز"}
  val ownerKey=requireNotNull(d.group(a.groupId)).ownerKey
  require(DeviceIdentity.verify(ownerKey,parts.take(7).joinToString("|"),parts[7])){"توقيع الإلغاء غير صالح"}
  d.revocation(DeviceRevocation(id(),a.id,b.publicKey,revision,parts[5],token.trim(),issued))
  d.updateBinding(b.copy(active=false,revision=revision,updatedAt=now()))
  audit(a,"APPLY_DEVICE_REVOCATION",a.id,parts[5])
 }
 fun signedRevocations(uid:String):List<String>{val a=owner();require(d.user(uid)?.groupId==a.groupId);return d.revocations(uid).map{it.signedNotice}}
 internal fun openOwnershipTransfers():List<Pair<OwnershipTransfer,String>> =tx{
  val a=owner()
  d.openOwnershipTransfers(a.groupId).map{it to requireNotNull(d.user(it.candidateId)).name}
 }
 internal fun cancelOwnershipTransfer(transferId:String)=stateWrite{
  val a=owner();val t=requireNotNull(d.transfer(transferId))
  require(t.groupId==a.groupId&&t.status in setOf("PENDING","ACCEPTED_PENDING_HANDOVER")){"عرض النقل غير قابل للإلغاء"}
  d.updateTransfer(t.copy(status="CANCELLED"));audit(a,"CANCEL_TRANSFER",t.id)
 }
 /** Issue only after a recorded cancellation, never from an active or frozen sender. */
 internal fun exportOwnershipCancellation(context:android.content.Context,acceptance:String,receipt:String,
  expectedOwnerId:String):String=tx{
  val a=owner()
  require(a.id==expectedOwnerId){"تغيّر حساب المندوب"}
  val root=requireNotNull(db.ownershipFreezeRoot)
  require(root.canonicalFile==context.noBackupFilesDir.canonicalFile)
  val proof=requireNotNull(OwnershipAcceptance.parse(acceptance))
  val revision=requireNotNull(proof.revision)
  require(proof.recipientKey!=null)
  val transfer=requireNotNull(d.transfer(proof.transferId))
  require(transfer.groupId==a.groupId&&transfer.status=="CANCELLED"){"يجب إلغاء عرض النقل أولًا"}
  val fields=transfer.signedOffer.split("|")
  require(fields.size==7)
  val deputyKey=fields[3]
  val issued=requireNotNull(fields[5].toLongOrNull())
  val offerDigest=fingerprintText(transfer.signedOffer)
  val acceptanceDigest=fingerprintText(acceptance.trim())
  require(OwnershipOffer.matches(fields,a.groupId,transfer.candidateId,deputyKey,transfer.id,issued)&&
   DeviceIdentity.verify(identity.publicKey,fields.take(6).joinToString("|"),fields[6])&&
   proof.matches(offerDigest,revision)&&DeviceIdentity.verify(deputyKey,proof.signedMessage,proof.signature)&&
   d.hasOwnershipPreparationReceipt(a.id,transfer.id,acceptanceDigest)){"إثبات التجهيز لا يطابق العرض الملغى"}
  val source=OutgoingOwnership(a.id,a.groupId,transfer.id,transfer.candidateId,deputyKey,revision)
  val verify:(String,String)->Boolean={message,signature->DeviceIdentity.verify(identity.publicKey,message,signature)}
  val snapshotDigest=requireNotNull(
   OwnershipSnapshotStaging.cancelledOutgoingDigest(root,a.groupId,a.id,transfer.id,acceptanceDigest,
    verify,::syncOwnershipDirectory)?:readOutgoingOwnership(context,source,acceptance)?.envelopeDigest
  ){"لا توجد نسخة صادرة لهذا العرض"}
  val saved=requireNotNull(OwnershipSnapshotReceipt.parse(receipt))
  require(saved.transferId==transfer.id&&saved.revision==revision&&saved.acceptanceDigest==acceptanceDigest&&
   saved.snapshotDigest==snapshotDigest&&DeviceIdentity.verify(deputyKey,saved.message,saved.signature)){
   "إقرار الاستلام لا يطابق العرض الملغى"
  }
  val claim=OwnershipCancellation.Claim(a.groupId,a.id,transfer.candidateId,transfer.id,revision,
   offerDigest,acceptanceDigest,fingerprintText(saved.message),
   OwnershipSnapshotReceipt.digest(java.util.Base64.getDecoder().decode(deputyKey)))
  OwnershipFreezeStore.persistCancellation(root,claim,identity::sign,
   {message,signature->DeviceIdentity.verify(identity.publicKey,message,signature)},::syncOwnershipDirectory)
 }
 fun pendingTransfer(candidateId:String)=stateWrite{
  val a=owner()
  require(!d.hasAcceptedOwnershipTransfer(a.groupId)){"يوجد قبول معلق؛ ألغِه أولًا قبل إصدار عرض آخر"}
  val candidate=requireNotNull(d.user(candidateId));require(candidate.groupId==a.groupId&&candidate.role==Rules.DEPUTY&&candidate.active)
  val key=requireNotNull(d.binding(candidateId)).also{require(it.active)}.publicKey;val transferId=id()
  val offer="HADER-TRANSFER-v1|"+a.groupId+"|"+candidateId+"|"+key+"|"+transferId+"|"+now()
  OwnershipTransfer(transferId,a.groupId,candidateId,offer+"|"+identity.sign(offer),"PENDING",now()).also{d.transfer(it);audit(a,"OFFER_TRANSFER",it.id)}
 }
 fun signTransferAcceptance(offer:String,prepareRecipient:Boolean=false):String{
  val a=current();require(a.role==Rules.DEPUTY&&offer.length<3000)
  val p=offer.trim().split("|");require(p.size==7&&p[0]=="HADER-TRANSFER-v1"&&p[1]==a.groupId&&p[2]==a.id&&p[3]==identity.publicKey)
  val time=p[5].toLong();require(now()>=time&&now()-time<=86400000)
  val ownerKey=requireNotNull(d.group(a.groupId)).ownerKey
  require(DeviceIdentity.verify(ownerKey,p.take(6).joinToString("|"),p[6])){"عرض غير موثوق"}
  val digest=fingerprintText(offer.trim())
  if(!prepareRecipient){
   val legacy="HADER-TRANSFER-ACCEPT-v1|"+p[4]+"|"+digest
   return legacy+"|"+identity.sign(legacy)
  }
  val binding=requireNotNull(d.binding(a.id))
  require(binding.active&&binding.publicKey==identity.publicKey){"اعتماد جهاز النائب غير صالح"}
  val accept=OwnershipAcceptance.message(p[4],digest,binding.revision,identity.encryptionKey)
  return accept+"|"+identity.sign(accept)
 }
 private fun validateOwnershipAcceptance(a:User,acceptance:String,requiredStatus:String,
  checkedAt:Long=now()):Pair<OwnershipTransfer,OwnershipAcceptance.Proof>{
  val proof=requireNotNull(OwnershipAcceptance.parse(acceptance)){"إثبات القبول غير صالح"}
  val t=requireNotNull(d.transfer(proof.transferId))
  require(t.groupId==a.groupId&&t.status==requiredStatus&&checkedAt-t.createdAt in 0L..86400000L)
  val u=requireNotNull(d.user(t.candidateId));val b=requireNotNull(d.binding(u.id))
  val offer=t.signedOffer.split("|")
  require(u.groupId==a.groupId&&u.active&&u.role==Rules.DEPUTY&&b.active&&
   OwnershipOffer.matches(offer,a.groupId,u.id,b.publicKey,t.id,checkedAt)&&
   DeviceIdentity.verify(identity.publicKey,offer.take(6).joinToString("|"),offer[6])&&
   proof.matches(fingerprintText(t.signedOffer),b.revision)&&DeviceIdentity.verify(b.publicKey,proof.signedMessage,proof.signature)){
   "عرض نقل المسؤولية غير صالح؛ أنشئ عرضًا جديدًا إذا تغير الجهاز المرتبط"
  }
  return t to proof
 }
 fun verifyTransferAcceptance(acceptance:String)=stateWrite{
  val a=owner()
  val (t,proof)=validateOwnershipAcceptance(a,acceptance,"PENDING")
  require(!d.hasAcceptedOwnershipTransfer(a.groupId)){"يوجد قبول معلق؛ ألغِه أولًا"}
  d.updateTransfer(t.copy(status="ACCEPTED_PENDING_HANDOVER"));audit(a,"ACCEPT_TRANSFER_PENDING",t.id)
  if(proof.recipientKey!=null)audit(a,"BIND_TRANSFER_PREPARE",t.id,fingerprintText(acceptance.trim()))
 }
 // No data disclosure or ownership transition; export must authorize again at the snapshot boundary.
 internal fun authorizeOwnershipPreparation(acceptance:String):String=tx{requireOwnershipPreparation(owner(),acceptance)}
 private fun requireOwnershipPreparation(a:User,acceptance:String,checkedAt:Long=now()):String{
  val (t,proof)=validateOwnershipAcceptance(a,acceptance,"ACCEPTED_PENDING_HANDOVER",checkedAt)
  require(proof.recipientKey!=null&&d.hasOwnershipPreparationReceipt(a.id,t.id,fingerprintText(acceptance.trim()))){
   "إثبات تجهيز النقل غير مطابق للقبول المسجل؛ ألغِ العرض وأنشئ عرضًا جديدًا"
  }
  return t.id
 }

 private data class OutgoingOwnership(val ownerId:String,val groupId:String,val transferId:String,
  val successorId:String,val deviceKey:String,val revision:Long)

 private fun outgoingOwnership(acceptance:String,expectedOwnerId:String):OutgoingOwnership{
  val source=owner()
  require(source.id==expectedOwnerId){"تغير حساب المندوب"}
  val transferId=requireOwnershipPreparation(source,acceptance)
  db.ownershipFreezeRoot?.let{OwnershipFreezeStore.requireNotCancelled(it,source.groupId,transferId)}
  val transfer=requireNotNull(d.transfer(transferId))
  val binding=requireNotNull(d.binding(transfer.candidateId))
  return OutgoingOwnership(source.id,source.groupId,transferId,transfer.candidateId,binding.publicKey,binding.revision)
 }

 private fun syncOwnershipDirectory(folder:java.io.File){
  val fd=android.system.Os.open(folder.absolutePath,android.system.OsConstants.O_RDONLY,0)
  try{android.system.Os.fsync(fd)}finally{android.system.Os.close(fd)}
 }

 private fun readOutgoingOwnership(context:android.content.Context,source:OutgoingOwnership,acceptance:String):OwnershipOutgoingRecord.Prepared?{
  val saved=OwnershipSnapshotStaging.readOutgoing(context.noBackupFilesDir,source.groupId,source.ownerId,
   source.transferId,::syncOwnershipDirectory)?:return null
  val verify:(String,String)->Boolean={msg,sig->DeviceIdentity.verify(identity.publicKey,msg,sig)}
  val prepared=OwnershipOutgoingRecord.open(saved,fingerprintText(acceptance.trim()),verify)
  OwnershipSnapshotWire.verifyEnvelope(prepared.envelope,acceptance,verify)
  return prepared
 }

 /** File preparation only. This does not publish the file, freeze the owner, or activate another database. */
 internal fun prepareOwnershipSnapshot(context:android.content.Context,acceptance:String,expectedOwnerId:String):ByteArray{
  val source=tx{outgoingOwnership(acceptance,expectedOwnerId)}
  fun verifySource(){
   require(outgoingOwnership(acceptance,expectedOwnerId)==source){"تغير اعتماد نقل الملكية أثناء التجهيز"}
  }
  readOutgoingOwnership(context,source,acceptance)?.let{saved->
   tx{verifySource()}
   return saved.envelope
  }
  val raw=DatabaseBackup.snapshot(context,db,::verifySource)
  val compact=try{
   OwnershipSnapshotSanitizer.compact(context,raw,source.groupId,identity.publicKey)
  }finally{raw.fill(0)}
  try{
   val state=OwnershipSnapshotSanitizer.snapshotStateDigest(context,compact,source.groupId,identity.publicKey)
   val sealed=OwnershipSnapshotWire.seal(compact,acceptance,identity::sign)
   val record=OwnershipOutgoingRecord.seal(sealed,state,fingerprintText(acceptance.trim()),identity::sign)
   tx{
    verifySource()
    val root=context.noBackupFilesDir
    require(root.canonicalFile==requireNotNull(db.ownershipFreezeRoot).canonicalFile)
    val verify:(String,String)->Boolean={message,signature->DeviceIdentity.verify(identity.publicKey,message,signature)}
    d.cancelledOwnershipPreparations(source.ownerId,source.groupId).forEach{entry->
     OwnershipSnapshotStaging.reclaimCancelledOutgoing(root,source.groupId,source.ownerId,entry.targetId,
      entry.reason,identity::sign,verify,::syncOwnershipDirectory)
    }
    OwnershipSnapshotStaging.persist(root,source.groupId,source.ownerId,source.transferId,
     record,OwnershipSnapshotReceipt.digest(record),outgoing=true,syncDirectory=::syncOwnershipDirectory)
   }
   return sealed
  }finally{compact.fill(0)}
 }

 /** Write only the current, verified encrypted package into a caller-selected destination. */
 internal fun exportOwnershipSnapshot(context:android.content.Context,acceptance:String,expectedOwnerId:String,
  write:(ByteArray)->Unit){
  val root=requireNotNull(db.ownershipFreezeRoot)
  require(root.canonicalFile==context.noBackupFilesDir.canonicalFile)
  prepareOwnershipSnapshot(context,acceptance,expectedOwnerId)
  tx{
   val source=outgoingOwnership(acceptance,expectedOwnerId)
   val prepared=requireNotNull(readOutgoingOwnership(context,source,acceptance))
   require(OwnershipSnapshotSanitizer.liveStateDigest(db.openHelper.writableDatabase,source.groupId,identity.publicKey)==
    prepared.stateDigest){"تغيرت بيانات المجموعة بعد تجهيز النسخة؛ ألغِ النقل وجهّز نسخة جديدة"}
   write(prepared.envelope)
  }
 }

 /**
  * Capture and validate the claim while the current Room transaction and process transition guard
  * are both held. The caller can stage it but must never use it later without revalidating live data.
  */
 private fun <T> withVerifiedOwnershipReceipt(context:android.content.Context,acceptance:String,receipt:String,
  expectedOwnerId:String,action:(OwnershipActivation.Claim)->T):T{
  val proof=requireNotNull(OwnershipSnapshotReceipt.parse(receipt)){"إقرار الاستلام غير صالح"}
  val source=tx{outgoingOwnership(acceptance,expectedOwnerId)}
  val prepared=requireNotNull(readOutgoingOwnership(context,source,acceptance)){"لا توجد نسخة صادرة محفوظة لهذا العرض"}
  val acceptanceDigest=fingerprintText(acceptance.trim())
  return tx{
   require(outgoingOwnership(acceptance,expectedOwnerId)==source&&
    proof.transferId==source.transferId&&proof.revision==source.revision&&
    proof.acceptanceDigest==acceptanceDigest&&proof.snapshotDigest==prepared.envelopeDigest&&
    DeviceIdentity.verify(source.deviceKey,proof.message,proof.signature)){"إقرار الاستلام لا يطابق النسخة المجهزة"}
   require(OwnershipSnapshotSanitizer.liveStateDigest(db.openHelper.writableDatabase,source.groupId,identity.publicKey)==
    prepared.stateDigest){"تغيرت بيانات المجموعة بعد تجهيز النسخة؛ ألغِ النقل وجهّز نسخة جديدة"}
   // A recipient decoding the same durable file may sign the same receipt again with randomized ECDSA.
   // Bind the verified canonical receipt message, not its particular signature encoding.
   action(OwnershipActivation.Claim(source.groupId,source.ownerId,source.successorId,source.transferId,source.revision,
    acceptanceDigest,prepared.envelopeDigest,prepared.stateDigest,fingerprintText(proof.message),
    OwnershipSnapshotReceipt.digest(java.util.Base64.getDecoder().decode(source.deviceKey))))
  }
 }

 /** Verifies receipt of the exact persisted package. No authority change or permission to activate. */
 internal fun verifyOwnershipSnapshotReceipt(context:android.content.Context,acceptance:String,receipt:String,
  expectedOwnerId:String):String=withVerifiedOwnershipReceipt(context,acceptance,receipt,expectedOwnerId){it.envelopeDigest}

 /** Stage restart evidence only; no export, freeze, role change, or database switch. */
 internal fun stageOwnershipActivation(context:android.content.Context,acceptance:String,receipt:String,expectedOwnerId:String,
  requireGuardedReceipt:Boolean=false){
  withVerifiedOwnershipReceipt(context,acceptance,receipt,expectedOwnerId){claim->
   if(requireGuardedReceipt)requireGuardedOwnershipReceipt(requireNotNull(OwnershipSnapshotReceipt.parse(receipt)),claim)
   val root=requireNotNull(db.ownershipFreezeRoot){"تعذّر تحديد مساحة تجهيز نقل الملكية"}
   require(root.canonicalFile==context.noBackupFilesDir.canonicalFile){"مساحة النقل لا تطابق قاعدة البيانات الحالية"}
   val verify:(String,String)->Boolean={message,signature->DeviceIdentity.verify(identity.publicKey,message,signature)}
   val previous=OwnershipFreezeStore.findPreparation(root,claim.groupId,claim.ownerId,verify)
   if(previous!=null&&previous.transferId!=claim.transferId){
    // The current receipt was verified first. Reclaim only an exact, cancelled preparation
    // from this same group and sender. A frozen or now-replaced record is never removed.
    val cancelled=requireNotNull(d.transfer(previous.transferId))
    require(cancelled.groupId==claim.groupId&&cancelled.status=="CANCELLED"){
     "يوجد تجهيز نقل آخر؛ ألغِ عرضه قبل تجهيز نقل جديد"
    }
    OwnershipFreezeStore.discardPrepared(root,previous,verify,::syncOwnershipDirectory)
   }
   OwnershipFreezeStore.prepareActivation(root,claim,identity::sign,verify,::syncOwnershipDirectory)
  }
 }

 /**
  * Irreversible sender boundary; keep off the UI until recipient delivery and role trust are wired.
  * A retry may export only the original matching pair and must not recover ordinary owner access.
  */
 internal fun finalizeOwnershipSender(context:android.content.Context,acceptance:String,receipt:String,
  expectedOwnerId:String):OwnershipFreezeStore.Committed=DatabaseTransition.exclusive{
  val root=requireNotNull(db.ownershipFreezeRoot){"تعذّر تحديد مساحة نقل الملكية"}
  require(root.canonicalFile==context.noBackupFilesDir.canonicalFile){"مساحة النقل لا تطابق قاعدة البيانات الحالية"}
  val proof=requireNotNull(OwnershipSnapshotReceipt.parse(receipt)){"إقرار الاستلام غير صالح"}
  val key=identity.publicKey
  val verify:(String,String)->Boolean={message,signature->DeviceIdentity.verify(key,message,signature)}
  // Do not call actor()/owner() to read a result after freeze. This path cannot change Room.
  val stored=tx{
   val previous=requireNotNull(d.localUser(key))
   require(previous.id==expectedOwnerId&&previous.active&&previous.role==Rules.OWNER&&
    d.group(previous.groupId)?.ownerKey==key&&d.binding(previous.id)?.let{it.active&&it.publicKey==key}==true)
   val committed=OwnershipFreezeStore.readCommittedForSender(root,previous.groupId,previous.id,proof.transferId,
    verify,::syncOwnershipDirectory)?:return@tx null
   val signedAt=OwnershipCommit.verify(committed.commitWire,committed.activationWire,Long.MAX_VALUE,verify)
   val claim=OwnershipActivation.parse(committed.activationWire,verify)
   require(requireOwnershipPreparation(previous,acceptance,signedAt)==claim.transferId)
   val transfer=requireNotNull(d.transfer(claim.transferId))
   val binding=requireNotNull(d.binding(transfer.candidateId))
   require(transfer.candidateId==claim.successorId&&binding.revision==claim.revision&&proof.revision==claim.revision&&
    proof.acceptanceDigest==claim.acceptanceDigest&&proof.snapshotDigest==claim.envelopeDigest&&
    claim.acceptanceDigest==fingerprintText(acceptance.trim())&&claim.receiptDigest==fingerprintText(proof.message)&&
    claim.successorKeyDigest==OwnershipSnapshotReceipt.digest(java.util.Base64.getDecoder().decode(binding.publicKey))&&
    DeviceIdentity.verify(binding.publicKey,proof.message,proof.signature)){"إقرار الاستلام لا يطابق النقل المكتمل"}
   committed
  }
  if(stored!=null)return@exclusive stored
  withVerifiedOwnershipReceipt(context,acceptance,receipt,expectedOwnerId){claim->
   require(d.attendanceSessionsForGroup(claim.groupId).none{it.status==AttendanceRules.OPEN}){
    "أغلق جلسات الحضور المفتوحة قبل تأكيد نقل الملكية"
   }
   val transfer=requireNotNull(d.transfer(claim.transferId))
   requireGuardedOwnershipReceipt(proof,claim)
   val issuedAt=transfer.signedOffer.split("|")[5].toLong()
   val scope=OwnershipFreezeStore.preparedScope(root,claim,verify,::syncOwnershipDirectory)
   OwnershipFreezeStore.persistCommitted(root,scope,issuedAt,::now,identity::sign,verify,::syncOwnershipDirectory)
   // The signed, fsynced marker is the commit point. Never return the prepared token alone.
   OwnershipFreezeStore.resumeCommitted(root,scope,verify,::syncOwnershipDirectory)
  }
 }

 private fun requireGuardedOwnershipReceipt(proof:OwnershipSnapshotReceipt.Proof,claim:OwnershipActivation.Claim){
  val transfer=requireNotNull(d.transfer(claim.transferId))
  val binding=requireNotNull(d.binding(claim.successorId))
  OwnershipSnapshotReceipt.requireGuarded(proof,claim.groupId,claim.successorId,fingerprintText(transfer.signedOffer)){
   message,signature->DeviceIdentity.verify(binding.publicKey,message,signature)
  }
 }

 /** Returns only the durable signed commitment, including on an exact retry. */
 internal fun finalizeOwnershipSenderFile(context:android.content.Context,acceptance:String,receipt:String,
  expectedOwnerId:String):ByteArray=
  OwnershipFinalizationFile.encode(finalizeOwnershipSender(context,acceptance,receipt,expectedOwnerId))

 /** The recovery screen must never initiate or resume an uncommitted freeze. */
 internal fun reexportCommittedOwnershipFile(context:android.content.Context,acceptance:String,receipt:String,
  expectedFormerOwner:String):ByteArray=DatabaseTransition.exclusive{
  val sender=requireNotNull(committedOwnershipSenderId()){"لم يثبت نقل مسؤولية سابق على هذا الجهاز"}
  require(sender==expectedFormerOwner)
  finalizeOwnershipSenderFile(context,acceptance,receipt,sender)
 }

 internal fun hasPeerOwnershipNotice(context:android.content.Context):Boolean=tx{
  val root=db.ownershipFreezeRoot?:return@tx false
  if(root.canonicalFile!=context.noBackupFilesDir.canonicalFile||!OwnershipRecipientJournal.hasState(root))return@tx false
  val active=owner()
  val pin=identity.publicKey
  val verify:(String,String)->Boolean={message,signature->DeviceIdentity.verify(pin,message,signature)}
  val pending=OwnershipRecipientJournal.read(root,verify,::syncOwnershipDirectory)
  val selected=HaderDatabase.selectedName(context)
  active.id==pending.recipientId&&active.groupId==pending.groupId&&selected==pending.candidateName&&
   OwnershipRecipientJournal.isSettled(root,pending,selected,verify,::syncOwnershipDirectory)
 }

 /** Export only the original handover from the verified, settled successor installation. */
 internal fun exportPeerOwnershipTrust(context:android.content.Context,expectedOwnerId:String):ByteArray=tx{
  val root=context.noBackupFilesDir
  require(requireNotNull(db.ownershipFreezeRoot).canonicalFile==root.canonicalFile)
  val active=owner()
  val signingKey=identity.publicKey
  val verifyLocal:(String,String)->Boolean={message,signature->DeviceIdentity.verify(signingKey,message,signature)}
  val pending=OwnershipRecipientJournal.read(root,verifyLocal,::syncOwnershipDirectory)
  require(active.id==expectedOwnerId&&active.id==pending.recipientId&&active.groupId==pending.groupId)
  val selected=HaderDatabase.selectedName(context)
  require(OwnershipRecipientJournal.isSettled(root,pending,selected,verifyLocal,::syncOwnershipDirectory)){
   "يجب إتمام النقل قبل إصدار إشعار الثقة"
  }
  val inputs=OwnershipRecipientRecoveryInputs.read(root,pending,identity::openOwnershipRecovery,::syncOwnershipDirectory)
  val accepted=requireNotNull(OwnershipAcceptance.parse(inputs.acceptance))
  val revision=requireNotNull(accepted.revision)
  require(accepted.transferId==pending.transferId&&accepted.recipientKey==identity.encryptionKey&&
   verifyLocal(accepted.signedMessage,accepted.signature)&&d.binding(active.id)?.revision==revision)
  val pin=OwnershipSnapshotSanitizer.retainedRecoveryOwner(context,pending,signingKey,revision)
  val verifyPrior:(String,String)->Boolean={message,signature->DeviceIdentity.verify(pin,message,signature)}
  val claim=OwnershipActivation.parse(inputs.activation,verifyPrior)
  val committedAt=OwnershipCommit.verify(inputs.commit,inputs.activation,now(),verifyPrior)
  val acceptedDigest=fingerprintText(inputs.acceptance)
  val transfer=requireNotNull(d.transfer(pending.transferId))
  require(claim.groupId==pending.groupId&&claim.ownerId==pending.previousOwnerId&&claim.successorId==active.id&&
   claim.transferId==pending.transferId&&claim.revision==revision&&claim.acceptanceDigest==acceptedDigest&&
   transfer.status=="COMPLETED"&&transfer.groupId==pending.groupId&&transfer.candidateId==active.id&&
   accepted.matches(fingerprintText(transfer.signedOffer),revision)&&
   claim.receiptDigest==fingerprintText(OwnershipSnapshotReceipt.message(pending.transferId,revision,
    acceptedDigest,claim.envelopeDigest)))
  OwnershipPeerTrust.encode(OwnershipPeerTrust.sign(transfer.signedOffer,inputs.activation,inputs.commit,
   pending.groupId,pin,signingKey,committedAt,identity::sign))
 }

 /**
  * Apply a signed trust notice on a peer only. An incoming successor must adopt through the
  * separate, durable database activation path. This does not change the peer account or binding.
  */
 internal fun applyPeerOwnershipTrust(input:java.io.InputStream,expectedPeerId:String):String{
  val notice=OwnershipPeerTrust.read(input)
  return stateWrite{
   val peer=current()
   require(peer.id==expectedPeerId&&peer.role in setOf(Rules.DEPUTY,Rules.STUDENT,Rules.TEACHER)){
    "هذا الإشعار لأجهزة المجموعة المرتبطة فقط"
   }
   val group=requireNotNull(d.group(peer.groupId))
   val proof=OwnershipPeerTrust.verify(notice,group.id,group.ownerKey,now())
   require(proof.successorId!=peer.id&&proof.successorKey!=identity.publicKey&&proof.previousOwnerId!=peer.id){
    "لا يمكن تغيير دور هذا الجهاز بإشعار الثقة"
   }
   require(d.attendanceSessionsForGroup(group.id).none{it.status==AttendanceRules.OPEN}){
    "أغلق جلسات الحضور المفتوحة قبل تحديث هوية المندوب"
   }
   require(proof.committedAt>(d.lastPeerOwnershipCommit(group.id)?:0L)&&
    !d.hasAppliedPeerOwnershipTransfer(group.id,proof.transferId)){"إشعار نقل الثقة قديم أو مستخدم"}
   require(d.replacePinnedOwnerKey(group.id,group.ownerKey,proof.successorKey)==1)
   // Persist the signed sequence timestamp, not the device's import time, in the same transaction.
   d.audit(AuditLog(id(),peer.id,"APPLY_PEER_OWNERSHIP_TRUST",group.id,proof.transferId,proof.committedAt))
   proof.transferId
  }
 }

 internal fun stageCommittedOwnershipFile(context:android.content.Context,acceptance:String,input:java.io.InputStream,
  expectedRecipientId:String):String{
  val document=OwnershipFinalizationFile.read(input)
  return stageCommittedOwnershipRecipient(context,acceptance,document.activationWire,document.commitWire,expectedRecipientId)
 }

 /** A read-only check: it never installs this database or acknowledges durable receipt. */
 private fun ownershipSnapshotRecipient(proof:OwnershipAcceptance.Proof,acceptance:String,
  inspectCancellation:Boolean=false):OwnershipSnapshotSanitizer.Recipient{
  require(proof.recipientKey==identity.encryptionKey){"ملف التجهيز ليس لهذا الجهاز"}
  val a=current()
  val binding=requireNotNull(d.binding(a.id))
  require(a.role==Rules.DEPUTY&&proof.revision==binding.revision&&binding.active&&
   DeviceIdentity.verify(identity.publicKey,proof.signedMessage,proof.signature)){"إثبات تجهيز النائب غير صالح"}
  if(!inspectCancellation)db.ownershipFreezeRoot?.let{
   OwnershipFreezeStore.requireRecipientNotCancelled(it,a.groupId,proof.transferId)
  }
  return OwnershipSnapshotSanitizer.Recipient(a.groupId,requireNotNull(d.group(a.groupId)).ownerKey,
   a.id,identity.publicKey,binding.revision,proof.transferId,fingerprintText(acceptance.trim()))
 }

 private fun verifyOwnershipSnapshot(context:android.content.Context,envelope:ByteArray,acceptance:String,
  proof:OwnershipAcceptance.Proof,scope:OwnershipSnapshotSanitizer.Recipient,activation:OwnershipActivation.Claim?=null,
  rehearse:Boolean=false,offerCheckedAt:Long?=null,review:(ByteArray)->Unit={}):String{
  val prepared=identity.openOwnershipSnapshot(envelope,acceptance,scope.ownerKey)
  try{
   val signedOffer=OwnershipSnapshotSanitizer.inspect(context,prepared,scope,activation,rehearse)
   val fields=signedOffer.split("|")
   require(OwnershipOffer.matches(fields,scope.groupId,scope.userId,scope.signingKey,scope.transferId,offerCheckedAt?:now())&&
    proof.matches(fingerprintText(signedOffer),scope.revision)&&
    DeviceIdentity.verify(scope.ownerKey,fields.take(6).joinToString("|"),fields[6])){"عرض النسخة لا يطابق إثبات القبول"}
   tx{require(ownershipSnapshotRecipient(proof,acceptance)==scope){"تغيّر اعتماد الجهاز أثناء التحقق"}}
   review(prepared)
   return OwnershipSnapshotReceipt.digest(envelope)
  }finally{prepared.fill(0)}
 }

 /**
  * Verify the exact previously stored package on the intended recipient's current device.
  * This never selects a database or grants authority; activation must later reauthorize at commit.
  */
 internal fun inspectOwnershipActivation(context:android.content.Context,acceptance:String,wire:String):String=
  verifyIncomingOwnershipActivation(context,acceptance,wire,rehearse=false)

 /** The candidate is changed only in a scratch file, then rolled back and erased. */
 internal fun rehearseOwnershipActivation(context:android.content.Context,acceptance:String,wire:String):String=
  verifyIncomingOwnershipActivation(context,acceptance,wire,rehearse=true)

 /** Delayed recovery preflight, still read-only. A prepared token alone never extends the offer window. */
 internal fun inspectCommittedOwnershipActivation(context:android.content.Context,acceptance:String,wire:String,
  commitWire:String):String=verifyIncomingOwnershipActivation(context,acceptance,wire,rehearse=false,commitWire=commitWire)

 internal data class OwnershipRetentionCheck(val transferId:String,val retainedStateDigest:String,val differingTables:List<String>)

 /**
  * Read-only recipient preflight at the current Room boundary. The retained digest is evidence for
  * a future freshness check, not permission to switch databases. No untrusted local snapshot input.
  */
 internal fun rehearseCommittedOwnershipRetention(context:android.content.Context,acceptance:String,wire:String,
  commitWire:String):OwnershipRetentionCheck{
  var result:OwnershipRetentionCheck?=null
  verifyIncomingOwnershipActivation(context,acceptance,wire,rehearse=false,commitWire=commitWire){incoming,scope,proof->
   val root=requireNotNull(db.ownershipFreezeRoot){"تعذّر تحديد مساحة نقل الملكية"}
   require(root.canonicalFile==context.noBackupFilesDir.canonicalFile){"مساحة النقل لا تطابق قاعدة البيانات الحالية"}
   fun verifyRecipient(){
    require(ownershipSnapshotRecipient(proof,acceptance)==scope){"تغيّر اعتماد النائب أثناء فحص الاحتفاظ بالبيانات"}
   }
   fun liveDigest()=OwnershipSnapshotSanitizer.liveStateDigest(db.openHelper.writableDatabase,scope.groupId,scope.ownerKey)
   lateinit var retainedDigest:String
   val retained=DatabaseBackup.snapshot(context,db){
    verifyRecipient()
    val databaseName=requireNotNull(db.openHelper.databaseName)
    require(java.io.File(requireNotNull(db.openHelper.writableDatabase.path)).canonicalFile==
     context.getDatabasePath(databaseName).canonicalFile){"مسار قاعدة بيانات النائب غير مطابق"}
    retainedDigest=liveDigest()
   }
   try{
    val differences=OwnershipSnapshotSanitizer.rehearseEnrollmentRetention(context,incoming,retained,scope)
    tx{
     verifyRecipient()
     require(liveDigest()==retainedDigest){"تغيّرت بيانات النائب أثناء الفحص؛ أعد التحقق"}
    }
    result=OwnershipRetentionCheck(scope.transferId,retainedDigest,differences)
   }finally{retained.fill(0)}
  }
  return requireNotNull(result)
 }

 /**
  * Prepare a restartable recipient checkpoint after the old owner's authenticated commitment.
  * The active selector is never changed here, and the private bytes are not exported.
  */
 internal fun stageCommittedOwnershipRecipient(context:android.content.Context,acceptance:String,wire:String,commitWire:String,
  expectedRecipientId:String?=null):String=
  verifyIncomingOwnershipActivation(context,acceptance,wire,rehearse=false,commitWire=commitWire){incoming,scope,proof->
   require(expectedRecipientId==null||scope.userId==expectedRecipientId){"تغير حساب النائب؛ أعد اختيار ملف التأكيد"}
   val root=requireNotNull(db.ownershipFreezeRoot)
   require(root.canonicalFile==context.noBackupFilesDir.canonicalFile)
   val claim=OwnershipActivation.parse(wire){message,signature->DeviceIdentity.verify(scope.ownerKey,message,signature)}
   fun verifyRecipient(){
    require(ownershipSnapshotRecipient(proof,acceptance)==scope){"تغيّر اعتماد النائب أثناء تجهيز النقل"}
   }
   fun liveDigest()=OwnershipSnapshotSanitizer.liveStateDigest(db.openHelper.writableDatabase,scope.groupId,scope.ownerKey)
   val databaseName=requireNotNull(db.openHelper.databaseName)
   val receiptMessage=OwnershipSnapshotReceipt.message(scope.transferId,scope.revision,scope.receiptDigest,claim.envelopeDigest)
   val verify:(String,String)->Boolean={message,signature->DeviceIdentity.verify(scope.signingKey,message,signature)}
   var priorState=""
   val retained=DatabaseBackup.snapshot(context,db){
    verifyRecipient()
    require(java.io.File(requireNotNull(db.openHelper.writableDatabase.path)).canonicalFile==
     context.getDatabasePath(databaseName).canonicalFile)
    priorState=liveDigest()
   }
   try{
    val candidate=OwnershipSnapshotSanitizer.prepareRecipientCandidate(context,incoming,retained,scope,claim)
    try{
     val activationHash=fingerprintText(wire)
     val commitHash=fingerprintText(commitWire)
     val label=fingerprintText("HADER-RECIPIENT-DB-v1|$activationHash|$commitHash|${claim.successorKeyDigest}").take(32)
     val candidateName="hader-restored-${label.take(8)}-${label.substring(8,12)}-${label.substring(12,16)}-${label.substring(16,20)}-${label.substring(20)}.db"
     val pending=OwnershipRecipientJournal.Pending(scope.groupId,claim.ownerId,scope.userId,scope.transferId,
      databaseName,priorState,candidateName,candidate.stateDigest,activationHash,commitHash,claim.successorKeyDigest)
     DatabaseTransition.exclusive{
      tx{
       verifyRecipient()
       require(liveDigest()==priorState){"تغيّرت بيانات النائب أثناء تجهيز النقل"}
      }
      OwnershipSnapshotStaging.requireRecipientReadiness(root,scope.groupId,scope.userId,scope.transferId,
       receiptMessage,databaseName,priorState,verify,::syncOwnershipDirectory)
      requireRecipientHoldMatches(root,pending,claim,scope.ownerKey,proof.offerDigest,verify)
      OwnershipRecipientJournal.verifyIfPresent(root,pending,verify,::syncOwnershipDirectory)
      OwnershipRecipientCandidateStore.persist(root,candidate.bytes,::syncOwnershipDirectory){saved->
       OwnershipSnapshotSanitizer.snapshotStateDigest(context,saved,scope.groupId,scope.signingKey)==candidate.stateDigest
      }
      tx{
       verifyRecipient()
       require(liveDigest()==priorState){"تغيّرت بيانات النائب أثناء حفظ النقل"}
      }
      OwnershipRecipientRecoveryInputs.persist(root,OwnershipRecipientRecoveryInputs.Inputs(acceptance.trim(),wire,commitWire),
       pending,identity::sealOwnershipRecovery,identity::openOwnershipRecovery,::syncOwnershipDirectory)
      OwnershipRecipientJournal.persist(root,pending,identity::sign,verify,::syncOwnershipDirectory)
     }
    }finally{candidate.bytes.fill(0)}
   }finally{retained.fill(0)}
  }

 /** Read-only restart classification. Never opens a missing Room database or changes the selector. */
 internal fun inspectPendingOwnershipRecovery(context:android.content.Context,acceptance:String,wire:String,
  commitWire:String):OwnershipRecipientJournal.SelectorState=DatabaseTransition.exclusive{
  val root=context.noBackupFilesDir
  require(requireNotNull(db.ownershipFreezeRoot).canonicalFile==root.canonicalFile)
  val signingKey=identity.publicKey
  val recipientKeyDigest=OwnershipSnapshotReceipt.digest(java.util.Base64.getDecoder().decode(signingKey))
  val verifyRecipient:(String,String)->Boolean={message,signature->DeviceIdentity.verify(signingKey,message,signature)}
  val pending=OwnershipRecipientJournal.read(root,verifyRecipient,::syncOwnershipDirectory)
  require(pending.recipientKeyDigest==recipientKeyDigest)
  val proof=requireNotNull(OwnershipAcceptance.parse(acceptance))
  require(proof.transferId==pending.transferId&&proof.recipientKey==identity.encryptionKey&&
   verifyRecipient(proof.signedMessage,proof.signature))
  val ownerKey=OwnershipSnapshotSanitizer.retainedRecoveryOwner(context,pending,signingKey,requireNotNull(proof.revision))
  val verifyOwner:(String,String)->Boolean={message,signature->DeviceIdentity.verify(ownerKey,message,signature)}
  val recovered=OwnershipRecipientRecovery.verify(root,wire,commitWire,recipientKeyDigest,now(),
   verifyRecipient,verifyOwner,::syncOwnershipDirectory){bytes,record->
    OwnershipSnapshotSanitizer.snapshotStateDigest(context,bytes,record.groupId,signingKey)
   }
  require(recovered.pending==pending)
  val claim=OwnershipActivation.parse(wire,verifyOwner)
  val acceptanceDigest=fingerprintText(acceptance.trim())
  require(claim.acceptanceDigest==acceptanceDigest&&claim.revision==proof.revision)
  val receipt=OwnershipSnapshotReceipt.message(pending.transferId,proof.revision,acceptanceDigest,claim.envelopeDigest)
  require(claim.receiptDigest==fingerprintText(receipt))
  requireRecipientHoldMatches(root,pending,claim,ownerKey,proof.offerDigest,verifyRecipient)
  val envelope=requireNotNull(OwnershipSnapshotStaging.readIncoming(root,pending.groupId,pending.recipientId,
   pending.transferId,claim.envelopeDigest,::syncOwnershipDirectory))
  val source=identity.openOwnershipSnapshot(envelope,acceptance,ownerKey)
  try{
   val scope=OwnershipSnapshotSanitizer.Recipient(pending.groupId,ownerKey,pending.recipientId,signingKey,
    proof.revision,pending.transferId,acceptanceDigest)
   val signedOffer=OwnershipSnapshotSanitizer.inspect(context,source,scope,claim)
   val fields=signedOffer.split("|")
   require(OwnershipOffer.matches(fields,scope.groupId,scope.userId,scope.signingKey,scope.transferId,recovered.committedAt)&&
    proof.matches(fingerprintText(signedOffer),scope.revision)&&verifyOwner(fields.take(6).joinToString("|"),fields[6])){
    "عرض الاستئناف لا يطابق إثبات القبول"
   }
  }finally{source.fill(0)}
  val selected=HaderDatabase.selectedName(context)
  val state=when(selected){
   pending.priorName -> pending.priorState // Read and matched above under the same transition lock.
   pending.candidateName -> OwnershipSnapshotSanitizer.namedRecoveryDigest(context,selected,pending.groupId,signingKey)
   else -> error("قاعدة البيانات النشطة لا تخص هذا النقل")
  }
  OwnershipRecipientJournal.classify(pending,selected,state,pending.candidateState)
 }

 /** Persist and open the inactive candidate for Room validation only; never select it here. */
 internal fun materializePendingOwnershipDatabase(context:android.content.Context,acceptance:String,
  wire:String,commitWire:String):String=DatabaseTransition.exclusive{
  require(inspectPendingOwnershipRecovery(context,acceptance,wire,commitWire)==OwnershipRecipientJournal.SelectorState.STILL_PRIOR)
  val root=context.noBackupFilesDir
  val signingKey=identity.publicKey
  val pending=OwnershipRecipientJournal.read(root,{message,signature->DeviceIdentity.verify(signingKey,message,signature)},
   ::syncOwnershipDirectory)
  require(HaderDatabase.selectedName(context)==pending.priorName)
  val directory=requireNotNull(context.getDatabasePath(pending.candidateName).parentFile).canonicalFile
  OwnershipRecipientCandidateStore.materialize(root,directory,pending.candidateName,::syncOwnershipDirectory,{bytes->
   OwnershipSnapshotSanitizer.snapshotStateDigest(context,bytes,pending.groupId,signingKey)==pending.candidateState
  }){target->
   require(target.canonicalFile==directory.resolve(pending.candidateName))
   require(OwnershipSnapshotSanitizer.namedRecoveryDigest(context,pending.candidateName,pending.groupId,signingKey)==pending.candidateState)
   val candidate=HaderDatabase.openNamed(context,pending.candidateName)
   try{
    candidate.runInTransaction(java.util.concurrent.Callable{
     val actor=requireNotNull(candidate.dao().localUser(signingKey))
     val binding=requireNotNull(candidate.dao().binding(actor.id))
     val proof=requireNotNull(OwnershipAcceptance.parse(acceptance))
     require(actor.id==pending.recipientId&&actor.groupId==pending.groupId&&actor.active&&actor.role==Rules.OWNER&&
      binding.active&&binding.publicKey==signingKey&&binding.revision==proof.revision)
     require(OwnershipSnapshotSanitizer.liveStateDigest(candidate.openHelper.writableDatabase,pending.groupId,signingKey)==pending.candidateState)
    })
   }finally{candidate.close()}
   require(OwnershipSnapshotSanitizer.namedRecoveryDigest(context,pending.candidateName,pending.groupId,signingKey)==pending.candidateState)
  }
  require(HaderDatabase.selectedName(context)==pending.priorName)
  pending.candidateName
 }

 /**
  * Explicit handover completion; no UI/production callers until startup and restore enforce
  * the settlement gate. Selection and signed completion are resumable across process failure.
  */
 internal fun completePendingOwnershipRecipient(context:android.content.Context,acceptance:String,
  wire:String,commitWire:String):String=DatabaseTransition.exclusive{
  val root=context.noBackupFilesDir
  require(requireNotNull(db.ownershipFreezeRoot).canonicalFile==root.canonicalFile)
  val signingKey=identity.publicKey
  val verify:(String,String)->Boolean={message,signature->DeviceIdentity.verify(signingKey,message,signature)}
  val pending=OwnershipRecipientJournal.read(root,verify,::syncOwnershipDirectory)
  require(wire.length in 1..OwnershipActivation.MAX_WIRE&&commitWire.length in 1..768&&
   pending.activationDigest==fingerprintText(wire)&&pending.commitDigest==fingerprintText(commitWire)&&
   pending.recipientKeyDigest==OwnershipSnapshotReceipt.digest(java.util.Base64.getDecoder().decode(signingKey)))
  val hold=OwnershipFreezeStore.readRecipientHold(root,verify,::syncOwnershipDirectory)
  // A settled journal may still have a hold after a crash. Reauthenticate the entire handover.
  if(hold!=null)inspectPendingOwnershipRecovery(context,acceptance,wire,commitWire)
  val selectedDatabase=OwnershipRecipientSelection.complete(pending,
   alreadySettled={OwnershipRecipientJournal.isSettled(root,pending,HaderDatabase.selectedName(context),verify,::syncOwnershipDirectory)},
   inspect={inspectPendingOwnershipRecovery(context,acceptance,wire,commitWire)},
   materialize={materializePendingOwnershipDatabase(context,acceptance,wire,commitWire)},
   select={name->
    require(HaderDatabase.selectedName(context)==pending.priorName)
    HaderDatabase.activate(context,name)
   },
   settle={
    val selected=HaderDatabase.selectedName(context)
    require(selected==pending.candidateName)
    val state=OwnershipSnapshotSanitizer.namedRecoveryDigest(context,selected,pending.groupId,signingKey)
    require(state==pending.candidateState)
    // A previous commit may have updated the in-memory selector before a disk error.
    HaderDatabase.activate(context,selected)
    OwnershipRecipientJournal.settle(root,pending,selected,state,pending.candidateState,identity::sign,verify,::syncOwnershipDirectory)
   })
  if(hold!=null)OwnershipFreezeStore.releaseSettledRecipientHold(root,hold,pending,
   HaderDatabase.selectedName(context),verify,::syncOwnershipDirectory)
  selectedDatabase
 }

 private fun requireRecipientHoldMatches(root:java.io.File,pending:OwnershipRecipientJournal.Pending,
  claim:OwnershipActivation.Claim,ownerKey:String,offerDigest:String,verify:(String,String)->Boolean){
  OwnershipFreezeStore.readRecipientHold(root,verify,::syncOwnershipDirectory)?.let{hold->
   val ownerDigest=OwnershipSnapshotReceipt.digest(java.util.Base64.getDecoder().decode(ownerKey))
   require(hold.matchesActivation(pending,claim,ownerDigest,offerDigest)){"إثبات الإتمام لا يطابق إقرار النقل قيد الانتظار"}
  }
 }

 /** Restart supplies no external proof; the complete path re-verifies the recovered inputs. */
 internal fun resumePendingOwnershipRecipient(context:android.content.Context):String=DatabaseTransition.exclusive{
  val root=context.noBackupFilesDir
  require(requireNotNull(db.ownershipFreezeRoot).canonicalFile==root.canonicalFile)
  val key=identity.publicKey
  val pending=OwnershipRecipientJournal.read(root,{message,signature->DeviceIdentity.verify(key,message,signature)},
   ::syncOwnershipDirectory)
  val inputs=OwnershipRecipientRecoveryInputs.read(root,pending,identity::openOwnershipRecovery,::syncOwnershipDirectory)
  completePendingOwnershipRecipient(context,inputs.acceptance,inputs.activation,inputs.commit)
 }

 private fun verifyIncomingOwnershipActivation(context:android.content.Context,acceptance:String,wire:String,
  rehearse:Boolean,commitWire:String?=null,
  review:(ByteArray,OwnershipSnapshotSanitizer.Recipient,OwnershipAcceptance.Proof)->Unit={_,_,_->}):String{
  val proof=requireNotNull(OwnershipAcceptance.parse(acceptance)){"إثبات التجهيز غير صالح"}
  val scope=tx{ownershipSnapshotRecipient(proof,acceptance)}
  val verify:(String,String)->Boolean={message,signature->DeviceIdentity.verify(scope.ownerKey,message,signature)}
  val claim=OwnershipActivation.parse(wire,verify)
  val offerCheckedAt=commitWire?.let{OwnershipCommit.verify(it,wire,now(),verify)}
  require(claim.groupId==scope.groupId&&claim.successorId==scope.userId&&claim.transferId==scope.transferId&&
   claim.revision==scope.revision&&claim.acceptanceDigest==scope.receiptDigest&&
   claim.successorKeyDigest==OwnershipSnapshotReceipt.digest(java.util.Base64.getDecoder().decode(scope.signingKey))){
   "تفويض النقل لا يطابق هوية النائب الحالية"
  }
  val receipt=OwnershipSnapshotReceipt.message(scope.transferId,scope.revision,scope.receiptDigest,claim.envelopeDigest)
  require(claim.receiptDigest==fingerprintText(receipt)){"تفويض النقل لا يطابق إقرار الاستلام"}
  val envelope=requireNotNull(OwnershipSnapshotStaging.readIncoming(context.noBackupFilesDir,scope.groupId,
   scope.userId,scope.transferId,claim.envelopeDigest,::syncOwnershipDirectory)){"لا توجد نسخة مستلمة محفوظة لهذا النقل"}
  val checkedDigest=verifyOwnershipSnapshot(context,envelope,acceptance,proof,scope,claim,rehearse,offerCheckedAt){
   review(it,scope,proof)
  }
  require(checkedDigest==claim.envelopeDigest)
  return claim.transferId
 }

 /** Read-only receiver preflight. Never clears readiness or grants an unlock by itself. */
 internal fun inspectOwnershipCancellation(context:android.content.Context,acceptance:String,receipt:String,
  wire:String,expectedRecipientId:String):String=tx{
  verifiedOwnershipCancellation(context,acceptance,receipt,wire,expectedRecipientId).claim.transferId
 }

 /** Persist the exact terminal notice before removing its two private staging files. */
 internal fun recordOwnershipCancellation(context:android.content.Context,acceptance:String,receipt:String,
  wire:String,expectedRecipientId:String):String=tx{
  val verified=verifiedOwnershipCancellation(context,acceptance,receipt,wire,expectedRecipientId)
  val root=requireNotNull(db.ownershipFreezeRoot)
  val verifyOwner:(String,String)->Boolean={message,signature->DeviceIdentity.verify(verified.ownerKey,message,signature)}
  val verifyDeputy:(String,String)->Boolean={message,signature->DeviceIdentity.verify(identity.publicKey,message,signature)}
  val ownerKeyDigest=OwnershipSnapshotReceipt.digest(java.util.Base64.getDecoder().decode(verified.ownerKey))
  OwnershipFreezeStore.readRecipientHold(root,verifyDeputy,::syncOwnershipDirectory)?.let{hold->
   require(hold.databaseName==verified.databaseName&&hold.ownerKeyDigest==ownerKeyDigest&&
    hold.matchesCancellation(verified.claim)){"إثبات الإلغاء لا يطابق إقرار النقل قيد الانتظار"}
  }
  OwnershipFreezeStore.persistRecipientCancellation(root,verified.claim,wire,verifyOwner,::syncOwnershipDirectory)
  OwnershipSnapshotStaging.cleanCancelledIncoming(root,verified.claim,verified.receipt,verified.databaseName,
   verifyOwner,verifyDeputy,::syncOwnershipDirectory)
  // Do not reopen writes until both the terminal notice and exact staged-file cleanup are durable.
  OwnershipFreezeStore.releaseRecipientHoldAfterCancellation(root,verified.claim,ownerKeyDigest,
   verifyOwner,verifyDeputy,::syncOwnershipDirectory)
  verified.claim.transferId
 }

 private data class VerifiedCancellation(val claim:OwnershipCancellation.Claim,val receipt:OwnershipSnapshotReceipt.Proof,
  val databaseName:String,val ownerKey:String)

 private fun verifiedOwnershipCancellation(context:android.content.Context,acceptance:String,receipt:String,
  wire:String,expectedRecipientId:String):VerifiedCancellation{
  val root=requireNotNull(db.ownershipFreezeRoot)
  require(root.canonicalFile==context.noBackupFilesDir.canonicalFile)
  require(!OwnershipRecipientJournal.hasState(root)){"لا يمكن إلغاء نقل بعد بدء حفظ التفعيل"}
  val proof=requireNotNull(OwnershipAcceptance.parse(acceptance))
  val scope=ownershipSnapshotRecipient(proof,acceptance,inspectCancellation=true)
  require(scope.userId==expectedRecipientId){"تغيّر حساب النائب"}
  val cancellation=OwnershipCancellation.parse(wire){message,signature->
   DeviceIdentity.verify(scope.ownerKey,message,signature)
  }
  // Deputy enrollment pins the owner's signing key but need not project an owner User row.
  val previous=d.user(cancellation.ownerId)
  val localReceipt=requireNotNull(OwnershipSnapshotReceipt.parse(receipt))
  require((previous==null||previous.active&&previous.role==Rules.OWNER&&previous.groupId==scope.groupId)&&
   cancellation.groupId==scope.groupId&&cancellation.successorId==scope.userId&&
   cancellation.transferId==scope.transferId&&cancellation.revision==scope.revision&&
   cancellation.offerDigest==proof.offerDigest&&cancellation.acceptanceDigest==scope.receiptDigest&&
   cancellation.receiptDigest==fingerprintText(localReceipt.message)&&
   cancellation.successorKeyDigest==OwnershipSnapshotReceipt.digest(java.util.Base64.getDecoder().decode(scope.signingKey))&&
   localReceipt.transferId==scope.transferId&&localReceipt.revision==scope.revision&&
   localReceipt.acceptanceDigest==scope.receiptDigest&&
   DeviceIdentity.verify(scope.signingKey,localReceipt.message,localReceipt.signature)){
   "إثبات الإلغاء لا يطابق عرض النقل المستلم"
  }
  val name=requireNotNull(db.openHelper.databaseName)
  require(java.io.File(requireNotNull(db.openHelper.writableDatabase.path)).canonicalFile==
   context.getDatabasePath(name).canonicalFile){"مسار قاعدة بيانات النائب غير مطابق"}
  if(!OwnershipFreezeStore.recipientCancellationMatches(root,cancellation,
    {message,signature->DeviceIdentity.verify(scope.ownerKey,message,signature)},::syncOwnershipDirectory)){
   OwnershipSnapshotStaging.verifiedReadinessDigest(root,scope.groupId,scope.userId,scope.transferId,
    localReceipt.message,name,{message,signature->DeviceIdentity.verify(scope.signingKey,message,signature)},::syncOwnershipDirectory)
   requireNotNull(OwnershipSnapshotStaging.readIncoming(root,scope.groupId,scope.userId,scope.transferId,
    localReceipt.snapshotDigest,::syncOwnershipDirectory)){"ملف النقل المطابق غير محفوظ"}
  }
  return VerifiedCancellation(cancellation,localReceipt,name,scope.ownerKey)
 }

 internal fun inspectOwnershipSnapshot(context:android.content.Context,envelope:ByteArray,acceptance:String):String{
  val proof=requireNotNull(OwnershipAcceptance.parse(acceptance)){"إثبات التجهيز غير صالح"}
  val scope=tx{ownershipSnapshotRecipient(proof,acceptance)}
  return verifyOwnershipSnapshot(context,envelope,acceptance,proof,scope)
 }

 internal fun stageOwnershipSnapshot(context:android.content.Context,envelope:ByteArray,acceptance:String,
  expectedRecipientId:String?=null,guardedReceipt:Boolean=false):String{
  val root=requireNotNull(db.ownershipFreezeRoot)
  require(root.canonicalFile==context.noBackupFilesDir.canonicalFile)
  require(envelope.size in 1..OwnershipSnapshotWire.maxWireSize)
  val copy=envelope.copyOf()
  val proof=requireNotNull(OwnershipAcceptance.parse(acceptance)){"إثبات التجهيز غير صالح"}
  val scope=tx{ownershipSnapshotRecipient(proof,acceptance).also{
   require(expectedRecipientId==null||it.userId==expectedRecipientId){"تغير حساب النائب؛ أعد اختيار الملف"}
  }}
  fun verifyRecipient(){
   require(ownershipSnapshotRecipient(proof,acceptance)==scope){"تغيّر اعتماد الجهاز أثناء تجهيز الإقرار"}
  }
  fun liveDigest()=OwnershipSnapshotSanitizer.liveStateDigest(db.openHelper.writableDatabase,scope.groupId,scope.ownerKey)
  val databaseName=requireNotNull(db.openHelper.databaseName)
  lateinit var retainedDigest:String
  val digest=verifyOwnershipSnapshot(context,copy,acceptance,proof,scope){incoming->
   val retained=DatabaseBackup.snapshot(context,db){
    verifyRecipient()
    require(java.io.File(requireNotNull(db.openHelper.writableDatabase.path)).canonicalFile==
     context.getDatabasePath(databaseName).canonicalFile){"مسار قاعدة بيانات النائب غير مطابق"}
    retainedDigest=liveDigest()
   }
   try{
    val differences=OwnershipSnapshotSanitizer.rehearseEnrollmentRetention(context,incoming,retained,scope)
    require(differences.isEmpty()){"لا يمكن إصدار إقرار قبل مطابقة بيانات النائب: ${differences.joinToString()}"}
   }finally{retained.fill(0)}
  }
  val message=OwnershipSnapshotReceipt.message(scope.transferId,scope.revision,scope.receiptDigest,digest)
  return DatabaseTransition.exclusive{
   fun verifyReady(){
    verifyRecipient()
    require(liveDigest()==retainedDigest){"تغيّرت بيانات النائب أثناء تجهيز الإقرار؛ أعد التحقق"}
   }
   tx{verifyReady()}
   OwnershipSnapshotStaging.persist(root,scope.groupId,scope.userId,scope.transferId,copy,digest,syncDirectory=::syncOwnershipDirectory)
   OwnershipSnapshotStaging.pinRecipientReadiness(root,scope.groupId,scope.userId,scope.transferId,message,
    databaseName,retainedDigest,identity::sign,
    {value,signature->DeviceIdentity.verify(scope.signingKey,value,signature)},::syncOwnershipDirectory)
   tx{
    verifyReady()
    val wire="$message|${identity.sign(message)}"
    if(!guardedReceipt)wire else{
     fun keyDigest(key:String)=OwnershipSnapshotReceipt.digest(java.util.Base64.getDecoder().decode(key))
     val hold=OwnershipRecipientHold(scope.groupId,scope.userId,scope.transferId,scope.revision,databaseName,
      retainedDigest,keyDigest(scope.ownerKey),keyDigest(scope.signingKey),proof.offerDigest,
      scope.receiptDigest,fingerprintText(message))
     OwnershipFreezeStore.persistRecipientHold(root,hold,identity::sign,
      {value,signature->DeviceIdentity.verify(scope.signingKey,value,signature)},::syncOwnershipDirectory)
     OwnershipSnapshotReceipt.sealGuarded(wire,scope.groupId,scope.userId,proof.offerDigest,identity::sign)
    }
   }
  }
 }

 private fun fingerprintText(value:String)=java.security.MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it.toInt() and 255)}
}
