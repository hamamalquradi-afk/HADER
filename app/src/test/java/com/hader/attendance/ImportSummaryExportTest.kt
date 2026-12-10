package com.hader.attendance

import java.io.ByteArrayOutputStream
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ImportSummaryExportTest {
 private val route=Route(Page.IMPORT_HISTORY)
 private val ownerScope=ImportScope("synthetic-owner-id","synthetic-group-id")
 private val request=ImportSummaryExportRequest(route,ownerScope)

 private fun batch()=ImportBatch(
  id="PRIVATE_BATCH_ID",groupId="PRIVATE_GROUP_ID",actorId="PRIVATE_ACTOR_ID",
  kind="STUDENTS",format="csv",sourceSha256="PRIVATE_SOURCE_DIGEST",
  profileVersion="PRIVATE_PROFILE",targetKey="PRIVATE_TARGET",termId="PRIVATE_TERM",
  scheduleId="PRIVATE_SCHEDULE",planSha256="PRIVATE_PLAN_DIGEST",
  totalCount=7,selectedCount=5,savedCount=5,rejectedCount=2,status="COMMITTED",
  createdAt=0L,confirmedAt=1_700_000_000_123L
 )

 @Test fun committedSummaryExportsOnlyWhitelistedRedactedFields(){
  val committed=batch()
  val pending=committed.copy(id="PRIVATE_PENDING_BATCH",kind="PRIVATE_KIND",
   format="private-format",status="DRAFT",sourceSha256="PRIVATE_PENDING_DIGEST")
  val csv=RedactedImportSummaryCsv.encode(listOf(committed,pending),ZoneId.of("UTC")).toString(Charsets.UTF_8)
  assertEquals(
   "\"type\",\"format\",\"day\",\"total_count\",\"selected_count\",\"saved_count\",\"rejected_count\"\r\n"+
    "\"students\",\"csv\",\"2023-11-14\",\"7\",\"5\",\"5\",\"2\"\r\n",
   csv
  )
  listOf("PRIVATE_BATCH_ID","PRIVATE_GROUP_ID","PRIVATE_ACTOR_ID","PRIVATE_SOURCE_DIGEST",
   "PRIVATE_PROFILE","PRIVATE_TARGET","PRIVATE_TERM","PRIVATE_SCHEDULE","PRIVATE_PLAN_DIGEST",
   "PRIVATE_PENDING_BATCH","PRIVATE_PENDING_DIGEST","PRIVATE_KIND","private-format").forEach{
   assertFalse("Redacted export leaked $it",csv.contains(it))
  }
  assertFalse(csv.contains(":"))
 }

 @Test fun invalidSummaryIsRejectedBeforeOpeningDestination(){
  var opens=0
  assertThrows(IllegalArgumentException::class.java){
   writeRedactedImportSummary(
    prepare={RedactedImportSummaryCsv.encode(listOf(batch().copy(savedCount=6)))},
    openDestination={opens++;ByteArrayOutputStream()}
   )
  }
  assertEquals(0,opens)
 }

 @Test fun validatedBytesAreWrittenThenFlushedAndClosed(){
  val events=mutableListOf<String>()
  val bytes=RedactedImportSummaryCsv.encode(listOf(batch()),ZoneId.of("UTC"))
  val destination=object:ByteArrayOutputStream(){
   override fun flush(){events.add("flush");super.flush()}
   override fun close(){events.add("close");super.close()}
  }
  writeRedactedImportSummary(
   prepare={events.add("prepare");bytes},
   openDestination={events.add("open");destination}
  )
  assertEquals(listOf("prepare","open","flush","close"),events)
  assertArrayEquals(bytes,destination.toByteArray())
 }

 @Test fun selectedCurrentDestinationAllowsTheWriteDecision(){
  assertEquals(ImportSummaryExportDecision.WRITE,
   decideImportSummaryExportResult(true,true,false,request,route,ownerScope.actorId))
 }

 @Test fun cancellationNeverAllowsAWrite(){
  assertEquals(ImportSummaryExportDecision.IGNORE,
   decideImportSummaryExportResult(false,false,false,request,route,ownerScope.actorId))
 }

 @Test fun lostOrStaleScopeFailsClosed(){
  assertEquals(ImportSummaryExportDecision.RETRY,
   decideImportSummaryExportResult(true,true,false,null,route,ownerScope.actorId))
  assertEquals(ImportSummaryExportDecision.RETRY,
   decideImportSummaryExportResult(true,true,false,request,Route(Page.HOME),ownerScope.actorId))
  assertEquals(ImportSummaryExportDecision.RETRY,
   decideImportSummaryExportResult(true,true,false,request,route,"different-owner"))
  assertEquals(ImportSummaryExportDecision.RETRY,
   decideImportSummaryExportResult(true,false,false,request,route,ownerScope.actorId))
  assertEquals(ImportSummaryExportDecision.RETRY,
   decideImportSummaryExportResult(true,true,true,request,route,ownerScope.actorId))
 }
}
