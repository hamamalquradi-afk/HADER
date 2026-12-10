package com.hader.attendance

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class StudentXlsxTemplateTest {
 private val sheetPath="xl/worksheets/sheet1.xml"
 private fun contents(bytes:ByteArray)=linkedMapOf<String,String>().apply {
  ZipInputStream(bytes.inputStream()).use { z ->
   while (true) {
    val entry=z.nextEntry?:break
    assertNull(put(entry.name,z.readBytes().toString(Charsets.UTF_8)))
    z.closeEntry()
   }
  }
 }
 private fun workbook(parts:Map<String,String>):ByteArray {
  val result=ByteArrayOutputStream()
  ZipOutputStream(result).use { z ->
   for ((name,xml) in parts) {
    z.putNextEntry(ZipEntry(name));z.write(xml.toByteArray(Charsets.UTF_8));z.closeEntry()
   }
  }
  return result.toByteArray()
 }

 @Test fun validBlankWorkbookHasOnlyHeadersAndTextIdColumn(){
  val bytes=StudentTemplateFormat.XLSX.bytes()
  assertTrue(bytes.size in 512..4096)
  assertArrayEquals(bytes,StudentTemplateFormat.XLSX.bytes())
  val parts=contents(bytes)
  assertEquals(setOf("[Content_Types].xml","_rels/.rels","xl/workbook.xml",
   "xl/_rels/workbook.xml.rels",sheetPath,"xl/styles.xml"),parts.keys)
  val sheet=parts.getValue(sheetPath)
  assertEquals(1,Regex("<row ").findAll(sheet).count())
  assertTrue(sheet.contains("min=\"2\" max=\"2\" width=\"21\" customWidth=\"1\" style=\"1\""))
  assertTrue(parts.getValue("xl/styles.xml").contains("numFmtId=\"49\""))
  assertTrue(sheet.contains("rightToLeft=\"1\""))
  assertTrue(sheet.contains("<t>الاسم الكامل</t>"))
  assertTrue(sheet.contains("<t>الرقم الجامعي</t>"))
  assertTrue(StudentImport.candidates(bytes.inputStream(),"xlsx").isEmpty())
 }

 @Test fun anExplicitTextRowKeepsTheLeadingZerosWithRealImporter(){
  val parts=contents(blankStudentXlsxTemplate())
  val row="""<row r="2"><c r="A2" t="inlineStr"><is><t>طالب اختباري</t></is></c><c r="B2" s="1" t="inlineStr"><is><t>00042</t></is></c></row>"""
  parts[sheetPath]=parts.getValue(sheetPath).replace("</sheetData>",row+"</sheetData>")
  assertEquals(listOf(ReviewRow(2,"طالب اختباري","00042")),
   StudentImport.candidates(workbook(parts).inputStream(),"xlsx"))
 }

 @Test fun selectedOutputFormatIsBoundAcrossNativePickerResult(){
  val route=Route(Page.STUDENTS,query="synthetic")
  val scope=ImportScope("synthetic-owner","synthetic-group")
  val current=ImportPickerScope(route,scope.actorId)
  val request=StudentCsvTemplateRequest(route,scope,StudentTemplateFormat.XLSX)
  assertEquals("hader-students-template.xlsx",request.format.filename)
  assertEquals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",request.format.mime)
  assertEquals(ImportPickerDecision.OPEN,decideStudentCsvTemplateResult(true,true,false,request,current))
  assertEquals(ImportPickerDecision.IGNORE,decideStudentCsvTemplateResult(false,false,false,request,current))
  assertEquals(ImportPickerDecision.RETRY,
   decideStudentCsvTemplateResult(true,true,false,request,current.copy(actorId="other")))
 }
}
