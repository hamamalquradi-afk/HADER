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
 @Test fun cameraLossWhileRearmingUsesFallbackOnce(){
  var unavailable=0
  QrCameraCalls.rearm({unavailable++}){throw SecurityException()}
  QrCameraCalls.rearm({unavailable++}){throw RuntimeException("camera service lost")}
  QrCameraCalls.rearm({unavailable++}){}
  org.junit.Assert.assertEquals(2,unavailable)
 }

 @Test fun cameraCleanupAttemptsReleaseEvenIfCallbacksAndPreviewAreUnavailable(){
  val calls=mutableListOf<String>()
  QrCameraCalls.close(
   {calls.add("detach");throw RuntimeException("callback unavailable")},
   {calls.add("stop");throw RuntimeException("preview unavailable")},
   {calls.add("release");throw RuntimeException("already disconnected")}
  )
  org.junit.Assert.assertEquals(listOf("detach","stop","release"),calls)
 }
 @Test fun realQrRoundTripKeepsExactCaseAndPunctuationAtMaximumLength(){
  val prefix="HADER-ATTEND-v1|Synthetic_aBc-+/_=|"
  for(value in listOf(prefix,prefix+"q".repeat(QrInput.MAX_TEXT-prefix.length))){
   val matrix=requireNotNull(QrExchange.matrix(value))
   val luma=ByteArray(matrix.width*matrix.height){i->
    if(matrix[i%matrix.width,i/matrix.width]) 0 else 0xff.toByte()
   }
   org.junit.Assert.assertEquals(value,QrExchange.decodeFrame(luma,matrix.width,matrix.height))
  }
 }

 @Test fun realQrDecoderRejectsTruncatedAndBlankFrames(){
  org.junit.Assert.assertNull(QrExchange.decodeFrame(ByteArray(255),16,16))
  org.junit.Assert.assertNull(QrExchange.decodeFrame(ByteArray(256){0xff.toByte()},16,16))
  org.junit.Assert.assertNull(QrExchange.matrix("x".repeat(QrInput.MAX_TEXT+1)))
 }
}
