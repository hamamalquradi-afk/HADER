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
    db.execSQL("VACUUM")
    requireScope(db,groupId,ownerKey)
    db.rawQuery("PRAGMA freelist_count",null).use{require(it.moveToFirst()&&it.getLong(0)==0L)}
   }
   require(!File(staged.path+"-wal").exists()&&!File(staged.path+"-journal").exists())
   require(staged.length() in 1..OwnershipSnapshotWire.MAX_SNAPSHOT.toLong()){"ملف تجهيز النقل أكبر من الحد"}
   staged.readBytes().also{require(SqliteSnapshotHeader.isComplete(it))}
  }

 fun inspect(context:Context,bytes:ByteArray,recipient:Recipient):String=
  withPrivateSnapshot(context,bytes){staged->
   SQLiteDatabase.openDatabase(staged.path,null,SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use{db->
    requireScope(db,recipient.groupId,recipient.ownerKey)
    val parameters=arrayOf(recipient.transferId,recipient.groupId,recipient.userId,recipient.signingKey,recipient.revision.toString(),recipient.ownerKey,recipient.receiptDigest)
    db.rawQuery(recipientQuery,parameters).use{
     require(it.moveToFirst()){"النسخة لا تطابق تفويض النائب وإثبات القبول"}
     val offer=it.getString(0)
     require(!it.moveToNext()){"تكرار غير صالح في بيانات المندوب"}
     offer
    }
   }
  }

 private val recipientQuery="""
  SELECT t.signedOffer FROM OwnershipTransfers t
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

 private fun requireScope(db:SQLiteDatabase,groupId:String,ownerKey:String){
  db.rawQuery("PRAGMA user_version",null).use{require(it.moveToFirst()&&it.getInt(0)==5){"إصدار قاعدة النقل غير معتمد"}}
  val tables=mutableSetOf<String>()
  db.rawQuery("SELECT name FROM sqlite_master WHERE type='table'",null).use{
   while(it.moveToNext())tables.add(it.getString(0))
  }
  require(tables.containsAll(groupTables)&&allowedTables.containsAll(tables)){"جداول قاعدة النقل غير معتمدة"}
  db.rawQuery("PRAGMA integrity_check",null).use{
   require(it.moveToFirst()&&it.getString(0)=="ok"&&!it.moveToNext()){"قاعدة النقل تالفة"}
  }
  db.rawQuery("PRAGMA foreign_key_check",null).use{require(!it.moveToFirst()){"علاقات قاعدة النقل غير سليمة"}}
  db.rawQuery("SELECT id, ownerKey FROM StudyGroups LIMIT 2",null).use{
   require(it.moveToFirst()&&it.getString(0)==groupId&&it.getString(1)==ownerKey&&!it.moveToNext()){
    "ملف النقل يجب أن يخص مجموعة المندوب الحالية فقط"
   }
  }
 }
}
