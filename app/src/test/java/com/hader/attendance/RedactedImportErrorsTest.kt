package com.hader.attendance

import org.junit.Assert.*
import org.junit.Test

class RedactedImportErrorsTest{
 private val scope=ImportScope("PRIVATE_ACTOR","PRIVATE_GROUP")
 private val review=StudentReview(scope,listOf(
  ReviewRow(2,"=PRIVATE_NAME\nPRIVATE_PATH","PRIVATE_ID",true),
  ReviewRow(3,"PRIVATE_NAME2","00042"),
  ReviewRow(4,"PRIVATE_NAME3","00042"),
  ReviewRow(5,"PRIVATE_NAME4","00043")
 ),setOf("00043"))
 @Test fun studentErrorsContainOnlyFixedFieldsAndRows(){
  val csv=RedactedImportErrorsCsv.students(review).toString(Charsets.UTF_8)
  assertEquals("\"source_row\",\"source_page\",\"error_category\",\"validation_reason\",\"resolution_status\"\r\n"+
   "\"2\",\"\",\"invalid_name\",\"اسم ناقص أو غير صالح\",\"selected_needs_review\"\r\n"+
   "\"2\",\"\",\"invalid_university_id\",\"رقم جامعي ناقص أو غير صالح\",\"selected_needs_review\"\r\n"+
   "\"3\",\"\",\"duplicate_id\",\"رقم مكرر في الكشف\",\"unselected_needs_review\"\r\n"+
   "\"4\",\"\",\"duplicate_id\",\"رقم مكرر في الكشف\",\"unselected_needs_review\"\r\n"+
   "\"5\",\"\",\"existing_id\",\"رقم موجود في المجموعة\",\"unselected_needs_review\"\r\n",csv)
  listOf("PRIVATE_","00042","00043","=PRIVATE").forEach{assertFalse(csv.contains(it))}
 }
 @Test fun catalogUnknownMessagesCannotLeakPrivateData(){
  val row=CatalogCandidate(7,mapOf("teacher" to "PRIVATE_TEACHER","room" to "/private/path"),issues=listOf(
   "وقت غير صالح؛ استخدم HH:mm","=PRIVATE_GRADE,PRIVATE_SIGNATURE\r\nPRIVATE_ID","=PRIVATE_OTHER"),selected=true)
  val csv=RedactedImportErrorsCsv.catalog(listOf(row)).toString(Charsets.UTF_8)
  assertTrue(csv.contains("\"7\",\"\",\"invalid_time\""))
  assertTrue(csv.contains("\"7\",\"\",\"validation_error\""))
  assertEquals(3,csv.lineSequence().filter{it.isNotBlank()}.count())
  assertFalse(csv.contains("PRIVATE"));assertFalse(csv.contains("/private/"))
 }
 @Test fun cancellationAndSupersededPreviewRejectCallback(){
  val preview=ImportErrorPreview.Students(review)
  val other=ImportErrorPreview.Students(review)
  val route=Route(Page.IMPORT_PREVIEW)
  val pending=ImportErrorExportRequest(route,preview)
  assertEquals(ImportPickerDecision.OPEN,decideImportErrorExportResult(true,true,false,pending,preview,route,scope.actorId))
  assertEquals(ImportPickerDecision.IGNORE,decideImportErrorExportResult(false,false,false,pending,preview,route,scope.actorId))
  assertEquals(ImportPickerDecision.RETRY,decideImportErrorExportResult(true,true,false,pending,other,route,scope.actorId))
  assertEquals(ImportPickerDecision.RETRY,decideImportErrorExportResult(true,true,false,pending,null,route,scope.actorId))
  assertEquals(ImportPickerDecision.RETRY,decideImportErrorExportResult(true,true,false,pending,preview,Route(Page.HOME),scope.actorId))
  assertEquals(ImportPickerDecision.RETRY,decideImportErrorExportResult(true,true,false,pending,preview,route,"other"))
  assertEquals(ImportPickerDecision.RETRY,decideImportErrorExportResult(true,false,false,pending,preview,route,scope.actorId))
  assertEquals(ImportPickerDecision.RETRY,decideImportErrorExportResult(true,true,true,pending,preview,route,scope.actorId))
 }
 @Test fun verifiedWriterRejectsShortOrChangedOutputAndNeverOpensOnDeniedPreparation(){
  val bytes=RedactedImportErrorsCsv.students(review)
  var opens=0
  assertThrows(IllegalArgumentException::class.java){
   writeVerifiedImportErrors({throw IllegalArgumentException("denied")},{opens++;java.io.ByteArrayOutputStream()},{bytes.inputStream()})
  }
  assertEquals(0,opens)
  var closed=false
  val output=object:java.io.ByteArrayOutputStream(){override fun close(){closed=true;super.close()}}
  writeVerifiedImportErrors({bytes},{output},{assertTrue(closed);output.toByteArray().inputStream()})
  assertArrayEquals(bytes,output.toByteArray())
  for(wrong in listOf(byteArrayOf(),bytes.copyOf(bytes.size-1),bytes+byteArrayOf(1),bytes.clone().apply{this[0]=0})){
   assertThrows(IllegalArgumentException::class.java){writeVerifiedImportErrors({bytes},{java.io.ByteArrayOutputStream()},{wrong.inputStream()})}
  }
  assertThrows(IllegalArgumentException::class.java){writeVerifiedImportErrors({bytes},{null},{bytes.inputStream()})}
  assertThrows(IllegalArgumentException::class.java){writeVerifiedImportErrors({bytes},{java.io.ByteArrayOutputStream()},{null})}
 }
 @Test fun formulaPrefixesAndArbitraryCsvPayloadCannotCrossAllowlist(){
  val malicious=listOf("=HYPERLINK(\"private\")","+123","-123","@SUM(A1)","\t=1","\r=1","\nprivate","PRIVATE,\"quoted\"")
  val csv=RedactedImportErrorsCsv.catalog(listOf(CatalogCandidate(8,mapOf("teacher" to "=PRIVATE"),issues=malicious))).toString(Charsets.UTF_8)
  assertEquals("\"source_row\",\"source_page\",\"error_category\",\"validation_reason\",\"resolution_status\"\r\n"+
   "\"8\",\"\",\"validation_error\",\"خطأ تحقق يتطلب المراجعة\",\"unselected_needs_review\"\r\n",csv)
 }
 @Test fun emptyErrorsProduceOnlyHeader(){
  val csv=RedactedImportErrorsCsv.students(StudentReview(scope,emptyList(),emptySet())).toString(Charsets.UTF_8)
  assertEquals(1,csv.lineSequence().filter{it.isNotBlank()}.count())
 }
}
