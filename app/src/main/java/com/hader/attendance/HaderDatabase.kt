package com.hader.attendance

import android.content.Context
import androidx.room.*

@Entity(tableName="StudyGroups")
data class StudyGroup(@PrimaryKey val id:String, val name:String, val ownerKey:String, val createdAt:Long,val program:String?=null,val level:String?=null)
@Entity(tableName="Roles")
data class Role(@PrimaryKey val id:String)
@Entity(tableName="Permissions")
data class Permission(@PrimaryKey val id:String)
@Entity(tableName="Users", foreignKeys=[ForeignKey(entity=StudyGroup::class,parentColumns=["id"],childColumns=["groupId"]),ForeignKey(entity=Role::class,parentColumns=["id"],childColumns=["role"])], indices=[Index("groupId"),Index("role"),Index(value=["groupId","publicKey"],unique=true)])
data class User(@PrimaryKey val id:String,val groupId:String,val name:String,val role:String,val publicKey:String?,val active:Boolean,val createdAt:Long)
@Entity(tableName="Students",foreignKeys=[ForeignKey(entity=User::class,parentColumns=["id"],childColumns=["userId"]),ForeignKey(entity=StudyGroup::class,parentColumns=["id"],childColumns=["groupId"])],indices=[Index("userId",unique=true),Index(value=["groupId","universityId"],unique=true),Index(value=["groupId","name"])])
data class Student(@PrimaryKey val id:String,val userId:String,val groupId:String,val name:String,val universityId:String,val active:Boolean,@ColumnInfo(defaultValue="'GROUP_REGULAR'") val enrollmentScope:String="GROUP_REGULAR")
@Entity(tableName="Teachers",foreignKeys=[ForeignKey(entity=User::class,parentColumns=["id"],childColumns=["userId"]),ForeignKey(entity=StudyGroup::class,parentColumns=["id"],childColumns=["groupId"])],indices=[Index("userId",unique=true),Index(value=["groupId","name"])])
data class Teacher(@PrimaryKey val id:String,val userId:String,val groupId:String,val name:String,val active:Boolean)
@Entity(tableName="AcademicTerms",foreignKeys=[ForeignKey(entity=StudyGroup::class,parentColumns=["id"],childColumns=["groupId"])],indices=[Index("groupId")])
data class AcademicTerm(@PrimaryKey val id:String,val groupId:String,val name:String,val status:String,val createdAt:Long)
@Entity(tableName="Subjects",foreignKeys=[ForeignKey(entity=AcademicTerm::class,parentColumns=["id"],childColumns=["termId"]),ForeignKey(entity=Teacher::class,parentColumns=["id"],childColumns=["teacherId"])],indices=[Index("termId"),Index("teacherId"),Index(value=["termId","name"],unique=true)])
data class Subject(@PrimaryKey val id:String,val termId:String,val teacherId:String,val name:String,val active:Boolean,@ColumnInfo(defaultValue="'UNVERIFIED'") val membershipMode:String="UNVERIFIED")
@Entity(tableName="Delegations",foreignKeys=[ForeignKey(entity=User::class,parentColumns=["id"],childColumns=["userId"]),ForeignKey(entity=Permission::class,parentColumns=["id"],childColumns=["permissionId"]),ForeignKey(entity=Subject::class,parentColumns=["id"],childColumns=["subjectId"])],indices=[Index("userId"),Index("permissionId"),Index("subjectId")])
data class Delegation(@PrimaryKey val id:String,val userId:String,val permissionId:String,val subjectId:String?,val active:Boolean,val createdAt:Long)
@Entity(tableName="WeeklySchedules",foreignKeys=[ForeignKey(entity=AcademicTerm::class,parentColumns=["id"],childColumns=["termId"]),ForeignKey(entity=User::class,parentColumns=["id"],childColumns=["actorId"])],indices=[Index("actorId"),Index(value=["termId","weekStart","revision"],unique=true)])
data class WeeklySchedule(@PrimaryKey val id:String,val termId:String,val weekStart:String,val revision:Int,val status:String,val actorId:String,val updatedAt:Long,val baseScheduleId:String?=null,val approvedAt:Long?=null)
@Entity(tableName="Lectures",foreignKeys=[ForeignKey(entity=WeeklySchedule::class,parentColumns=["id"],childColumns=["scheduleId"]),ForeignKey(entity=Subject::class,parentColumns=["id"],childColumns=["subjectId"]),ForeignKey(entity=Teacher::class,parentColumns=["id"],childColumns=["teacherId"])],indices=[Index("scheduleId"),Index("subjectId"),Index("teacherId")])
data class Lecture(@PrimaryKey val id:String,val scheduleId:String,val subjectId:String,val teacherId:String,val date:String,val startMinute:Int,val endMinute:Int,val room:String,val status:String,@ColumnInfo(defaultValue="''") val logicalId:String=id,@ColumnInfo(defaultValue="'LECTURE'") val eventType:String="LECTURE",val title:String?=null,val subjectLabelSnapshot:String?=null)
@Entity(tableName="DeviceBindings",foreignKeys=[ForeignKey(entity=User::class,parentColumns=["id"],childColumns=["userId"])],indices=[Index("userId",unique=true),Index("publicKey",unique=true)])
data class DeviceBinding(@PrimaryKey val id:String,val userId:String,val publicKey:String,val revision:Long,val updatedAt:Long,@ColumnInfo(defaultValue="1") val active:Boolean=true)
@Entity(tableName="DeviceRevocations",foreignKeys=[ForeignKey(entity=User::class,parentColumns=["id"],childColumns=["userId"])],indices=[Index(value=["userId","revision"],unique=true)])
data class DeviceRevocation(@PrimaryKey val id:String,val userId:String,val revokedKey:String,val revision:Long,val reason:String,val signedNotice:String,val createdAt:Long)
@Entity(tableName="AuditLogs",foreignKeys=[ForeignKey(entity=User::class,parentColumns=["id"],childColumns=["actorId"])],indices=[Index("actorId"),Index("createdAt")])
data class AuditLog(@PrimaryKey val id:String,val actorId:String,val operation:String,val targetId:String,val reason:String,val createdAt:Long)
@Entity(tableName="AttendanceSessions",foreignKeys=[ForeignKey(entity=Lecture::class,parentColumns=["id"],childColumns=["lectureId"])],indices=[Index("lectureId")])
data class AttendanceSession(@PrimaryKey val id:String,val lectureId:String,val createdAt:Long,val status:String)
@Entity(tableName="AttendanceRecords",foreignKeys=[ForeignKey(entity=AttendanceSession::class,parentColumns=["id"],childColumns=["sessionId"]),ForeignKey(entity=Student::class,parentColumns=["id"],childColumns=["studentId"])],indices=[Index("studentId"),Index(value=["sessionId","studentId"],unique=true)])
data class AttendanceRecord(@PrimaryKey val id:String,val sessionId:String,val studentId:String,val status:String,val createdAt:Long)
@Entity(tableName="EnrollmentChallenges",foreignKeys=[ForeignKey(entity=User::class,parentColumns=["id"],childColumns=["userId"])],indices=[Index("userId")])
data class EnrollmentChallenge(@PrimaryKey val id:String,val userId:String,val nonce:String,val expiresAt:Long,val consumed:Boolean)
@Entity(tableName="OwnershipTransfers",foreignKeys=[ForeignKey(entity=StudyGroup::class,parentColumns=["id"],childColumns=["groupId"]),ForeignKey(entity=User::class,parentColumns=["id"],childColumns=["candidateId"])],indices=[Index("groupId"),Index("candidateId")])
data class OwnershipTransfer(@PrimaryKey val id:String,val groupId:String,val candidateId:String,val signedOffer:String,val status:String,val createdAt:Long)

