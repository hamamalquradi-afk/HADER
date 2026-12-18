package com.hader.attendance

import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class StudentPdfSaveTest{
 private val bytes="%PDF-1.4\nsynthetic writer fixture".toByteArray(Charsets.US_ASCII)
 @Test fun exactBytesAreVerifiedAfterClose(){
  var closed=false
  val out=object:ByteArrayOutputStream(){override fun close(){closed=true;super.close()}}
  writeVerifiedStudentPdf(bytes,{out},{assertTrue(closed);out.toByteArray().inputStream()})
  assertArrayEquals(bytes,out.toByteArray())
 }
 @Test fun zeroByteTruncatedCorruptedOrExtraContentIsRejected(){
  val wrong=listOf(byteArrayOf(),bytes.copyOf(bytes.size-1),bytes.clone().apply{this[7]=0},bytes+byteArrayOf(1))
  wrong.forEach{data->assertThrows(IllegalArgumentException::class.java){
   writeVerifiedStudentPdf(bytes,{ByteArrayOutputStream()},{data.inputStream()})
  }}
 }
 @Test fun badSourceAndMissingStreamsAreRejected(){
  var opened=false
  assertThrows(IllegalArgumentException::class.java){
   writeVerifiedStudentPdf(byteArrayOf(),{opened=true;ByteArrayOutputStream()},{bytes.inputStream()})
  }
  assertFalse(opened)
  assertThrows(IllegalArgumentException::class.java){writeVerifiedStudentPdf(bytes,{null},{bytes.inputStream()})}
  assertThrows(IllegalArgumentException::class.java){writeVerifiedStudentPdf(bytes,{ByteArrayOutputStream()},{null})}
 }
 @Test fun ownershipPayloadIsNeverCreatedWhenDestinationCannotOpen(){
  var created=false
  assertThrows(IllegalArgumentException::class.java){
   writeVerifiedDocument({null},{null}){created=true;byteArrayOf(1)}
  }
  assertFalse(created)
 }

 @Test fun committedOwnershipDocumentRejectsProviderThatSilentlyKeepsOnlyPrefix(){
  val signedFixture=byteArrayOf(1,2,3)
  var committed=0
  assertThrows(IllegalArgumentException::class.java){
   writeVerifiedDocument({ByteArrayOutputStream()},{byteArrayOf(1,2).inputStream()}){
    committed++;signedFixture
   }
  }
  assertEquals(1,committed)
 }
}
