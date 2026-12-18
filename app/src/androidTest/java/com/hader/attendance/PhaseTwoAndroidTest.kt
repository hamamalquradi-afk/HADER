package com.hader.attendance
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.room.Room
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class PhaseTwoAndroidTest {
 private lateinit var db:HaderDatabase
 private lateinit var svc:Administration
 private lateinit var key:DeviceIdentity
 private val testAliases=mutableListOf<String>()
 private val extraDbs=mutableListOf<HaderDatabase>()
 private fun other():Pair<Administration,DeviceIdentity>{val alias="hader.qa."+java.util.UUID.randomUUID();testAliases.add(alias);val k=DeviceIdentity(alias);val b=Room.inMemoryDatabaseBuilder(context,HaderDatabase::class.java).addCallback(SchemaFour.CALLBACK).build();extraDbs.add(b);return Administration(b,k) to k}
 private fun enroll(target:Administration,uid:String,replace:Boolean=false):String{val c=svc.challengeText(uid);val p=target.proof(c).split("|");return svc.approveDevice(p[0],p[1],p[2],p[3],replace) }
 private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
 @Before fun setup(){db=Room.inMemoryDatabaseBuilder(context,HaderDatabase::class.java).addCallback(SchemaFour.CALLBACK).build();key=DeviceIdentity();svc=Administration(db,key);svc.createGroup("Synthetic group","Synthetic owner")}
 @After fun close(){extraDbs.forEach{it.close()};db.close();val store=java.security.KeyStore.getInstance("AndroidKeyStore").apply{load(null)};testAliases.forEach{store.deleteEntry(it);store.deleteEntry(it+".encryption")}}
 @Test fun peerTrustChangesOnlyPinnedOwnerAndRejectsRollbackAfterReturn(){
  val (peer,peerKey)=other()
  val (_,nextKey)=other()
  val (_,thirdKey)=other()
  val peerDao=extraDbs[0].dao()
  val owner=svc.actor()!!
  val ref=svc.addStudent("طالب تجريبي","00571")
  val challenge=svc.issueDeviceLink(ref.userId,false)
  val grant=svc.approveDeviceLink(ref.userId,peer.proof(challenge),false)
  val peerUser=peer.acceptGrant(grant,challenge.split("|")[2],svc.ownerFingerprint(),challenge)
  val binding=peerDao.binding(peerUser.id)
  val student=peerDao.student(ref.id)
  val currentGroup=peerDao.group(owner.groupId)!!
  val now=System.currentTimeMillis()
  fun notice(previous:DeviceIdentity,successor:DeviceIdentity,transfer:String,at:Long,
   previousId:String,successorId:String):ByteArray{
   val msg="HADER-TRANSFER-v1|${owner.groupId}|$successorId|${successor.publicKey}|$transfer|${at-10}"
   val offer="$msg|${previous.sign(msg)}"
   val digest=OwnershipSnapshotReceipt.digest(java.util.Base64.getDecoder().decode(successor.publicKey))
   val claim=OwnershipActivation.Claim(owner.groupId,previousId,successorId,transfer,1,
    "a".repeat(64),"b".repeat(64),"c".repeat(64),"d".repeat(64),digest)
   val wire=OwnershipActivation.sign(claim,previous::sign)
   val commit=OwnershipCommit.sign(wire,at,previous::sign)
   return OwnershipPeerTrust.encode(OwnershipPeerTrust.sign(offer,wire,commit,owner.groupId,previous.publicKey,
    successor.publicKey,now,successor::sign))
  }
  fun apply(bytes:ByteArray,id:String=peerUser.id)=peer.applyPeerOwnershipTrust(bytes.inputStream(),id)
  val forward=notice(key,nextKey,"forward",now-3000,owner.id,"next")
  val back=notice(nextKey,key,"back",now-2000,"next",owner.id)
  val older=notice(key,thirdKey,"older",now-5000,owner.id,"third")
  val changed=notice(key,thirdKey,"forward",now-1000,owner.id,"third")
  val local=notice(key,peerKey,"local",now-1000,owner.id,peerUser.id)
  assertThrows(IllegalArgumentException::class.java){svc.applyPeerOwnershipTrust(forward.inputStream(),owner.id)}
  assertThrows(IllegalArgumentException::class.java){apply(forward,"wrong-peer")}
  assertThrows(IllegalArgumentException::class.java){apply(local)}
  assertEquals(currentGroup,peerDao.group(owner.groupId))
  assertEquals("forward",apply(forward))
  assertEquals(currentGroup.copy(ownerKey=nextKey.publicKey),peerDao.group(owner.groupId))
  assertThrows(IllegalArgumentException::class.java){apply(forward)}
  assertEquals("back",apply(back))
  assertEquals(currentGroup,peerDao.group(owner.groupId))
  assertThrows(IllegalArgumentException::class.java){apply(forward)}
  assertThrows(IllegalArgumentException::class.java){apply(older)}
  assertThrows(IllegalArgumentException::class.java){apply(changed)}
  assertEquals(now-2000,peerDao.lastPeerOwnershipCommit(owner.groupId))
  assertEquals(peerUser,peer.actor());assertEquals(binding,peerDao.binding(peerUser.id))
  assertEquals(student,peerDao.student(ref.id))
 }

 @Test fun ownershipHoldRejectsStaleAttendanceWritesButAllowsReads(){
  val name="hader-restored-"+java.util.UUID.randomUUID()+".db"
  val root=java.io.File(context.noBackupFilesDir,"qa-attendance-"+name).apply{check(mkdir())}
  val isolated=object:android.content.ContextWrapper(context){
   override fun getNoBackupFilesDir()=root
  }
  val localDb=HaderDatabase.openNamed(isolated,name)
  try{
   val today=LocalDate.now()
   val day=if(today.dayOfWeek==java.time.DayOfWeek.FRIDAY)today.minusDays(1)else today
   val zone=java.time.ZoneId.systemDefault()
   val clock=java.time.Clock.fixed(day.atTime(12,0).atZone(zone).toInstant(),zone)
   val owner=Administration(localDb,key,clock)
   val actor=owner.createGroup("Synthetic hold group","Synthetic owner")
   val student=owner.addStudent("طالب تجريبي","00061")
   val teacher=owner.addTeacher("محاضر تجريبي")
   val term=owner.createTerm("فصل تجريبي")
   val subject=owner.addSubject(term.id,teacher.id,"مادة تجريبية")
   owner.setMembershipMode(subject.id,"ALL_GROUP")
   val week=owner.newSchedule(term.id,Rules.week(day),false)
   val lecture=owner.putLecture(week.id,null,subject.id,day,600,660,"قاعة","SCHEDULED")
   owner.approve(week.id)
   val (_,studentKey)=other()
   val studentService=Administration(extraDbs.last(),studentKey,clock)
   val request=owner.issueDeviceLink(student.userId,false)
   val grant=owner.approveDeviceLink(student.userId,studentService.proof(request),false)
   studentService.acceptGrant(grant,request.split("|")[2],owner.ownerFingerprint(),request)
   val session=owner.openAttendance(lecture.id)
   val queuedProof=studentService.respondToAttendance(owner.attendanceChallenge(session.id))
   val verify:(String,String)->Boolean={message,signature->DeviceIdentity.verify(key.publicKey,message,signature)}
   val sync:(java.io.File)->Unit={folder->
    val fd=android.system.Os.open(folder.path,android.system.OsConstants.O_RDONLY,0)
    try{android.system.Os.fsync(fd)}finally{android.system.Os.close(fd)}
   }
   val keyDigest=OwnershipSnapshotReceipt.digest(java.util.Base64.getDecoder().decode(key.publicKey))
   val hold=OwnershipRecipientHold(actor.groupId,actor.id,"synthetic-transfer",1,name,"a".repeat(64),
    keyDigest,keyDigest,"b".repeat(64),"c".repeat(64),"d".repeat(64))
   OwnershipFreezeStore.persistRecipientHold(root,hold,key::sign,verify,sync)
   val expected="تعديلات الحضور معلّقة حتى إتمام أو إلغاء نقل المسؤولية"
   assertEquals(expected,assertThrows(IllegalArgumentException::class.java){owner.acceptAttendanceProof(session.id,queuedProof)}.message)
   assertEquals(expected,assertThrows(IllegalArgumentException::class.java){owner.markManualAttendance(session.id,student.id)}.message)
   assertEquals(expected,assertThrows(IllegalArgumentException::class.java){owner.closeAttendance(session.id)}.message)
   assertEquals(session,owner.attendanceView(lecture.id).session)
   assertEquals(AttendanceRules.PENDING,owner.attendanceView(lecture.id).rows.single().record.status)
   assertEquals(hold,OwnershipFreezeStore.readRecipientHold(root,verify,sync))
   val groupBlocked="تعديلات المجموعة معلّقة حتى إتمام أو إلغاء نقل المسؤولية"
   val before=owner.students()
   assertEquals(groupBlocked,assertThrows(IllegalArgumentException::class.java){owner.addStudent("طالب جديد","00062")}.message)
   assertEquals(groupBlocked,assertThrows(IllegalArgumentException::class.java){owner.revokeDevice(student.userId)}.message)
   assertEquals(groupBlocked,assertThrows(IllegalArgumentException::class.java){owner.reviseApproved(week.id)}.message)
   assertEquals(before,owner.students())
   assertTrue(owner.bindingStatus(student.userId))
   assertEquals("APPROVED",owner.schedules(term.id).single().status)
   // Remove only the isolated test fixture; the production path requires a signed resolution.
   assertTrue(java.io.File(root,"ownership-recipient-hold").delete())
   owner.acceptAttendanceProof(session.id,queuedProof)
   owner.closeAttendance(session.id)
   assertEquals(AttendanceRules.PRESENT,owner.attendanceView(lecture.id).rows.single().record.status)
  }finally{
   localDb.close()
   context.deleteDatabase(name)
   root.deleteRecursively()
  }
 }

 @Test fun consolidatedAttendanceBoundProofAndAuditedReview(){
  val zone=java.time.ZoneId.systemDefault()
  val today=LocalDate.now()
  val day=if(today.dayOfWeek==java.time.DayOfWeek.FRIDAY)today.minusDays(1)else today
  val clock=java.time.Clock.fixed(day.atTime(12,0).atZone(zone).toInstant(),zone)
  val owner=Administration(db,key,clock)
  val (_,studentKey)=other()
  val student=owner.addStudent("طالب تجريبي","00007")
  val absent=owner.addStudent("طالب ثان","00008")
  val teacher=owner.addTeacher("محاضر تجريبي")
  val term=owner.createTerm("فصل تجريبي")
  val subject=owner.addSubject(term.id,teacher.id,"مادة تجريبية")
  owner.setMembershipMode(subject.id,"ALL_GROUP")
  val draft=owner.newSchedule(term.id,Rules.week(day),false)
  val lecture=owner.putLecture(draft.id,null,subject.id,day,600,660,"قاعة","SCHEDULED")
  owner.approve(draft.id)
  val challenge=owner.issueDeviceLink(student.userId,false)
  val studentService=Administration(extraDbs.last(),studentKey,clock)
  val proof=studentService.proof(challenge)
  assertThrows(IllegalArgumentException::class.java){owner.approveDeviceLink(student.userId,proof,true)}
  val grant=owner.approveDeviceLink(student.userId,proof,false)

  studentService.acceptGrant(grant,challenge.split("|")[2],owner.ownerFingerprint(),challenge)
  val session=owner.openAttendance(lecture.id)
  assertThrows(IllegalArgumentException::class.java){owner.openAttendance(lecture.id)}
  assertThrows(IllegalArgumentException::class.java){studentService.openAttendance(lecture.id)}
  val signed=owner.attendanceChallenge(session.id)
  val response=studentService.respondToAttendance(signed)
  assertThrows(IllegalArgumentException::class.java){owner.acceptAttendanceProof(session.id,response+"x")}
  owner.acceptAttendanceProof(session.id,response)
  assertThrows(IllegalArgumentException::class.java){owner.acceptAttendanceProof(session.id,response)}
  owner.closeAttendance(session.id)
  val receipt=owner.attendanceReceipt(session.id,student.id)
  assertThrows(IllegalArgumentException::class.java){studentService.importAttendanceReceipt(receipt+"x")}
  studentService.importAttendanceReceipt(receipt)
  studentService.importAttendanceReceipt(receipt)
  assertEquals(AttendanceRules.PRESENT,studentService.attendanceArchive("").single().ownStatus)
  assertEquals(mapOf(student.id to AttendanceRules.PRESENT,absent.id to AttendanceRules.ABSENT),
   owner.attendanceView(lecture.id).rows.associate{it.student.id to it.record.status})
  owner.reviseAttendance(session.id,absent.id,AttendanceRules.EXCUSED,"عذر موثق")
  val report=owner.attendanceReport(lecture.id,owner.actor()!!.id,AttendanceRules.EXCUSED,"00008")
  assertEquals(absent.id,report.rows.single().student.id)
  assertTrue(String(AttendanceReportExport.csv(report),Charsets.UTF_8).contains("00008"))
  val (_,teacherKey)=other()
  val teacherService=Administration(extraDbs.last(),teacherKey,clock)
  val teacherChallenge=owner.issueDeviceLink(teacher.userId,false)
  val teacherProof=teacherService.proof(teacherChallenge)
  val teacherGrant=owner.approveDeviceLink(teacher.userId,teacherProof,false)
  teacherService.acceptGrant(teacherGrant,teacherChallenge.split("|")[2],owner.ownerFingerprint(),teacherChallenge)
  assertTrue(teacherService.attendanceView(lecture.id).rows.isEmpty())
  val sync=teacherService.requestAttendanceSync(lecture.id)
  assertThrows(IllegalArgumentException::class.java){owner.exportAttendanceSync(session.id,sync+"x")}
  val file=owner.exportAttendanceSync(session.id,sync)
  assertThrows(IllegalArgumentException::class.java){teacherService.importAttendanceSync(file+"x",sync)}
  assertEquals(2,teacherService.importAttendanceSync(file,sync))
  assertEquals(2,teacherService.importAttendanceSync(file,sync))
  assertEquals(AttendanceRules.EXCUSED,teacherService.attendanceView(lecture.id).rows.single{it.student.id==absent.id}.record.status)
  val revoke=owner.revokeDevice(student.userId)
  assertThrows(IllegalArgumentException::class.java){studentService.applyMyDeviceRevocation(revoke+"x")}
  studentService.applyMyDeviceRevocation(revoke)
  assertNull(studentService.actor())
 }

 @Test fun consolidatedTimetableCreatesCatalogAndPreservesApproval(){
  val term=svc.createTerm("فصل تجريبي")
  val day=Rules.week(LocalDate.now())
  val schedule=svc.newSchedule(term.id,day,false)
  val csv="date,start,end,subject,teacher,room\n"+day+",08:00,09:00,مادة تجريبية,محاضر أول,قاعة أ\n"+
   day.plusDays(1)+",09:00,10:00,مادة تجريبية,محاضر ثان,قاعة ب"
  val review=svc.prepareCatalogReview(csv.byteInputStream(),"csv",DraftKind.TIMETABLE,term.id,schedule.id).toggle(2).toggle(3)
  val proposal=svc.proposeTimetableCatalog(review)
  assertEquals(listOf("محاضر أول","محاضر ثان"),proposal.teachers)
  assertEquals(listOf("مادة تجريبية" to "محاضر ثان"),proposal.additionalLinks)
  assertTrue(svc.teachers().isEmpty())
  assertThrows(IllegalArgumentException::class.java){svc.commitTimetableCatalog(review,proposal.copy(additionalLinks=emptyList()))}
  assertTrue(svc.teachers().isEmpty())
  assertEquals(2,svc.commitTimetableCatalog(review,proposal))
  assertEquals("DRAFT",svc.schedules(term.id).single().status)
  assertEquals(2,svc.lectures(schedule.id).size)
  assertEquals(2,svc.assignedTeachers(svc.subjects(term.id).single().id).size)
  assertThrows(IllegalArgumentException::class.java){svc.commitTimetableCatalog(review,proposal)}
 }
 @Test fun consolidatedTimetableJointAssignmentsRequireExplicitConfirmation(){
  val term=svc.createTerm("فصل تجريبي")
  val day=Rules.week(LocalDate.now())
  val schedule=svc.newSchedule(term.id,day,false)
  svc.addRoom("قاعة مشتركة")
  val csv="date,start,end,subject,teacher,room\n"+day+",08:00,09:00,مادة,محاضر أول,قاعة مشتركة\n"+
   day+",08:00,09:00,مادة,محاضر ثان,قاعة مشتركة"
  val review=svc.prepareCatalogReview(csv.byteInputStream(),"csv",DraftKind.TIMETABLE,term.id,schedule.id).toggle(2).toggle(3)
  assertThrows(IllegalArgumentException::class.java){svc.commitCatalogReview(review)}
  val proposal=svc.proposeTimetableCatalog(review)
  assertEquals(1,proposal.jointLectures.size)
  assertEquals(2,svc.commitTimetableCatalog(review,proposal))
  val lecture=svc.lectures(schedule.id).single()
  assertEquals(2,svc.academicDisplayRows(schedule.id).getValue(lecture.id).size)
  svc.approve(schedule.id)
  assertEquals("APPROVED",svc.schedules(term.id).single().status)
 }

 @Test fun consolidatedBackupAuthenticatesAndRestoresOnSameIdentity(){
  val testName="qa-backup-"+java.util.UUID.randomUUID()+".db"
  val prefName=testName+"-prefs"
  val root=java.io.File(context.noBackupFilesDir,testName).apply{check(mkdir())}
  val testContext=object:android.content.ContextWrapper(context){
   override fun getNoBackupFilesDir()=root
   override fun getSharedPreferences(name:String,mode:Int)=super.getSharedPreferences(prefName,mode)
  }
  val (_,foreignKey)=other()
  val source=HaderDatabase.openNamed(testContext,testName)
  var restored:HaderDatabase?=null
  var secondRestoreName:String?=null
  val pass="synthetic test passphrase".toCharArray()
  try{
   val original=Administration(source,key)
   val actor=original.createGroup("Synthetic backup group","Owner")
   original.addStudent("طالب نسخ تجريبي","00050")
   val data=DatabaseBackup.snapshot(testContext,source){original.authorizeOwner(actor.id)}
   val compact=OwnershipSnapshotSanitizer.compact(testContext,data,actor.groupId,key.publicKey)
   try{
    assertTrue(SqliteSnapshotHeader.isComplete(compact))
    assertThrows(IllegalArgumentException::class.java){
     OwnershipSnapshotSanitizer.compact(testContext,data,"wrong-synthetic-group",key.publicKey)
    }
   }finally{compact.fill(0)}
   val encrypted=DatabaseBackup.encrypt(data,pass,key)
   assertThrows(IllegalArgumentException::class.java){DatabaseBackup.decrypt(encrypted.inputStream(),pass,foreignKey)}
   assertThrows(IllegalArgumentException::class.java){DatabaseBackup.decrypt(encrypted.inputStream(),"wrong passphrase value".toCharArray(),key)}
   val corrupted=encrypted.copyOf()
   corrupted[corrupted.lastIndex]=(corrupted.last().toInt() xor 1).toByte()
   assertThrows(IllegalArgumentException::class.java){DatabaseBackup.decrypt(corrupted.inputStream(),pass,key)}
   val verified=DatabaseBackup.decrypt(encrypted.inputStream(),pass,key)
   assertArrayEquals(data,verified)
   val prefs=testContext.getSharedPreferences("hader-database",0)
   val before=prefs.getString("active",null)
   assertThrows(IllegalArgumentException::class.java){
    DatabaseBackup.stage(testContext,verified.copyOf(verified.size-1),key,actor.id)
   }
   assertEquals(before,prefs.getString("active",null))
   assertEquals("00050",original.students().single().universityId)
   val databasesBefore=context.databaseList().toSet()
   assertThrows(IllegalArgumentException::class.java){
    DatabaseBackup.stage(testContext,verified,key,"synthetic-other-owner")
   }
   assertEquals(before,prefs.getString("active",null))
   assertEquals(databasesBefore,context.databaseList().toSet())
   restored=DatabaseBackup.stage(testContext,verified,key,actor.id)
   assertEquals("00050",Administration(restored,key).students().single().universityId)
   val reopened=HaderDatabase.open(testContext)
   try{
    assertEquals("00050",Administration(reopened,key).students().single().universityId)
   }finally{reopened.close()}
   val missing="hader-restored-"+java.util.UUID.randomUUID()+".db"
   val live=prefs.getString("active",null)
   assertTrue(prefs.edit().putString("active",missing).commit())
   try{
    assertThrows(IllegalStateException::class.java){HaderDatabase.open(testContext)}
    assertFalse(testContext.getDatabasePath(missing).exists())
   }finally{assertTrue(prefs.edit().putString("active",live).commit())}
   assertEquals("00050",original.students().single().universityId)
   // Isolate a settled handover checkpoint; a separate test covers incoming handover verification.
   val digest=OwnershipSnapshotSanitizer.namedRecoveryDigest(testContext,requireNotNull(live),actor.groupId,key.publicKey)
   val keyDigest=OwnershipSnapshotReceipt.digest(java.util.Base64.getDecoder().decode(key.publicKey))
   val pending=OwnershipRecipientJournal.Pending(actor.groupId,"previous-synthetic",actor.id,"synthetic-transfer",
    "hader.db","1".repeat(64),live,digest,"2".repeat(64),"3".repeat(64),keyDigest)
   val verify:(String,String)->Boolean={message,signature->DeviceIdentity.verify(key.publicKey,message,signature)}
   val sync:(java.io.File)->Unit={folder->
    val fd=android.system.Os.open(folder.path,android.system.OsConstants.O_RDONLY,0)
    try{android.system.Os.fsync(fd)}finally{android.system.Os.close(fd)}
   }
   OwnershipRecipientJournal.persist(root,pending,key::sign,verify,sync)
   OwnershipRecipientJournal.settle(root,pending,live,digest,digest,key::sign,verify,sync)
   val current=Administration(restored,key)
   assertThrows(IllegalArgumentException::class.java){
    DatabaseBackup.stage(testContext,verified,key,null){current.authorizeOwner(actor.id)}
   }
   val hold=OwnershipRecipientHold(actor.groupId,actor.id,"synthetic-pending-hold",1,live,digest,
    "a".repeat(64),keyDigest,"b".repeat(64),"c".repeat(64),"d".repeat(64))
   val knownDatabases=context.databaseList().toSet()
   val restoreHead=OwnershipRecipientJournal.readRestoreHead(root,pending,verify,sync)
   var authorizations=0
   val blocked=assertThrows(IllegalArgumentException::class.java){
    DatabaseBackup.stage(testContext,verified,key,actor.id){
     current.authorizeOwner(actor.id)
     if(++authorizations==2)OwnershipFreezeStore.persistRecipientHold(root,hold,key::sign,verify,sync)
    }
   }
   assertEquals("لا يمكن استعادة نسخة احتياطية أثناء انتظار إتمام أو إلغاء نقل المسؤولية",blocked.message)
   assertEquals(2,authorizations)
   assertEquals(hold,OwnershipFreezeStore.readRecipientHold(root,verify,sync))
   assertThrows(IllegalArgumentException::class.java){
    DatabaseBackup.stage(testContext,verified,key,actor.id){error("Held restore reached authorization")}
   }
   assertEquals(restoreHead,OwnershipRecipientJournal.readRestoreHead(root,pending,verify,sync))
   assertEquals(knownDatabases,context.databaseList().toSet())
   assertEquals(live,prefs.getString("active",null))
   assertEquals("00050",current.students().single().universityId)
   // Remove only the synthetic fixture in this test's isolated storage, not an app hold.
   assertTrue(java.io.File(root,"ownership-recipient-hold").delete())
   val successor=DatabaseBackup.stage(testContext,verified,key,actor.id){current.authorizeOwner(actor.id)}
   secondRestoreName=successor.openHelper.databaseName
   try{
    assertNotEquals(live,secondRestoreName)
    assertEquals(live,prefs.getString("active",null))
    assertEquals("00050",Administration(successor,key).students().single().universityId)
    assertThrows(IllegalStateException::class.java){current.students()}
   }finally{successor.close()}
   val restarted=HaderDatabase.open(testContext)
   try{
    assertEquals(secondRestoreName,restarted.openHelper.databaseName)
    assertEquals("00050",Administration(restarted,key).students().single().universityId)
   }finally{restarted.close()}
  }finally{
   restored?.let{val name=it.openHelper.databaseName;it.close();if(name!=null)context.deleteDatabase(name)}
   secondRestoreName?.let{context.deleteDatabase(it)}
   source.close()
   context.deleteDatabase(testName)
   context.deleteSharedPreferences(prefName)
   root.deleteRecursively()
   pass.fill('\u0000')
  }
 }
 @Test fun frozenOwnerCannotUseCurrentOrOlderDatabaseSnapshot(){
  val suffix=java.util.UUID.randomUUID().toString()
  val name="qa-freeze-$suffix.db"
  val root=java.io.File(context.noBackupFilesDir,"qa-freeze-$suffix")
  val prefName="qa-freeze-selector-$suffix"
  val prefs=context.getSharedPreferences(prefName,android.content.Context.MODE_PRIVATE)
  assertTrue(root.mkdir())
  val testContext=object:android.content.ContextWrapper(context){
   override fun getNoBackupFilesDir()=root
   override fun getSharedPreferences(name:String,mode:Int)=
    if(name=="hader-database")prefs else super.getSharedPreferences(name,mode)
  }
  val source=HaderDatabase.openNamed(testContext,name)
  var historical:HaderDatabase?=null
  try{
   val owner=Administration(source,key)
   val actor=owner.createGroup("Synthetic frozen group","Synthetic owner")
   owner.addStudent("طالب تجريبي قديم","00042")
   val bytes=DatabaseBackup.snapshot(testContext,source){owner.authorizeOwner(actor.id)}
   try{
    val prior=DatabaseBackup.stage(testContext,bytes,key,actor.id)
    val older=try{
     DatabaseBackup.stage(testContext,bytes,key,actor.id).also{
      assertThrows(IllegalStateException::class.java){Administration(prior,key).actor()}
      assertThrows(IllegalStateException::class.java){Administration(prior,key).addStudent("طالب مرفوض","00040")}
     }
    }finally{
     val previous=prior.openHelper.databaseName
     prior.close()
     if(previous!=null)context.deleteDatabase(previous)
    }
    historical=older
    assertEquals(actor.id,Administration(older,key).actor()?.id)
    val active=prefs.getString("active",null)
    val claim=OwnershipActivation.Claim(actor.groupId,actor.id,"synthetic-deputy","synthetic-transfer",1,
     "1".repeat(64),"2".repeat(64),"3".repeat(64),"4".repeat(64),"5".repeat(64))
    val verify:(String,String)->Boolean={m,sig->DeviceIdentity.verify(key.publicKey,m,sig)}
    OwnershipFreezeStore.prepareActivation(root,claim,key::sign,verify){}
    val scope=OwnershipFreezeStore.preparedScope(root,claim,verify){}
    OwnershipFreezeStore.persist(root,scope,key::sign,verify){}
    assertThrows(IllegalArgumentException::class.java){owner.actor()}
    assertThrows(IllegalArgumentException::class.java){owner.addStudent("طالب مرفوض","00043")}
    assertThrows(IllegalArgumentException::class.java){Administration(older,key).actor()}
    assertThrows(IllegalArgumentException::class.java){DatabaseBackup.stage(testContext,bytes,key,actor.id)}
    assertEquals(active,prefs.getString("active",null))
    assertEquals(1,source.dao().studentCount(actor.groupId))
   }finally{bytes.fill(0)}
  }finally{
   historical?.let{val old=it.openHelper.databaseName;it.close();if(old!=null)context.deleteDatabase(old)}
   source.close()
   context.deleteDatabase(name)
   context.deleteSharedPreferences(prefName)
   root.deleteRecursively()
  }
 }

 @Test fun committedOwnershipMovesToRecipientOnStartupAndRetainsRecords(){
  val unique=java.util.UUID.randomUUID().toString()
  val outgoingName="qa-handover-owner-$unique.db"
  val priorName="hader-restored-"+java.util.UUID.randomUUID()+".db"
  val ownerRoot=java.io.File(context.noBackupFilesDir,"qa-out-$unique").apply{check(mkdir())}
  val recipientRoot=java.io.File(context.noBackupFilesDir,"qa-in-$unique").apply{check(mkdir())}
  val prefsName="qa-handover-success-$unique"
  val prefs=context.getSharedPreferences(prefsName,android.content.Context.MODE_PRIVATE)
  val outgoingContext=object:android.content.ContextWrapper(context){
   override fun getNoBackupFilesDir()=ownerRoot
  }
  val incomingContext=object:android.content.ContextWrapper(context){
   override fun getNoBackupFilesDir()=recipientRoot
   override fun getSharedPreferences(name:String,mode:Int)=if(name=="hader-database")prefs else super.getSharedPreferences(name,mode)
  }
  val alias="hader.qa."+unique
  testAliases.add(alias)
  val recipient=DeviceIdentity(alias)
  val source=HaderDatabase.openNamed(outgoingContext,outgoingName)
  val before=HaderDatabase.openNamed(incomingContext,priorName)
  var publishedName:String?=null
  val sync:(java.io.File)->Unit={folder->
   val fd=android.system.Os.open(folder.path,android.system.OsConstants.O_RDONLY,0)
   try{android.system.Os.fsync(fd)}finally{android.system.Os.close(fd)}
  }
  try{
   val owner=Administration(source,key)
   val actor=owner.createGroup("Synthetic source group","Synthetic owner")
   val transferredStudent=owner.addStudent("طالب اختبار النقل","01488")
   val (testPeer,_)=other()
   val testPeerDao=extraDbs.last().dao()
   val peerChallenge=owner.issueDeviceLink(transferredStudent.userId,false)
   val peerGrant=owner.approveDeviceLink(transferredStudent.userId,testPeer.proof(peerChallenge),false)
   val peerUser=testPeer.acceptGrant(peerGrant,peerChallenge.split("|")[2],owner.ownerFingerprint(),peerChallenge)
   val deputy=owner.createDeputy("Synthetic successor",setOf("STUDENTS"))
   val receiver=Administration(before,recipient)
   val request=receiver.proof(owner.challengeText(deputy.id)).split("|")
   receiver.acceptGrant(owner.approveDevice(request[0],request[1],request[2],request[3],false),
    request[0],owner.ownerFingerprint())
   // Cancel an already-staged signed attempt. Only a valid new receipt may reclaim its slot.
   val cancelledOffer=owner.pendingTransfer(deputy.id)
   val cancelledAcceptance=receiver.signTransferAcceptance(cancelledOffer.signedOffer,prepareRecipient=true)
   owner.verifyTransferAcceptance(cancelledAcceptance)
   val cancelledEnvelope=owner.prepareOwnershipSnapshot(outgoingContext,cancelledAcceptance,actor.id)
   val cancelledReceipt=receiver.stageOwnershipSnapshot(incomingContext,cancelledEnvelope,cancelledAcceptance,guardedReceipt=true)
   owner.stageOwnershipActivation(outgoingContext,cancelledAcceptance,cancelledReceipt,actor.id)
   val activationFile=ownerRoot.walkTopDown().single{it.name.endsWith(".activation")}
   val cancelledWire=activationFile.readText()
   assertThrows(IllegalArgumentException::class.java){
    owner.exportOwnershipCancellation(outgoingContext,cancelledAcceptance,cancelledReceipt,actor.id)
   }
   owner.cancelOwnershipTransfer(cancelledOffer.id)
   val cancellation=owner.exportOwnershipCancellation(outgoingContext,cancelledAcceptance,cancelledReceipt,actor.id)
   val cancelledClaim=OwnershipCancellation.parse(cancellation){msg,sig->DeviceIdentity.verify(key.publicKey,msg,sig)}
   assertEquals(cancelledOffer.id,cancelledClaim.transferId)
   assertEquals(cancellation,owner.exportOwnershipCancellation(outgoingContext,cancelledAcceptance,cancelledReceipt,actor.id))
   val afterOfferExpiry=java.time.Clock.fixed(java.time.Instant.ofEpochMilli(
    cancelledOffer.signedOffer.split("|")[5].toLong()+86_400_001L),java.time.ZoneOffset.UTC)
   val lateReceiver=Administration(before,recipient,afterOfferExpiry)
   assertEquals(cancelledOffer.id,lateReceiver.inspectOwnershipCancellation(
    incomingContext,cancelledAcceptance,cancelledReceipt,cancellation,deputy.id))
   assertThrows(IllegalArgumentException::class.java){
    receiver.inspectOwnershipCancellation(incomingContext,cancelledAcceptance,cancelledReceipt,cancellation,actor.id)
   }
   val wrongSignature=recipient.sign(cancelledClaim.canonical())
   assertThrows(IllegalArgumentException::class.java){
    receiver.inspectOwnershipCancellation(incomingContext,cancelledAcceptance,cancelledReceipt,
     "${cancelledClaim.canonical()}|$wrongSignature",deputy.id)
   }
   assertFalse(OwnershipRecipientJournal.hasState(recipientRoot))
   assertEquals(Rules.DEPUTY,receiver.actor()?.role)
   assertEquals(cancelledOffer.id,lateReceiver.recordOwnershipCancellation(
    incomingContext,cancelledAcceptance,cancelledReceipt,cancellation,deputy.id))
   assertNull(OwnershipFreezeStore.readRecipientHold(recipientRoot,{msg,sig->DeviceIdentity.verify(recipient.publicKey,msg,sig)},sync))
   assertTrue(java.io.File(recipientRoot,"ownership-prepared").listFiles()!!.isEmpty())
   assertTrue(java.io.File(recipientRoot,"ownership-recipient-readiness").listFiles()!!.isEmpty())
   assertEquals(1,java.io.File(recipientRoot,"ownership-recipient-cancellations").listFiles()!!.size)
   val reopenedRecipient=Administration(before,recipient,afterOfferExpiry)
   assertEquals(cancelledOffer.id,reopenedRecipient.recordOwnershipCancellation(
    incomingContext,cancelledAcceptance,cancelledReceipt,cancellation,deputy.id))
   assertThrows(IllegalArgumentException::class.java){
    receiver.stageOwnershipSnapshot(incomingContext,cancelledEnvelope,cancelledAcceptance,deputy.id)
   }
   val blocked=assertThrows(IllegalArgumentException::class.java){
    receiver.inspectOwnershipActivation(incomingContext,cancelledAcceptance,cancelledWire)
   }
   assertTrue(blocked.message.orEmpty().contains("أُلغي"))
   assertFalse(OwnershipRecipientJournal.hasState(recipientRoot))
   assertEquals(Rules.DEPUTY,receiver.actor()?.role)
   source.dao().updateTransfer(cancelledOffer.copy(status="ACCEPTED_PENDING_HANDOVER"))
   assertThrows(IllegalArgumentException::class.java){
    owner.finalizeOwnershipSender(outgoingContext,cancelledAcceptance,cancelledReceipt,actor.id)
   }
   source.dao().updateTransfer(cancelledOffer.copy(status="CANCELLED"))
   assertThrows(IllegalArgumentException::class.java){
    owner.finalizeOwnershipSender(outgoingContext,cancelledAcceptance,cancelledReceipt,actor.id)
   }
   assertEquals(cancelledWire,activationFile.readText())
   val offer=owner.pendingTransfer(deputy.id)
   val acceptance=receiver.signTransferAcceptance(offer.signedOffer,prepareRecipient=true)
   owner.verifyTransferAcceptance(acceptance)
   val file=java.io.ByteArrayOutputStream()
   assertThrows(IllegalArgumentException::class.java){
    owner.exportOwnershipSnapshot(outgoingContext,cancelledAcceptance,actor.id){file.write(it)}
   }
   assertThrows(IllegalArgumentException::class.java){
    owner.exportOwnershipSnapshot(outgoingContext,acceptance,deputy.id){file.write(it)}
   }
   assertEquals(0,file.size())
   owner.exportOwnershipSnapshot(outgoingContext,acceptance,actor.id){file.write(it)}
   assertNull(OwnershipSnapshotStaging.readOutgoing(ownerRoot,actor.groupId,actor.id,cancelledOffer.id,sync))
   assertEquals(cancellation,owner.exportOwnershipCancellation(outgoingContext,cancelledAcceptance,cancelledReceipt,actor.id))
   assertThrows(IllegalArgumentException::class.java){
    owner.exportOwnershipCancellation(outgoingContext,cancelledAcceptance,cancelledReceipt.replaceAfterLast('|',"bad"),actor.id)
   }
   val envelope=OwnershipSnapshotWire.read(file.toByteArray().inputStream())
   assertThrows(IllegalArgumentException::class.java){
    receiver.stageOwnershipSnapshot(incomingContext,envelope,acceptance,actor.id)
   }
   assertThrows(IllegalArgumentException::class.java){
    receiver.stageOwnershipSnapshot(outgoingContext,envelope,acceptance,deputy.id)
   }
   val beforeReceiptPeer=before.dao().user(peerUser.id)!!
   before.dao().updateUser(beforeReceiptPeer.copy(name="اسم محلي قبل الإقرار"))
   val refusedReceipt=assertThrows(IllegalArgumentException::class.java){
    receiver.stageOwnershipSnapshot(incomingContext,envelope,acceptance,deputy.id)
   }
   assertTrue(refusedReceipt.message.orEmpty().contains("Users"))
   assertNull(OwnershipSnapshotStaging.readIncoming(recipientRoot,actor.groupId,deputy.id,offer.id,
    OwnershipSnapshotReceipt.digest(envelope),sync))
   assertEquals(Rules.DEPUTY,receiver.actor()?.role)
   assertFalse(owner.isCommittedOwnershipSender())
   before.dao().updateUser(beforeReceiptPeer)
   val receipt=receiver.stageOwnershipSnapshot(incomingContext,envelope,acceptance,deputy.id,guardedReceipt=true)
   assertThrows(IllegalArgumentException::class.java){
    receiver.inspectOwnershipCancellation(incomingContext,acceptance,receipt,cancellation,deputy.id)
   }
   assertThrows(IllegalArgumentException::class.java){
    owner.stageOwnershipActivation(outgoingContext,acceptance,cancelledReceipt,actor.id)
   }
   assertEquals(cancelledWire,activationFile.readText())
   owner.stageOwnershipActivation(outgoingContext,acceptance,receipt,actor.id)
   assertNotEquals(cancelledWire,activationFile.readText())
   assertEquals("CANCELLED",source.dao().transfer(cancelledOffer.id)?.status)
   OwnershipFreezeStore.requireNotFrozen(ownerRoot,actor.groupId)
   val issuedAt=offer.signedOffer.split("|")[5].toLong()
   assertTrue(prefs.edit().putString("active",priorName).commit())
   assertEquals(Rules.DEPUTY,receiver.actor()?.role)
   assertNull(before.dao().binding(actor.id))
   assertEquals(Rules.OWNER,owner.actor()?.role)
   assertThrows(IllegalArgumentException::class.java){
    owner.finalizeOwnershipSender(outgoingContext,acceptance,receipt,deputy.id)
   }
   assertThrows(IllegalArgumentException::class.java){
    owner.finalizeOwnershipSender(incomingContext,acceptance,receipt,actor.id)
   }
   val parsed=requireNotNull(OwnershipSnapshotReceipt.parse(receipt))
   val different=OwnershipSnapshotReceipt.message(parsed.transferId,parsed.revision,parsed.acceptanceDigest,"0".repeat(64))
   val wrongReceipt=different+"|"+recipient.sign(different)
   assertThrows(IllegalArgumentException::class.java){
    owner.finalizeOwnershipSender(outgoingContext,acceptance,wrongReceipt,actor.id)
   }
   assertEquals(Rules.OWNER,owner.actor()?.role)
   assertFalse(owner.isCommittedOwnershipSender())
   assertFalse(owner.hasPeerOwnershipNotice(outgoingContext))
   assertThrows(IllegalArgumentException::class.java){
    owner.reexportCommittedOwnershipFile(outgoingContext,acceptance,receipt,actor.id)
   }
   assertFalse(owner.isCommittedOwnershipSender())
   val legacyOnly=parsed.message+"|"+parsed.signature
   assertThrows(IllegalArgumentException::class.java){
    owner.finalizeOwnershipSender(outgoingContext,acceptance,legacyOnly,actor.id)
   }
   assertFalse(owner.isCommittedOwnershipSender())
   val wrongGuard=parsed.message+"|"+parsed.signature+"|HADER-OWNERSHIP-GUARDED-RECEIPT-v1|"+key.sign(parsed.message)
   assertThrows(IllegalArgumentException::class.java){
    owner.finalizeOwnershipSender(outgoingContext,acceptance,wrongGuard,actor.id)
   }
   assertFalse(owner.isCommittedOwnershipSender())
   val finalization=owner.finalizeOwnershipSenderFile(outgoingContext,acceptance,receipt,actor.id)
   val committed=OwnershipFinalizationFile.read(finalization.inputStream())
   val wire=committed.activationWire
   val late=java.time.Clock.fixed(java.time.Instant.ofEpochMilli(issuedAt+86_400_001L),java.time.ZoneOffset.UTC)
   val reopenedSenderDb=HaderDatabase.openNamed(outgoingContext,outgoingName)
   try{
    assertTrue(Administration(reopenedSenderDb,key,late).isCommittedOwnershipSender())
    assertThrows(IllegalArgumentException::class.java){
     Administration(reopenedSenderDb,key,late).exportOwnershipCancellation(
      outgoingContext,cancelledAcceptance,cancelledReceipt,actor.id)
    }
    val restartedSender=Administration(reopenedSenderDb,key,late)
    assertEquals(actor.id,restartedSender.committedOwnershipSenderId())
    assertArrayEquals(finalization,restartedSender.reexportCommittedOwnershipFile(outgoingContext,acceptance,receipt,actor.id))
    assertThrows(IllegalArgumentException::class.java){
     restartedSender.reexportCommittedOwnershipFile(outgoingContext,acceptance,receipt,deputy.id)
    }
    assertThrows(IllegalArgumentException::class.java){
     restartedSender.reexportCommittedOwnershipFile(outgoingContext,acceptance,wrongReceipt,actor.id)
    }
    assertThrows(IllegalArgumentException::class.java){restartedSender.actor()}
    assertThrows(IllegalArgumentException::class.java){
     restartedSender.finalizeOwnershipSender(outgoingContext,acceptance,wrongReceipt,actor.id)
    }
    assertEquals(committed,restartedSender.finalizeOwnershipSender(outgoingContext,acceptance,receipt,actor.id))
    val reSigned=parsed.message+"|"+recipient.sign(parsed.message)
    assertEquals(committed,restartedSender.finalizeOwnershipSender(outgoingContext,acceptance,reSigned,actor.id))
   }finally{reopenedSenderDb.close()}
   assertThrows(IllegalArgumentException::class.java){owner.students()}
   assertThrows(IllegalArgumentException::class.java){
    receiver.stageCommittedOwnershipRecipient(incomingContext,acceptance,wire,committed.commitWire+"x")
   }
   assertThrows(IllegalArgumentException::class.java){
    receiver.stageCommittedOwnershipFile(incomingContext,acceptance,finalization.inputStream(),actor.id)
   }
   val changed=OwnershipFinalizationFile.encode(committed.copy(commitWire=committed.commitWire+"x"))
   assertThrows(IllegalArgumentException::class.java){
    receiver.stageCommittedOwnershipFile(incomingContext,acceptance,changed.inputStream(),deputy.id)
   }
   val projectedPeer=before.dao().user(peerUser.id)!!
   assertNull(projectedPeer.publicKey)
   assertNull(before.dao().binding(peerUser.id))
   assertNotNull(source.dao().user(peerUser.id)?.publicKey)
   before.dao().updateUser(projectedPeer.copy(publicKey=key.publicKey))
   val conflictingKey=assertThrows(IllegalArgumentException::class.java){
    receiver.stageCommittedOwnershipFile(incomingContext,acceptance,finalization.inputStream(),deputy.id)
   }
   assertTrue(conflictingKey.message.orEmpty().contains("Users"))
   before.dao().updateUser(projectedPeer.copy(name="طالب باسم مختلف"))
   val conflictingName=assertThrows(IllegalArgumentException::class.java){
    receiver.stageCommittedOwnershipFile(incomingContext,acceptance,finalization.inputStream(),deputy.id)
   }
   assertTrue(conflictingName.message.orEmpty().contains("Users"))
   before.dao().updateUser(projectedPeer)
   val pinnedReadiness=java.io.File(recipientRoot,"ownership-recipient-readiness")
   assertEquals(1,pinnedReadiness.listFiles()!!.size)
   pinnedReadiness.listFiles()!!.forEach{it.appendText("x")}
   assertThrows(IllegalArgumentException::class.java){
    receiver.stageCommittedOwnershipFile(incomingContext,acceptance,finalization.inputStream(),deputy.id)
   }
   assertFalse(OwnershipRecipientJournal.hasState(recipientRoot))
   assertEquals(Rules.DEPUTY,receiver.actor()?.role)
   pinnedReadiness.listFiles()!!.forEach{it.writeText(it.readText().dropLast(1))}
   assertEquals(offer.id,receiver.stageCommittedOwnershipFile(incomingContext,acceptance,finalization.inputStream(),deputy.id))
   val verifyNew:(String,String)->Boolean={msg,sig->DeviceIdentity.verify(recipient.publicKey,msg,sig)}
   val pending=OwnershipRecipientJournal.read(recipientRoot,verifyNew,sync)
   publishedName=pending.candidateName
   assertEquals(priorName,HaderDatabase.selectedName(incomingContext))
   assertThrows(IllegalArgumentException::class.java){receiver.exportPeerOwnershipTrust(incomingContext,deputy.id)}
   val accepted=requireNotNull(OwnershipAcceptance.parse(acceptance))
   val claim=OwnershipActivation.parse(wire){message,signature->DeviceIdentity.verify(key.publicKey,message,signature)}
   val hold=OwnershipRecipientHold(actor.groupId,deputy.id,offer.id,claim.revision,priorName,pending.priorState,
    OwnershipSnapshotReceipt.digest(java.util.Base64.getDecoder().decode(key.publicKey)),
    pending.recipientKeyDigest,accepted.offerDigest,claim.acceptanceDigest,claim.receiptDigest)
   assertEquals(hold,OwnershipFreezeStore.readRecipientHold(recipientRoot,verifyNew,sync))
   assertTrue(java.io.File(recipientRoot,"ownership-recipient-hold").delete())
   val mismatch=hold.copy(receiptDigest="0".repeat(64))
   OwnershipFreezeStore.persistRecipientHold(recipientRoot,mismatch,recipient::sign,verifyNew,sync)
   assertThrows(IllegalArgumentException::class.java){HaderDatabase.openWithOwnershipIdentity(incomingContext){recipient}}
   assertEquals(priorName,HaderDatabase.selectedName(incomingContext))
   assertEquals(mismatch,OwnershipFreezeStore.readRecipientHold(recipientRoot,verifyNew,sync))
   assertTrue(java.io.File(recipientRoot,"ownership-recipient-hold").delete())
   before.close()
   repeat(3){pass->
    // First pass settles with a hold. Second reproduces a crash after settlement but before release.
    if(pass<2)OwnershipFreezeStore.persistRecipientHold(recipientRoot,hold,recipient::sign,verifyNew,sync)
    val reopened=HaderDatabase.openWithOwnershipIdentity(incomingContext){recipient}
    try{
     assertNull(OwnershipFreezeStore.readRecipientHold(recipientRoot,verifyNew,sync))
     assertEquals(pending.candidateName,reopened.openHelper.databaseName)
     val adopted=Administration(reopened,recipient)
     assertEquals(deputy.id,adopted.actor()?.id)
     assertEquals(Rules.OWNER,adopted.actor()?.role)
     assertTrue(adopted.hasPeerOwnershipNotice(incomingContext))
     assertTrue(adopted.students().any{it.universityId=="01488"})
     assertEquals("COMPLETED",reopened.dao().transfer(offer.id)?.status)
     assertThrows(IllegalArgumentException::class.java){adopted.exportPeerOwnershipTrust(incomingContext,actor.id)}
     val localOffer=reopened.dao().transfer(offer.id)!!
     reopened.dao().updateTransfer(localOffer.copy(signedOffer=localOffer.signedOffer+"x"))
     assertThrows(IllegalArgumentException::class.java){adopted.exportPeerOwnershipTrust(incomingContext,deputy.id)}
     reopened.dao().updateTransfer(localOffer)
     if(pass==1)adopted.addStudent("طالب بعد النقل","01489")
     if(pass==2)assertTrue(adopted.students().any{it.universityId=="01489"})
     val trust=adopted.exportPeerOwnershipTrust(incomingContext,deputy.id)
     val verifiedTrust=OwnershipPeerTrust.verify(OwnershipPeerTrust.read(trust.inputStream()),actor.groupId,
      key.publicKey,System.currentTimeMillis())
     assertEquals(offer.id,verifiedTrust.transferId)
     if(pass==0)assertEquals(offer.id,testPeer.applyPeerOwnershipTrust(trust.inputStream(),peerUser.id))
     else assertThrows(IllegalArgumentException::class.java){testPeer.applyPeerOwnershipTrust(trust.inputStream(),peerUser.id)}
     assertEquals(recipient.publicKey,testPeerDao.group(actor.groupId)?.ownerKey)
     assertEquals(peerUser,testPeer.actor())
     assertFalse(reopened.dao().user(actor.id)!!.active)
     assertFalse(reopened.dao().binding(actor.id)!!.active)
     assertTrue(reopened.openHelper.writableDatabase.query(
      "SELECT 1 FROM sqlite_master WHERE type='trigger' AND name='hader_student_scope_immutable'").use{it.moveToFirst()})
    }finally{reopened.close()}
   }
   assertThrows(IllegalArgumentException::class.java){owner.students()}
   assertTrue(prefs.edit().putString("active",priorName).commit())
   assertThrows(IllegalStateException::class.java){HaderDatabase.openWithOwnershipIdentity(incomingContext){recipient}.close()}
  }finally{
   before.close();source.close()
   publishedName?.let{context.deleteDatabase(it)}
   context.deleteDatabase(priorName)
   context.deleteDatabase(outgoingName)
   context.deleteSharedPreferences(prefsName)
   ownerRoot.deleteRecursively()
   recipientRoot.deleteRecursively()
  }
 }

 @Test fun preparesEncryptedSnapshotOnlyForAcceptedActiveRecipient(){
  val name="qa-ownership-prepare-"+java.util.UUID.randomUUID()+".db"
  val storage=java.io.File(context.noBackupFilesDir,name)
  assertTrue(storage.mkdir())
  val selectorPrefs="qa-ownership-selection-"+java.util.UUID.randomUUID()
  val stagingContext=object:android.content.ContextWrapper(context){
   override fun getSharedPreferences(name:String,mode:Int)=super.getSharedPreferences(if(name=="hader-database")selectorPrefs else name,mode)
   override fun getNoBackupFilesDir()=storage
  }
  val source=HaderDatabase.openNamed(stagingContext,name)
  val recipientName="hader-restored-"+java.util.UUID.randomUUID()+".db"
  val recipientDb=HaderDatabase.openNamed(stagingContext,recipientName)
  val alias="hader.qa."+java.util.UUID.randomUUID()
  testAliases.add(alias)
  var namedCandidate:String?=null
  try{
   val owner=Administration(source,key)
   val actor=owner.createGroup("Synthetic group","Synthetic owner")
   owner.addStudent("طالب نقل تجريبي","00072")
   val deputy=owner.createDeputy("Synthetic deputy",setOf("STUDENTS"))
   val recipient=DeviceIdentity(alias)
   val remote=Administration(recipientDb,recipient)
   val request=remote.proof(owner.challengeText(deputy.id)).split("|")
   remote.acceptGrant(owner.approveDevice(request[0],request[1],request[2],request[3],false),request[0],owner.ownerFingerprint())
   val offer=owner.pendingTransfer(deputy.id)
   val receipt=remote.signTransferAcceptance(offer.signedOffer,prepareRecipient=true)
   assertThrows(IllegalArgumentException::class.java){owner.prepareOwnershipSnapshot(stagingContext,receipt,actor.id)}
   owner.verifyTransferAcceptance(receipt)
   assertThrows(IllegalArgumentException::class.java){owner.prepareOwnershipSnapshot(stagingContext,receipt,"wrong-owner")}
   val envelope=owner.prepareOwnershipSnapshot(stagingContext,receipt,actor.id)
   val digest=remote.inspectOwnershipSnapshot(context,envelope,receipt)
   assertTrue(digest.matches(Regex("[0-9a-f]{64}")))
   assertThrows(IllegalArgumentException::class.java){owner.inspectOwnershipSnapshot(context,envelope,receipt)}
   val damaged=envelope.copyOf().also{it[it.lastIndex]=(it.last().toInt() xor 1).toByte()}
   assertThrows(IllegalArgumentException::class.java){remote.inspectOwnershipSnapshot(context,damaged,receipt)}
   val signed=remote.stageOwnershipSnapshot(stagingContext,envelope,receipt)
   val saved=requireNotNull(OwnershipSnapshotReceipt.parse(signed))
   assertEquals(offer.id,saved.transferId)
   assertEquals(digest,saved.snapshotDigest)
   assertTrue(DeviceIdentity.verify(recipient.publicKey,saved.message,saved.signature))
   val retriedReceipt=remote.stageOwnershipSnapshot(stagingContext,envelope,receipt)
   val retry=requireNotNull(OwnershipSnapshotReceipt.parse(retriedReceipt))
   assertEquals(saved.message,retry.message)
   assertThrows(IllegalArgumentException::class.java){remote.stageOwnershipSnapshot(stagingContext,damaged,receipt)}
   assertArrayEquals(envelope,owner.prepareOwnershipSnapshot(stagingContext,receipt,actor.id))
   assertEquals(digest,owner.verifyOwnershipSnapshotReceipt(stagingContext,receipt,signed,actor.id))
   val altered=signed.replace(digest,OwnershipSnapshotReceipt.digest(damaged))
   assertThrows(IllegalArgumentException::class.java){owner.verifyOwnershipSnapshotReceipt(stagingContext,receipt,altered,actor.id)}
   assertThrows(IllegalArgumentException::class.java){owner.stageOwnershipActivation(stagingContext,receipt,altered,actor.id)}
   assertThrows(IllegalArgumentException::class.java){owner.stageOwnershipActivation(stagingContext,receipt,signed,"wrong-owner")}
   assertThrows(IllegalArgumentException::class.java){owner.stageOwnershipActivation(context,receipt,signed,actor.id)}
   owner.stageOwnershipActivation(stagingContext,receipt,signed,actor.id)
   val local=storage.walkTopDown().single{it.name.endsWith(".activation")}
   val originalAuthorization=local.readText()
   owner.stageOwnershipActivation(stagingContext,receipt,retriedReceipt,actor.id)
   assertEquals(originalAuthorization,local.readText())
   OwnershipFreezeStore.requireNotFrozen(storage,actor.groupId)
   assertThrows(IllegalArgumentException::class.java){
    OwnershipFreezeStore.resumeActivation(storage,actor.groupId,{msg,sig->DeviceIdentity.verify(key.publicKey,msg,sig)}){}
   }
   assertEquals(offer.id,remote.inspectOwnershipActivation(stagingContext,receipt,originalAuthorization))
   val storedSnapshot=storage.walkTopDown().single{it.name.endsWith(".sealed")&&it.parentFile?.name=="ownership-prepared"}
   val beforeDryRun=OwnershipSnapshotReceipt.digest(storedSnapshot.readBytes())
   assertEquals(offer.id,remote.rehearseOwnershipActivation(stagingContext,receipt,originalAuthorization))
   assertEquals(beforeDryRun,OwnershipSnapshotReceipt.digest(storedSnapshot.readBytes()))
   assertEquals(Rules.DEPUTY,remote.actor()!!.role)
   assertEquals(Rules.OWNER,owner.actor()!!.role)
   assertEquals("ACCEPTED_PENDING_HANDOVER",source.dao().transfer(offer.id)!!.status)
   assertThrows(IllegalArgumentException::class.java){remote.inspectOwnershipActivation(context,receipt,originalAuthorization)}
   assertThrows(IllegalArgumentException::class.java){owner.inspectOwnershipActivation(stagingContext,receipt,originalAuthorization)}
   val claim=OwnershipActivation.parse(originalAuthorization){msg,sig->DeviceIdentity.verify(key.publicKey,msg,sig)}
   for(wrong in listOf(claim.copy(ownerId="wrong-owner"),claim.copy(successorId="wrong-deputy"),
    claim.copy(revision=claim.revision+1),claim.copy(receiptDigest="a".repeat(64)),
    claim.copy(stateDigest="b".repeat(64)),claim.copy(envelopeDigest="c".repeat(64)))){
    assertThrows(IllegalArgumentException::class.java){
     remote.inspectOwnershipActivation(stagingContext,receipt,OwnershipActivation.sign(wrong,key::sign))
    }
   }
   assertThrows(IllegalArgumentException::class.java){
    remote.inspectOwnershipActivation(stagingContext,receipt,OwnershipActivation.sign(claim,recipient::sign))
   }
   // Synthetic finalization attestation; production issuance is not enabled by this fixture.
   val issuedAt=offer.signedOffer.split("|")[5].toLong()
   val recovered=Administration(recipientDb,recipient,java.time.Clock.fixed(
    java.time.Instant.ofEpochMilli(issuedAt+2*86_400_000),java.time.ZoneOffset.UTC))
   val committed=OwnershipCommit.sign(originalAuthorization,issuedAt+1000,key::sign)
   assertThrows(IllegalArgumentException::class.java){recovered.inspectOwnershipActivation(stagingContext,receipt,originalAuthorization)}
   assertEquals(offer.id,recovered.inspectCommittedOwnershipActivation(stagingContext,receipt,originalAuthorization,committed))
   val preflight=recovered.rehearseCommittedOwnershipRetention(stagingContext,receipt,originalAuthorization,committed)
   assertEquals(offer.id,preflight.transferId)
   assertTrue(preflight.retainedStateDigest.matches(Regex("[0-9a-f]{64}")))
   assertFalse(preflight.differingTables.contains("AuditLogs"))
   assertEquals(Rules.DEPUTY,recovered.actor()?.role)
   assertTrue(context.getSharedPreferences(selectorPrefs,android.content.Context.MODE_PRIVATE).edit()
    .putString("active",recipientName).commit())
   assertEquals(offer.id,recovered.stageCommittedOwnershipRecipient(stagingContext,receipt,originalAuthorization,committed))
   assertEquals(OwnershipRecipientJournal.SelectorState.STILL_PRIOR,
    recovered.inspectPendingOwnershipRecovery(stagingContext,receipt,originalAuthorization,committed))
   val candidateName=recovered.materializePendingOwnershipDatabase(stagingContext,receipt,originalAuthorization,committed)
   namedCandidate=candidateName
   assertEquals(candidateName,recovered.materializePendingOwnershipDatabase(stagingContext,receipt,originalAuthorization,committed))
   assertTrue(context.getDatabasePath(candidateName).isFile)
   assertEquals(recipientName,HaderDatabase.selectedName(stagingContext))
   assertEquals(Rules.DEPUTY,recovered.actor()?.role)
   recipientDb.dao().audit(AuditLog("synthetic-recipient-only",deputy.id,"LOCAL_SYNTHETIC_REVIEW",deputy.id,"",issuedAt))
   assertThrows(IllegalArgumentException::class.java){
    recovered.inspectPendingOwnershipRecovery(stagingContext,receipt,originalAuthorization,committed)
   }
   assertThrows(IllegalArgumentException::class.java){
    HaderDatabase.openWithOwnershipIdentity(stagingContext){recipient}.close()
   }
   assertEquals(recipientName,HaderDatabase.selectedName(stagingContext))
   val withUnsynced=recovered.rehearseCommittedOwnershipRetention(stagingContext,receipt,originalAuthorization,committed)
   assertTrue("AuditLogs" in withUnsynced.differingTables)
   assertNotEquals(preflight.retainedStateDigest,withUnsynced.retainedStateDigest)
   assertEquals(Rules.DEPUTY,recovered.actor()?.role)
   assertThrows(IllegalArgumentException::class.java){
    recovered.rehearseCommittedOwnershipRetention(stagingContext,receipt,originalAuthorization,
     OwnershipCommit.sign(originalAuthorization,issuedAt+86_400_001,key::sign))
   }
   for(at in listOf(issuedAt-1,issuedAt+86_400_001,issuedAt+3*86_400_000)){
    assertThrows(IllegalArgumentException::class.java){
     recovered.inspectCommittedOwnershipActivation(stagingContext,receipt,originalAuthorization,
      OwnershipCommit.sign(originalAuthorization,at,key::sign))
    }
   }
   val prepared=recipient.openOwnershipSnapshot(envelope,receipt,key.publicKey)
   try{
    assertTrue(SqliteSnapshotHeader.isComplete(prepared))
    val sealedState=OwnershipSnapshotSanitizer.snapshotStateDigest(stagingContext,prepared,actor.groupId,key.publicKey)
    fun liveDigest()=source.runInTransaction(java.util.concurrent.Callable{
     OwnershipSnapshotSanitizer.liveStateDigest(source.openHelper.writableDatabase,actor.groupId,key.publicKey)
    })
    assertEquals(sealedState,liveDigest())
    assertTrue(OwnershipSnapshotSanitizer.retentionDifferences(stagingContext,prepared,prepared,
     actor.groupId,key.publicKey).isEmpty())
    val candidateScope=OwnershipSnapshotSanitizer.Recipient(actor.groupId,key.publicKey,deputy.id,
     recipient.publicKey,claim.revision,offer.id,claim.acceptanceDigest)
    val candidate=OwnershipSnapshotSanitizer.prepareRecipientCandidate(stagingContext,prepared,prepared,candidateScope,claim)
    try{
     assertNotEquals(sealedState,candidate.stateDigest)
     assertEquals(candidate.stateDigest,OwnershipSnapshotSanitizer.snapshotStateDigest(stagingContext,candidate.bytes,
      actor.groupId,recipient.publicKey))
     assertEquals(sealedState,OwnershipSnapshotSanitizer.snapshotStateDigest(stagingContext,prepared,actor.groupId,key.publicKey))
     assertEquals(Rules.DEPUTY,recovered.actor()?.role)
     assertEquals(Rules.OWNER,owner.actor()?.role)
    }finally{candidate.bytes.fill(0)}
    val retainedWithConflict=DatabaseBackup.snapshot(stagingContext,recipientDb){}
    try{
     assertThrows(IllegalArgumentException::class.java){
      OwnershipSnapshotSanitizer.prepareRecipientCandidate(stagingContext,prepared,retainedWithConflict,candidateScope,claim)
     }
    }finally{retainedWithConflict.fill(0)}
    val originalStudent=owner.students().single()
    // Change the data without adding an audit row: count/audit shortcuts would miss this.
    source.dao().updateStudent(originalStudent.copy(name="طالب تغير اسمه بعد التجهيز"))
    assertNotEquals(sealedState,liveDigest())
    val modified=DatabaseBackup.snapshot(stagingContext,source){owner.authorizeOwner(actor.id)}
    try{
     assertTrue("Students" in OwnershipSnapshotSanitizer.retentionDifferences(stagingContext,prepared,modified,
      actor.groupId,key.publicKey))
    }finally{modified.fill(0)}
    assertThrows(IllegalArgumentException::class.java){owner.verifyOwnershipSnapshotReceipt(stagingContext,receipt,signed,actor.id)}
    assertThrows(IllegalArgumentException::class.java){owner.stageOwnershipActivation(stagingContext,receipt,signed,actor.id)}
    assertEquals(originalAuthorization,local.readText())
    source.dao().updateStudent(originalStudent)
    assertEquals(sealedState,liveDigest())
    assertEquals(digest,owner.verifyOwnershipSnapshotReceipt(stagingContext,receipt,signed,actor.id))
   }finally{prepared.fill(0)}
   assertEquals("00072",owner.students().single().universityId)
   assertEquals(Rules.OWNER,owner.actor()!!.role)
   assertEquals(Rules.DEPUTY,remote.actor()!!.role)
   assertEquals("ACCEPTED_PENDING_HANDOVER",source.dao().transfer(offer.id)!!.status)
   owner.cancelOwnershipTransfer(offer.id)
   assertThrows(IllegalArgumentException::class.java){owner.stageOwnershipActivation(stagingContext,receipt,signed,actor.id)}
   assertThrows(IllegalArgumentException::class.java){owner.prepareOwnershipSnapshot(stagingContext,receipt,actor.id)}
   assertThrows(IllegalArgumentException::class.java){owner.verifyOwnershipSnapshotReceipt(stagingContext,receipt,signed,actor.id)}
  }finally{
   namedCandidate?.let{context.deleteDatabase(it)}
   recipientDb.close();source.close();context.deleteDatabase(recipientName);context.deleteDatabase(name);context.deleteSharedPreferences(selectorPrefs);storage.deleteRecursively()
  }
 }
 @Test fun keystoreSignAndReject(){val m=DeviceIdentity.nonce();val s=key.sign(m);assertTrue(DeviceIdentity.verify(key.publicKey,m,s));assertFalse(DeviceIdentity.verify(key.publicKey,m+"x",s));assertEquals(key.publicKey,DeviceIdentity().publicKey)}
 @Test fun students500AndUnique(){svc.importStudents((1..500).map{ImportRow("طالب "+it,it.toString().padStart(5,'0'))});assertEquals(500,svc.students().size);assertEquals(1,svc.students("00001").size);assertThrows(IllegalArgumentException::class.java){svc.addStudent("duplicate","00001")};val s=svc.students("00001").single();svc.updateStudent(s.id,"اسم معدل",s.universityId,false);assertFalse(svc.students("00001").single().active)}
 @Test fun structuredImportPreviewDoesNotWriteAndStaleBatchRollsBack(){
  val input="name,university_id,grade,signature\nطالب نموذج ألف,00007,98,IGNORE\nطالب نموذج باء,00008,90,IGNORE"
  val preview=StudentImport.read(input.byteInputStream(),"csv",emptySet())
  assertEquals(listOf(ImportRow("طالب نموذج ألف","00007"),ImportRow("طالب نموذج باء","00008")),preview.rows)
  assertTrue(preview.issues.isEmpty());assertEquals(0,svc.studentCount())
  svc.addStudent("سجل مستقل","00008")
  val auditBefore=svc.auditLogs().size
  assertThrows(IllegalArgumentException::class.java){svc.importStudents(preview.rows)}
  assertEquals(1,svc.studentCount());assertTrue(svc.students("00007").isEmpty())
  assertEquals(auditBefore,svc.auditLogs().size)
  assertThrows(IllegalArgumentException::class.java){svc.importStudents(listOf(ImportRow("صالح","00009"),ImportRow("","00010")))}
  assertEquals(1,svc.studentCount());assertTrue(svc.students("00009").isEmpty())
  assertEquals(auditBefore,svc.auditLogs().size)
 }
 @Test fun structuredImportPermissionRecheckedAtCommit(){
  val a=svc.actor()!!
  val preview=StudentImport.read("name,university_id\nطالب نموذج,00007".byteInputStream(),"csv",emptySet())
  val auditBefore=svc.auditLogs().size
  db.dao().updateUser(a.copy(role=Rules.STUDENT))
  assertThrows(IllegalArgumentException::class.java){svc.importStudents(preview.rows)}
  db.dao().updateUser(a)
  assertEquals(0,svc.studentCount());assertEquals(auditBefore,svc.auditLogs().size)
  assertEquals(1,svc.importStudents(preview.rows));assertEquals("00007",svc.students().single().universityId)
  val after=svc.auditLogs().size
  assertThrows(IllegalArgumentException::class.java){svc.importStudents(preview.rows)}
  assertEquals(1,svc.studentCount());assertEquals(after,svc.auditLogs().size)
 }
 @Test fun editableReviewScopedAtomicCommit(){
  val p=svc.prepareStudentReview("name,university_id,grade\n,00007,98\nطالب نموذج,00008,90".byteInputStream(),"csv")
  assertEquals(0,svc.studentCount())
  val fixed=p.edit(2,"طالب معدل","00007").selectValid()
  val plan=fixed.plan()
  assertEquals(2,plan.size)
  assertThrows(IllegalArgumentException::class.java){svc.commitStudentReview(p.scope.copy(groupId="wrong"),plan)}
  assertEquals(0,svc.studentCount())
  svc.addStudent("مستقل","٠٠٠٠٨")
  assertThrows(IllegalArgumentException::class.java){svc.commitStudentReview(p.scope,plan)}
  assertEquals(1,svc.studentCount())
  assertTrue(svc.students("00007").isEmpty())
  assertEquals(1,svc.commitStudentReview(p.scope,fixed.toggle(3).plan()))
  assertEquals("طالب معدل",svc.students("00007").single().name)
  assertThrows(IllegalArgumentException::class.java){svc.commitStudentReview(p.scope,listOf(ImportRow("آخر","00007")))}
 }
 @Test fun editableReviewRechecksRole(){
  val p=svc.prepareStudentReview("name,university_id\nطالب نموذج,00007".byteInputStream(),"csv").selectValid()
  val a=svc.actor()!!
  db.dao().updateUser(a.copy(role=Rules.STUDENT))
  assertThrows(IllegalArgumentException::class.java){svc.commitStudentReview(p.scope,p.plan())}
  db.dao().updateUser(a)
  assertEquals(0,svc.studentCount())
 }
 @Test fun mappedCatalogCreatesOnlyAfterConfirmationAndKeepsScheduleDraft(){
  val term=svc.createTerm("Synthetic term")
  val td=svc.prepareCatalogMapping("مدرس,grade\nدكتور اصطناعي,98".byteInputStream(),"csv",DraftKind.TEACHERS)
  val before=svc.auditLogs()
  val t=svc.projectCatalogMapping(td,CatalogColumnMapping(mapOf("teacher" to 0)))
  assertTrue(svc.teachers().isEmpty());assertEquals(before,svc.auditLogs());assertTrue(svc.importHistory().isEmpty())
  assertThrows(IllegalArgumentException::class.java){svc.commitCatalogReview(t)}
  assertEquals(1,svc.commitCatalogReview(t.selectValid()))
  val sd=svc.prepareCatalogMapping("مسؤول,مقرر\nدكتور اصطناعي,مادة اصطناعية".byteInputStream(),"csv",DraftKind.SUBJECTS,term.id)
  val subjects=svc.projectCatalogMapping(sd,CatalogColumnMapping(mapOf("teacher" to 0,"subject" to 1)))
  assertEquals(1,svc.commitCatalogReview(subjects.selectValid()))
  val schedule=svc.newSchedule(term.id,LocalDate.of(2026,12,5),false)
  val csv="مكان,محاضر,مقرر,إلى,يوم,من\n001,دكتور اصطناعي,مادة اصطناعية,٠٩:٠٠,٢٠٢٦-١٢-٠٥,٠٨:٠٠"
  val d=svc.prepareCatalogMapping(csv.byteInputStream(),"csv",DraftKind.TIMETABLE,term.id,schedule.id)
  val p=svc.projectCatalogMapping(d,CatalogColumnMapping(mapOf("room" to 0,"teacher" to 1,"subject" to 2,"end" to 3,"date" to 4,"start" to 5)))
  assertTrue(svc.lectures(schedule.id).isEmpty())
  assertEquals(1,svc.commitCatalogReview(p.selectValid()))
  assertEquals("DRAFT",svc.schedules(term.id).single().status)
  assertEquals("001",svc.lectures(schedule.id).single().room)
  assertEquals(480,svc.lectures(schedule.id).single().startMinute)
  assertEquals(3,svc.importHistory().size)
  assertTrue(svc.importHistory().all{it.profileVersion=="structured-mapped-v1"&&it.savedCount==1})
  assertTrue(svc.importHistory().flatMap{db.dao().importItems(it.id)}.all{it.candidateName==null&&it.candidateNumber==null})
  assertEquals(3,svc.auditLogs().count{it.operation=="IMPORT_BATCH"})
  assertThrows(IllegalArgumentException::class.java){svc.projectCatalogMapping(d,CatalogColumnMapping(mapOf("room" to 0,"teacher" to 1,"subject" to 2,"end" to 3,"date" to 4,"start" to 5)))}
 }
 @Test fun mappedCatalogRechecksPermissionsAndRollsBackOnHistoryFailure(){
  val csv="مدرس\nدكتور أول\nدكتور ثان"
  val cols=CatalogColumnMapping(mapOf("teacher" to 0))
  val d=svc.prepareCatalogMapping(csv.byteInputStream(),"csv",DraftKind.TEACHERS)
  val actor=svc.actor()!!
  db.dao().updateUser(actor.copy(role=Rules.STUDENT))
  assertThrows(IllegalArgumentException::class.java){svc.prepareCatalogMapping(csv.byteInputStream(),"csv",DraftKind.TEACHERS)}
  assertThrows(IllegalArgumentException::class.java){svc.projectCatalogMapping(d,cols)}
  db.dao().updateUser(actor)
  val r=svc.projectCatalogMapping(d,cols).selectValid()
  val before=svc.auditLogs();val users=db.dao().users(actor.groupId)
  val sql=db.openHelper.writableDatabase
  sql.execSQL("CREATE TRIGGER qa_mapped_catalog_rollback BEFORE INSERT ON ImportItems WHEN NEW.sourceRow=3 BEGIN SELECT RAISE(ABORT,'synthetic rollback'); END")
  assertThrows(android.database.sqlite.SQLiteConstraintException::class.java){svc.commitCatalogReview(r)}
  assertEquals(before,svc.auditLogs());assertEquals(users,db.dao().users(actor.groupId));assertTrue(svc.teachers().isEmpty());assertTrue(svc.importHistory().isEmpty())
  sql.execSQL("DROP TRIGGER qa_mapped_catalog_rollback")
  svc.addTeacher("دكتور مستقل")
  assertThrows(IllegalArgumentException::class.java){svc.projectCatalogMapping(d,cols)}
  assertThrows(IllegalArgumentException::class.java){svc.commitCatalogReview(r)}
  assertEquals(1,svc.teachers().size);assertTrue(svc.importHistory().isEmpty())
 }
 @Test fun measuredMappedRoster500PreviewFilterAndAtomicCommit(){
  val csv=buildString{
   append("اسم مسجل,رمز التسجيل\n")
   for(i in 1..500)append("طالب اصطناعي "+i+","+i.toString().padStart(6,'0')+"\n")
  }
  val start=System.nanoTime()
  val draft=svc.prepareStudentMapping(csv.byteInputStream(),"csv")
  val review=svc.projectStudentMapping(draft,StudentColumnMapping(0,1))
  val previewMs=(System.nanoTime()-start)/1_000_000
  assertEquals(500,review.rows.size);assertEquals(0,svc.studentCount())
  val searchStart=System.nanoTime()
  val snapshot=ImportReviewDisplay.students(review)
  repeat(20){
   assertEquals(1,ImportReviewDisplay.filter(snapshot,ReviewViewState(query="٠٠٠٥٠٠")).visible.size)
   assertEquals(500,ImportReviewDisplay.filter(snapshot,ReviewViewState(ReviewFilter.VALID,"طالب")).visible.size)
  }
  val filterMs=(System.nanoTime()-searchStart)/1_000_000
  val selected=review.selectValid()
  val commitStart=System.nanoTime()
  assertEquals(500,svc.commitStudentReview(selected))
  val commitMs=(System.nanoTime()-commitStart)/1_000_000
  assertEquals(500,svc.studentCount());assertEquals("000500",svc.students("000500").single().universityId)
  val batch=svc.importHistory().single()
  assertEquals(500,batch.savedCount);assertEquals(500,db.dao().importItems(batch.id).size)
  android.util.Log.i("HADER_QA","synthetic500 preview_ms=$previewMs filters40_ms=$filterMs atomic_commit_ms=$commitMs")
 }
 @Test fun mixedCandidatesAndStudentsCommitTogetherWithoutCreatingUnresolvedAccounts(){
  val p=svc.prepareStudentReview("name,university_id,grade\nطالب صحيح,00042,98\nطالب بلا رقم,,PRIVATE_GRADE\nطالب مكرر,00042,PRIVATE_SIGNATURE\nطالب مقترح,00043,90".byteInputStream(),"csv").toggle(2)
  val a=svc.actor()!!;val originalUsers=db.dao().users(a.groupId).size
  val before=svc.auditLogs()
  assertThrows(IllegalArgumentException::class.java){svc.saveUnresolvedCandidates(p,setOf(3,4,5),false)}
  assertEquals(before,svc.auditLogs());assertEquals(0,svc.studentCount())
  val sql=db.openHelper.writableDatabase
  sql.execSQL("CREATE TRIGGER qa_candidate_mixed_failure BEFORE INSERT ON ImportItems WHEN NEW.resolution='UNRESOLVED' BEGIN SELECT RAISE(ABORT,'synthetic candidate failure'); END")
  assertThrows(android.database.sqlite.SQLiteConstraintException::class.java){svc.saveUnresolvedCandidates(p,setOf(3,4,5),true)}
  assertEquals(before,svc.auditLogs());assertEquals(originalUsers,db.dao().users(a.groupId).size)
  assertTrue(svc.importHistory().isEmpty());assertTrue(svc.unresolvedCandidates().isEmpty());assertEquals(0,svc.studentCount())
  sql.execSQL("DROP TRIGGER qa_candidate_mixed_failure")
  assertEquals(CandidateSaveResult(1,3),svc.saveUnresolvedCandidates(p,setOf(3,4,5),true))
  assertEquals(1,svc.studentCount());assertEquals(originalUsers+1,db.dao().users(a.groupId).size)
  val drafts=svc.unresolvedCandidates().associateBy{it.item.sourceRow}
  assertEquals(setOf(3,4,5),drafts.keys)
  assertEquals("MISSING_ID",drafts.getValue(3).item.reasonCode)
  assertEquals("EXISTING_ID",drafts.getValue(4).item.reasonCode)
  assertEquals("UNVERIFIED_ID",drafts.getValue(5).item.reasonCode)
  assertTrue(drafts.values.all{it.item.studentId==null&&it.item.userId==null&&it.item.subjectId==null})
  assertEquals(1,svc.importHistory().size)
  assertEquals(1,svc.importHistory().single().savedCount)
  val redacted=svc.redactedImportHistoryCsv(svc.importHistoryExportScope(a.id)).toString(Charsets.UTF_8)
  assertFalse(redacted.contains("STUDENT_CANDIDATES"));assertFalse(redacted.contains("00042"));assertFalse(redacted.contains("PRIVATE"))
  assertThrows(IllegalArgumentException::class.java){svc.saveUnresolvedCandidates(svc.prepareStudentReview("name,university_id,grade\nطالب صحيح,00042,98\nطالب بلا رقم,,PRIVATE_GRADE\nطالب مكرر,00042,PRIVATE_SIGNATURE\nطالب مقترح,00043,90".byteInputStream(),"csv"),setOf(3))}
  assertEquals(3,svc.unresolvedCandidates().size)
  sql.query("PRAGMA foreign_key_check").use{assertFalse(it.moveToFirst())}
 }
 @Test fun candidatePromotionLinkRejectionAndStaleSnapshotAreAtomic(){
  val a=svc.actor()!!;val existing=svc.addStudent("سجل موجود","00042")
  val p=svc.prepareStudentReview("name,university_id\nمرشح أول,\nمرشح مطابق,٠٠٠٤٢\nمرشح مرفوض,00043".byteInputStream(),"csv")
  svc.saveUnresolvedCandidates(p,setOf(2,3,4))
  val initial=svc.unresolvedCandidates().associateBy{it.item.sourceRow}
  val first=initial.getValue(2);val same=initial.getValue(3);val reject=initial.getValue(4)
  assertThrows(IllegalArgumentException::class.java){svc.promoteUnresolvedCandidate(first,"مرشح أول","",true)}
  assertThrows(IllegalArgumentException::class.java){svc.promoteUnresolvedCandidate(first,"مرشح أول","00044",false)}
  assertThrows(IllegalArgumentException::class.java){svc.promoteUnresolvedCandidate(same,"مرشح مطابق","00042",true)}
  svc.editUnresolvedCandidate(first,"اسم مصحح","00044")
  assertThrows(IllegalArgumentException::class.java){svc.discardUnresolvedCandidate(first,true)}
  val updated=svc.unresolvedCandidates("00044").single()
  val before=svc.auditLogs();val sql=db.openHelper.writableDatabase
  sql.execSQL("CREATE TRIGGER qa_candidate_promote_failure BEFORE UPDATE ON ImportItems WHEN NEW.resolution='PROMOTED' BEGIN SELECT RAISE(ABORT,'synthetic promotion rollback'); END")
  assertThrows(android.database.sqlite.SQLiteConstraintException::class.java){svc.promoteUnresolvedCandidate(updated,"اسم مصحح","00044",true)}
  assertEquals(before,svc.auditLogs());assertEquals(1,svc.studentCount());assertEquals(3,svc.unresolvedCandidates().size)
  sql.execSQL("DROP TRIGGER qa_candidate_promote_failure")
  val student=svc.promoteUnresolvedCandidate(updated,"اسم مصحح","00044",true)
  assertEquals("00044",student.universityId);assertFalse(svc.bindingStatus(student.userId))
  assertEquals(listOf(existing.id),svc.candidateLinkOptions(same,"٠٠٠٤٢").map{it.id})
  assertThrows(IllegalArgumentException::class.java){svc.linkUnresolvedCandidate(same,student.id,"00042",true)}
  svc.linkUnresolvedCandidate(same,existing.id,"00042",true)
  assertThrows(IllegalArgumentException::class.java){svc.discardUnresolvedCandidate(reject,false)}
  svc.discardUnresolvedCandidate(reject,true)
  assertTrue(svc.unresolvedCandidates().isEmpty());assertEquals(2,svc.studentCount())
  val stored=db.dao().importItems(first.item.batchId)
  assertEquals(setOf("PROMOTED","LINKED","REJECTED"),stored.map{it.resolution}.toSet())
  assertTrue(stored.all{it.candidateName==null&&it.candidateNumber==null&&it.reasonCode==null&&it.userId==null})
  assertEquals(student.id,stored.single{it.resolution=="PROMOTED"}.studentId)
  assertEquals(existing.id,stored.single{it.resolution=="LINKED"}.studentId)
  assertTrue(svc.importHistory().isEmpty())
  assertTrue(svc.auditLogs().filter{it.operation.startsWith("CANDIDATE_")}.none{it.reason.contains("00044")||it.reason.contains("مرشح")})
  assertThrows(IllegalArgumentException::class.java){svc.promoteUnresolvedCandidate(updated,"اسم مصحح","00045",true)}
  db.dao().updateUser(a.copy(role=Rules.STUDENT))
  assertThrows(IllegalArgumentException::class.java){svc.unresolvedCandidates()}
  db.dao().updateUser(a)
 }
 @Test fun candidateActorGroupIsolationAndUnauthorizedWrites(){
  val a=svc.actor()!!
  val p=svc.prepareStudentReview("name,university_id\nمرشح بلا رقم,".byteInputStream(),"csv")
  svc.saveUnresolvedCandidates(p,setOf(2))
  val candidate=svc.unresolvedCandidates().single()
  val before=svc.auditLogs()
  assertThrows(IllegalArgumentException::class.java){svc.discardUnresolvedCandidate(candidate.copy(scope=candidate.scope.copy(groupId="other")),true)}
  assertThrows(IllegalArgumentException::class.java){svc.promoteUnresolvedCandidate(candidate.copy(scope=candidate.scope.copy(actorId="other")),"مرشح","00042",true)}
  db.dao().updateUser(a.copy(role=Rules.STUDENT))
  assertThrows(IllegalArgumentException::class.java){svc.saveUnresolvedCandidates(p,setOf(2))}
  assertThrows(IllegalArgumentException::class.java){svc.editUnresolvedCandidate(candidate,"مرشح","00042")}
  assertThrows(IllegalArgumentException::class.java){svc.promoteUnresolvedCandidate(candidate,"مرشح","00042",true)}
  db.dao().updateUser(a)
  assertEquals(before,svc.auditLogs());assertEquals(0,svc.studentCount());assertEquals(listOf(candidate),svc.unresolvedCandidates())
  val (_,foreignKey)=other()
  val foreign=Administration(db,foreignKey)
  foreign.createGroup("Synthetic other group","Other owner")
  assertTrue(foreign.unresolvedCandidates().isEmpty())
  assertThrows(IllegalArgumentException::class.java){foreign.discardUnresolvedCandidate(candidate.copy(scope=ImportScope(foreign.actor()!!.id,foreign.actor()!!.groupId)),true)}
  val deputy=svc.createDeputy("Synthetic deputy",setOf("STUDENTS"))
  val (remote,remoteKey)=other()
  enroll(remote,deputy.id)
  val allowed=Administration(db,remoteKey)
  val local=allowed.unresolvedCandidates().single()
  assertEquals(deputy.id,local.scope.actorId)
  allowed.editUnresolvedCandidate(local,"مرشح مصحح","00042")
  val refreshed=allowed.unresolvedCandidates().single()
  val limited=svc.createDeputy("Limited",setOf("TEACHERS"))
  val (restricted,restrictedKey)=other()
  enroll(restricted,limited.id)
  assertThrows(IllegalArgumentException::class.java){Administration(db,restrictedKey).unresolvedCandidates()}
  svc.revokeDeputy(deputy.id)
  assertThrows(IllegalArgumentException::class.java){allowed.promoteUnresolvedCandidate(refreshed,"مرشح مصحح","00042",true)}
  assertEquals(0,svc.studentCount())
 }
 @Test fun subjectOnlyPromotionScopeEligibilityAndLegacyWireFailClosed(){
  val term=svc.createTerm("Term");val teacher=svc.addTeacher("Teacher")
  val sub=svc.addSubject(term.id,teacher.id,"Subject");val unrelated=svc.addSubject(term.id,teacher.id,"Other")
  svc.setMembershipMode(sub.id,"EXPLICIT");svc.setMembershipMode(unrelated.id,"ALL_GROUP")
  val regular=svc.addStudent("Regular","00001")
  val initialUsers=db.dao().users(regular.groupId).size
  val draft=svc.prepareSubjectCandidateReview(sub.id,"CARRYOVER","name,university_id\nطالب محمول,".byteInputStream(),"csv")
  svc.saveSubjectCandidates(draft,setOf(2))
  val c=svc.subjectCandidates(sub.id).single()
  val before=svc.auditLogs()
  assertThrows(IllegalArgumentException::class.java){svc.promoteSubjectCandidate(c,"طالب محمول","",true)}
  assertThrows(IllegalArgumentException::class.java){svc.promoteSubjectCandidate(c,"طالب محمول","٠٠٠٠١",true)}
  assertThrows(IllegalArgumentException::class.java){svc.promoteSubjectCandidate(c,"طالب محمول","00042",false)}
  val sql=db.openHelper.writableDatabase
  sql.execSQL("CREATE TRIGGER qa_subject_only_failure BEFORE INSERT ON SubjectMemberships WHEN NEW.subjectId='"+sub.id+"' BEGIN SELECT RAISE(ABORT,'synthetic membership failure'); END")
  assertThrows(android.database.sqlite.SQLiteConstraintException::class.java){svc.promoteSubjectCandidate(c,"طالب محمول","00042",true)}
  assertEquals(before,svc.auditLogs());assertEquals(1,svc.studentCount());assertEquals(1,svc.subjectCandidates(sub.id).size)
  assertEquals(initialUsers,db.dao().users(c.scope.groupId).size)
  sql.execSQL("DROP TRIGGER qa_subject_only_failure")
  val st=svc.promoteSubjectCandidate(c,"طالب محمول","00042",true)
  assertEquals(StudentEligibility.SUBJECT_ONLY,st.enrollmentScope);assertEquals("00042",st.universityId)
  assertEquals(2,svc.studentCount());assertEquals(initialUsers+1,db.dao().users(c.scope.groupId).size);assertEquals(listOf(regular.id),svc.regularStudents().map{it.id})
  assertNull(db.dao().binding(st.userId));assertFalse(svc.bindingStatus(st.userId))
  assertEquals(listOf(st.id to "CARRYOVER"),svc.subjectMembers(sub.id).map{it.first.id to it.second})
  assertEquals(listOf(sub.id),svc.activeStudentSubjects(st.id).map{it.id})
  assertEquals(listOf(unrelated.id),svc.activeStudentSubjects(regular.id).map{it.id})
  assertThrows(IllegalArgumentException::class.java){svc.promoteSubjectCandidate(c,"طالب","00043",true)}
  assertThrows(IllegalArgumentException::class.java){svc.addStudent("Duplicate","٠٠٠٤٢")}
  assertThrows(android.database.sqlite.SQLiteConstraintException::class.java){db.dao().updateStudent(st.copy(enrollmentScope=StudentEligibility.GROUP_REGULAR))}
  val week=LocalDate.of(2026,12,5);val schedule=svc.newSchedule(term.id,week,false)
  svc.putLecture(schedule.id,null,sub.id,week,480,540,"A","SCHEDULED")
  svc.putLecture(schedule.id,null,unrelated.id,week,540,600,"A","SCHEDULED")
  svc.approve(schedule.id)
  val lectures=svc.lectures(schedule.id).associateBy{it.subjectId}
  val at=maxOf(System.currentTimeMillis(),db.dao().membershipHistory(sub.id).single().validFrom)
  assertEquals(listOf(st.id),svc.eligibleStudentsForLecture(lectures.getValue(sub.id).id,at).map{it.id})
  assertEquals(listOf(regular.id),svc.eligibleStudentsForLecture(lectures.getValue(unrelated.id).id,at).map{it.id})
  svc.setSubjectMember(unrelated.id,st.id,"CARRYOVER")
  val after=maxOf(System.currentTimeMillis(),db.dao().membershipHistory(unrelated.id).single().validFrom)
  assertEquals(setOf(st.id,regular.id),svc.eligibleStudentsForLecture(lectures.getValue(unrelated.id).id,after).map{it.id}.toSet())
  svc.setSubjectMember(sub.id,st.id,null)
  val end=requireNotNull(db.dao().membershipHistory(sub.id).single().validUntil)
  assertTrue(svc.eligibleStudentsForLecture(lectures.getValue(sub.id).id,end).isEmpty())
  for(advanced in listOf(false,true)){
   val (remote,_)=other()
   val proof=remote.proof(svc.challengeText(st.userId,advanced)).split("|")
   assertThrows(IllegalArgumentException::class.java){svc.approveDevice(proof[0],proof[1],proof[2],proof[3],false)}
   assertNull(db.dao().binding(st.userId));assertNull(remote.actor())
  }
  val deputy=svc.createDeputy("Deputy",setOf("STUDENTS"))
  val (remote,_)=other()
  val proof=remote.proof(svc.challengeText(deputy.id,true)).split("|")
  assertThrows(IllegalArgumentException::class.java){svc.approveDevice(proof[0],proof[1],proof[2],proof[3],false)}
  assertNull(db.dao().binding(deputy.id))
  // Existing v3 enrollment still succeeds for a regular student.
  val (regularDevice,_)=other();val p=regularDevice.proof(svc.challengeText(regular.userId,true)).split("|")
  val grant=svc.approveDevice(p[0],p[1],p[2],p[3],false)
  regularDevice.acceptGrant(grant,p[0],svc.ownerFingerprint())
  assertEquals(StudentEligibility.GROUP_REGULAR,regularDevice.myStudent()!!.enrollmentScope)
  assertEquals("00001",regularDevice.myStudent()!!.universityId)
  sql.query("PRAGMA foreign_key_check").use{assertFalse(it.moveToFirst())}
 }
 @Test fun historicalEnrollmentV5DirectoryAndSnapshots(){
  val term=svc.createTerm("Term");val teacher=svc.addTeacher("Historical teacher")
  val subject=svc.addSubject(term.id,teacher.id,"Historical subject")
  svc.setMembershipMode(subject.id,"EXPLICIT")
  val draft=svc.prepareSubjectCandidateReview(subject.id,"CARRYOVER","name,university_id\nSynthetic,00042".byteInputStream(),"csv")
  svc.saveSubjectCandidates(draft,setOf(2))
  val st=svc.promoteSubjectCandidate(svc.subjectCandidates(subject.id).single(),"Synthetic","00042",true)
  val regular=svc.addStudent("Regular","00001")
  val week=Rules.week(LocalDate.now());val s=svc.newSchedule(term.id,week,false)
  val l=svc.putLecture(s.id,null,subject.id,week,480,540,"Historical room","SCHEDULED")
  svc.approve(s.id)
  val source=db.dao();val original=source.schedule(s.id)!!;val originalLecture=source.lecture(l.id)!!;val assignment=source.lectureAssignments(l.id).single()
  svc.updateTeacher(teacher.id,"Renamed teacher");svc.updateSubject(subject.id,teacher.id,"Renamed subject",true)
  val deputy=svc.createDeputy("Directory",setOf("STUDENTS","SCHEDULES"))
  val (remote,device)=other();val target=extraDbs.last().dao()
  val ctx=svc.challengeText(deputy.id,historical=true);val p=remote.proof(ctx).split("|")
  assertTrue(p[3].startsWith("v5:"))
  assertThrows(IllegalArgumentException::class.java){svc.approveDevice(p[0],p[1],p[2],p[3].replace("v5:","v3:"),false)}
  val downgraded="HADER-ENROLL-v3|"+ctx.split("|").take(4).joinToString("|")+"|"+p[1]+"|"+p[2]
  assertThrows(IllegalArgumentException::class.java){svc.approveDevice(p[0],p[1],p[2],"v3:"+device.sign(downgraded),false)}
  assertFalse(source.challenge(p[0])!!.consumed)
  val token=svc.approveDevice(p[0],p[1],p[2],p[3],false);val parts=token.split("|")
  val plain=device.decryptGrant(parts[1],parts[2],parts[3],parts[4],parts[0])
  fun malformed(change:(org.json.JSONObject)->Unit):String{
   val j=org.json.JSONObject(plain);change(j)
   val encrypted=DeviceIdentity.encryptGrant(key.publicKey,device.publicKey,device.encryptionKey,j.toString(),"HADER-GRANT-v5")
   return encrypted+"|"+key.sign(encrypted)
  }
  fun reject(value:String){assertThrows(Exception::class.java){remote.acceptGrant(value,p[0],svc.ownerFingerprint(),ctx)};assertNull(remote.actor());assertNull(target.group(st.groupId))}
  reject(token+"x")
  reject(malformed{it.getJSONObject("catalog").getJSONArray("students").getJSONObject(0).put("enrollmentScope","INVALID")})
  reject(malformed{it.getJSONObject("catalog").getJSONArray("assignments").getJSONObject(0).remove("teacherLabelSnapshot")})
  reject(malformed{it.getJSONObject("catalog").getJSONArray("assignments").getJSONObject(0).put("roomId","foreign")})
  remote.acceptGrant(token,p[0],svc.ownerFingerprint(),ctx)
  assertEquals(original,target.schedule(s.id));assertEquals(originalLecture,target.lecture(l.id));assertEquals(assignment,target.lectureAssignments(l.id).single())
  assertEquals(source.room(assignment.roomId!!),target.room(assignment.roomId!!))
  assertEquals(StudentEligibility.SUBJECT_ONLY,target.student(st.id)!!.enrollmentScope)
  assertEquals(StudentEligibility.GROUP_REGULAR,target.student(regular.id)!!.enrollmentScope)
  assertEquals(source.membershipHistory(subject.id),target.membershipHistory(subject.id))
  assertFalse(remote.canManage("TEACHERS"))
  assertThrows(IllegalArgumentException::class.java){remote.acceptGrant(token,p[0],svc.ownerFingerprint(),ctx)}
  val (legacy,_)=other();val lp=legacy.proof(svc.challengeText(deputy.id,true)).split("|")
  assertThrows(IllegalArgumentException::class.java){svc.approveDevice(lp[0],lp[1],lp[2],lp[3],true)}
 }
 @Test fun historicalEnrollmentV5UnknownAndScopedProjection(){
  val term=svc.createTerm("Term");val teacher=svc.addTeacher("Teacher")
  val subject=svc.addSubject(term.id,teacher.id,"Subject");val unrelated=svc.addSubject(term.id,teacher.id,"Unrelated")
  svc.setMembershipMode(subject.id,"EXPLICIT")
  val draft=svc.prepareSubjectCandidateReview(subject.id,"REGULAR","name,university_id\nSynthetic,00042".byteInputStream(),"csv")
  svc.saveSubjectCandidates(draft,setOf(2));val st=svc.promoteSubjectCandidate(svc.subjectCandidates(subject.id).single(),"Synthetic","00042",true)
  val otherStudent=svc.addStudent("Other","00001")
  val week=Rules.week(LocalDate.now());val s=svc.newSchedule(term.id,week,false)
  val l=svc.putLecture(s.id,null,subject.id,week,480,540,"A","SCHEDULED")
  svc.putLecture(s.id,null,unrelated.id,week,540,600,"B","SCHEDULED");svc.approve(s.id)
  val source=db.dao();source.updateSchedule(source.schedule(s.id)!!.copy(approvedAt=null))
  source.updateLecture(source.lecture(l.id)!!.copy(subjectLabelSnapshot=null))
  val (remote,_)=other();val target=extraDbs.last().dao()
  val ctx=svc.challengeText(st.userId,historical=true);val p=remote.proof(ctx).split("|")
  val token=svc.approveDevice(p[0],p[1],p[2],p[3],false)
  assertThrows(IllegalArgumentException::class.java){remote.acceptGrant(token,p[0],svc.ownerFingerprint())}
  remote.acceptGrant(token,p[0],svc.ownerFingerprint(),ctx)
  assertEquals(StudentEligibility.SUBJECT_ONLY,remote.myStudent()!!.enrollmentScope)
  assertNull(target.schedule(s.id)!!.approvedAt);assertNull(target.lecture(l.id)!!.subjectLabelSnapshot)
  assertEquals(listOf(subject.id),remote.subjects(term.id).map{it.id})
  assertNull(target.subject(unrelated.id));assertNull(target.student(otherStudent.id))
  assertEquals(listOf(l.id),remote.lectures(s.id).map{it.id})
  val deputy=svc.createDeputy("Limited",setOf("SCHEDULES"),subject.id)
  val (limited,_)=other();val limitedDao=extraDbs.last().dao()
  val dc=svc.challengeText(deputy.id,historical=true);val dp=limited.proof(dc).split("|")
  limited.acceptGrant(svc.approveDevice(dp[0],dp[1],dp[2],dp[3],false),dp[0],svc.ownerFingerprint(),dc)
  assertNull(limitedDao.student(st.id));assertNull(limitedDao.subject(unrelated.id))
  assertEquals(listOf(l.id),limited.lectures(s.id).map{it.id})
  assertThrows(IllegalArgumentException::class.java){limited.students()}
 }
 @Test fun scopedEnrollmentV4RoundTripAndProjection(){
  val term=svc.createTerm("Term");val teacher=svc.addTeacher("Teacher")
  val first=svc.addSubject(term.id,teacher.id,"First");val second=svc.addSubject(term.id,teacher.id,"Second")
  val unrelated=svc.addSubject(term.id,teacher.id,"Unrelated");val unknown=svc.addSubject(term.id,teacher.id,"Unknown")
  svc.setMembershipMode(first.id,"EXPLICIT");svc.setMembershipMode(second.id,"ALL_GROUP");svc.setMembershipMode(unrelated.id,"ALL_GROUP")
  val draft=svc.prepareSubjectCandidateReview(first.id,"CARRYOVER","name,university_id\nSynthetic,00042".byteInputStream(),"csv")
  svc.saveSubjectCandidates(draft,setOf(2))
  val st=svc.promoteSubjectCandidate(svc.subjectCandidates(first.id).single(),"Synthetic","00042",true)
  svc.setSubjectMember(second.id,st.id,"REGULAR");svc.setSubjectMember(unknown.id,st.id,"REGULAR")
  val regular=svc.addStudent("Other student","00001");val week=Rules.week(LocalDate.now())
  val schedule=svc.newSchedule(term.id,week,false)
  svc.putLecture(schedule.id,null,first.id,week,480,540,"A","SCHEDULED")
  svc.putLecture(schedule.id,null,unrelated.id,week,540,600,"B","SCHEDULED");svc.approve(schedule.id)
  val (remote,device)=other();val targetDb=extraDbs.last();val ctx=svc.challengeText(st.userId,scoped=true);val proof=remote.proof(ctx).split("|")
  assertTrue(proof[3].startsWith("v4:"))
  assertThrows(IllegalArgumentException::class.java){svc.approveDevice(proof[0],proof[1],proof[2],proof[3].replace("v4:","v3:"),false)}
  val grant=svc.approveDevice(proof[0],proof[1],proof[2],proof[3],false)
  assertTrue(grant.startsWith("HADER-GRANT-v4|"))
  val pieces=grant.split("|");val payload=org.json.JSONObject(device.decryptGrant(pieces[1],pieces[2],pieces[3],pieces[4],pieces[0]))
  val cat=payload.getJSONObject("catalog")
  assertEquals(4,cat.getInt("relationshipVersion"));assertEquals(0,cat.getJSONArray("students").length());assertEquals(2,cat.getJSONArray("subjects").length())
  assertThrows(IllegalArgumentException::class.java){remote.acceptGrant(grant,proof[0],svc.ownerFingerprint())}
  remote.acceptGrant(grant,proof[0],svc.ownerFingerprint(),ctx)
  assertEquals(StudentEligibility.SUBJECT_ONLY,remote.myStudent()!!.enrollmentScope)
  assertEquals(setOf(first.id,second.id),remote.subjects(term.id).map{it.id}.toSet())
  assertEquals(listOf(first.id),remote.lectures(schedule.id).map{it.subjectId})
  assertNull(targetDb.dao().student(regular.id));assertNull(targetDb.dao().subject(unrelated.id));assertNull(targetDb.dao().subject(unknown.id))
  assertThrows(IllegalArgumentException::class.java){remote.students()}
  assertThrows(IllegalArgumentException::class.java){remote.acceptGrant(grant,proof[0],svc.ownerFingerprint(),ctx)}
  assertThrows(IllegalArgumentException::class.java){svc.approveDevice(proof[0],proof[1],proof[2],proof[3],false)}
  val saved=targetDb.dao().membershipHistory(first.id).single()
  val end=saved.validFrom+1
  assertTrue(end<=System.currentTimeMillis())
  targetDb.dao().updateSubjectMembership(saved.copy(validUntil=end))
  assertFalse(remote.subjects(term.id).any{it.id==first.id})
  val (replacement,_)=other();val newCtx=svc.challengeText(st.userId,scoped=true);val next=replacement.proof(newCtx).split("|")
  assertThrows(IllegalArgumentException::class.java){svc.approveDevice(next[0],next[1],next[2],next[3],false)}
  val newGrant=svc.approveDevice(next[0],next[1],next[2],next[3],true)
  replacement.acceptGrant(newGrant,next[0],svc.ownerFingerprint(),newCtx)
  assertTrue(svc.signedRevocations(st.userId).single().contains(device.publicKey))
 }
 @Test fun scopedEnrollmentV4RejectsTamperingAndRollsBack(){
  val term=svc.createTerm("Term");val teacher=svc.addTeacher("Teacher");val sub=svc.addSubject(term.id,teacher.id,"Subject")
  svc.setMembershipMode(sub.id,"EXPLICIT")
  val draft=svc.prepareSubjectCandidateReview(sub.id,"REGULAR","name,university_id\nSynthetic,00042".byteInputStream(),"csv")
  svc.saveSubjectCandidates(draft,setOf(2));val st=svc.promoteSubjectCandidate(svc.subjectCandidates(sub.id).single(),"Synthetic","00042",true)
  val (remote,device)=other();val targetDb=extraDbs.last();val (wrong,_)=other()
  val expiredCtx=svc.challengeText(st.userId,scoped=true);val expiredProof=remote.proof(expiredCtx).split("|")
  val challenge=db.dao().challenge(expiredProof[0])!!;db.dao().updateChallenge(challenge.copy(expiresAt=0))
  assertThrows(IllegalArgumentException::class.java){svc.approveDevice(expiredProof[0],expiredProof[1],expiredProof[2],expiredProof[3],false)}
  val ctx=svc.challengeText(st.userId,scoped=true);val proof=remote.proof(ctx).split("|")
  val grant=svc.approveDevice(proof[0],proof[1],proof[2],proof[3],false);val parts=grant.split("|")
  val plain=device.decryptGrant(parts[1],parts[2],parts[3],parts[4],parts[0])
  fun forged(change:(org.json.JSONObject)->Unit):String{
   val j=org.json.JSONObject(plain);change(j)
   val encrypted=DeviceIdentity.encryptGrant(key.publicKey,device.publicKey,device.encryptionKey,j.toString(),"HADER-GRANT-v4")
   return encrypted+"|"+key.sign(encrypted)
  }
  fun reject(token:String,context:String=ctx){
   assertThrows(Exception::class.java){remote.acceptGrant(token,proof[0],svc.ownerFingerprint(),context)}
   assertNull(remote.actor());assertNull(targetDb.dao().group(st.groupId));assertNull(targetDb.dao().binding(st.userId))
  }
  reject(grant.replaceFirst("HADER-GRANT-v4","HADER-GRANT-v3"))
  reject(grant+"x")
  reject(parts.toMutableList().also{it[4]=(if(it[4].startsWith("A"))"B" else "A")+it[4].drop(1)}.joinToString("|"))
  assertThrows(Exception::class.java){wrong.acceptGrant(grant,proof[0],svc.ownerFingerprint(),ctx)}
  reject(forged{it.put("enrollmentScope","GROUP_REGULAR")})
  reject(forged{it.put("group","wrong")})
  reject(forged{it.put("role",Rules.DEPUTY)})
  reject(forged{it.put("expires",0)})
  reject(forged{it.getJSONObject("catalog").getJSONArray("subjectMembers").getJSONObject(0).put("subjectId","wrong")})
  reject(forged{it.getJSONObject("catalog").getJSONArray("subjectMembers").getJSONObject(0).put("termId","wrong")})
  reject(forged{it.getJSONObject("catalog").getJSONArray("subjectMembers").getJSONObject(0).put("validUntil",0)})
  reject(forged{val members=it.getJSONObject("catalog").getJSONArray("subjectMembers");members.put(members.getJSONObject(0))})
  reject(forged{it.getJSONObject("catalog").getJSONArray("students").put(org.json.JSONObject())})
  remote.acceptGrant(grant,proof[0],svc.ownerFingerprint(),ctx)
  assertEquals(StudentEligibility.SUBJECT_ONLY,remote.myStudent()!!.enrollmentScope)
 }
 @Test fun subjectOnlyCannotBePromotedByWrongActorOrAcrossTerm(){
  val term=svc.createTerm("Term");val teacher=svc.addTeacher("Teacher")
  val sub=svc.addSubject(term.id,teacher.id,"Subject");svc.setMembershipMode(sub.id,"EXPLICIT")
  val p=svc.prepareSubjectCandidateReview(sub.id,"REGULAR","name,university_id\nاسم,00042".byteInputStream(),"csv")
  svc.saveSubjectCandidates(p,setOf(2));val c=svc.subjectCandidates(sub.id).single()
  assertThrows(IllegalArgumentException::class.java){svc.promoteSubjectCandidate(c.copy(scope=c.scope.copy(groupId="other")),"اسم","00042",true)}
  val a=svc.actor()!!;db.dao().updateUser(a.copy(role=Rules.DEPUTY))
  assertThrows(IllegalArgumentException::class.java){svc.promoteSubjectCandidate(c,"اسم","00042",true)}
  db.dao().updateUser(a)
  svc.closeTerm(term.id)
  assertThrows(IllegalArgumentException::class.java){svc.promoteSubjectCandidate(c,"اسم","00042",true)}
  assertEquals(0,svc.studentCount())
 }
 @Test fun subjectCandidatesExplicitSelectionAndCrossSourceIdentity(){
  val t=svc.createTerm("Synthetic term");val teacher=svc.addTeacher("Synthetic teacher")
  val s=svc.addSubject(t.id,teacher.id,"Synthetic A");val other=svc.addSubject(t.id,teacher.id,"Synthetic B")
  svc.setMembershipMode(s.id,"EXPLICIT");svc.setMembershipMode(other.id,"EXPLICIT")
  val a=svc.actor()!!
  val st=svc.addStudent("طالب موجود","00042")
  val initialUsers=db.dao().users(a.groupId).size
  val csv="name,university_id\nطالب موجود,00042\nمرشح بلا رقم,\nمستبعد نهائيا,00099"
  val p=svc.prepareSubjectCandidateReview(s.id,"CARRYOVER",csv.byteInputStream(),"csv")
  assertThrows(IllegalArgumentException::class.java){svc.saveSubjectCandidates(p,emptySet())}
  assertEquals(2,svc.saveSubjectCandidates(p,setOf(2,3)))
  val drafts=svc.subjectCandidates(s.id)
  assertEquals(setOf(2,3),drafts.map{it.item.sourceRow}.toSet())
  assertTrue(drafts.all{it.subject.id==s.id&&it.subject.termId==t.id&&it.type=="CARRYOVER"&&it.item.subjectId==s.id&&it.item.studentId==null&&it.item.userId==null})
  assertTrue(svc.unresolvedCandidates().isEmpty());assertTrue(svc.subjectMembers(s.id).isEmpty())
  assertEquals(1,svc.studentCount());assertEquals(initialUsers,db.dao().users(a.groupId).size)
  assertThrows(IllegalArgumentException::class.java){svc.saveSubjectCandidates(p,setOf(2))}
  val duplicate=svc.prepareSubjectCandidateReview(s.id,"REGULAR","name,university_id\nاسم مختلف,٠٠٠٤٢".byteInputStream(),"csv")
  assertThrows(IllegalArgumentException::class.java){svc.saveSubjectCandidates(duplicate,setOf(2))}
  val sameDocument=svc.prepareSubjectCandidateReview(other.id,"REGULAR",csv.byteInputStream(),"csv")
  assertEquals(1,svc.saveSubjectCandidates(sameDocument,setOf(2)))
  val distinct=svc.prepareSubjectCandidateReview(s.id,"CARRYOVER","name,university_id\nطالب موجود,00043".byteInputStream(),"csv")
  assertEquals(1,svc.saveSubjectCandidates(distinct,setOf(2)))
  assertEquals(3,svc.subjectCandidates(s.id).size)
  val first=svc.subjectCandidates(s.id,"٠٠٠٤٢").single()
  assertEquals(listOf(st.id),svc.subjectCandidateLinkOptions(first,"٠٠٠٤٢").map{it.id})
  assertThrows(IllegalArgumentException::class.java){svc.resolveSubjectCandidate(first,st.id,"00043",true)}
  svc.resolveSubjectCandidate(first,st.id,"00042",true)
  svc.resolveSubjectCandidate(svc.subjectCandidates(other.id).single(),st.id,"٠٠٠٤٢",true)
  assertEquals(listOf(st.id to "CARRYOVER"),svc.subjectMembers(s.id).map{it.first.id to it.second})
  assertEquals(listOf(st.id to "REGULAR"),svc.subjectMembers(other.id).map{it.first.id to it.second})
  assertEquals(1,svc.studentCount());assertEquals(initialUsers,db.dao().users(a.groupId).size)
  assertThrows(IllegalArgumentException::class.java){svc.saveSubjectCandidates(duplicate,setOf(2))}
  assertThrows(IllegalArgumentException::class.java){svc.resolveSubjectCandidate(first,st.id,"00042",true)}
  assertTrue(svc.importHistory().isEmpty())
 }
 @Test fun subjectCandidateRollbackAndMembershipPreservation(){
  val t=svc.createTerm("Term");val teacher=svc.addTeacher("Teacher");val s=svc.addSubject(t.id,teacher.id,"Subject")
  val st=svc.addStudent("طالب موجود","00042");svc.setMembershipMode(s.id,"EXPLICIT")
  val p=svc.prepareSubjectCandidateReview(s.id,"CARRYOVER","name,university_id\nمرشح بلا رقم,\nمرشح آخر,00043".byteInputStream(),"csv")
  svc.saveSubjectCandidates(p,setOf(2,3))
  val candidate=svc.subjectCandidates(s.id).single{it.item.sourceRow==2}
  val sql=db.openHelper.writableDatabase
  val before=svc.auditLogs()
  sql.execSQL("CREATE TRIGGER qa_subject_candidate_failure BEFORE UPDATE ON ImportItems WHEN NEW.resolution='LINKED' BEGIN SELECT RAISE(ABORT,'synthetic membership failure'); END")
  assertThrows(android.database.sqlite.SQLiteConstraintException::class.java){svc.resolveSubjectCandidate(candidate,st.id,"00042",true)}
  assertTrue(svc.subjectMembers(s.id).isEmpty());assertEquals(before,svc.auditLogs())
  assertEquals(2,svc.subjectCandidates(s.id).size)
  sql.execSQL("DROP TRIGGER qa_subject_candidate_failure")
  svc.setSubjectMember(s.id,st.id,"REGULAR")
  assertThrows(IllegalArgumentException::class.java){svc.resolveSubjectCandidate(candidate,st.id,"00042",true)}
  assertEquals("REGULAR",svc.subjectMembers(s.id).single().second)
  svc.setSubjectMember(s.id,st.id,"CARRYOVER")
  val history=db.dao().membershipHistory(s.id)
  svc.resolveSubjectCandidate(candidate,st.id,"00042",true)
  assertEquals(history,db.dao().membershipHistory(s.id))
  val other=svc.subjectCandidates(s.id).single()
  assertThrows(IllegalArgumentException::class.java){svc.rejectSubjectCandidate(other,false)}
  svc.rejectSubjectCandidate(other,true)
  assertTrue(svc.subjectCandidates(s.id).isEmpty())
  val items=db.dao().importItems(candidate.item.batchId)
  assertEquals(setOf("LINKED","REJECTED"),items.map{it.resolution}.toSet())
  assertTrue(items.all{it.candidateName==null&&it.candidateNumber==null&&it.subjectId==s.id})
  sql.query("PRAGMA foreign_key_check").use{assertFalse(it.moveToFirst())}
 }
 @Test fun subjectCandidateScopePermissionsAndStaleTerm(){
  val t=svc.createTerm("Term");val teacher=svc.addTeacher("Teacher");val s=svc.addSubject(t.id,teacher.id,"Subject")
  val csv="name,university_id\nمرشح,"
  assertThrows(IllegalArgumentException::class.java){svc.prepareSubjectCandidateReview(s.id,"CARRYOVER",csv.byteInputStream(),"csv")}
  svc.setMembershipMode(s.id,"EXPLICIT")
  val p=svc.prepareSubjectCandidateReview(s.id,"CARRYOVER",csv.byteInputStream(),"csv")
  svc.saveSubjectCandidates(p,setOf(2))
  val c=svc.subjectCandidates(s.id).single()
  val a=svc.actor()!!
  assertThrows(IllegalArgumentException::class.java){svc.rejectSubjectCandidate(c.copy(scope=c.scope.copy(groupId="wrong")),true)}
  val (_,foreignKey)=other();val foreign=Administration(db,foreignKey)
  foreign.createGroup("Other group","Other owner")
  assertThrows(IllegalArgumentException::class.java){foreign.subjectCandidates(s.id)}
  val deputy=svc.createDeputy("Deputy",setOf("STUDENTS"))
  val (remote,rk)=other();val proof=remote.proof(svc.challengeText(deputy.id,true)).split("|")
  val grant=svc.approveDevice(proof[0],proof[1],proof[2],proof[3],false)
  remote.acceptGrant(grant,proof[0],svc.ownerFingerprint())
  assertThrows(IllegalArgumentException::class.java){Administration(db,rk).subjectCandidates(s.id)}
  svc.editSubjectCandidate(c,"اسم مصحح","00042")
  assertThrows(IllegalArgumentException::class.java){svc.rejectSubjectCandidate(c,true)}
  val latest=svc.subjectCandidates(s.id).single()
  svc.closeTerm(t.id)
  assertThrows(IllegalArgumentException::class.java){svc.rejectSubjectCandidate(latest,true)}
  assertEquals(0,svc.studentCount());assertEquals(a.groupId,latest.scope.groupId)
 }
 @Test fun catalogReviewCreatesOnlyAfterSelectionAndKeepsDraft(){
  val t=svc.createTerm("Term")
  val teachers=svc.prepareCatalogReview("teacher\nدكتور نموذج".byteInputStream(),"csv",DraftKind.TEACHERS)
  assertTrue(svc.teachers().isEmpty())
  assertThrows(IllegalArgumentException::class.java){svc.commitCatalogReview(teachers)}
  assertEquals(1,svc.commitCatalogReview(teachers.selectValid()))
  assertThrows(IllegalArgumentException::class.java){svc.commitCatalogReview(teachers.selectValid())}
  val subjects=svc.prepareCatalogReview("subject,teacher\nمادة نموذج,دكتور نموذج".byteInputStream(),"csv",DraftKind.SUBJECTS,t.id)
  assertTrue(svc.subjects(t.id).isEmpty());assertEquals(1,svc.commitCatalogReview(subjects.selectValid()))
  val w=LocalDate.of(2026,12,5);val s=svc.newSchedule(t.id,w,false)
  val input="date,start,end,subject,teacher,room\n2026-12-05,08:00,09:00,مادة نموذج,دكتور نموذج,001"
  val preview=svc.prepareCatalogReview(input.byteInputStream(),"csv",DraftKind.TIMETABLE,t.id,s.id).selectValid()
  assertTrue(svc.lectures(s.id).isEmpty())
  assertEquals(1,svc.commitCatalogReview(preview))
  assertEquals("001",svc.lectures(s.id).single().room)
  assertEquals("DRAFT",svc.schedules(t.id).single().status)
  assertThrows(IllegalArgumentException::class.java){svc.commitCatalogReview(preview)}
  val overlapping=svc.prepareCatalogReview(input.byteInputStream(),"csv",DraftKind.TIMETABLE,t.id,s.id).selectValid()
  assertTrue(overlapping.rows.none{it.selected})
  assertEquals(1,svc.lectures(s.id).size)
 }
 @Test fun catalogReviewRejectsStaleAndUnauthorizedCommit(){
  val preview=svc.prepareCatalogReview("teacher\nدكتور أول\nدكتور ثان".byteInputStream(),"csv",DraftKind.TEACHERS).selectValid()
  val a=svc.actor()!!
  db.dao().updateUser(a.copy(role=Rules.STUDENT))
  assertThrows(IllegalArgumentException::class.java){svc.commitCatalogReview(preview)}
  db.dao().updateUser(a)
  assertTrue(svc.teachers().isEmpty())
  svc.addTeacher("دكتور ثان")
  assertThrows(IllegalArgumentException::class.java){svc.commitCatalogReview(preview)}
  assertEquals(1,svc.teachers().size)
 }
 @Test fun confirmedStudentHistoryAtomicAndMinimal(){
  val p=svc.prepareStudentReview("name,university_id,grade\nطالب نموذج,00007,98\nطالب آخر,00008,90".byteInputStream(),"csv")
  assertTrue(svc.importHistory().isEmpty())
  val selected=p.toggle(2)
  assertEquals(1,svc.commitStudentReview(selected))
  val b=svc.importHistory().single()
  assertEquals(2,b.totalCount);assertEquals(1,b.savedCount);assertEquals(1,b.rejectedCount)
  assertEquals(p.source!!.digest,b.sourceSha256)
  val item=db.dao().importItems(b.id).single()
  assertEquals(2,item.sourceRow);assertEquals(svc.students("00007").single().id,item.studentId)
  assertNull(item.candidateName);assertNull(item.candidateNumber)
  assertThrows(IllegalArgumentException::class.java){svc.commitStudentReview(selected)}
  assertEquals(1,svc.importHistory().size);assertEquals(1,svc.studentCount())
 }
 @Test fun catalogHistoryLinksActualCreatedRecord(){
  val p=svc.prepareCatalogReview("teacher\nدكتور نموذج".byteInputStream(),"csv",DraftKind.TEACHERS).selectValid()
  assertEquals(1,svc.commitCatalogReview(p))
  val b=svc.importHistory().single()
  assertEquals("TEACHERS",b.kind);assertEquals("COMMITTED",b.status)
  assertEquals(svc.teachers().single().id,db.dao().importItems(b.id).single().teacherId)
  assertThrows(IllegalArgumentException::class.java){svc.commitCatalogReview(p)}
  assertEquals(1,svc.importHistory().size)
 }
 @Test fun subgroupAndSubjectMembershipHistory(){
  val t=svc.createTerm("Term");val teacher=svc.addTeacher("Teacher");val subject=svc.addSubject(t.id,teacher.id,"Subject")
  val st=svc.addStudent("Synthetic","00001");val g=svc.addSubgroup(t.id,"A")
  svc.setSubgroupMember(g.id,st.id,true);assertEquals(st.id,svc.subgroupMembers(g.id).single().id)
  assertThrows(IllegalArgumentException::class.java){svc.setSubgroupMember(g.id,st.id,true)}
  svc.setSubgroupMember(g.id,st.id,false);svc.setSubgroupMember(g.id,st.id,true)
  assertEquals(2,db.dao().subgroupHistory(g.id).size)
  val rows=db.dao().subgroupHistory(g.id);assertTrue(rows[0].validUntil!!<=rows[1].validFrom)
  svc.setMembershipMode(subject.id,"EXPLICIT");svc.setSubjectMember(subject.id,st.id,"REGULAR")
  svc.setSubjectMember(subject.id,st.id,"CARRYOVER");assertEquals("CARRYOVER",svc.subjectMembers(subject.id).single().second)
  assertEquals(2,db.dao().membershipHistory(subject.id).size)
  svc.setSubjectMember(subject.id,st.id,null);assertTrue(svc.subjectMembers(subject.id).isEmpty())
  svc.archiveSubgroup(g.id);assertTrue(svc.subgroupMembers(g.id).isEmpty())
 }
 @Test fun roomArchiveAndScopeGuards(){
  val r=svc.addRoom("001");assertThrows(IllegalArgumentException::class.java){svc.addRoom("001")}
  val t=svc.createTerm("Term");val teacher=svc.addTeacher("Teacher");val subject=svc.addSubject(t.id,teacher.id,"Subject")
  val week=LocalDate.of(2026,12,5);val schedule=svc.newSchedule(t.id,week,false)
  svc.setRoomActive(r.id,false)
  assertThrows(IllegalArgumentException::class.java){svc.putLecture(schedule.id,null,subject.id,week,480,540,"001","SCHEDULED")}
  svc.setRoomActive(r.id,true);svc.putLecture(schedule.id,null,subject.id,week,480,540,"001","SCHEDULED")
  assertEquals(r.id,db.dao().lectureAssignments(svc.lectures(schedule.id).single().id).single().roomId)
  val second=svc.putLecture(schedule.id,null,subject.id,week,540,600,"001","SCHEDULED")
  val edited=svc.putLecture(schedule.id,second.id,subject.id,week,540,600," 001 ","SCHEDULED")
  assertEquals(r.id,db.dao().lectureAssignments(edited.id).single().roomId)
  assertEquals(1,svc.rooms().size)
  svc.approve(schedule.id);val revised=svc.reviseApproved(schedule.id)
  assertEquals(2,svc.lectures(revised.id).size)
  assertTrue(svc.lectures(revised.id).all{db.dao().lectureAssignments(it.id).single().roomId==r.id})
  assertEquals(1,svc.rooms().size)
  assertThrows(IllegalArgumentException::class.java){svc.setRoomActive(r.id,false)}
  val actor=svc.actor()!!;db.dao().updateUser(actor.copy(role=Rules.STUDENT))
  assertThrows(IllegalArgumentException::class.java){svc.addRoom("002")}
  assertThrows(IllegalArgumentException::class.java){svc.subgroups(t.id)}
  db.dao().updateUser(actor)
 }
 @Test fun membershipOverlapGuardAndLegacyWireFailsClosed(){
  val t=svc.createTerm("Term");val teacher=svc.addTeacher("Teacher");val subject=svc.addSubject(t.id,teacher.id,"Subject")
  val st=svc.addStudent("Synthetic","00001");val g=svc.addSubgroup(t.id,"A")
  svc.setSubgroupMember(g.id,st.id,true)
  val first=db.dao().subgroupHistory(g.id).single()
  assertThrows(android.database.sqlite.SQLiteConstraintException::class.java){db.dao().studentSubgroup(first.copy(validFrom=first.validFrom+1))}
  assertThrows(IllegalArgumentException::class.java){EnrollmentCatalog.export(db.dao(),svc.actor()!!.groupId,db.dao().user(st.userId)!!)}
  svc.setSubgroupMember(g.id,st.id,false)
  assertNotNull(EnrollmentCatalog.export(db.dao(),svc.actor()!!.groupId,db.dao().user(st.userId)!!))
  svc.setMembershipMode(subject.id,"EXPLICIT")
  assertThrows(IllegalArgumentException::class.java){EnrollmentCatalog.export(db.dao(),svc.actor()!!.groupId,db.dao().user(st.userId)!!)}
 }
 @Test fun multipleSubjectTeachersPreserveHistoryAndRejectLegacyExport(){
  val t=svc.createTerm("Term");val a=svc.addTeacher("Teacher A");val b=svc.addTeacher("Teacher B")
  val s=svc.addSubject(t.id,a.id,"Subject")
  svc.setAdditionalTeacher(s.id,b.id,true)
  assertEquals(setOf(a.id,b.id),svc.assignedTeachers(s.id).map{it.first.id}.toSet())
  assertEquals(a.id,svc.assignedTeachers(s.id).single{it.second}.first.id)
  assertThrows(IllegalArgumentException::class.java){svc.setAdditionalTeacher(s.id,a.id,false)}
  assertThrows(IllegalArgumentException::class.java){svc.updateSubject(s.id,b.id,"Subject",true)}
  assertThrows(IllegalArgumentException::class.java){EnrollmentCatalog.export(db.dao(),svc.actor()!!.groupId,db.dao().user(b.userId)!!)}
  svc.setAdditionalTeacher(s.id,b.id,false)
  assertEquals(a.id,svc.assignedTeachers(s.id).single().first.id)
  assertNotNull(db.dao().subjectTeachers(s.id).single{it.teacherId==b.id}.validUntil)
  svc.setAdditionalTeacher(s.id,b.id,true)
  assertEquals(2,db.dao().subjectTeachers(s.id).count{it.teacherId==b.id})
 }
 private fun syntheticXlsx(rows:List<List<String>>):ByteArray{
  val bytes=java.io.ByteArrayOutputStream()
  val xml=rows.mapIndexed{i,row->"<row r=\""+(i+1)+"\">"+row.mapIndexed{j,v->
   val ref=('A'.code+j).toChar().toString()+(i+1)
   "<c r=\""+ref+"\" t=\"inlineStr\"><is><t>"+v.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")+"</t></is></c>"
  }.joinToString("")+"</row>"}.joinToString("")
  val entries=mapOf(
   "xl/workbook.xml" to """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Synthetic" sheetId="1" r:id="rId1"/></sheets></workbook>""",
   "xl/_rels/workbook.xml.rels" to """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Target="worksheets/sheet1.xml"/></Relationships>""",
   "xl/worksheets/sheet1.xml" to """<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>"""+xml+"</sheetData></worksheet>")
  java.util.zip.ZipOutputStream(bytes).use{zip->entries.forEach{(n,v)->zip.putNextEntry(java.util.zip.ZipEntry(n));zip.write(v.toByteArray(Charsets.UTF_8));zip.closeEntry()}}
  return bytes.toByteArray()
 }
 @Test fun xlsxAllFourConfirmedImportPaths(){
  fun x(vararg rows:List<String>)=syntheticXlsx(rows.toList()).inputStream()
  val t=svc.createTerm("Term")
  val st=svc.prepareStudentReview(x(listOf("الاسم","الرقم الجامعي","grade"),listOf("طالب نموذج","00007","98")),"xlsx")
  assertEquals(1,svc.commitStudentReview(st.selectValid()))
  val teachers=svc.prepareCatalogReview(x(listOf("teacher"),listOf("دكتور نموذج")),"xlsx",DraftKind.TEACHERS)
  assertEquals(1,svc.commitCatalogReview(teachers.selectValid()))
  val subjects=svc.prepareCatalogReview(x(listOf("subject","teacher"),listOf("مادة نموذج","دكتور نموذج")),"xlsx",DraftKind.SUBJECTS,t.id)
  assertEquals(1,svc.commitCatalogReview(subjects.selectValid()))
  val w=LocalDate.of(2026,12,5);val s=svc.newSchedule(t.id,w,false)
  val lessons=svc.prepareCatalogReview(x(listOf("date","start","end","subject","teacher","room"),listOf(w.toString(),"08:00","09:00","مادة نموذج","دكتور نموذج","001")),"xlsx",DraftKind.TIMETABLE,t.id,s.id)
  assertEquals(1,svc.commitCatalogReview(lessons.selectValid()))
  assertEquals("00007",svc.students().single().universityId);assertEquals("001",svc.lectures(s.id).single().room)
  assertEquals("DRAFT",db.dao().schedule(s.id)!!.status)
  val batches=svc.importHistory();assertEquals(4,batches.size);assertTrue(batches.all{it.format=="xlsx"&&it.savedCount==1})
  assertEquals(setOf("STUDENTS","TEACHERS","SUBJECTS","TIMETABLE"),batches.map{it.kind}.toSet())
 }
 @Test fun advancedEnrollmentOnlyOwnMembershipAndTeacherRelations(){
  val term=svc.createTerm("Term");val a=svc.addTeacher("Teacher A");val b=svc.addTeacher("Teacher B")
  val s=svc.addSubject(term.id,a.id,"Subject");svc.setAdditionalTeacher(s.id,b.id,true)
  val first=svc.addStudent("Synthetic A","00001");val second=svc.addStudent("Synthetic B","00002")
  val g=svc.addSubgroup(term.id,"A")
  svc.setSubgroupMember(g.id,first.id,true);svc.setSubgroupMember(g.id,second.id,true)
  svc.setMembershipMode(s.id,"EXPLICIT");svc.setSubjectMember(s.id,first.id,"CARRYOVER");svc.setSubjectMember(s.id,second.id,"REGULAR")
  val (learner,device)=other();val c=svc.challengeText(first.userId,true);val proof=learner.proof(c).split("|")
  assertTrue(proof[3].startsWith("v3:"))
  assertThrows(IllegalArgumentException::class.java){svc.approveDevice(proof[0],proof[1],proof[2],proof[3].removePrefix("v3:"),false)}
  val grant=svc.approveDevice(proof[0],proof[1],proof[2],proof[3],false)
  assertTrue(grant.startsWith("HADER-GRANT-v3|"))
  val pieces=grant.split("|")
  assertThrows(Exception::class.java){device.decryptGrant(pieces[1],pieces[2],pieces[3],pieces[4])}
  val payload=org.json.JSONObject(device.decryptGrant(pieces[1],pieces[2],pieces[3],pieces[4],pieces[0]))
  val cat=payload.getJSONObject("catalog")
  assertEquals(0,cat.getJSONArray("students").length())
  assertEquals(first.id,cat.getJSONArray("subjectMembers").getJSONObject(0).getString("studentId"))
  assertEquals(1,cat.getJSONArray("subjectMembers").length());assertEquals(1,cat.getJSONArray("subgroupMembers").length())
  assertEquals(2,cat.getJSONArray("subjectTeachers").length())
  learner.acceptGrant(grant,proof[0],svc.ownerFingerprint())
  val remote=extraDbs.last().dao()
  assertEquals("EXPLICIT",remote.subject(s.id)!!.membershipMode);assertEquals("CARRYOVER",remote.membershipHistory(s.id).single().enrollmentType)
  assertEquals(first.id,remote.subgroupHistory(g.id).single().studentId);assertNull(remote.student(second.id))
  assertEquals(setOf(a.id,b.id),remote.subjectTeachers(s.id).map{it.teacherId}.toSet())
 }
 @Test fun repairAlreadyInstalledSchema4RoomTriggers(){
  val ctx=InstrumentationRegistry.getInstrumentation().targetContext
  val name="hader-trigger-qa-"+java.util.UUID.randomUUID()+".db"
  val alias="hader.qa."+java.util.UUID.randomUUID();testAliases.add(alias);val identity=DeviceIdentity(alias)
  fun open()=Room.databaseBuilder(ctx,HaderDatabase::class.java,name).addCallback(SchemaFour.CALLBACK).build()
  try{
   val first=open()
   val ids=try{
    val local=Administration(first,identity);local.createGroup("QA","Owner")
    val term=local.createTerm("Term");val teacher=local.addTeacher("Teacher");val subject=local.addSubject(term.id,teacher.id,"Subject")
    val w=LocalDate.of(2026,12,5);val draft=local.newSchedule(term.id,w,false);val room=local.addRoom("001")
    val raw=first.openHelper.writableDatabase
    val oldSql=raw.query("SELECT sql FROM sqlite_master WHERE name='hader_lecture_assignment_insert'").use{it.moveToFirst();it.getString(0)}
    val fixedSuffix=" AND NOT EXISTS(SELECT 1 FROM Rooms existing WHERE existing.groupId=t.groupId AND existing.labelKey=trim(NEW.room))"
    assertTrue(oldSql.contains(fixedSuffix))
    raw.execSQL("DROP TRIGGER hader_lecture_assignment_insert")
    raw.execSQL(oldSql.replace("INSERT INTO Rooms SELECT","INSERT OR IGNORE INTO Rooms SELECT").replace(fixedSuffix,""))
    listOf(subject.id,draft.id,room.id)
   }finally{first.close()}
   val reopened=open()
   try{
    val local=Administration(reopened,identity);val w=LocalDate.of(2026,12,5)
    val lesson=local.putLecture(ids[1],null,ids[0],w,480,540,"001","SCHEDULED")
    assertEquals(ids[2],reopened.dao().lectureAssignments(lesson.id).single().roomId)
    assertEquals(1,local.rooms().size)
   }finally{reopened.close()}
  }finally{ctx.deleteDatabase(name)}
 }
 // Synthetic fixture only: advanced authoring is intentionally not exposed by the service.
 private fun addExtraAssignment(lecture:Lecture,teacher:Teacher){
  db.openHelper.writableDatabase.execSQL(
   "INSERT INTO LectureAssignments(id,lectureId,teacherId,roomId,subgroupId,teacherLabelSnapshot,roomLabelSnapshot,subgroupLabelSnapshot) VALUES(?,?,?,NULL,NULL,?,NULL,NULL)",
   arrayOf("qa-extra-"+lecture.id,lecture.id,teacher.id,teacher.name))
 }
 @Test fun bothCopyPathsRejectAdvancedSourceWithoutPartialDraft(){
  val d=db.dao();val term=svc.createTerm("Term");val teacher=svc.addTeacher("Teacher");val extra=svc.addTeacher("Extra")
  val subject=svc.addSubject(term.id,teacher.id,"Subject");val week=LocalDate.of(2026,12,5)
  val original=svc.newSchedule(term.id,week,false)
  val first=svc.putLecture(original.id,null,subject.id,week,480,540,"Room A","SCHEDULED")
  val second=svc.putLecture(original.id,null,subject.id,week,540,600,"Room B","SCHEDULED")
  svc.approve(original.id)
  addExtraAssignment(second,extra)
  val oldSchedule=d.schedule(original.id)!!
  val oldLectures=d.lectures(original.id)
  assertEquals(listOf(first.id,second.id),oldLectures.map{it.id})
  val oldAssignments=oldLectures.associate{it.id to d.lectureAssignments(it.id)}
  assertEquals(1,oldAssignments.getValue(first.id).size)
  assertEquals(2,oldAssignments.getValue(second.id).size)
  val schedulesBefore=d.schedules(term.id)
  val auditBefore=svc.auditLogs()
  fun assertUnchanged(){
   assertEquals(schedulesBefore,d.schedules(term.id))
   assertEquals(oldSchedule,d.schedule(original.id))
   assertEquals(oldLectures,d.lectures(original.id))
   assertEquals(oldAssignments,oldLectures.associate{it.id to d.lectureAssignments(it.id)})
   assertEquals(auditBefore,svc.auditLogs())
   assertEquals(listOf(oldSchedule),d.approvedForGroup(svc.actor()!!.groupId,week.toString()))
   assertTrue(d.approvedForGroup(svc.actor()!!.groupId,week.plusDays(7).toString()).isEmpty())
  }
  val revisionError=assertThrows(IllegalArgumentException::class.java){svc.reviseApproved(original.id)}
  assertEquals("تعيين المحاضرة غير مدعوم",revisionError.message)
  assertUnchanged()
  val weekError=assertThrows(IllegalArgumentException::class.java){svc.newSchedule(term.id,week.plusDays(7),true)}
  assertEquals("تعيين المحاضرة غير مدعوم",weekError.message)
  assertUnchanged()
 }
 @Test fun approvalRollbackWhenSecondAssignmentIsInvalid(){
  val d=db.dao();val term=svc.createTerm("Term");val teacher=svc.addTeacher("Teacher before");val extra=svc.addTeacher("Extra")
  val subject=svc.addSubject(term.id,teacher.id,"Subject before");val week=LocalDate.of(2026,12,5)
  val original=svc.newSchedule(term.id,week,false)
  svc.putLecture(original.id,null,subject.id,week,480,540,"Room A","SCHEDULED")
  svc.putLecture(original.id,null,subject.id,week,540,600,"Room B","SCHEDULED")
  svc.approve(original.id)
  val draft=svc.reviseApproved(original.id)
  val ordered=d.lectures(draft.id)
  assertEquals(listOf(480,540),ordered.map{it.startMinute})
  assertFalse(Rules.overlap(ordered[0].startMinute,ordered[0].endMinute,ordered[1].startMinute,ordered[1].endMinute))
  val first=ordered[0];val second=ordered[1]
  addExtraAssignment(second,extra)
  // Change both live labels after the draft was copied; the first freeze must write different values.
  svc.updateSubject(subject.id,teacher.id,"Subject after",true)
  svc.updateTeacher(teacher.id,"Teacher after")
  val draftBefore=d.schedule(draft.id)!!
  val oldSchedule=d.schedule(original.id)!!
  val oldLectures=d.lectures(original.id)
  val oldAssignments=oldLectures.associate{it.id to d.lectureAssignments(it.id)}
  val draftLectures=d.lectures(draft.id)
  val draftAssignments=draftLectures.associate{it.id to d.lectureAssignments(it.id)}
  assertEquals("DRAFT",draftBefore.status);assertNull(draftBefore.approvedAt)
  assertEquals("Subject before",first.subjectLabelSnapshot)
  assertEquals("Teacher before",draftAssignments.getValue(first.id).single().teacherLabelSnapshot)
  assertEquals("Subject after",d.subject(subject.id)!!.name)
  assertEquals("Teacher after",d.teacher(teacher.id)!!.name)
  assertEquals(2,draftAssignments.getValue(second.id).size)
  val auditBefore=svc.auditLogs()
  val failure=assertThrows(IllegalArgumentException::class.java){svc.approve(draft.id)}
  assertEquals("تعيين المحاضرة غير مدعوم",failure.message)
  assertEquals(draftBefore,d.schedule(draft.id))
  assertEquals("DRAFT",d.schedule(draft.id)!!.status);assertNull(d.schedule(draft.id)!!.approvedAt)
  assertEquals(draftLectures,d.lectures(draft.id))
  assertEquals(draftAssignments,draftLectures.associate{it.id to d.lectureAssignments(it.id)})
  assertEquals(oldSchedule,d.schedule(original.id));assertEquals("APPROVED",d.schedule(original.id)!!.status)
  assertEquals(oldLectures,d.lectures(original.id))
  assertEquals(oldAssignments,oldLectures.associate{it.id to d.lectureAssignments(it.id)})
  assertEquals(listOf(oldSchedule),d.approvedForGroup(svc.actor()!!.groupId,week.toString()))
  assertEquals(auditBefore,svc.auditLogs())
 }
 @Test fun approvalRechecksInactiveSubjectTeacherAndRoomAtomically(){
  val d=db.dao();val term=svc.createTerm("Term");val teacher=svc.addTeacher("Teacher")
  val retained=svc.addSubject(term.id,teacher.id,"Retained course")
  val archived=svc.addSubject(term.id,teacher.id,"Course to archive")
  val room=svc.addRoom("Room B");val week=LocalDate.of(2026,12,5)
  val original=svc.newSchedule(term.id,week,false)
  svc.putLecture(original.id,null,retained.id,week,480,540,"Room A","SCHEDULED")
  svc.putLecture(original.id,null,archived.id,week,540,600,"Room B","SCHEDULED")
  svc.approve(original.id)
  val draft=svc.reviseApproved(original.id)
  svc.updateSubject(retained.id,teacher.id,"New live label",true)
  fun rejects(message:String){
   val previous=d.schedule(original.id)!!;val pending=d.schedule(draft.id)!!
   val originalRows=d.lectures(original.id);val pendingRows=d.lectures(draft.id)
   val assignments=(originalRows+pendingRows).associate{it.id to d.lectureAssignments(it.id)}
   val audit=svc.auditLogs()
   assertEquals(message,assertThrows(IllegalArgumentException::class.java){svc.approve(draft.id)}.message)
   assertEquals(previous,d.schedule(original.id));assertEquals("APPROVED",previous.status)
   assertEquals(pending,d.schedule(draft.id));assertNull(pending.approvedAt)
   assertEquals(originalRows,d.lectures(original.id));assertEquals(pendingRows,d.lectures(draft.id))
   assertEquals(assignments,(originalRows+pendingRows).associate{it.id to d.lectureAssignments(it.id)})
   assertEquals(listOf(previous),d.approvedForGroup(svc.actor()!!.groupId,week.toString()))
   assertEquals(audit,svc.auditLogs())
  }
  svc.updateSubject(archived.id,teacher.id,archived.name,false)
  rejects("المادة مؤرشفة")
  svc.updateSubject(archived.id,teacher.id,archived.name,true)
  d.updateTeacher(teacher.copy(active=false));rejects("الدكتور غير صالح")
  d.updateTeacher(teacher)
  // Simulate an inactive catalog row introduced outside the current room editor.
  // The editor already refuses to archive a room in use; approval must still recheck.
  d.updateRoom(room.copy(active=false));rejects("القاعة مؤرشفة")
  d.updateRoom(room)
  svc.approve(draft.id)
  assertEquals("APPROVED",d.schedule(draft.id)!!.status)
  assertEquals("SUPERSEDED",d.schedule(original.id)!!.status)
 }
 @Test fun cancelledLectureMayRetainArchivedResourcesAtApproval(){
  val d=db.dao();val term=svc.createTerm("Term");val teacher=svc.addTeacher("Teacher")
  val subject=svc.addSubject(term.id,teacher.id,"Cancelled course")
  val room=svc.addRoom("Archived room");val week=LocalDate.of(2026,12,5)
  val original=svc.newSchedule(term.id,week,false)
  val originalLecture=svc.putLecture(original.id,null,subject.id,week,480,540,room.label,"SCHEDULED")
  svc.approve(original.id)
  val draft=svc.reviseApproved(original.id)
  val copied=d.lectures(draft.id).single()
  svc.putLecture(draft.id,copied.id,subject.id,week,480,540,room.label,"CANCELLED")
  svc.updateSubject(subject.id,teacher.id,subject.name,false)
  d.updateTeacher(teacher.copy(active=false));d.updateRoom(room.copy(active=false))
  svc.approve(draft.id)
  assertEquals("APPROVED",d.schedule(draft.id)!!.status)
  assertEquals("CANCELLED",d.lecture(copied.id)!!.status)
  assertEquals("SCHEDULED",d.lecture(originalLecture.id)!!.status)
  assertEquals(subject.name,d.lecture(copied.id)!!.subjectLabelSnapshot)
  assertEquals(room.label,d.lectureAssignments(copied.id).single().roomLabelSnapshot)
 }
 @Test fun approvalFreezesSubjectLabelsAndTimeAcrossRevisions(){
  val t=svc.createTerm("Term");val teacher=svc.addTeacher("Original teacher")
  val sub=svc.addSubject(t.id,teacher.id,"Original label");val week=LocalDate.of(2026,12,5)
  val d=db.dao();val s=svc.newSchedule(t.id,week,false)
  val l=svc.putLecture(s.id,null,sub.id,week,480,540,"Room A","SCHEDULED")
  svc.putLecture(s.id,l.id,sub.id,week,490,550,"Room A","SCHEDULED")
  assertEquals("Original label",d.lecture(l.id)!!.subjectLabelSnapshot)
  assertNull(d.schedule(s.id)!!.approvedAt)
  svc.updateSubject(sub.id,teacher.id,"Approved label",true)
  svc.updateTeacher(teacher.id,"Approved teacher")
  svc.approve(s.id)
  val original=d.schedule(s.id)!!
  val originalLecture=d.lecture(l.id)!!
  val originalAssignment=d.lectureAssignments(l.id).single()
  assertNotNull(original.approvedAt)
  assertEquals(original.updatedAt,original.approvedAt)
  assertEquals("Approved label",originalLecture.subjectLabelSnapshot)
  assertEquals("Approved teacher",originalAssignment.teacherLabelSnapshot)
  assertEquals("Room A",originalAssignment.roomLabelSnapshot)
  svc.updateSubject(sub.id,teacher.id,"Next label",true)
  svc.updateTeacher(teacher.id,"Next teacher")
  val revised=svc.reviseApproved(s.id)
  val copied=d.lectures(revised.id).single()
  assertNull(d.schedule(revised.id)!!.approvedAt)
  assertNotEquals(originalLecture.id,copied.id)
  assertEquals(originalLecture.logicalId,copied.logicalId)
  svc.putLecture(revised.id,copied.id,sub.id,week,500,560,"Room B","SCHEDULED")
  assertEquals(original,d.schedule(s.id))
  assertEquals(originalLecture,d.lecture(l.id))
  assertEquals(originalAssignment,d.lectureAssignments(l.id).single())
  assertEquals(0,d.freezeLectureSubject(l.id,s.id,"Invalid"))
  assertEquals(0,d.freezeAssignmentLabels(originalAssignment.id,l.id,"Invalid","Invalid"))
  svc.approve(revised.id)
  val latest=d.schedule(revised.id)!!
  assertNotNull(latest.approvedAt)
  assertEquals(latest.updatedAt,latest.approvedAt)
  assertEquals("Next label",d.lecture(copied.id)!!.subjectLabelSnapshot)
  assertEquals("Next teacher",d.lectureAssignments(copied.id).single().teacherLabelSnapshot)
  assertEquals("Room B",d.lectureAssignments(copied.id).single().roomLabelSnapshot)
  assertEquals(original.copy(status="SUPERSEDED"),d.schedule(s.id))
  assertEquals(originalLecture,d.lecture(l.id))
  assertEquals(originalAssignment,d.lectureAssignments(l.id).single())
  assertEquals(0,d.freezeLectureSubject(l.id,s.id,"Invalid"))
  assertEquals(0,d.freezeAssignmentLabels(originalAssignment.id,l.id,"Invalid","Invalid"))
 }
 @Test fun academicSplitAssignmentsApproveCopyAndRejectLegacyWire(){
  val d=db.dao();val a=svc.actor()!!;val term=svc.createTerm("Term")
  val t1=svc.addTeacher("One");val t2=svc.addTeacher("Two");val t3=svc.addTeacher("Three")
  val sub=svc.addSubject(term.id,t1.id,"Subject");svc.setAdditionalTeacher(sub.id,t2.id,true);svc.setAdditionalTeacher(sub.id,t3.id,true)
  val r1=svc.addRoom("A");val r2=svc.addRoom("B");val r3=svc.addRoom("C")
  val g1=svc.addSubgroup(term.id,"G1");val g2=svc.addSubgroup(term.id,"G2")
  val s1=svc.addStudent("One","00001");val s2=svc.addStudent("Two","00002")
  svc.setSubgroupMember(g1.id,s1.id,true);svc.setSubgroupMember(g2.id,s2.id,true)
  val week=Rules.week(LocalDate.now());val schedule=svc.newSchedule(term.id,week,false)
  val l1=svc.putLecture(schedule.id,null,sub.id,week,480,540,"A","SCHEDULED",t1.id)
  val l2=svc.putLecture(schedule.id,null,sub.id,week,480,540,"C","SCHEDULED",t3.id)
  svc.configureAcademicAssignments(a.id,l1.id,listOf(AcademicAssignmentChoice(t1.id,r1.id,g1.id),AcademicAssignmentChoice(t2.id,r2.id,g1.id)),"EXAM")
  svc.configureAcademicAssignments(a.id,l2.id,listOf(AcademicAssignmentChoice(t3.id,r3.id,g2.id)),"LECTURE")
  svc.setSubgroupMember(g2.id,s1.id,true)
  assertThrows(IllegalArgumentException::class.java){svc.approve(schedule.id)}
  assertNull(d.schedule(schedule.id)!!.approvedAt)
  svc.setSubgroupMember(g2.id,s1.id,false)
  // Boundary may be one millisecond in the future after rapid synthetic writes.
  Thread.sleep(5)
  svc.approve(schedule.id)
  val historical=d.lectureAssignments(l1.id)
  assertEquals(2,historical.size);assertTrue(historical.all{it.subgroupLabelSnapshot=="G1"})
  val revision=svc.reviseApproved(schedule.id)
  val copied=svc.lectures(revision.id).first{it.logicalId==l1.logicalId}
  assertEquals("EXAM",copied.eventType);assertEquals(2,d.lectureAssignments(copied.id).size)
  assertEquals(historical,d.lectureAssignments(l1.id))
  assertThrows(IllegalArgumentException::class.java){svc.configureAcademicAssignments(a.id,l1.id,listOf(AcademicAssignmentChoice(t1.id,r1.id,g1.id)),"LECTURE")}
  val remote=other().first;val proof=remote.proof(svc.challengeText(s1.userId,historical=true)).split("|")
  assertThrows(IllegalArgumentException::class.java){svc.approveDevice(proof[0],proof[1],proof[2],proof[3],false)}
  assertFalse(d.challenge(proof[0])!!.consumed)
 }
 @Test fun v6AdvancedEnrollmentFiltersAssignmentsAndRejectsTampering(){
  val d=db.dao();val a=svc.actor()!!;val term=svc.createTerm("Term");svc.setGroupConfiguration("Program","Level")
  val t1=svc.addTeacher("One");val t2=svc.addTeacher("Two");val t3=svc.addTeacher("Three")
  val sub=svc.addSubject(term.id,t1.id,"Subject");svc.setAdditionalTeacher(sub.id,t2.id,true);svc.setAdditionalTeacher(sub.id,t3.id,true)
  svc.setMembershipMode(sub.id,"ALL_GROUP")
  val r1=svc.addRoom("A");val r2=svc.addRoom("B");val r3=svc.addRoom("C")
  val g1=svc.addSubgroup(term.id,"G1");val g2=svc.addSubgroup(term.id,"G2")
  val s1=svc.addStudent("One","00001");val s2=svc.addStudent("Two","00002")
  svc.setSubgroupMember(g1.id,s1.id,true);svc.setSubgroupMember(g2.id,s2.id,true)
  val week=Rules.week(LocalDate.now());val schedule=svc.newSchedule(term.id,week,false)
  val l1=svc.putLecture(schedule.id,null,sub.id,week,480,540,"A","SCHEDULED",t1.id)
  val l2=svc.putLecture(schedule.id,null,sub.id,week,480,540,"C","SCHEDULED",t3.id)
  svc.configureAcademicAssignments(a.id,l1.id,listOf(AcademicAssignmentChoice(t1.id,r1.id,g1.id),AcademicAssignmentChoice(t2.id,r2.id,g1.id)),"EXAM")
  svc.configureAcademicAssignments(a.id,l2.id,listOf(AcademicAssignmentChoice(t3.id,r3.id,g2.id)),"LECTURE")
  svc.approve(schedule.id);val snapshots=d.lectureAssignments(l1.id)
  svc.updateTeacher(t1.id,"Renamed")
  val (remote,device)=other();val target=extraDbs.last().dao()
  val ctx=svc.challengeText(s1.userId,assignmentWire=true);val p=remote.proof(ctx).split("|")
  val downgraded="HADER-ENROLL-v5|"+ctx.split("|").take(4).joinToString("|")+"|"+ctx.split("|")[5]+"|"+p[1]+"|"+p[2]
  assertThrows(IllegalArgumentException::class.java){svc.approveDevice(p[0],p[1],p[2],"v5:"+device.sign(downgraded),false)}
  val grant=svc.approveDevice(p[0],p[1],p[2],p[3],false);assertTrue(grant.startsWith("HADER-GRANT-v6|"))
  val parts=grant.split("|");val plain=device.decryptGrant(parts[1],parts[2],parts[3],parts[4],parts[0])
  fun forged(change:(org.json.JSONObject)->Unit):String{
   val j=org.json.JSONObject(plain);change(j)
   val encrypted=DeviceIdentity.encryptGrant(key.publicKey,device.publicKey,device.encryptionKey,j.toString(),"HADER-GRANT-v6")
   return encrypted+"|"+key.sign(encrypted)
  }
  fun reject(token:String){
   assertThrows(Exception::class.java){remote.acceptGrant(token,p[0],svc.ownerFingerprint(),ctx)}
   assertNull(remote.actor());assertNull(target.group(a.groupId));assertNull(target.binding(s1.userId))
  }
  reject(grant+"x")
  reject(forged{it.getJSONObject("catalog").getJSONArray("subgroupMembers").getJSONObject(0).put("validUntil",0)})
  reject(forged{it.getJSONObject("catalog").getJSONArray("assignments").getJSONObject(0).put("subgroupId",g2.id)})
  reject(forged{it.getJSONObject("catalog").getJSONArray("assignments").getJSONObject(0).put("roomId","foreign")})
  remote.acceptGrant(grant,p[0],svc.ownerFingerprint(),ctx)
  assertEquals(listOf(l1.id),remote.lectures(schedule.id).map{it.id})
  assertEquals(snapshots,target.lectureAssignments(l1.id))
  assertEquals("EXAM",target.lecture(l1.id)!!.eventType);assertNull(target.lecture(l2.id));assertNull(target.subgroup(g2.id));assertNull(target.student(s2.id))
  assertEquals("Program",target.group(a.groupId)!!.program)
  assertThrows(IllegalArgumentException::class.java){remote.acceptGrant(grant,p[0],svc.ownerFingerprint(),ctx)}
  val (teacherRemote,_)=other();val tc=svc.challengeText(t2.userId,assignmentWire=true);val tp=teacherRemote.proof(tc).split("|")
  teacherRemote.acceptGrant(svc.approveDevice(tp[0],tp[1],tp[2],tp[3],false),tp[0],svc.ownerFingerprint(),tc)
  val teacherTarget=extraDbs.last().dao()
  assertEquals(listOf(l1.id),teacherRemote.lectures(schedule.id).map{it.id})
  assertEquals(t2.id,teacherTarget.lectureAssignments(l1.id).single().teacherId);assertNull(teacherTarget.lecture(l2.id))
  assertNull(teacherTarget.student(s1.id));assertTrue(teacherTarget.subgroupHistory(g1.id).isEmpty())
  val deputy=svc.createDeputy("Directory",setOf("STUDENTS","SCHEDULES"))
  val (deputyRemote,_)=other();val dc=svc.challengeText(deputy.id,assignmentWire=true);val dp=deputyRemote.proof(dc).split("|")
  deputyRemote.acceptGrant(svc.approveDevice(dp[0],dp[1],dp[2],dp[3],false),dp[0],svc.ownerFingerprint(),dc)
  assertEquals(setOf(l1.id,l2.id),deputyRemote.lectures(schedule.id).map{it.id}.toSet());assertFalse(deputyRemote.canManage("TEACHERS"))
  assertEquals(setOf(s1.id,s2.id),deputyRemote.students().map{it.id}.toSet())
 }
 @Test fun groupConfigurationOwnerOnlyAndRetained(){
  val a=svc.actor()!!;svc.setGroupConfiguration("برنامج","المستوى الثاني")
  assertEquals("برنامج",svc.groupConfiguration().program);assertEquals("المستوى الثاني",svc.groupConfiguration().level)
  db.dao().updateUser(a.copy(role=Rules.STUDENT))
  assertThrows(IllegalArgumentException::class.java){svc.setGroupConfiguration("Other","Other")}
  db.dao().updateUser(a);assertEquals("برنامج",svc.groupConfiguration().program)
 }
 @Test fun scheduleAndHistory(){val t=svc.createTerm("Term");val teacher=svc.addTeacher("Teacher");val sub=svc.addSubject(t.id,teacher.id,"Subject");val w=LocalDate.of(2026,12,5);val s=svc.newSchedule(t.id,w,false);svc.putLecture(s.id,null,sub.id,w,480,540,"","SCHEDULED");svc.putLecture(s.id,null,sub.id,w,500,600,"","MAKEUP");assertThrows(IllegalArgumentException::class.java){svc.approve(s.id)};val second=svc.lectures(s.id).last();svc.putLecture(s.id,second.id,sub.id,w,500,600,"","CANCELLED");svc.approve(s.id);val next=svc.newSchedule(t.id,w.plusDays(7),true);assertEquals(1,svc.lectures(next.id).size);svc.archiveTerm(t.id);assertEquals("ARCHIVED",svc.terms().single().status);assertTrue(svc.auditLogs().any{it.operation=="ARCHIVE_TERM"})}
 @Test fun rejectionAndDelegation(){val student=svc.addStudent("Synthetic student","001");val c=svc.challenge(student.userId);assertThrows(IllegalArgumentException::class.java){svc.approveDevice(c.id,key.publicKey,key.encryptionKey,"invalid",false)};val d=svc.createDeputy("Deputy",setOf("STUDENTS"));assertTrue(d.active);svc.revokeDeputy(d.id);assertFalse(svc.admins().single().active)}
 @Test fun persistenceAfterClose(){val name="phase2-test-"+java.util.UUID.randomUUID()+".db";try{val disk=Room.databaseBuilder(context,HaderDatabase::class.java,name).build();val s=Administration(disk,key);s.createGroup("Persist","Owner");s.addStudent("Saved","0001");disk.close();val reopened=Room.databaseBuilder(context,HaderDatabase::class.java,name).build();try{assertEquals("Saved",Administration(reopened,key).students().single().name)}finally{reopened.close()}}finally{context.deleteDatabase(name)}}
 @Test fun foreignKeyEnforced(){assertThrows(android.database.sqlite.SQLiteConstraintException::class.java){db.dao().student(Student("bad","missing","missing","Bad","001",true))}}
 @Test fun actualRoleDenial(){val d=db.dao();val a=svc.actor()!!;val g=a.groupId;d.updateUser(a.copy(role=Rules.STUDENT));assertThrows(IllegalArgumentException::class.java){svc.students()};assertThrows(IllegalArgumentException::class.java){svc.createDeputy("No",setOf("STUDENTS"))};assertThrows(IllegalArgumentException::class.java){svc.auditLogs()};assertEquals(g,svc.actor()!!.groupId)}
 @Test fun signedEncryptedEnrollmentAndReplay(){
  val s=svc.addStudent("Synthetic","0007")
  val t=svc.createTerm("Term");val teacher=svc.addTeacher("Teacher");val sub=svc.addSubject(t.id,teacher.id,"Subject")
  val w=Rules.week(LocalDate.now());val schedule=svc.newSchedule(t.id,w,false);svc.putLecture(schedule.id,null,sub.id,w,480,540,"","SCHEDULED");svc.approve(schedule.id)
  val (learner,device)=other();val c=svc.challengeText(s.userId);val proof=learner.proof(c).split("|")
  val grant=svc.approveDevice(proof[0],proof[1],proof[2],proof[3],false)
  assertThrows(IllegalArgumentException::class.java){learner.acceptGrant(grant,proof[0],"00")}
  assertThrows(IllegalArgumentException::class.java){learner.acceptGrant(grant,"wrong",svc.ownerFingerprint())}
  val joined=learner.acceptGrant(grant,proof[0],svc.ownerFingerprint())
  assertEquals(Rules.STUDENT,joined.role);assertEquals("0007",learner.myStudent()!!.universityId)
  assertEquals(1,learner.lectures(learner.schedules(t.id).single().id).size)
  assertThrows(IllegalArgumentException::class.java){learner.students()}
  assertThrows(IllegalArgumentException::class.java){learner.acceptGrant(grant,proof[0],svc.ownerFingerprint())}
  assertThrows(IllegalArgumentException::class.java){svc.approveDevice(proof[0],proof[1],proof[2],proof[3],false)}
  val (replacement,_)=other();val c2=svc.challengeText(s.userId);val p2=replacement.proof(c2).split("|")
  assertThrows(IllegalArgumentException::class.java){svc.approveDevice(p2[0],p2[1],p2[2],p2[3],false)}
  val g2=svc.approveDevice(p2[0],p2[1],p2[2],p2[3],true)
  replacement.acceptGrant(g2,p2[0],svc.ownerFingerprint())
  val rev=svc.signedRevocations(s.userId).single();assertTrue(rev.contains(device.publicKey))
  val rp=rev.split("|");assertTrue(DeviceIdentity.verify(key.publicKey,rp.dropLast(1).joinToString("|"),rp.last()))
 }
 @Test fun teacherOnlyAssignedSubjects(){
  val t=svc.createTerm("Term");val a=svc.addTeacher("A");val b=svc.addTeacher("B");val sa=svc.addSubject(t.id,a.id,"A class");val sb=svc.addSubject(t.id,b.id,"B class")
  val w=Rules.week(LocalDate.now());val sched=svc.newSchedule(t.id,w,false);svc.putLecture(sched.id,null,sa.id,w,480,540,"","SCHEDULED");svc.putLecture(sched.id,null,sb.id,w,540,600,"","SCHEDULED");svc.approve(sched.id)
  val (teacher,_)=other();val c=svc.challengeText(a.userId);val p=teacher.proof(c).split("|");teacher.acceptGrant(svc.approveDevice(p[0],p[1],p[2],p[3],false),p[0],svc.ownerFingerprint())
  assertEquals(listOf(sa.id),teacher.subjects(t.id).map{it.id});assertEquals(listOf(sa.id),teacher.lectures(sched.id).map{it.subjectId})
  assertThrows(IllegalArgumentException::class.java){teacher.students()}
 }
 @Test fun studentCsvTemplateRechecksDelegationAndNeverChangesRecords(){
  val owner=svc.actor()!!
  val ownerScope=svc.studentCsvTemplateScope(owner.id)
  assertEquals(ImportScope(owner.id,owner.groupId),ownerScope)
  assertThrows(IllegalArgumentException::class.java){svc.studentCsvTemplateScope("not-owner")}
  assertThrows(IllegalArgumentException::class.java){svc.studentCsvTemplateBytes(ownerScope.copy(groupId="stale"))}
  assertThrows(IllegalArgumentException::class.java){svc.studentCsvTemplateBytes(ownerScope.copy(actorId="stale"))}
  fun bindDeputy(permission:String):Pair<Administration,User>{
   val deputy=svc.createDeputy("Synthetic "+permission,setOf(permission))
   val (remote,_)=other()
   val proof=remote.proof(svc.challengeText(deputy.id)).split("|")
   val grant=svc.approveDevice(proof[0],proof[1],proof[2],proof[3],false)
   return remote to remote.acceptGrant(grant,proof[0],svc.ownerFingerprint())
  }
  val (allowed,allowedDeputy)=bindDeputy("STUDENTS")
  val (limited,limitedDeputy)=bindDeputy("SCHEDULES")
  val allowedScope=allowed.studentCsvTemplateScope(allowedDeputy.id)
  val before=Triple(svc.students(),svc.importHistory(),svc.auditLogs())
  assertEquals("name,university_id\r\n",svc.studentCsvTemplateBytes(ownerScope).toString(Charsets.UTF_8))
  assertEquals("name,university_id\r\n",allowed.studentCsvTemplateBytes(allowedScope).toString(Charsets.UTF_8))
  assertThrows(IllegalArgumentException::class.java){limited.studentCsvTemplateScope(limitedDeputy.id)}
  assertThrows(IllegalArgumentException::class.java){
   limited.studentCsvTemplateBytes(ImportScope(limitedDeputy.id,limitedDeputy.groupId))
  }
  val format=StudentTemplateFormat.XLSX
  val ownerXlsx=svc.studentCsvTemplateBytes(ownerScope,format)
  val deputyXlsx=allowed.studentCsvTemplateBytes(allowedScope,format)
  assertArrayEquals(ownerXlsx,deputyXlsx)
  assertTrue(StudentImport.candidates(ownerXlsx.inputStream(),"xlsx").isEmpty())
  assertThrows(IllegalArgumentException::class.java){svc.studentCsvTemplateBytes(ownerScope.copy(groupId="stale"),format)}
  assertThrows(IllegalArgumentException::class.java){svc.studentCsvTemplateBytes(ownerScope.copy(actorId="stale"),format)}
  assertThrows(IllegalArgumentException::class.java){
   limited.studentCsvTemplateBytes(ImportScope(limitedDeputy.id,limitedDeputy.groupId),format)
  }
  val pdf=StudentTemplateFormat.PDF
  val ownerPdf=svc.studentCsvTemplateBytes(ownerScope,pdf)
  val deputyPdf=allowed.studentCsvTemplateBytes(allowedScope,pdf)
  assertTrue(ownerPdf.size>1024)
  assertTrue(deputyPdf.size>1024)
  assertTrue(ownerPdf.copyOfRange(0,5).contentEquals("%PDF-".toByteArray(Charsets.US_ASCII)))
  assertTrue(deputyPdf.copyOfRange(0,5).contentEquals("%PDF-".toByteArray(Charsets.US_ASCII)))
  assertThrows(IllegalArgumentException::class.java){svc.studentCsvTemplateBytes(ownerScope.copy(groupId="stale"),pdf)}
  assertThrows(IllegalArgumentException::class.java){svc.studentCsvTemplateBytes(ownerScope.copy(actorId="stale"),pdf)}
  assertThrows(IllegalArgumentException::class.java){
   limited.studentCsvTemplateBytes(ImportScope(limitedDeputy.id,limitedDeputy.groupId),pdf)
  }
  assertEquals(before,Triple(svc.students(),svc.importHistory(),svc.auditLogs()))
 }
 @Test fun scopedDeputyAndPendingTransfer(){
  val t=svc.createTerm("Term");val a=svc.addTeacher("A");val sa=svc.addSubject(t.id,a.id,"A class");val sb=svc.addSubject(t.id,a.id,"B class")
  val deputy=svc.createDeputy("Deputy",setOf("SCHEDULES"),sa.id);val (remote,_)=other()
  val c=svc.challengeText(deputy.id);val p=remote.proof(c).split("|");remote.acceptGrant(svc.approveDevice(p[0],p[1],p[2],p[3],false),p[0],svc.ownerFingerprint())
  assertTrue(remote.canManage("SCHEDULES"));assertFalse(remote.canManage("STUDENTS"));assertFalse(remote.canApproveSchedule())
  assertEquals(listOf(sa.id),remote.subjects(t.id).map{it.id})
  val w=Rules.week(LocalDate.now());val schedule=remote.newSchedule(t.id,w,false);remote.putLecture(schedule.id,null,sa.id,w,480,540,"","SCHEDULED")
  assertThrows(IllegalArgumentException::class.java){remote.putLecture(schedule.id,null,sb.id,w,540,600,"","SCHEDULED")}
  assertThrows(IllegalArgumentException::class.java){remote.approve(schedule.id)}
  assertThrows(IllegalArgumentException::class.java){remote.createDeputy("No",setOf("STUDENTS"))}
  val offer=svc.pendingTransfer(deputy.id);val proof=remote.signTransferAcceptance(offer.signedOffer);svc.verifyTransferAcceptance(proof)
  assertEquals("ACCEPTED_PENDING_HANDOVER",db.dao().transfer(offer.id)!!.status);assertEquals(Rules.OWNER,svc.actor()!!.role);assertEquals(Rules.DEPUTY,remote.actor()!!.role)
  assertThrows(IllegalArgumentException::class.java){svc.verifyTransferAcceptance(proof)}
 }
 @Test fun ownershipOfferMustBeRenewedAfterDeputyDeviceReplacement(){
  val deputy=svc.createDeputy("Synthetic deputy",setOf("STUDENTS"))
  val (first,_)=other()
  val challenge=svc.challengeText(deputy.id)
  val proof=first.proof(challenge).split("|")
  first.acceptGrant(svc.approveDevice(proof[0],proof[1],proof[2],proof[3],false),proof[0],svc.ownerFingerprint())
  val oldOffer=svc.pendingTransfer(deputy.id)
  val oldAcceptance=first.signTransferAcceptance(oldOffer.signedOffer)
  val (replacement,replacementKey)=other()
  val replacementChallenge=svc.challengeText(deputy.id)
  val replacementProof=replacement.proof(replacementChallenge).split("|")
  replacement.acceptGrant(svc.approveDevice(replacementProof[0],replacementProof[1],replacementProof[2],replacementProof[3],true),replacementProof[0],svc.ownerFingerprint())
  assertThrows(IllegalArgumentException::class.java){svc.verifyTransferAcceptance(oldAcceptance)}
  assertEquals("PENDING",db.dao().transfer(oldOffer.id)!!.status)
  assertEquals(Rules.OWNER,svc.actor()!!.role)
  val currentOffer=svc.pendingTransfer(deputy.id)
  val prepared=replacement.signTransferAcceptance(currentOffer.signedOffer,prepareRecipient=true)
  assertNotNull(OwnershipAcceptance.parse(prepared)?.recipientKey)
  val anotherProof=replacement.signTransferAcceptance(currentOffer.signedOffer,prepareRecipient=true)
  assertThrows(IllegalArgumentException::class.java){svc.authorizeOwnershipPreparation(prepared)}
  svc.verifyTransferAcceptance(prepared)
  assertEquals(currentOffer.id,svc.authorizeOwnershipPreparation(prepared))
  assertThrows(IllegalArgumentException::class.java){svc.authorizeOwnershipPreparation(anotherProof)}
  val synthetic=byteArrayOf(1,2,3,4)
  val envelope=OwnershipSnapshotWire.seal(synthetic,prepared,key::sign)
  assertArrayEquals(synthetic,replacementKey.openOwnershipSnapshot(envelope,prepared,key.publicKey))
  assertThrows(IllegalArgumentException::class.java){
   replacementKey.openOwnershipSnapshot(envelope,prepared,replacementKey.publicKey)
  }
  assertEquals("ACCEPTED_PENDING_HANDOVER",db.dao().transfer(currentOffer.id)!!.status)
  assertEquals(Rules.DEPUTY,replacement.actor()!!.role)
  svc.cancelOwnershipTransfer(currentOffer.id)
  assertThrows(IllegalArgumentException::class.java){svc.authorizeOwnershipPreparation(prepared)}
 }
 @Test fun acceptedOwnershipOfferSerializesHandoverAndCanBeCancelledByOwner(){
  fun deputy(name:String):Pair<User,Administration>{
   val u=svc.createDeputy(name,setOf("STUDENTS"))
   val (remote,_)=other()
   val challenge=svc.challengeText(u.id)
   val proof=remote.proof(challenge).split("|")
   remote.acceptGrant(svc.approveDevice(proof[0],proof[1],proof[2],proof[3],false),proof[0],svc.ownerFingerprint())
   return u to remote
  }
  val (first,firstDevice)=deputy("First synthetic deputy")
  val (second,secondDevice)=deputy("Second synthetic deputy")
  val offer1=svc.pendingTransfer(first.id)
  val offer2=svc.pendingTransfer(second.id)
  val acceptance1=firstDevice.signTransferAcceptance(offer1.signedOffer)
  val acceptance2=secondDevice.signTransferAcceptance(offer2.signedOffer)
  svc.verifyTransferAcceptance(acceptance1)
  assertThrows(IllegalArgumentException::class.java){svc.verifyTransferAcceptance(acceptance2)}
  assertThrows(IllegalArgumentException::class.java){svc.pendingTransfer(second.id)}
  assertThrows(IllegalArgumentException::class.java){firstDevice.cancelOwnershipTransfer(offer1.id)}
  svc.cancelOwnershipTransfer(offer1.id)
  assertEquals("CANCELLED",db.dao().transfer(offer1.id)!!.status)
  assertThrows(IllegalArgumentException::class.java){svc.verifyTransferAcceptance(acceptance1)}
  svc.verifyTransferAcceptance(acceptance2)
  assertEquals(listOf(offer2.id),svc.openOwnershipTransfers().map{it.first.id})
  assertEquals(Rules.OWNER,svc.actor()!!.role)
  assertEquals(Rules.DEPUTY,secondDevice.actor()!!.role)
 }
 @Test fun closedTermAndReactivation(){val t=svc.createTerm("Term");svc.closeTerm(t.id);assertNull(svc.activeTerm());svc.activateTerm(t.id);assertEquals(t.id,svc.activeTerm()!!.id);svc.archiveTerm(t.id);assertNull(svc.activeTerm())}
 @Test fun migrationPreservesVersionOne(){
  val name="hader-migration-"+java.util.UUID.randomUUID()+".db"
  try{
   context.openOrCreateDatabase(name,android.content.Context.MODE_PRIVATE,null).use{old->
    val sql=InstrumentationRegistry.getInstrumentation().context.assets.open("schema-v1.sql").bufferedReader().use{it.readLines()}
    sql.filter{it.isNotBlank()&&!it.startsWith("--")}.forEach{old.execSQL(it)}
    old.execSQL("INSERT INTO Roles(id) VALUES('OWNER'),('STUDENT')")
    old.execSQL("INSERT INTO StudyGroups VALUES('g','Migration',?,1)",arrayOf(key.publicKey))
    old.execSQL("INSERT INTO Users VALUES('u','g','Owner','OWNER',?,1,1)",arrayOf(key.publicKey))
    old.execSQL("INSERT INTO Users VALUES('s','g','Student','STUDENT',NULL,1,1)")
    old.execSQL("INSERT INTO Students VALUES('student','s','g','طالب محفوظ','00001',1)")
    old.execSQL("INSERT INTO DeviceBindings VALUES('b','u',?,1,1)",arrayOf(key.publicKey))
    old.version=1
   }
   val migrated=Room.databaseBuilder(context,HaderDatabase::class.java,name).addMigrations(HaderDatabase.MIGRATION_1_2,HaderDatabase.MIGRATION_2_3,HaderDatabase.MIGRATION_3_4,HaderDatabase.MIGRATION_4_5).addCallback(SchemaFour.CALLBACK).build()
   try{assertEquals("00001",Administration(migrated,key).students().single().universityId);assertTrue(migrated.dao().binding("u")!!.active);assertTrue(migrated.dao().revocations("u").isEmpty())}finally{migrated.close()}
  }finally{context.deleteDatabase(name)}
 }
 @Test fun xlsxOnAndroid(){
  val bytes=java.io.ByteArrayOutputStream()
  java.util.zip.ZipOutputStream(bytes).use{zip->mapOf(
   "xl/workbook.xml" to """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Students" sheetId="1" r:id="rId1"/></sheets></workbook>""",
   "xl/_rels/workbook.xml.rels" to """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Target="worksheets/sheet1.xml"/></Relationships>""",
   "xl/worksheets/sheet1.xml" to """<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData><row r="1"><c r="A1" t="inlineStr"><is><t>name</t></is></c><c r="B1" t="inlineStr"><is><t>university_id</t></is></c></row><row r="2"><c r="A2" t="inlineStr"><is><t>أحمد</t></is></c><c r="B2" t="inlineStr"><is><t>0007</t></is></c></row></sheetData></worksheet>"""
  ).forEach{(n,v)->zip.putNextEntry(java.util.zip.ZipEntry(n));zip.write(v.toByteArray(Charsets.UTF_8));zip.closeEntry()}}
  val preview=StudentImport.read(bytes.toByteArray().inputStream(),"xlsx",emptySet());assertEquals(ImportRow("أحمد","0007"),preview.rows.single())
 }
 @Test fun sameWeekPreviewIsReadOnlyAndRejectsStaleOrScopedAccess(){
  val t=svc.createTerm("Term");val teacher=svc.addTeacher("Synthetic teacher")
  val subject=svc.addSubject(t.id,teacher.id,"Synthetic subject");val w=LocalDate.of(2026,12,5)
  val base=svc.newSchedule(t.id,w,false)
  val original=svc.putLecture(base.id,null,subject.id,w,480,540,"قاعة أولى","SCHEDULED")
  svc.approve(base.id)
  val draft=svc.reviseApproved(base.id);val stale=svc.reviseApproved(base.id)
  val copy=svc.lectures(draft.id).single()
  svc.putLecture(draft.id,copy.id,subject.id,w,480,540,"قاعة أولى","CANCELLED")
  svc.putLecture(draft.id,null,subject.id,w,540,600,"قاعة ثانية","MAKEUP")
  val deputy=svc.createDeputy("Scoped",setOf("SCHEDULES"),subject.id);val (remote,k)=other()
  enroll(remote,deputy.id)
  val scoped=Administration(db,k)
  assertEquals(deputy.id,scoped.actor()!!.id)
  val d=db.dao();val audit=svc.auditLogs()
  val schedules=svc.schedules(t.id)
  val baseRows=svc.lectures(base.id);val draftRows=svc.lectures(draft.id)
  val preview=svc.scheduleRevisionPreview(draft.id)
  assertEquals(base.id,preview.baseScheduleId);assertEquals(draft.id,preview.draftScheduleId)
  assertEquals(listOf("CHANGED","ADDED"),preview.changes.map{it.kind.name})
  assertEquals(original.id,preview.changes.first().before!!.lecture.id)
  assertEquals("CANCELLED",preview.changes.first().after!!.lecture.status)
  assertEquals("غير مصرح",assertThrows(IllegalArgumentException::class.java){
   scoped.scheduleRevisionPreview(draft.id)
  }.message)
  assertEquals(schedules,svc.schedules(t.id));assertEquals(audit,svc.auditLogs())
  assertEquals(baseRows,svc.lectures(base.id));assertEquals(draftRows,svc.lectures(draft.id))
  assertNull(d.schedule(draft.id)!!.approvedAt)
  svc.approve(draft.id)
  val postAudit=svc.auditLogs()
  assertEquals("المسودة قديمة؛ انسخ الجدول الحالي",assertThrows(IllegalArgumentException::class.java){
   svc.scheduleRevisionPreview(stale.id)
  }.message)
  assertEquals(postAudit,svc.auditLogs());assertEquals("DRAFT",d.schedule(stale.id)!!.status)
 }
 @Test fun previewClassifiesRoomAndAudienceWithoutChangingApproval(){
  val t=svc.createTerm("Term")
  val a=svc.addTeacher("Synthetic teacher one");val b=svc.addTeacher("Synthetic teacher two")
  val sa=svc.addSubject(t.id,a.id,"Synthetic subject one")
  val sb=svc.addSubject(t.id,b.id,"Synthetic subject two")
  val w=LocalDate.of(2026,12,5);val base=svc.newSchedule(t.id,w,false)
  svc.putLecture(base.id,null,sa.id,w,660,750,"قاعة 001","SCHEDULED")
  svc.approve(base.id)
  val draft=svc.reviseApproved(base.id);val first=svc.lectures(draft.id).single()
  val second=svc.putLecture(draft.id,null,sb.id,w,700,780,"قاعة 001","SCHEDULED")
  svc.putLecture(draft.id,null,sb.id,w,700,780,"قاعة 001","CANCELLED")
  val audit=svc.auditLogs();val before=svc.schedules(t.id);val rows=svc.lectures(draft.id)
  val conflicts=svc.scheduleRevisionPreview(draft.id).conflicts
  assertEquals(1L,conflicts.total)
  val collision=conflicts.details.single()
  assertEquals(listOf(first.id,second.id),listOf(collision.firstId,collision.secondId))
  assertEquals(listOf(ScheduleDraftConflicts.Reason.AUDIENCE,ScheduleDraftConflicts.Reason.ROOM),collision.reasons)
  assertEquals(before,svc.schedules(t.id));assertEquals(rows,svc.lectures(draft.id))
  assertEquals(audit,svc.auditLogs())
  assertThrows(IllegalArgumentException::class.java){svc.approve(draft.id)}
  assertEquals(before,svc.schedules(t.id));assertEquals(audit,svc.auditLogs())
 }
 @Test fun sameWeekRevisionAndStaleDraft(){
  val t=svc.createTerm("Term");val a=svc.addTeacher("A");val b=svc.addTeacher("B");val sub=svc.addSubject(t.id,a.id,"Subject");val w=Rules.week(LocalDate.now())
  val old=svc.newSchedule(t.id,w,false);svc.putLecture(old.id,null,sub.id,w,480,540,"","SCHEDULED");svc.putLecture(old.id,null,sub.id,w,540,600,"","SCHEDULED");svc.approve(old.id)
  val original=svc.lectures(old.id);val draft=svc.reviseApproved(old.id);val stale=svc.reviseApproved(old.id);val copy=svc.lectures(draft.id)
  assertEquals(original.map{it.logicalId},copy.map{it.logicalId});assertNotEquals(original.first().id,copy.first().id)
  svc.putLecture(draft.id,copy.first().id,sub.id,w,480,540,"","CANCELLED",b.id)
  svc.putLecture(draft.id,copy.last().id,sub.id,w,550,600,"","SCHEDULED",b.id)
  svc.putLecture(draft.id,null,sub.id,w,600,660,"","MAKEUP",a.id);svc.approve(draft.id)
  assertEquals("SUPERSEDED",db.dao().schedule(old.id)!!.status);assertEquals("SCHEDULED",svc.lectures(old.id).first().status)
  assertEquals(b.id,svc.lectures(draft.id).first().teacherId);assertEquals(3,svc.lectures(draft.id).size)
  assertThrows(IllegalArgumentException::class.java){svc.approve(stale.id)}
  assertThrows(IllegalArgumentException::class.java){svc.putLecture(old.id,original.first().id,sub.id,w,480,540,"","CANCELLED")}
  assertEquals(1,db.dao().approvedForGroup(svc.actor()!!.groupId,w.toString()).size)
 }
 @Test fun arabicCollationAndSearch500(){
  svc.importStudents((1..500).map{ImportRow(if(it==1)"أَحمد" else if(it==2)"باسم" else "ياسر "+it,it.toString().padStart(5,'0'))})
  assertEquals("أَحمد",svc.students().first().name);assertEquals("باسم",svc.students()[1].name);assertEquals("أَحمد",svc.students("احمد").single().name)
 }
 @Test fun tamperedExpiredWrongDevice(){
  val st=svc.addStudent("Synthetic","001");val (remote,_)=other();val (wrong,_)=other()
  val c=svc.challengeText(st.userId);val p=remote.proof(c).split("|")
  val expired=db.dao().challenge(p[0])!!;db.dao().updateChallenge(expired.copy(expiresAt=0))
  assertThrows(IllegalArgumentException::class.java){svc.approveDevice(p[0],p[1],p[2],p[3],false)}
  val c2=svc.challengeText(st.userId);val p2=remote.proof(c2).split("|");val grant=svc.approveDevice(p2[0],p2[1],p2[2],p2[3],false)
  assertThrows(IllegalArgumentException::class.java){remote.acceptGrant(grant+"x",p2[0],svc.ownerFingerprint())}
  assertThrows(Exception::class.java){wrong.acceptGrant(grant,p2[0],svc.ownerFingerprint())}
  assertNull(wrong.actor());assertNull(remote.actor())
 }
 @Test fun differentGroupIsolation(){
  val (other,_)=other();other.createGroup("Other","Owner")
  val s=svc.addStudent("Private synthetic","0001");assertTrue(other.students().isEmpty())
  assertThrows(IllegalArgumentException::class.java){other.updateStudent(s.id,"No","0001",true)}
 }
}
