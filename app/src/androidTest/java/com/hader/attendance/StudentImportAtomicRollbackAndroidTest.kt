package com.hader.attendance

import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.security.KeyStore
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StudentImportAtomicRollbackAndroidTest {
 @Test fun failureDuringHistoryLinkRollsBackAccountsStudentsAndAudit() {
  val context=InstrumentationRegistry.getInstrumentation().targetContext
  val tag="hader.qa.roster.atomic."+UUID.randomUUID()
  val dbName="$tag.db"
  val db=Room.databaseBuilder(context,HaderDatabase::class.java,dbName).addCallback(SchemaFour.CALLBACK).build()
  try {
   val svc=Administration(db,DeviceIdentity(tag))
   val owner=svc.createGroup("Synthetic QA","Synthetic Owner")
   val existing=svc.addStudent("طالب سابق","00004")
   val csv="name,university_id\nطالب أول,00007\nطالب ثان,00008\nطالب ثالث,00009"
   val selected=svc.prepareStudentReview(csv.byteInputStream(),"csv").selectValid()
   val beforeAudit=db.dao().audit(owner.groupId,0)
   val beforeUsers=db.dao().users(owner.groupId)
   val sqlite=db.openHelper.writableDatabase
   sqlite.execSQL("""CREATE TRIGGER qa_reject_last_import_item BEFORE INSERT ON ImportItems
    WHEN NEW.sourceRow=4 BEGIN SELECT RAISE(ABORT,'synthetic history constraint'); END""")
   val err=assertThrows(SQLiteConstraintException::class.java){svc.commitStudentReview(selected)}
   assertTrue(err.message.orEmpty().contains("synthetic history constraint"))
   assertEquals(beforeAudit,db.dao().audit(owner.groupId,0))
   assertEquals(beforeUsers,db.dao().users(owner.groupId))
   assertEquals(listOf(existing),svc.students())
   assertTrue(svc.importHistory().isEmpty())
   sqlite.query("SELECT COUNT(*) FROM ImportItems").use{ assertTrue(it.moveToFirst()); assertEquals(0,it.getInt(0)) }
   sqlite.execSQL("DROP TRIGGER qa_reject_last_import_item")
   assertEquals(3,svc.commitStudentReview(selected))
   assertEquals(4,svc.studentCount())
   val batch=svc.importHistory().single()
   assertEquals(listOf(2,3,4),db.dao().importItems(batch.id).map{it.sourceRow})
  } finally {
   db.close();context.deleteDatabase(dbName)
   KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(tag);deleteEntry("$tag.encryption")}
  }
 }
}
