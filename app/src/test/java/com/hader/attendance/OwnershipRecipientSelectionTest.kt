package com.hader.attendance

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class OwnershipRecipientSelectionTest {
 private val pending=OwnershipRecipientJournal.Pending("g","old","new","transfer","hader.db","1".repeat(64),
  "hader-restored-aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee.db","2".repeat(64),"3".repeat(64),"4".repeat(64),"5".repeat(64))

 @Test fun retriesAfterSelectorWriteWithoutMaterializingOrSelectingAgain(){
  var selected=pending.priorName
  var settled=false
  var writes=0
  var staged=0
  var attempts=0
  fun run()=OwnershipRecipientSelection.complete(pending,{settled},{
   if(selected==pending.priorName)OwnershipRecipientJournal.SelectorState.STILL_PRIOR
   else OwnershipRecipientJournal.SelectorState.ALREADY_CANDIDATE
  },{staged++;pending.candidateName},{selected=it;writes++},{
   if(++attempts==1)throw IOException("interrupted before settlement")
   settled=true
  })
  assertThrows(IOException::class.java){run()}
  assertEquals(pending.candidateName,selected)
  assertEquals(false,settled)
  assertEquals(pending.candidateName,run())
  assertEquals(pending.candidateName,run())
  assertEquals(1,writes)
  assertEquals(1,staged)
  assertEquals(2,attempts)
 }

 @Test fun changedPriorAfterPreparationPreventsSelectorWrite(){
  var checks=0
  assertThrows(IllegalStateException::class.java){
   OwnershipRecipientSelection.complete(pending,{false},{
    if(++checks==1)OwnershipRecipientJournal.SelectorState.STILL_PRIOR
    else error("prior database changed")
   },{pending.candidateName},{throw AssertionError("must not select")},{throw AssertionError("must not settle")})
  }
  assertEquals(2,checks)
 }
}
