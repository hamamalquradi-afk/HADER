package com.hader.attendance

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ImportSummaryExportAndroidTest {
 private val route=Route(Page.IMPORT_HISTORY)
 private val scope=ImportScope("synthetic-owner-id","synthetic-group-id")
 private val request=ImportSummaryExportRequest(route,scope)

 @Test fun selectedCurrentDestinationAllowsWrite(){
  assertEquals(ImportSummaryExportDecision.WRITE,
   decideImportSummaryExportResult(true,true,false,request,route,scope.actorId))
 }

 @Test fun cancelledDestinationNeverWrites(){
  assertEquals(ImportSummaryExportDecision.IGNORE,
   decideImportSummaryExportResult(false,false,false,request,route,scope.actorId))
 }

 @Test fun missingOrStaleScopeAndDestinationFailClosed(){
  assertEquals(ImportSummaryExportDecision.RETRY,
   decideImportSummaryExportResult(true,true,false,null,route,scope.actorId))
  assertEquals(ImportSummaryExportDecision.RETRY,
   decideImportSummaryExportResult(true,true,false,request,Route(Page.HOME),scope.actorId))
  assertEquals(ImportSummaryExportDecision.RETRY,
   decideImportSummaryExportResult(true,true,false,request,route,"different-owner"))
  assertEquals(ImportSummaryExportDecision.RETRY,
   decideImportSummaryExportResult(true,false,false,request,route,scope.actorId))
  assertEquals(ImportSummaryExportDecision.RETRY,
   decideImportSummaryExportResult(true,true,true,request,route,scope.actorId))
 }
}
