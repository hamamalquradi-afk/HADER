package com.hader.attendance

import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.security.KeyStore
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StudentArabicTemplateRoundTripAndroidTest {
 private fun filled(template:ByteArray):ByteArray {
  val output=ByteArrayOutputStream()
  val path="xl/worksheets/sheet1.xml"
  fun row(n:Int,name:String,id:String)="""<row r="$n"><c r="A$n" t="inlineStr"><is><t>$name</t></is></c><c r="B$n" s="1" t="inlineStr"><is><t>$id</t></is></c></row>"""
  val rows=row(2,"طالب اصطناعي أول","00042")+row(3,"طالب اصطناعي ثان","00043")+
   row(4,"طالب مكرر","00042")+row(5,"طالب بلا رقم","")
  var edited=false
  ZipInputStream(template.inputStream()).use{input->
   ZipOutputStream(output).use{zip->
    while(true){
     val entry=input.nextEntry?:break
     val bytes=input.readBytes()
     val content=if(entry.name==path){
      val xml=bytes.toString(Charsets.UTF_8)
      assertTrue(xml.contains("<t>الاسم الكامل</t>"))
      assertTrue(xml.contains("<t>الرقم الجامعي</t>"))
      assertTrue(xml.contains("</sheetData>"))
      edited=true
      xml.replace("</sheetData>",rows+"</sheetData>").toByteArray(Charsets.UTF_8)
     }else bytes
     zip.putNextEntry(ZipEntry(entry.name));zip.write(content);zip.closeEntry();input.closeEntry()
    }
   }
  }
  assertTrue(edited)
  return output.toByteArray()
 }

 @Test fun generatedArabicTemplateRequiresExplicitAtomicCommitAndPreservesHistory(){
  val context=InstrumentationRegistry.getInstrumentation().targetContext
  val alias="hader.qa.arabic.template."+UUID.randomUUID()
  val db=Room.inMemoryDatabaseBuilder(context,HaderDatabase::class.java).addCallback(SchemaFour.CALLBACK).build()
  try{
   val svc=Administration(db,DeviceIdentity(alias))
   val owner=svc.createGroup("Synthetic XLSX","Synthetic owner")
   val scope=svc.studentCsvTemplateScope(owner.id)
   val auditBefore=svc.auditLogs()
   val usersBefore=db.dao().users(owner.groupId)
   val blank=svc.studentCsvTemplateBytes(scope,StudentTemplateFormat.XLSX)
   val empty=svc.prepareStudentReview(blank.inputStream(),"xlsx")
   assertTrue(empty.rows.isEmpty())
   assertThrows(IllegalArgumentException::class.java){svc.commitStudentReview(empty)}
   val file=filled(blank)
   val review=svc.prepareStudentReview(file.inputStream(),"xlsx")
   assertEquals(listOf(2,3,4,5),review.rows.map{it.sourceRow})
   assertEquals(listOf("00042","00043","00042",""),review.rows.map{it.number})
   assertTrue(review.rows.none{it.selected})
   assertEquals(listOf(3),review.selectValid().rows.filter{it.selected}.map{it.sourceRow})
   assertTrue(review.issues().getValue(5).isNotEmpty())
   assertThrows(IllegalArgumentException::class.java){svc.commitStudentReview(review)}
   assertThrows(IllegalArgumentException::class.java){svc.commitStudentReview(review.toggle(2).toggle(4))}
   assertThrows(IllegalArgumentException::class.java){svc.commitStudentReview(review.toggle(5))}
   val chosen=review.toggle(2).toggle(3)
   assertThrows(IllegalArgumentException::class.java){svc.commitStudentReview(chosen.copy(scope=scope.copy(groupId="stale")))}
   assertThrows(IllegalArgumentException::class.java){svc.commitStudentReview(chosen.copy(scope=scope.copy(actorId="stale")))}
   assertEquals(0,svc.studentCount())
   assertTrue(svc.importHistory().isEmpty())
   assertEquals(auditBefore,svc.auditLogs())
   assertEquals(usersBefore,db.dao().users(owner.groupId))
   val sqlite=db.openHelper.writableDatabase
   sqlite.execSQL("""CREATE TRIGGER qa_arabic_rollback BEFORE INSERT ON ImportItems
    WHEN NEW.sourceRow=3 BEGIN SELECT RAISE(ABORT,'synthetic XLSX rollback'); END""")
   assertThrows(SQLiteConstraintException::class.java){svc.commitStudentReview(chosen)}
   assertEquals(0,svc.studentCount())
   assertTrue(svc.importHistory().isEmpty())
   assertEquals(auditBefore,svc.auditLogs())
   assertEquals(usersBefore,db.dao().users(owner.groupId))
   sqlite.execSQL("DROP TRIGGER qa_arabic_rollback")
   assertEquals(2,svc.commitStudentReview(chosen))
   assertEquals(mapOf("00042" to "طالب اصطناعي أول","00043" to "طالب اصطناعي ثان"),
    svc.students().associate{it.universityId to it.name})
   val batch=svc.importHistory().single()
   assertEquals("xlsx",batch.format)
   assertEquals("COMMITTED",batch.status)
   assertEquals(owner.id,batch.actorId)
   assertEquals(owner.groupId,batch.groupId)
   val digest=MessageDigest.getInstance("SHA-256").digest(file).joinToString(""){(it.toInt() and 255).toString(16).padStart(2,'0')}
   assertEquals(digest,batch.sourceSha256)
   assertEquals(listOf(4,2,2,2),listOf(batch.totalCount,batch.selectedCount,batch.savedCount,batch.rejectedCount))
   val items=db.dao().importItems(batch.id)
   assertEquals(listOf(2,3),items.map{requireNotNull(it.sourceRow)}.sorted())
   assertTrue(items.all{it.studentId!=null&&it.candidateName==null&&it.candidateNumber==null})
   assertEquals(batch.id,svc.auditLogs().single{it.operation=="IMPORT_BATCH"}.targetId)
   val committedAudit=svc.auditLogs()
   assertThrows(IllegalArgumentException::class.java){svc.commitStudentReview(chosen)}
   assertTrue(svc.prepareStudentReview(file.inputStream(),"xlsx").selectValid().rows.none{it.selected})
   assertEquals(2,svc.studentCount())
   assertEquals(listOf(batch),svc.importHistory())
   assertEquals(committedAudit,svc.auditLogs())
   sqlite.query("PRAGMA foreign_key_check").use{assertFalse(it.moveToFirst())}
  }finally{
   db.close()
   KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(alias);deleteEntry("$alias.encryption")}
  }
 }
}
