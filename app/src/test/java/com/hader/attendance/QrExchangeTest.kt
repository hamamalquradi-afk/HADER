package com.hader.attendance

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QrExchangeTest {
 @Test fun acceptsPrintableExchangeTextAndExactLimit(){
  assertTrue(QrInput.accepts("HADER-ATTEND-v1|synthetic-test|abc_+/="))
  assertTrue(QrInput.accepts("x".repeat(QrInput.MAX_TEXT)))
 }

 @Test fun rejectsEmptyOversizeAndNonProtocolText(){
  for(value in listOf("", "x".repeat(QrInput.MAX_TEXT+1), "نص", "A\nB", "A\tB", "A\u007fB")){
   assertFalse(QrInput.accepts(value))
  }
 }

 @Test fun requiresCompleteLumaPlaneWithOverflowSafeDimensions(){
  assertTrue(QrInput.hasUsableFrame(640,480,307200))
  assertFalse(QrInput.hasUsableFrame(640,480,307199))
  assertFalse(QrInput.hasUsableFrame(0,480,307200))
  assertFalse(QrInput.hasUsableFrame(-2,-2,4))
  assertFalse(QrInput.hasUsableFrame(Int.MAX_VALUE,Int.MAX_VALUE,Int.MAX_VALUE))
 }
}
