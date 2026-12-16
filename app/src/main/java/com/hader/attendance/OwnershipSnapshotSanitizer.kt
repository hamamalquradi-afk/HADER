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

 // Only this process writes these randomly named files, and calls are serialized.
 @Synchronized fun compact(context:Context,bytes:ByteArray,groupId:String,ownerKey:String):ByteArray{
  require(bytes.size in 1..OwnershipSnapshotWire.MAX_SNAPSHOT&&SqliteSnapshotHeader.isComplete(bytes)){"ملف تجهيز النقل غير مكتمل"}
  val scratch=File(context.noBackupFilesDir,"ownership-scratch")
  check(scratch.isDirectory||scratch.mkdirs()){"تعذر إنشاء مجلد تجهيز النقل"}
  val leftovers=requireNotNull(scratch.listFiles()){"تعذر قراءة مجلد تجهيز النقل"}
  leftovers.filter{it.isFile&&it.name.startsWith("hader-ownership-")&&it.name.endsWith(".db")}
   .forEach{check(SQLiteDatabase.deleteDatabase(it)){"تعذر تنظيف ملف تجهيز نقل مؤقت"}}
  val staged=File.createTempFile("hader-ownership-",".db",scratch)
  try{
   staged.outputStream().use{it.write(bytes)}
   SQLiteDatabase.openDatabase(staged.path,null,SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use{db->
    db.rawQuery("PRAGMA journal_mode=DELETE",null).use{
     require(it.moveToFirst()&&it.getString(0).equals("delete",ignoreCase=true)){"تعذر تجهيز قاعدة نقل مستقلة"}
    }
    requireScope(db,groupId,ownerKey)
    // Rebuild live pages into a new image rather than sending source pages and deleted records.
    db.execSQL("VACUUM")
    requireScope(db,groupId,ownerKey)
    db.rawQuery("PRAGMA freelist_count",null).use{require(it.moveToFirst()&&it.getLong(0)==0L)}
   }
   require(!File(staged.path+"-wal").exists()&&!File(staged.path+"-journal").exists())
   require(staged.length() in 1..OwnershipSnapshotWire.MAX_SNAPSHOT.toLong()){"ملف تجهيز النقل أكبر من الحد"}
   return staged.readBytes().also{require(SqliteSnapshotHeader.isComplete(it))}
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
