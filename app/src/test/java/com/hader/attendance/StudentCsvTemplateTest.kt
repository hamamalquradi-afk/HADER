package com.hader.attendance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StudentCsvTemplateTest {
 private val route=Route(Page.STUDENTS,query="synthetic")
 private val scope=ImportScope("synthetic-owner","synthetic-group")
 private val request=StudentCsvTemplateRequest(route,scope)
 private val current=ImportPickerScope(route,scope.actorId)

 @Test fun templateHasOnlyTwoCompatibleHeadersAndNoStudentRows(){
  val bytes=blankStudentCsvTemplate()
  assertEquals("name,university_id\r\n",bytes.toString(Charsets.UTF_8))
  assertTrue(StudentImport.candidates(bytes.inputStream(),"csv").isEmpty())
 }

 @Test fun syntheticArabicRowRoundTripsAndKeepsLeadingZeros(){
  val populated=blankStudentCsvTemplate()+"طالب اختباري,00042\r\n".toByteArray(Charsets.UTF_8)
  assertEquals(listOf(ReviewRow(2,"طالب اختباري","00042")),StudentImport.candidates(populated.inputStream(),"csv"))
 }

 @Test fun pdfFormatUsesSameExplicitDestinationAndStaleRequestGuard(){
  val pdf=request.copy(format=StudentTemplateFormat.PDF)
  assertEquals("application/pdf",pdf.format.mime)
  assertEquals("hader-students-template.pdf",pdf.format.filename)
  assertEquals(ImportPickerDecision.OPEN,decideStudentCsvTemplateResult(true,true,false,pdf,current))
  assertEquals(ImportPickerDecision.IGNORE,decideStudentCsvTemplateResult(false,false,false,pdf,current))
  assertEquals(ImportPickerDecision.RETRY,decideStudentCsvTemplateResult(true,true,false,null,current))
  assertEquals(ImportPickerDecision.RETRY,decideStudentCsvTemplateResult(true,true,false,pdf,current.copy(actorId="other")))
 }
 @Test fun onlyASelectedCurrentBoundDestinationAllowsWrite(){
  assertEquals(ImportPickerDecision.OPEN,decideStudentCsvTemplateResult(true,true,false,request,current))
  assertEquals(ImportPickerDecision.IGNORE,decideStudentCsvTemplateResult(false,false,false,request,current))
  val retryCases=listOf(
   decideStudentCsvTemplateResult(true,true,false,null,current),
   decideStudentCsvTemplateResult(true,false,false,request,current),
   decideStudentCsvTemplateResult(true,true,true,request,current),
   decideStudentCsvTemplateResult(true,true,false,request,current.copy(actorId=null)),
   decideStudentCsvTemplateResult(true,true,false,request,current.copy(actorId="other")),
   decideStudentCsvTemplateResult(true,true,false,request,current.copy(route=route.copy(query="different"))),
   decideStudentCsvTemplateResult(true,true,false,request.copy(route=Route(Page.HOME)),current.copy(route=Route(Page.HOME)))
  )
  assertTrue(retryCases.all{it==ImportPickerDecision.RETRY})
 }
}
