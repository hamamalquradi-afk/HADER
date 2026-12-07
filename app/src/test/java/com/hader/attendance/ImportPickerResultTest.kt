package com.hader.attendance

import org.junit.Assert.assertEquals
import org.junit.Test

class ImportPickerResultTest {
 private val students=ImportPickerScope(Route(Page.STUDENTS),"synthetic-actor")
 private val catalog=ImportPickerScope(Route(Page.SCHEDULE_DETAIL,term="t",id="draft-one"),"synthetic-actor")
 @Test fun currentStudentOrCatalogTargetOpensOnlyOnce() {
  for(scope in listOf(students,catalog)){
   assertEquals(ImportPickerDecision.OPEN,decideImportPickerResult(true,true,false,scope,scope))
   assertEquals(ImportPickerDecision.RETRY,decideImportPickerResult(true,true,false,null,scope))
  }
 }
 @Test fun busyOrRestoredWithoutPickerScopeOffersRetry() {
  assertEquals(ImportPickerDecision.RETRY,decideImportPickerResult(true,true,true,students,students))
  assertEquals(ImportPickerDecision.RETRY,decideImportPickerResult(true,true,false,null,ImportPickerScope(Route(Page.HOME),null)))
 }
 @Test fun differentDraftOrActorNeverOpensFile() {
  assertEquals(ImportPickerDecision.RETRY,decideImportPickerResult(true,true,false,catalog,catalog.copy(route=catalog.route.copy(id="draft-two"))))
  assertEquals(ImportPickerDecision.RETRY,decideImportPickerResult(true,true,false,students,students.copy(actorId="other-synthetic-actor")))
 }
 @Test fun cancellationIsQuietButMissingUriOffersRetry() {
  assertEquals(ImportPickerDecision.IGNORE,decideImportPickerResult(false,false,false,students,students))
  assertEquals(ImportPickerDecision.RETRY,decideImportPickerResult(true,false,false,students,students))
 }
}
