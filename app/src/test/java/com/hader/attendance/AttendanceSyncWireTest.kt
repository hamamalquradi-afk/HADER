package com.hader.attendance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AttendanceSyncWireTest {
 @Test fun includesSeparatorAndSignatureInFinalFileLimit(){
  assertEquals(AttendanceSyncWire.MAX_BYTES,
   AttendanceSyncWire.complete("A".repeat(AttendanceSyncWire.MAX_BYTES-4),"SIG").length)
  assertThrows(IllegalArgumentException::class.java){
   AttendanceSyncWire.complete("A".repeat(AttendanceSyncWire.MAX_BYTES-3),"SIG")
  }
 }
 @Test fun rejectsInvalidReadCountsAndAllowsExactLimit(){
  assertTrue(AttendanceSyncWire.canAppend(AttendanceSyncWire.MAX_BYTES-1,1))
  assertFalse(AttendanceSyncWire.canAppend(AttendanceSyncWire.MAX_BYTES,1))
  assertFalse(AttendanceSyncWire.canAppend(0,0))
  assertFalse(AttendanceSyncWire.canAppend(0,-1))
  assertFalse(AttendanceSyncWire.canAppend(Int.MAX_VALUE,Int.MAX_VALUE))
 }
 @Test fun rejectsIncompleteOutput(){
  assertThrows(IllegalArgumentException::class.java){AttendanceSyncWire.complete("","SIG")}
  assertThrows(IllegalArgumentException::class.java){AttendanceSyncWire.complete("DATA","")}
 }
}