@Dao
interface HaderDao {
 @Insert fun group(v:StudyGroup)
 @Insert(onConflict=OnConflictStrategy.IGNORE) fun roles(v:List<Role>)
 @Insert(onConflict=OnConflictStrategy.IGNORE) fun permissions(v:List<Permission>)
 @Insert fun user(v:User)
 @Insert fun bulkStudentUsers(v:List<User>)
 @Update fun updateUser(v:User)
 @Query("SELECT * FROM Users WHERE publicKey=:key AND active=1") fun localUser(key:String):User?
 @Query("SELECT * FROM Users WHERE id=:id") fun user(id:String):User?
 @Query("SELECT * FROM StudyGroups WHERE id=:id") fun group(id:String):StudyGroup?
 @Query("SELECT * FROM Users WHERE groupId=:g ORDER BY name") fun users(g:String):List<User>
 @Insert fun student(v:Student)
 @Insert fun bulkStudents(v:List<Student>)
 @Update fun updateStudent(v:Student)
 @Query("SELECT * FROM Students WHERE groupId=:g ORDER BY name COLLATE NOCASE, universityId") fun students(g:String):List<Student>
 @Query("SELECT COUNT(*) FROM Students WHERE groupId=:g") fun studentCount(g:String):Int
 @Query("SELECT * FROM Students WHERE groupId=:g AND enrollmentScope='GROUP_REGULAR' ORDER BY name COLLATE NOCASE, universityId") fun regularStudents(g:String):List<Student>
 @Query("SELECT DeviceBindings.userId FROM DeviceBindings JOIN Users ON Users.id=DeviceBindings.userId WHERE Users.groupId=:g AND Users.active=1 AND DeviceBindings.active=1") fun activeBindingUsers(g:String):List<String>
 @Query("SELECT * FROM Students WHERE id=:id") fun student(id:String):Student?
 @Query("SELECT * FROM Students WHERE userId=:id") fun studentForUser(id:String):Student?
 @Insert fun teacher(v:Teacher)
 @Update fun updateTeacher(v:Teacher)
 @Query("SELECT * FROM Teachers WHERE groupId=:g ORDER BY name COLLATE NOCASE") fun teachers(g:String):List<Teacher>
 @Query("SELECT * FROM Teachers WHERE id=:id") fun teacher(id:String):Teacher?
 @Query("SELECT * FROM Teachers WHERE userId=:id") fun teacherForUser(id:String):Teacher?
 @Insert fun term(v:AcademicTerm)
 @Update fun updateTerm(v:AcademicTerm)
 @Query("SELECT * FROM AcademicTerms WHERE groupId=:g ORDER BY createdAt DESC") fun terms(g:String):List<AcademicTerm>
 @Query("SELECT * FROM AcademicTerms WHERE id=:id") fun term(id:String):AcademicTerm?
 @Insert fun subject(v:Subject)
 @Update fun updateSubject(v:Subject)
 @Query("SELECT * FROM Subjects WHERE termId=:t ORDER BY name COLLATE NOCASE") fun subjects(t:String):List<Subject>
 @Query("SELECT * FROM Subjects WHERE id=:id") fun subject(id:String):Subject?
 @Insert fun delegation(v:Delegation)
 @Update fun updateDelegation(v:Delegation)
 @Query("SELECT * FROM Delegations WHERE userId=:u AND active=1") fun delegations(u:String):List<Delegation>
 @Insert fun binding(v:DeviceBinding)
 @Update fun updateBinding(v:DeviceBinding)
 @Query("SELECT * FROM DeviceBindings WHERE userId=:u") fun binding(u:String):DeviceBinding?
 @Insert fun schedule(v:WeeklySchedule)
 @Update fun updateSchedule(v:WeeklySchedule)
 @Query("SELECT * FROM WeeklySchedules WHERE termId=:t ORDER BY weekStart DESC, revision DESC") fun schedules(t:String):List<WeeklySchedule>
 @Query("SELECT WeeklySchedules.* FROM WeeklySchedules JOIN AcademicTerms ON WeeklySchedules.termId=AcademicTerms.id WHERE AcademicTerms.groupId=:g AND weekStart=:week AND WeeklySchedules.status='APPROVED'") fun approvedForGroup(g:String,week:String):List<WeeklySchedule>
 @Query("SELECT * FROM WeeklySchedules WHERE id=:id") fun schedule(id:String):WeeklySchedule?
 @Insert fun lecture(v:Lecture)
 @Update fun updateLecture(v:Lecture)
 @Query("SELECT * FROM Lectures WHERE scheduleId=:s ORDER BY date,startMinute") fun lectures(s:String):List<Lecture>
 @Query("SELECT * FROM Lectures WHERE id=:id") fun lecture(id:String):Lecture?
 @Insert fun audit(v:AuditLog)
 @Query("SELECT EXISTS(SELECT 1 FROM AuditLogs WHERE actorId=:actor AND operation='BIND_TRANSFER_PREPARE' AND targetId=:transfer AND reason=:digest)")
 fun hasOwnershipPreparationReceipt(actor:String,transfer:String,digest:String):Boolean
 @Query("SELECT AuditLogs.* FROM AuditLogs JOIN OwnershipTransfers ON OwnershipTransfers.id=AuditLogs.targetId WHERE AuditLogs.actorId=:actor AND AuditLogs.operation='BIND_TRANSFER_PREPARE' AND OwnershipTransfers.groupId=:groupId AND OwnershipTransfers.status='CANCELLED'")
 fun cancelledOwnershipPreparations(actor:String,groupId:String):List<AuditLog>
 @Insert fun bulkStudentAudits(v:List<AuditLog>)
 @Query("SELECT AuditLogs.* FROM AuditLogs JOIN Users ON Users.id=AuditLogs.actorId WHERE Users.groupId=:g ORDER BY AuditLogs.createdAt DESC, AuditLogs.id DESC LIMIT 100 OFFSET :offset") fun audit(g:String,offset:Int):List<AuditLog>
 @Insert fun challenge(v:EnrollmentChallenge)
 @Update fun updateChallenge(v:EnrollmentChallenge)
 @Query("SELECT * FROM EnrollmentChallenges WHERE id=:id") fun challenge(id:String):EnrollmentChallenge?
 @Insert fun transfer(v:OwnershipTransfer)
 @Update fun updateTransfer(v:OwnershipTransfer)
 @Query("SELECT * FROM OwnershipTransfers WHERE id=:id") fun transfer(id:String):OwnershipTransfer?
 @Query("SELECT * FROM OwnershipTransfers WHERE groupId=:groupId AND status IN ('PENDING','ACCEPTED_PENDING_HANDOVER') ORDER BY createdAt DESC, id") fun openOwnershipTransfers(groupId:String):List<OwnershipTransfer>
 @Query("SELECT EXISTS(SELECT 1 FROM OwnershipTransfers WHERE groupId=:groupId AND status='ACCEPTED_PENDING_HANDOVER')") fun hasAcceptedOwnershipTransfer(groupId:String):Boolean
 @Insert fun subgroup(v:Subgroup)
 @Update fun updateSubgroup(v:Subgroup)
 @Query("SELECT * FROM Subgroups WHERE termId=:t ORDER BY label,id") fun subgroups(t:String):List<Subgroup>
 @Query("SELECT * FROM Subgroups WHERE id=:id") fun subgroup(id:String):Subgroup?
 @Insert fun studentSubgroup(v:StudentSubgroup)
 @Update fun updateStudentSubgroup(v:StudentSubgroup)
 @Query("SELECT * FROM StudentSubgroups WHERE subgroupId=:id ORDER BY validFrom,studentId") fun subgroupHistory(id:String):List<StudentSubgroup>
 @Insert fun subjectMembership(v:SubjectMembership)
 @Update fun updateSubjectMembership(v:SubjectMembership)
 @Query("SELECT * FROM SubjectMemberships WHERE subjectId=:id ORDER BY validFrom,studentId") fun membershipHistory(id:String):List<SubjectMembership>
 @Insert fun room(v:RoomRecord)
 @Update fun updateRoom(v:RoomRecord)
 @Query("SELECT * FROM Rooms WHERE groupId=:g ORDER BY label,id") fun rooms(g:String):List<RoomRecord>
 @Query("SELECT * FROM Rooms WHERE id=:id") fun room(id:String):RoomRecord?
 @Query("SELECT COUNT(*) FROM LectureAssignments a JOIN Lectures l ON a.lectureId=l.id JOIN WeeklySchedules w ON l.scheduleId=w.id WHERE a.roomId=:id AND w.status IN ('DRAFT','APPROVED') AND l.status<>'CANCELLED'") fun roomInUse(id:String):Int
 @Query("SELECT COUNT(*) FROM LectureAssignments WHERE subgroupId=:id") fun subgroupInUse(id:String):Int
 @Insert fun importBatch(v:ImportBatch)
 @Insert fun importItem(v:ImportItem)
 @Insert fun bulkStudentImportItems(v:List<ImportItem>)
 @Update fun updateCandidateItem(v:ImportItem):Int
 @Query("SELECT i.* FROM ImportItems i JOIN ImportBatches b ON b.id=i.batchId WHERE b.groupId=:g AND b.kind IN ('SUBJECT_REGULAR_CANDIDATES','SUBJECT_CARRYOVER_CANDIDATES') AND b.status='DRAFT' AND b.targetKey=:sid AND i.subjectId=:sid ORDER BY b.createdAt DESC,i.sourceRow,i.id")
 fun subjectCandidateItems(g:String,sid:String):List<ImportItem>
 @Query("SELECT * FROM ImportBatches WHERE id=:id AND groupId=:g AND kind IN ('SUBJECT_REGULAR_CANDIDATES','SUBJECT_CARRYOVER_CANDIDATES') AND status='DRAFT'")
 fun subjectCandidateBatch(g:String,id:String):ImportBatch?
 @Query("SELECT i.sourceRow FROM ImportItems i JOIN ImportBatches b ON b.id=i.batchId WHERE b.groupId=:g AND b.kind IN ('SUBJECT_REGULAR_CANDIDATES','SUBJECT_CARRYOVER_CANDIDATES') AND b.targetKey=:sid AND b.sourceSha256=:digest AND i.sourceRow IS NOT NULL")
 fun savedSubjectCandidateRows(g:String,sid:String,digest:String):List<Int>
 @Query("SELECT i.* FROM ImportItems i JOIN ImportBatches b ON b.id=i.batchId WHERE b.groupId=:g AND b.kind='STUDENT_CANDIDATES' AND b.status='DRAFT' AND i.resolution='UNRESOLVED' ORDER BY b.createdAt DESC,i.sourceRow,i.id") fun unresolvedCandidates(g:String):List<ImportItem>
 @Query("SELECT i.* FROM ImportItems i JOIN ImportBatches b ON b.id=i.batchId WHERE b.groupId=:g AND b.kind='STUDENT_CANDIDATES' AND b.status='DRAFT' AND i.resolution='UNRESOLVED' AND i.id=:id") fun unresolvedCandidate(g:String,id:String):ImportItem?
 @Query("SELECT i.sourceRow FROM ImportItems i JOIN ImportBatches b ON b.id=i.batchId WHERE b.groupId=:g AND b.kind='STUDENT_CANDIDATES' AND b.sourceSha256=:digest AND i.sourceRow IS NOT NULL") fun savedCandidateRows(g:String,digest:String):List<Int>
 @Query("SELECT * FROM ImportBatches WHERE id=:id AND groupId=:g AND kind='STUDENT_CANDIDATES' AND status='DRAFT'") fun candidateBatch(g:String,id:String):ImportBatch?
 @Query("SELECT * FROM ImportBatches WHERE groupId=:g AND status='COMMITTED' ORDER BY createdAt DESC,id DESC LIMIT 100") fun importBatches(g:String):List<ImportBatch>
 @Query("SELECT * FROM ImportItems WHERE batchId=:b ORDER BY sourceRow,id") fun importItems(b:String):List<ImportItem>
 @Insert fun subjectTeacher(v:SubjectTeacher)
 @Update fun updateSubjectTeacher(v:SubjectTeacher)
 @Delete fun deleteSubjectTeacher(v:SubjectTeacher)
 @Query("SELECT * FROM SubjectTeachers WHERE subjectId=:s ORDER BY validFrom,teacherId") fun subjectTeachers(s:String):List<SubjectTeacher>
 @Update fun updateGroup(v:StudyGroup)
 @Query("UPDATE StudyGroups SET ownerKey=:nextKey WHERE id=:groupId AND ownerKey=:previousKey")
 fun replacePinnedOwnerKey(groupId:String,previousKey:String,nextKey:String):Int
 @Query("SELECT MAX(AuditLogs.createdAt) FROM AuditLogs JOIN Users ON Users.id=AuditLogs.actorId WHERE Users.groupId=:groupId AND AuditLogs.operation='APPLY_PEER_OWNERSHIP_TRUST' AND AuditLogs.targetId=:groupId")
 fun lastPeerOwnershipCommit(groupId:String):Long?
 @Query("SELECT EXISTS(SELECT 1 FROM AuditLogs JOIN Users ON Users.id=AuditLogs.actorId WHERE Users.groupId=:groupId AND AuditLogs.operation='APPLY_PEER_OWNERSHIP_TRUST' AND AuditLogs.targetId=:groupId AND AuditLogs.reason=:transferId)")
 fun hasAppliedPeerOwnershipTransfer(groupId:String,transferId:String):Boolean
 @Query("UPDATE LectureAssignments SET teacherLabelSnapshot=:teacher,roomLabelSnapshot=:room,subgroupLabelSnapshot=:subgroup WHERE id=:id AND lectureId=:lecture AND EXISTS(SELECT 1 FROM Lectures l JOIN WeeklySchedules w ON w.id=l.scheduleId WHERE l.id=:lecture AND w.status='DRAFT')")
 fun freezeAdvancedAssignment(id:String,lecture:String,teacher:String?,room:String?,subgroup:String?):Int
 @Insert fun enrollmentAssignment(v:LectureAssignment)
 @Delete fun deleteEnrollmentAssignment(v:LectureAssignment)
 @Query("DELETE FROM Rooms WHERE id=:id AND NOT EXISTS(SELECT 1 FROM LectureAssignments WHERE roomId=:id)") fun deleteUnusedEnrollmentRoom(id:String):Int
 @Query("SELECT * FROM LectureAssignments WHERE lectureId=:l ORDER BY id") fun lectureAssignments(l:String):List<LectureAssignment>
 @Query("UPDATE Lectures SET subjectLabelSnapshot=:label WHERE id=:id AND scheduleId=:scheduleId AND EXISTS (SELECT 1 FROM WeeklySchedules WHERE id=:scheduleId AND status='DRAFT')")
 fun freezeLectureSubject(id:String,scheduleId:String,label:String):Int
 @Query("UPDATE LectureAssignments SET teacherLabelSnapshot=:teacherLabel, roomLabelSnapshot=:roomLabel WHERE id=:id AND lectureId=:lectureId AND EXISTS (SELECT 1 FROM Lectures l JOIN WeeklySchedules w ON w.id=l.scheduleId WHERE l.id=:lectureId AND w.status='DRAFT')")
 fun freezeAssignmentLabels(id:String,lectureId:String,teacherLabel:String,roomLabel:String):Int
 @Query("SELECT * FROM AuditLogs WHERE actorId=:actor AND operation='IMPORT_ATTENDANCE_SYNC' AND targetId=:session ORDER BY createdAt DESC LIMIT 1")
 fun latestAttendanceSync(actor:String,session:String):AuditLog?
 @Insert fun attendanceSession(value:AttendanceSession)
 @Update fun updateAttendanceSession(value:AttendanceSession)
 @Query("SELECT * FROM AttendanceSessions WHERE id=:id") fun attendanceSession(id:String):AttendanceSession?
 @Query("SELECT a.* FROM AttendanceSessions a JOIN Lectures l ON l.id=a.lectureId WHERE l.logicalId=:logicalId ORDER BY a.createdAt DESC")
 fun attendanceSessions(logicalId:String):List<AttendanceSession>
 @Query("SELECT a.* FROM AttendanceSessions a JOIN Lectures l ON l.id=a.lectureId JOIN WeeklySchedules w ON w.id=l.scheduleId JOIN AcademicTerms t ON t.id=w.termId WHERE t.groupId=:groupId ORDER BY l.date DESC, l.startMinute DESC, a.createdAt DESC")
 fun attendanceSessionsForGroup(groupId:String):List<AttendanceSession>
 @Insert fun attendanceRecords(values:List<AttendanceRecord>)
 @Update fun updateAttendanceRecord(value:AttendanceRecord)
 @Query("SELECT * FROM AttendanceRecords WHERE sessionId=:sessionId") fun attendanceRecords(sessionId:String):List<AttendanceRecord>
 @Query("SELECT * FROM AttendanceRecords WHERE sessionId=:sessionId AND studentId=:studentId")
 fun attendanceRecord(sessionId:String,studentId:String):AttendanceRecord?
 @Insert fun revocation(v:DeviceRevocation)
 @Query("SELECT * FROM DeviceRevocations WHERE userId=:u ORDER BY revision DESC") fun revocations(u:String):List<DeviceRevocation>
}
@Database(entities=[StudyGroup::class,Role::class,Permission::class,User::class,Student::class,Teacher::class,AcademicTerm::class,Subject::class,Delegation::class,WeeklySchedule::class,Lecture::class,DeviceBinding::class,AuditLog::class,AttendanceSession::class,AttendanceRecord::class,EnrollmentChallenge::class,OwnershipTransfer::class,DeviceRevocation::class,Subgroup::class,StudentSubgroup::class,SubjectMembership::class,SubjectTeacher::class,RoomRecord::class,LectureAssignment::class,ImportBatch::class,ImportItem::class],version=5,exportSchema=true)
abstract class HaderDatabase:RoomDatabase(){
 abstract fun dao():HaderDao
 // Named/production databases are always tied to the installation, not to a restorable file.
 internal var ownershipFreezeRoot:java.io.File?=null
  private set
 private var activeName: (()->String)?=null
 internal fun requireCurrentSelection(){
  activeName?.let{check(it()==openHelper.databaseName){"تغيّرت قاعدة البيانات النشطة؛ أعد فتح العملية"}}
 }
 companion object {
  val MIGRATION_1_2=object:androidx.room.migration.Migration(1,2){
   override fun migrate(db:androidx.sqlite.db.SupportSQLiteDatabase){
    db.execSQL("ALTER TABLE DeviceBindings ADD COLUMN active INTEGER NOT NULL DEFAULT 1")
    db.execSQL("CREATE TABLE IF NOT EXISTS DeviceRevocations (id TEXT NOT NULL, userId TEXT NOT NULL, revokedKey TEXT NOT NULL, revision INTEGER NOT NULL, reason TEXT NOT NULL, signedNotice TEXT NOT NULL, createdAt INTEGER NOT NULL, PRIMARY KEY(id), FOREIGN KEY(userId) REFERENCES Users(id) ON UPDATE NO ACTION ON DELETE NO ACTION)")
    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_DeviceRevocations_userId_revision ON DeviceRevocations(userId,revision)")
   }
  }
  val MIGRATION_2_3=object:androidx.room.migration.Migration(2,3){
   override fun migrate(db:androidx.sqlite.db.SupportSQLiteDatabase){
    db.execSQL("ALTER TABLE WeeklySchedules ADD COLUMN baseScheduleId TEXT")
    db.execSQL("ALTER TABLE Lectures ADD COLUMN logicalId TEXT NOT NULL DEFAULT ''")
    db.execSQL("UPDATE Lectures SET logicalId=id")
   }
  }
  val MIGRATION_3_4=object:androidx.room.migration.Migration(3,4){
   override fun migrate(db:androidx.sqlite.db.SupportSQLiteDatabase)=SchemaFour.migrate(db)
  }
  val MIGRATION_4_5=object:androidx.room.migration.Migration(4,5){
   override fun migrate(db:androidx.sqlite.db.SupportSQLiteDatabase){
    db.execSQL("ALTER TABLE Students ADD COLUMN enrollmentScope TEXT NOT NULL DEFAULT 'GROUP_REGULAR'")
    SchemaFive.install(db)
   }
  }
  internal fun selectedName(context:Context):String{
   val restored=context.getSharedPreferences("hader-database",Context.MODE_PRIVATE).getString("active",null)
   return ActiveDatabaseSelection.resolve(restored){name->hasRestoredDatabase(context,name)}
  }
  fun open(context:Context):HaderDatabase=openWithOwnershipIdentity(context){DeviceIdentity()}

  internal fun openWithOwnershipIdentity(context:Context,identity:()->DeviceIdentity):HaderDatabase=DatabaseTransition.exclusive{
   val root=context.noBackupFilesDir
   val device by lazy(identity)
   if(OwnershipRecipientJournal.hasState(root)){
    val verify=ownershipVerifier(device)
    if(OwnershipRecipientJournal.needsRecovery(root,verify,::syncOwnershipRoot)||
     OwnershipFreezeStore.readRecipientHold(root,verify,::syncOwnershipRoot)!=null){
     // A bare named handle is never returned. Recovery independently verifies the files before write.
     val prior=openNamed(context,selectedName(context))
     try{Administration(prior,device).resumePendingOwnershipRecipient(context)}
     finally{prior.close()}
    }
   }
   val selected=ordinaryDatabaseName(context){device}
   trackActiveSelection(openNamed(context,selected),context){device}
  }

  internal fun trackActiveSelection(db:HaderDatabase,context:Context,identity:()->DeviceIdentity={DeviceIdentity()}):HaderDatabase=db.apply{
   val device by lazy(identity)
   activeName={ordinaryDatabaseName(context){device}}
  }

  private fun ordinaryDatabaseName(context:Context,identity:()->DeviceIdentity):String{
   val root=context.noBackupFilesDir
   if(!OwnershipRecipientJournal.hasState(root))return selectedName(context)
   return OwnershipRecipientJournal.ordinarySelection(root,{selectedName(context)},
    {name->hasSafeOwnershipDatabase(context,name)},ownershipVerifier(identity()),::syncOwnershipRoot)
  }

  internal fun requireOwnershipSelection(context:Context,name:String,identity:()->DeviceIdentity){
   if(OwnershipRecipientJournal.hasState(context.noBackupFilesDir)){
    check(ordinaryDatabaseName(context,identity)==name){"لا يمكن إعادة اختيار قاعدة قديمة بعد نقل الملكية"}
   }
  }

  private fun hasSafeOwnershipDatabase(context:Context,name:String):Boolean{
   val file=context.getDatabasePath(name)
   val parent=requireNotNull(file.parentFile)
   val noFollow=java.nio.file.LinkOption.NOFOLLOW_LINKS
   fun attributes(path:java.io.File)=try{
    java.nio.file.Files.readAttributes(path.toPath(),java.nio.file.attribute.BasicFileAttributes::class.java,noFollow)
   }catch(_:java.nio.file.NoSuchFileException){null}
   return attributes(parent)?.isDirectory==true&&attributes(file)?.let{it.isRegularFile&&it.size()>0}==true&&
    listOf("-wal","-shm","-journal").all{suffix->
     attributes(java.io.File(parent,name+suffix))?.isRegularFile!=false
    }
  }

  private fun ownershipVerifier(identity:DeviceIdentity):(String,String)->Boolean{
   val key=identity.publicKey
   return {message,signature->DeviceIdentity.verify(key,message,signature)}
  }

  private fun syncOwnershipRoot(root:java.io.File){
   val fd=android.system.Os.open(root.absolutePath,android.system.OsConstants.O_RDONLY,0)
   try{android.system.Os.fsync(fd)}finally{android.system.Os.close(fd)}
  }
  private fun hasRestoredDatabase(context:Context,name:String)=context.getDatabasePath(name).let{it.isFile&&it.length()>0L}
  internal fun openNamed(context:Context,name:String)=Room.databaseBuilder(context.applicationContext,HaderDatabase::class.java,name)
   .addMigrations(MIGRATION_1_2,MIGRATION_2_3,MIGRATION_3_4,MIGRATION_4_5).addCallback(SchemaFour.CALLBACK).build()
   .also{it.ownershipFreezeRoot=context.noBackupFilesDir}
  internal fun activate(context:Context,name:String){
   ActiveDatabaseSelection.requireRestored(name){hasRestoredDatabase(context,it)}
   check(context.getSharedPreferences("hader-database",Context.MODE_PRIVATE).edit().putString("active",name).commit()){"تعذر اعتماد النسخة المستعادة"}
  }
 }
}
