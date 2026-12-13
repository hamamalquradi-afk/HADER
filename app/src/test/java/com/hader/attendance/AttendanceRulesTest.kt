package com.hader.attendance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AttendanceRulesTest {
 @Test fun thirtyMinuteBoundaryAndRollback(){
  val opened=1000L
  assertEquals(AttendanceRules.PRESENT,AttendanceRules.status(opened,opened))
  assertEquals(AttendanceRules.PRESENT,AttendanceRules.status(opened,opened+1_799_999))
  assertEquals(AttendanceRules.LATE,AttendanceRules.status(opened,opened+1_800_000))
  assertThrows(IllegalArgumentException::class.java){AttendanceRules.status(opened,opened-1)}
 }
}
