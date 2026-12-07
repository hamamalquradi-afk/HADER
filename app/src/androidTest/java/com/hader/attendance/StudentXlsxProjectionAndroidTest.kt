package com.hader.attendance

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StudentXlsxProjectionAndroidTest {
 private fun workbook(number:String,extra:String):ByteArray {
  val rows="""<row r="1"><c r="A1" t="inlineStr"><is><t>الاسم</t></is></c><c r="B1" t="inlineStr"><is><t>الرقم الجامعي</t></is></c><c r="C1" t="inlineStr"><is><t>الدرجة</t></is></c></row>
   <row r="3"><c r="A3" t="inlineStr"><is><t>طالب تجريبي</t></is></c>$number$extra</row>
   <row r="4"><c r="C4"><v>77.5</v></c></row>"""
  val out=ByteArrayOutputStream()
  ZipOutputStream(out).use { zip ->
   mapOf(
    "xl/workbook.xml" to """<workbook xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Synthetic" r:id="rId1"/></sheets></workbook>""",
    "xl/_rels/workbook.xml.rels" to """<Relationships><Relationship Id="rId1" Target="worksheets/sheet1.xml"/></Relationships>""",
    "xl/worksheets/sheet1.xml" to "<worksheet><sheetData>$rows</sheetData></worksheet>"
   ).forEach{(name,xml)->zip.putNextEntry(ZipEntry(name));zip.write(xml.toByteArray());zip.closeEntry()}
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
}
