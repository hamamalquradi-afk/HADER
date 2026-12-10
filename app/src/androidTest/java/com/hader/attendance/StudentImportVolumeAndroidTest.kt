package com.hader.attendance

import android.os.SystemClock
import android.util.Log
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.security.KeyStore
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StudentImportVolumeAndroidTest {
 private val size=500
 private fun id(n:Int)=n.toString().padStart(5,'0')
 private fun name(n:Int)="طالب تجريبي "+id(n)
 private fun csv():ByteArray=buildString{
  append("name,university_id,grade,signature\n,,,NOT_A_STUDENT\n")
  for(n in 1..size)append("${name(n)},${id(n)},97.50,IGNORED\n")
 }.toByteArray()
 private fun xlsx():ByteArray{
  fun t(ref:String,text:String)="""<c r="$ref" t="inlineStr"><is><t>$text</t></is></c>"""
  val rows=buildString{
   append("""<row r="1">${t("A1","الاسم")}${t("B1","الرقم الجامعي")}${t("C1","الدرجة")}</row>""")
   append("""<row r="2"><c r="C2"><v>97.50</v></c></row>""")
   for(n in 1..size){val row=n+2
    append("""<row r="$row">${t("A$row",name(n))}${t("B$row",id(n))}<c r="C$row"><v>97.50</v></c></row>""")
   }
  }
  val bytes=ByteArrayOutputStream()
  ZipOutputStream(bytes).use{zip->
   mapOf(
    "xl/workbook.xml" to """<workbook xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Synthetic" r:id="rId1"/></sheets></workbook>""",
    "xl/_rels/workbook.xml.rels" to """<Relationships><Relationship Id="rId1" Target="worksheets/sheet1.xml"/></Relationships>""",
    "xl/worksheets/sheet1.xml" to "<worksheet><sheetData>$rows</sheetData></worksheet>"
   ).forEach{(p,c)->zip.putNextEntry(ZipEntry(p));zip.write(c.toByteArray());zip.closeEntry()}
  }
  return bytes.toByteArray()
 }
 private fun exercise(format:String,bytes:ByteArray){
  val context=InstrumentationRegistry.getInstrumentation().targetContext
  val tag="hader.qa.roster."+UUID.randomUUID()
  val dbName="$tag.db"
  val db=Room.databaseBuilder(context,HaderDatabase::class.java,dbName).addCallback(SchemaFour.CALLBACK).build()
  try{
   val svc=Administration(db,DeviceIdentity(tag))
   svc.createGroup("Synthetic QA","Synthetic owner")
   val p0=SystemClock.elapsedRealtime();val review=svc.prepareStudentReview(bytes.inputStream(),format)
   val selection=review.selectValid();val previewMs=SystemClock.elapsedRealtime()-p0
   assertEquals(size,review.rows.size)
   assertEquals((3..502).toList(),review.rows.map{it.sourceRow})
   assertFalse(review.rows.any{it.selected})
   assertEquals(0,svc.studentCount())
   assertTrue(svc.importHistory().isEmpty())
   val c0=SystemClock.elapsedRealtime();assertEquals(size,svc.commitStudentReview(selection))
   val commitMs=SystemClock.elapsedRealtime()-c0
   assertEquals((1..size).map{ this.id(it) },svc.students().map{it.universityId}.sorted())
   val owner=requireNotNull(svc.actor())
   val students=svc.students().associateBy{it.id}
   val linkedUsers=db.dao().users(owner.groupId).filter{it.role==Rules.STUDENT}
   assertEquals(size,linkedUsers.size)
   assertEquals(linkedUsers.map{it.id}.toSet(),students.values.map{it.userId}.toSet())
   val operations=(0..5).flatMap{db.dao().audit(owner.groupId,it*100)}
   assertEquals(students.keys,operations.filter{it.operation=="CREATE_STUDENT"}.map{it.targetId}.toSet())
   assertEquals(size,operations.count{it.operation=="CREATE_STUDENT" && it.actorId==owner.id})
   val batch=svc.importHistory().single()
   assertEquals(batch.id,operations.single{it.operation=="IMPORT_BATCH"}.targetId)
   assertEquals(size,batch.totalCount);assertEquals(size,batch.savedCount);assertEquals(0,batch.rejectedCount)
   val items=db.dao().importItems(batch.id)
   assertEquals((3..502).toList(),items.map{requireNotNull(it.sourceRow)}.sorted())
   assertEquals(students.keys,items.map{requireNotNull(it.studentId)}.toSet())
   assertTrue(items.all{it.candidateName==null && it.candidateNumber==null && it.studentId!=null})
   Log.i("HADER-ROSTER-QA","format=$format rows=$size previewAndSelectMs=$previewMs atomicCommitMs=$commitMs fileBacked=true")
  }finally{
   db.close();context.deleteDatabase(dbName)
   KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(tag);deleteEntry("$tag.encryption")}
  }
 }
 @Test fun csv500PreviewConfirmAndAudit()=exercise("csv",csv())
 @Test fun xlsx500PreviewConfirmAndAudit()=exercise("xlsx",xlsx())
}
