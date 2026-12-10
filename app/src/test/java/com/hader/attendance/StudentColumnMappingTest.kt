package com.hader.attendance

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class StudentColumnMappingTest {
 private val scope=ImportScope("synthetic-actor","synthetic-group")
 @Test fun explicitUnknownHeadersProjectOnlyChosenFieldsAndPreserveZeros(){
  val csv="رمز التسجيل,التوقيع,اسم مسجل,grade\r\n00042,PRIVATE_SIGNATURE,طالب اصطناعي,98\r\n"
  val draft=StudentMappingDraft.read(scope,csv.byteInputStream(),"csv")
  val review=draft.project(StudentColumnMapping(2,0),emptySet())
  assertEquals(listOf(ReviewRow(2,"طالب اصطناعي","00042")),review.rows)
  assertEquals("structured-mapped-v1",review.source?.profileVersion)
  assertEquals(ImportSourceMeta.from(csv.toByteArray(),"csv").digest,review.source?.digest)
  assertThrows(IllegalArgumentException::class.java){review.plan()}
  assertEquals("00042",review.selectValid().plan().single().number)
 }
 @Test fun rejectsSameOutOfRangeAndKnownPrivateColumns(){
  val headers=listOf("الاسم","الرقم الجامعي","الدرجات","signature","رقم الصف")
  for(mapping in listOf(StudentColumnMapping(0,0),StudentColumnMapping(0,5),StudentColumnMapping(0,2),StudentColumnMapping(3,1),StudentColumnMapping(0,4))){
   assertThrows(IllegalArgumentException::class.java){mapping.checked(headers)}
  }
 }
 @Test fun missingIdNeverCreatesAnIdentityAndCanBeManuallyResolved(){
  val d=StudentMappingDraft.read(scope,"اسم مسجل\nطالب أول\nطالب ثان".byteInputStream(),"csv")
  val r=d.project(StudentColumnMapping(0,null),emptySet())
  assertEquals(listOf(2,3),r.rows.map{it.sourceRow})
  assertTrue(r.rows.all{it.number.isEmpty()&&!it.selected})
  assertTrue(r.selectValid().rows.none{it.selected})
  assertThrows(IllegalArgumentException::class.java){r.toggle(2).plan()}
  assertEquals(listOf(ImportRow("طالب أول","00001")),r.edit(2,"طالب أول","00001").toggle(2).plan())
 }
 @Test fun mappedXlsxUsesActualSelectedColumnsAndPreservesTextId(){
  val out=ByteArrayOutputStream()
  ZipInputStream(blankStudentXlsxTemplate().inputStream()).use{input->
   ZipOutputStream(out).use{zip->
    while(true){
     val entry=input.nextEntry?:break
     val raw=input.readBytes()
     val edited=if(entry.name=="xl/worksheets/sheet1.xml")raw.toString(Charsets.UTF_8)
      .replace("الاسم الكامل","رمز التسجيل").replace("الرقم الجامعي","اسم مسجل")
      .replace("</sheetData>","<row r=\"2\"><c r=\"A2\" t=\"inlineStr\"><is><t>00042</t></is></c><c r=\"B2\" t=\"inlineStr\"><is><t>طالب اصطناعي</t></is></c></row></sheetData>").toByteArray() else raw
     zip.putNextEntry(ZipEntry(entry.name));zip.write(edited);zip.closeEntry();input.closeEntry()
    }
   }
  }
  val draft=StudentMappingDraft.read(scope,out.toByteArray().inputStream(),"xlsx")
  assertEquals(listOf("رمز التسجيل","اسم مسجل"),draft.headers)
  assertEquals(listOf(ReviewRow(2,"طالب اصطناعي","00042")),draft.project(StudentColumnMapping(1,0),emptySet()).rows)
 }
}
