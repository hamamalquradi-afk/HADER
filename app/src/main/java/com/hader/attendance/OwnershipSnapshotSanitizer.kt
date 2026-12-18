package com.hader.attendance

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File

/** Private staging only. Caller must authorize the source snapshot and seal the returned bytes. */
internal object OwnershipSnapshotSanitizer {
 private val groupTables=setOf(
  "StudyGroups","Roles","Permissions","Users","Students","Teachers","AcademicTerms","Subjects",
  "Delegations","WeeklySchedules","Lectures","DeviceBindings","DeviceRevocations","AuditLogs",
  "AttendanceSessions","AttendanceRecords","EnrollmentChallenges","OwnershipTransfers","Subgroups",
  "StudentSubgroups","SubjectMemberships","SubjectTeachers","Rooms","LectureAssignments","ImportBatches","ImportItems"
 )
 private val allowedTables=groupTables+setOf("room_master_table","android_metadata")

 internal data class Recipient(
  val groupId:String,val ownerKey:String,val userId:String,val signingKey:String,
  val revision:Long,val transferId:String,val receiptDigest:String
 )

 fun compact(context:Context,bytes:ByteArray,groupId:String,ownerKey:String):ByteArray=
  withPrivateSnapshot(context,bytes){staged->
   SQLiteDatabase.openDatabase(staged.path,null,SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use{db->
    db.rawQuery("PRAGMA journal_mode=DELETE",null).use{
     require(it.moveToFirst()&&it.getString(0).equals("delete",ignoreCase=true)){"تعذر تجهيز قاعدة نقل مستقلة"}
    }
    requireScope(db,groupId,ownerKey)
    requireTransferTriggers(db,"main")
    val sourceState=OwnershipSourceState.digest(groupTables){db.rawQuery(it,null)}
    db.execSQL("VACUUM")
    requireScope(db,groupId,ownerKey)
    require(OwnershipSourceState.digest(groupTables){db.rawQuery(it,null)}==sourceState){"تغيّرت بيانات المجموعة أثناء ضغط النسخة"}
    db.rawQuery("PRAGMA freelist_count",null).use{require(it.moveToFirst()&&it.getLong(0)==0L)}
   }
   require(!File(staged.path+"-wal").exists()&&!File(staged.path+"-journal").exists())
   require(staged.length() in 1..OwnershipSnapshotWire.MAX_SNAPSHOT.toLong()){"ملف تجهيز النقل أكبر من الحد"}
   staged.readBytes().also{require(SqliteSnapshotHeader.isComplete(it))}
  }

 internal fun snapshotStateDigest(context:Context,bytes:ByteArray,groupId:String,ownerKey:String):String=
  withPrivateSnapshot(context,bytes){staged->
   SQLiteDatabase.openDatabase(staged.path,null,SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use{db->
    requireScope(db,groupId,ownerKey)
    requireTransferTriggers(db,"main")
    OwnershipSourceState.digest(groupTables){db.rawQuery(it,null)}
   }
  }

 /** Extract the prior trust root only from the exact signed retained database state. */
 internal fun retainedRecoveryOwner(context:Context,pending:OwnershipRecipientJournal.Pending,
  recipientKey:String,revision:Long):String=withNamedRecoveryDatabase(context,pending.priorName){db->
   val ownerKey=db.rawQuery("SELECT ownerKey FROM StudyGroups WHERE id=?",arrayOf(pending.groupId)).use{
    require(it.moveToFirst())
    it.getString(0)
   }
   requireScope(db,pending.groupId,ownerKey)
   require(OwnershipSourceState.digest(groupTables){db.rawQuery(it,null)}==pending.priorState){
    "تغيّرت بيانات النائب منذ تجهيز النقل"
   }
   // The enrollment grant pins the old owner key in StudyGroups, not an owner-device
   // binding on the deputy's phone. Reject contradictory projected rows, but authenticate
   // the old owner's exact identity and active binding from the separately signed snapshot.
   db.rawQuery("""SELECT 1 FROM Users u LEFT JOIN DeviceBindings b ON b.userId=u.id
    WHERE (u.id=? AND (u.groupId<>? OR u.role<>'OWNER' OR u.active<>1
      OR (u.publicKey IS NOT NULL AND u.publicKey<>?)
      OR (b.userId IS NOT NULL AND (b.active<>1 OR b.publicKey<>?))))
     OR (u.groupId=? AND u.role='OWNER' AND u.active=1 AND u.id<>?) LIMIT 1""",
    arrayOf(pending.previousOwnerId,pending.groupId,ownerKey,ownerKey,pending.groupId,pending.previousOwnerId)).use{
    require(!it.moveToFirst()){"سجل المندوب المحتفظ به لا يطابق مفتاح المجموعة الموثق"}
   }
   db.rawQuery("""SELECT 1 FROM Users u JOIN DeviceBindings b ON b.userId=u.id
    WHERE u.id=? AND u.groupId=? AND u.role='DEPUTY' AND u.active=1 AND u.publicKey=?
      AND b.active=1 AND b.publicKey=? AND b.revision=CAST(? AS INTEGER)""",
    arrayOf(pending.recipientId,pending.groupId,recipientKey,recipientKey,revision.toString())).use{
    require(it.moveToFirst()&&!it.moveToNext())
   }
   ownerKey
  }

 internal fun namedRecoveryDigest(context:Context,name:String,groupId:String,ownerKey:String):String=
  withNamedRecoveryDatabase(context,name){db->
   requireScope(db,groupId,ownerKey)
   requireTransferTriggers(db,"main")
   OwnershipSourceState.digest(groupTables){db.rawQuery(it,null)}
  }

 private fun <T> withNamedRecoveryDatabase(context:Context,name:String,action:(SQLiteDatabase)->T):T{
  if(name!="hader.db")ActiveDatabaseSelection.requireRestored(name){true}
  val path=context.getDatabasePath(name).absoluteFile
  val directory=requireNotNull(path.parentFile).canonicalFile
  require(path.canonicalFile==File(directory,name)&&path.isFile&&path.length()>0){"قاعدة الاستئناف غير موجودة"}
  for(suffix in listOf("-wal","-shm","-journal")){
   require(!java.nio.file.Files.isSymbolicLink(File(directory,name+suffix).toPath()))
  }
  return SQLiteDatabase.openDatabase(path.path,null,
   SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use(action)
 }

 /** Caller must hold a Room transaction for the entire read. */
 internal fun liveStateDigest(db:androidx.sqlite.db.SupportSQLiteDatabase,groupId:String,ownerKey:String):String{
  require(db.inTransaction())
  requireScope({db.query(it)},groupId,ownerKey)
  return OwnershipSourceState.digest(groupTables){db.query(it)}
 }

 fun inspect(context:Context,bytes:ByteArray,recipient:Recipient,activation:OwnershipActivation.Claim?=null,
  rehearse:Boolean=false):String=
  withPrivateSnapshot(context,bytes){staged->
   val mode=if(rehearse)SQLiteDatabase.OPEN_READWRITE else SQLiteDatabase.OPEN_READONLY
   SQLiteDatabase.openDatabase(staged.path,null,mode or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use{db->
    requireScope(db,recipient.groupId,recipient.ownerKey)
    val parameters=arrayOf(recipient.transferId,recipient.groupId,recipient.userId,recipient.signingKey,recipient.revision.toString(),recipient.ownerKey,recipient.receiptDigest)
    db.rawQuery(recipientQuery,parameters).use{
     require(it.moveToFirst()){"النسخة لا تطابق تفويض النائب وإثبات القبول"}
     val offer=it.getString(0)
     if(activation!=null)require(it.getString(1)==activation.ownerId){"المندوب في النسخة لا يطابق تفويض النقل"}
     require(!it.moveToNext()){"تكرار غير صالح في بيانات المندوب"}
     offer
    }.also{
     if(activation!=null)require(OwnershipSourceState.digest(groupTables){sql->db.rawQuery(sql,null)}==activation.stateDigest){
      "بيانات النسخة المستلمة لا تطابق تفويض النقل"
     }
     if(rehearse)rehearseTransition(db,recipient,requireNotNull(activation))
    }
   }
  }

 /**
  * Exercise the future authority switch on a disposable private copy. The whole transaction is
  * rolled back even on success and this path must never be used to select an active database.
  */
 private fun rehearseTransition(db:SQLiteDatabase,recipient:Recipient,claim:OwnershipActivation.Claim){
  db.setForeignKeyConstraintsEnabled(true)
  db.beginTransaction()
  try{applyTransition(db,recipient,claim)}finally{db.endTransaction()}
  requireScope(db,recipient.groupId,recipient.ownerKey)
  require(OwnershipSourceState.digest(groupTables){db.rawQuery(it,null)}==claim.stateDigest){"لم تُسترجع حالة النسخة بعد المحاكاة"}
 }

 private fun applyTransition(db:SQLiteDatabase,recipient:Recipient,claim:OwnershipActivation.Claim){
  check(db.inTransaction())
  requireTransferTriggers(db,"main")
  require(claim.groupId==recipient.groupId&&claim.successorId==recipient.userId&&claim.transferId==recipient.transferId)
  changeOne(db,"UPDATE DeviceBindings SET active=0 WHERE userId=? AND publicKey=? AND active=1",
   claim.ownerId,recipient.ownerKey)
  changeOne(db,"UPDATE Users SET role='DEPUTY',active=0 WHERE id=? AND groupId=? AND active=1 AND role='OWNER'",
   claim.ownerId,recipient.groupId)
  changeOne(db,"UPDATE Users SET role='OWNER' WHERE id=? AND groupId=? AND active=1 AND role='DEPUTY' AND publicKey=?",
   recipient.userId,recipient.groupId,recipient.signingKey)
  changeOne(db,"UPDATE StudyGroups SET ownerKey=? WHERE id=? AND ownerKey=?",
   recipient.signingKey,recipient.groupId,recipient.ownerKey)
  changeOne(db,"UPDATE OwnershipTransfers SET status='COMPLETED' WHERE id=? AND groupId=? AND candidateId=? AND status='ACCEPTED_PENDING_HANDOVER'",
   recipient.transferId,recipient.groupId,recipient.userId)
  db.execSQL("UPDATE OwnershipTransfers SET status='CANCELLED' WHERE groupId=? AND status='PENDING'",arrayOf(recipient.groupId))
  requireScope(db,recipient.groupId,recipient.signingKey)
  db.rawQuery("""SELECT u.id,b.publicKey,b.revision,b.active FROM Users u
   LEFT JOIN DeviceBindings b ON b.userId=u.id WHERE u.groupId=? AND u.role='OWNER'""",arrayOf(recipient.groupId)).use{
   require(it.moveToFirst()&&it.getString(0)==recipient.userId&&it.getString(1)==recipient.signingKey&&
    it.getLong(2)==recipient.revision&&it.getInt(3)==1&&!it.moveToNext()){"تعذّر إثبات المندوب الوحيد"}
  }
 }

 private fun changeOne(db:SQLiteDatabase,sql:String,vararg args:String){
  db.compileStatement(sql).use{statement->
   args.forEachIndexed{index,value->statement.bindString(index+1,value)}
   require(statement.executeUpdateDelete()==1){"لا تتطابق أدوار النقل مع النسخة الموثقة"}
  }
 }

 /**
  * Compare only private scratch copies. No active Room connection is opened or selected here.
  * Differences are intentionally reported, not overwritten or treated as authority.
  */
 internal fun retentionDifferences(context:Context,incoming:ByteArray,retained:ByteArray,groupId:String,
  ownerKey:String):List<String> =compareRetention(context,incoming,retained,groupId,ownerKey,null)

 /**
  * Dry run for only the local self-enrollment audit. The caller must supply the authenticated binding
  * and actually captured local database; do not import arbitrary retained snapshots from a picker.
  * Other record conflicts remain visible. Both copies are discarded, even if reconciliation succeeds.
  */
 internal fun rehearseEnrollmentRetention(context:Context,incoming:ByteArray,retained:ByteArray,
  recipient:Recipient):List<String> =compareRetention(context,incoming,retained,recipient.groupId,recipient.ownerKey,recipient)

 /** Unselected disposable result; caller owns the returned bytes and must clear them when done. */
 internal data class RecipientCandidate(val bytes:ByteArray,val stateDigest:String)

 /**
  * Materialize only a private candidate from an authenticated source and genuine retained snapshot.
  * Nothing is written to the live database path or selector; an unknown retention conflict aborts.
  */
 internal fun prepareRecipientCandidate(context:Context,incoming:ByteArray,retained:ByteArray,
  recipient:Recipient,claim:OwnershipActivation.Claim):RecipientCandidate=
  withRetentionCopies(context,incoming,retained,recipient.groupId,recipient.ownerKey){candidate,local->
   val after=SQLiteDatabase.openDatabase(candidate.path,null,
    SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use{db->
    requireScope(db,recipient.groupId,recipient.ownerKey)
    require(OwnershipSourceState.digest(groupTables){db.rawQuery(it,null)}==claim.stateDigest){
     "بيانات النسخة المستلمة لا تطابق تفويض النقل"
    }
    db.rawQuery("PRAGMA journal_mode=DELETE",null).use{
     require(it.moveToFirst()&&it.getString(0).equals("delete",ignoreCase=true))
    }
    db.setForeignKeyConstraintsEnabled(true)
    db.execSQL("ATTACH DATABASE ? AS retained",arrayOf(local.path))
    db.beginTransaction()
    try{
     val differences=reconcileEnrollmentAudit(db,recipient)
     require(differences.isEmpty()){"توجد بيانات محلية لا يمكن نقلها بأمان: ${differences.joinToString()}"}
     applyTransition(db,recipient,claim)
     db.setTransactionSuccessful()
    }finally{db.endTransaction()}
    db.execSQL("DETACH DATABASE retained")
    val state=OwnershipSourceState.digest(groupTables){db.rawQuery(it,null)}
    db.execSQL("VACUUM")
    db.rawQuery("PRAGMA freelist_count",null).use{require(it.moveToFirst()&&it.getLong(0)==0L)}
    requireScope(db,recipient.groupId,recipient.signingKey)
    require(OwnershipSourceState.digest(groupTables){db.rawQuery(it,null)}==state)
    state
   }
   require(!File(candidate.path+"-wal").exists()&&!File(candidate.path+"-journal").exists())
   require(candidate.length() in 1..OwnershipSnapshotWire.MAX_SNAPSHOT.toLong())
   val bytes=candidate.readBytes()
   if(!SqliteSnapshotHeader.isComplete(bytes)){
    bytes.fill(0)
    error("ملف نقل الملكية الناتج غير مكتمل")
   }
   RecipientCandidate(bytes,after)
  }

 private fun compareRetention(context:Context,incoming:ByteArray,retained:ByteArray,groupId:String,ownerKey:String,
  enrollment:Recipient?):List<String> =withRetentionCopies(context,incoming,retained,groupId,ownerKey){candidate,local->
   val mode=if(enrollment==null)SQLiteDatabase.OPEN_READONLY else SQLiteDatabase.OPEN_READWRITE
   SQLiteDatabase.openDatabase(candidate.path,null,mode or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use{db->
    requireScope(db,groupId,ownerKey)
    if(enrollment!=null)db.setForeignKeyConstraintsEnabled(true)
    db.execSQL("ATTACH DATABASE ? AS retained",arrayOf(local.path))
    if(enrollment==null)OwnershipRetention.differingTables(groupTables){db.rawQuery(it,null)}
    else{
     db.beginTransaction()
     try{reconcileEnrollmentAudit(db,enrollment)}finally{db.endTransaction()}
    }
   }
  }

 private fun <T> withRetentionCopies(context:Context,incoming:ByteArray,retained:ByteArray,groupId:String,
  ownerKey:String,action:(File,File)->T):T=withPrivateSnapshot(context,incoming){candidate->
   require(retained.size in 1..OwnershipSnapshotWire.MAX_SNAPSHOT&&SqliteSnapshotHeader.isComplete(retained))
   val local=File.createTempFile("hader-ownership-",".db",requireNotNull(candidate.parentFile))
   try{
    local.outputStream().use{it.write(retained)}
    SQLiteDatabase.openDatabase(local.path,null,SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use{
     requireScope(it,groupId,ownerKey)
    }
    action(candidate,local)
   }finally{SQLiteDatabase.deleteDatabase(local)}
  }

 // Preserve the schema guards on transferred databases, but never run unexpected embedded SQL.
 private val transferTriggerSql by lazy{
  buildList<String>{
   SchemaFour.emitTriggers { add(it) }
   SchemaFour.emitPeriodGuards { add(it) }
   SchemaFive.emitTriggers { add(it) }
  }.associate{sql->
   val definition=canonicalTransferTrigger(sql)
   definition.removePrefix("CREATE TRIGGER ").substringBefore(' ') to definition
  }
 }

 internal fun canonicalTransferTrigger(sql:String):String=
  sql.trim().removeSuffix(";").replaceFirst("CREATE TRIGGER IF NOT EXISTS ","CREATE TRIGGER ")

 internal fun isApprovedTransferTrigger(name:String,sql:String):Boolean=
  transferTriggerSql[name]==canonicalTransferTrigger(sql)

 private fun requireTransferTriggers(db:SQLiteDatabase,schema:String){
  check(schema=="main"||schema=="retained")
  db.rawQuery("SELECT type,name,sql FROM $schema.sqlite_master WHERE type IN ('trigger','view')",null).use{rows->
   var count=0
   while(rows.moveToNext()){
    require(rows.getString(0)=="trigger"&&isApprovedTransferTrigger(rows.getString(1),rows.getString(2))){
     "ملف النقل يحتوي على تعريف قاعدة بيانات غير معتمد"
    }
    count++
   }
   require(count==transferTriggerSql.size){"ملف النقل لا يحتوي على ضوابط قاعدة البيانات المطلوبة"}
  }
 }

 private fun reconcileEnrollmentAudit(db:SQLiteDatabase,recipient:Recipient):List<String>{
   check(db.inTransaction())
   for(schema in listOf("main","retained")){
    requireTransferTriggers(db,schema)
    db.rawQuery("""SELECT 1 FROM $schema.Users u JOIN $schema.DeviceBindings b ON b.userId=u.id
     WHERE u.id=? AND u.groupId=? AND u.role='DEPUTY' AND u.active=1 AND u.publicKey=?
     AND b.publicKey=? AND b.active=1 AND b.revision=CAST(? AS INTEGER)""",
     arrayOf(recipient.userId,recipient.groupId,recipient.signingKey,recipient.signingKey,recipient.revision.toString())).use{
     require(it.moveToFirst()&&!it.moveToNext()){"سجل اعتماد النائب لا يطابق الجهاز الحالي"}
    }
   }
   val id=arrayOf(recipient.userId)
   db.rawQuery("SELECT count(*) "+OwnershipRetention.enrollmentAuditSelection,id).use{
    require(it.moveToFirst()&&it.getInt(0) in 0..1){"تكرار غير صالح في سجل اعتماد النائب"}
   }
   db.rawQuery(OwnershipRetention.enrollmentAuditCollision,id).use{
    require(!it.moveToFirst()){"تعارض في سجل الاعتماد؛ لم يتم استبدال أي سجل"}
   }
   db.execSQL(OwnershipRetention.appendEnrollmentAudit,id)
   requireScope(db,recipient.groupId,recipient.ownerKey)
   return OwnershipRetention.differingEnrollmentTables(groupTables,recipient.groupId,recipient.userId){sql,args->db.rawQuery(sql,args)}
 }

 private val recipientQuery="""
  SELECT t.signedOffer,o.id FROM OwnershipTransfers t
  JOIN Users u ON u.id=t.candidateId AND u.groupId=t.groupId
  JOIN DeviceBindings b ON b.userId=u.id
  JOIN Users o ON o.groupId=t.groupId AND o.role='OWNER' AND o.active=1
  JOIN DeviceBindings ob ON ob.userId=o.id
  WHERE t.id=? AND t.groupId=? AND u.id=? AND t.status='ACCEPTED_PENDING_HANDOVER'
    AND u.role='DEPUTY' AND u.active=1 AND b.active=1 AND b.publicKey=? AND b.revision=CAST(? AS INTEGER)
    AND ob.active=1 AND ob.publicKey=?
    AND EXISTS(SELECT 1 FROM AuditLogs l WHERE l.actorId=o.id AND l.operation='BIND_TRANSFER_PREPARE'
                AND l.targetId=t.id AND l.reason=?)
 """.trimIndent()

 // Only this process writes these randomly named files, and calls are serialized.
 @Synchronized private fun <T> withPrivateSnapshot(context:Context,bytes:ByteArray,action:(File)->T):T{
  require(bytes.size in 1..OwnershipSnapshotWire.MAX_SNAPSHOT&&SqliteSnapshotHeader.isComplete(bytes)){"ملف تجهيز النقل غير مكتمل"}
  val scratch=File(context.noBackupFilesDir,"ownership-scratch")
  check(scratch.isDirectory||scratch.mkdirs()){"تعذر إنشاء مجلد تجهيز النقل"}
  val leftovers=requireNotNull(scratch.listFiles()){"تعذر قراءة مجلد تجهيز النقل"}
  leftovers.filter{it.isFile&&it.name.startsWith("hader-ownership-")&&it.name.endsWith(".db")}
   .forEach{check(SQLiteDatabase.deleteDatabase(it)){"تعذر تنظيف ملف تجهيز نقل مؤقت"}}
  val staged=File.createTempFile("hader-ownership-",".db",scratch)
  try{
   staged.outputStream().use{it.write(bytes)}
   return action(staged)
  }finally{SQLiteDatabase.deleteDatabase(staged)}
 }

 private fun requireScope(db:SQLiteDatabase,groupId:String,ownerKey:String)=requireScope({db.rawQuery(it,null)},groupId,ownerKey)

 private fun requireScope(query:(String)->android.database.Cursor,groupId:String,ownerKey:String){
  query("PRAGMA user_version").use{require(it.moveToFirst()&&it.getInt(0)==5){"إصدار قاعدة النقل غير معتمد"}}
  val tables=mutableSetOf<String>()
  query("SELECT name FROM sqlite_master WHERE type='table'").use{
   while(it.moveToNext())tables.add(it.getString(0))
  }
  require(tables.containsAll(groupTables)&&allowedTables.containsAll(tables)){"جداول قاعدة النقل غير معتمدة"}
  query("PRAGMA integrity_check").use{
   require(it.moveToFirst()&&it.getString(0)=="ok"&&!it.moveToNext()){"قاعدة النقل تالفة"}
  }
  query("PRAGMA foreign_key_check").use{require(!it.moveToFirst()){"علاقات قاعدة النقل غير سليمة"}}
  query("SELECT id, ownerKey FROM StudyGroups LIMIT 2").use{
   require(it.moveToFirst()&&it.getString(0)==groupId&&it.getString(1)==ownerKey&&!it.moveToNext()){
    "ملف النقل يجب أن يخص مجموعة المندوب الحالية فقط"
   }
  }
 }
}
