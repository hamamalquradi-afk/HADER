package com.hader.attendance

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.security.KeyStore
import java.util.UUID
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StudentXlsxProjectionAndroidTest {
 private fun workbook(number:String,extra:String,styles:String?=null):ByteArray {
  val rows="""<row r="1"><c r="A1" t="inlineStr"><is><t>الاسم</t></is></c><c r="B1" t="inlineStr"><is><t>الرقم الجامعي</t></is></c><c r="C1" t="inlineStr"><is><t>الدرجة</t></is></c></row>
   <row r="3"><c r="A3" t="inlineStr"><is><t>طالب تجريبي</t></is></c>$number$extra</row>
   <row r="4"><c r="C4"><v>77.5</v></c></row>"""
  val out=ByteArrayOutputStream()
  ZipOutputStream(out).use { zip ->
   mapOf(
    "xl/workbook.xml" to """<workbook xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Synthetic" r:id="rId1"/></sheets></workbook>""",
    "xl/_rels/workbook.xml.rels" to """<Relationships><Relationship Id="rId1" Target="worksheets/sheet1.xml"/></Relationships>""",
    "xl/worksheets/sheet1.xml" to "<worksheet><sheetData>$rows</sheetData></worksheet>"
   ).plus(if(styles==null)emptyMap() else mapOf("xl/styles.xml" to styles)).forEach{(name,xml)->zip.putNextEntry(ZipEntry(name));zip.write(xml.toByteArray());zip.closeEntry()}
  }
  return out.toByteArray()
 }
 private val textId="""<c r="B3" t="inlineStr"><is><t>00042</t></is></c>"""
 @Test fun importsOnlyApprovedColumnsAndKeepsOriginalRowAndId(){
  val data=workbook(textId,"""<c r="C3"><v>97.5</v></c><c r="D3" t="b"><v>1</v></c>""")
  val candidates=StudentImport.candidates(data.inputStream(),"xlsx")
  assertEquals(listOf(ReviewRow(3,"طالب تجريبي","00042")),candidates)
  val review=StudentReview(ImportScope("synthetic","sample"),candidates,emptySet())
  assertEquals(listOf(ImportRow("طالب تجريبي","00042")),review.selectValid().plan())
 }
 @Test fun rejectsDecimalInSelectedId(){
  val data=workbook("""<c r="B3"><v>42.5</v></c>""","")
  val e=runCatching{StudentImport.candidates(data.inputStream(),"xlsx")}.exceptionOrNull()
  assertTrue("A decimal ID must be rejected by ID validation",e is IllegalArgumentException && e.message=="استخدم تنسيق نص للرقم الجامعي")
 }
 @Test fun formulaPolicyAlsoAppliesToUnselectedColumn(){
  val data=workbook(textId,"""<c r="C3"><f>1+1</f><v>2</v></c>""")
  val e=runCatching{StudentImport.candidates(data.inputStream(),"xlsx")}.exceptionOrNull()
  assertTrue("An unselected formula must still be rejected",e is IllegalArgumentException && e.message=="الصيغ الحسابية غير مدعومة؛ استخدم قيمًا نصية")
 }
 @Test fun numericDisplayZerosSurviveExplicitRoomCommit(){
  val styles="""<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
   <numFmts count="1"><numFmt numFmtId="164" formatCode="00000"/></numFmts>
   <cellStyleXfs count="1"><xf numFmtId="0"/></cellStyleXfs>
   <cellXfs count="2"><xf numFmtId="0" xfId="0"/><xf numFmtId="164" xfId="0"/></cellXfs>
  </styleSheet>"""
  val sheet=workbook("""<c r="B3" s="1" t="n"><v>42</v></c>""","""<c r="C3" t="n"><v>97.5</v></c>""",styles)
  val context=InstrumentationRegistry.getInstrumentation().targetContext
  val alias="hader.qa.xlsx.display."+UUID.randomUUID()
  val db=Room.inMemoryDatabaseBuilder(context,HaderDatabase::class.java).addCallback(SchemaFour.CALLBACK).build()
  try{
   val service=Administration(db,DeviceIdentity(alias))
   service.createGroup("Synthetic XLSX style","Synthetic QA")
   val preview=service.prepareStudentReview(sheet.inputStream(),"xlsx")
   assertEquals(listOf(ReviewRow(3,"طالب تجريبي","00042")),preview.rows)
   assertEquals(0,service.studentCount())
   assertEquals(1,service.commitStudentReview(preview.toggle(3)))
   assertEquals("00042",service.students().single().universityId)
   assertTrue(service.students("42").none{it.universityId=="42"})
   val batch=service.importHistory().single()
   assertEquals(3,db.dao().importItems(batch.id).single().sourceRow)
  }finally{
   db.close()
   KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(alias);deleteEntry("$alias.encryption")}
  }
 }

}
