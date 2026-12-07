package com.hader.attendance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StudentCsvProjectionAndroidTest {
 @Test fun nonRosterColumnsDoNotCreateStudentsAndIncompleteRosterRowsRemainEditable(){
  val csv="name,university_id,grade,signature\n"+
   ",,97.50,NOT_ROSTER\n"+
   "طالب تجريبي,00042,91.25,\n"+
   ",00043,90.25,\n"+
   "طالب دون رقم,,,SYNTHETIC\n"
  val candidates=StudentImport.candidates(csv.byteInputStream(),"csv")
  assertEquals(listOf(
   ReviewRow(3,"طالب تجريبي","00042"),
   ReviewRow(4,"","00043"),
   ReviewRow(5,"طالب دون رقم","")
  ),candidates)
  val review=StudentReview(ImportScope("synthetic","group"),candidates, emptySet())
  assertFalse(review.rows.any{it.selected})
  assertEquals(listOf(ImportRow("طالب تجريبي","00042")),review.selectValid().plan())
  assertEquals(setOf(4,5),review.issues().filterValues{it.isNotEmpty()}.keys)
 }
}
