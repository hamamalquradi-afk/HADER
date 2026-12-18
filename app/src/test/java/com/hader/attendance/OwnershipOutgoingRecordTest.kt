package com.hader.attendance

import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

class OwnershipOutgoingRecordTest {
 private val pair=KeyPairGenerator.getInstance("EC").apply{initialize(256)}.generateKeyPair()
 private val envelope=byteArrayOf(1,2,3,4)
 private val state="a".repeat(64)
 private val acceptance="b".repeat(64)

 @Test fun authenticatesLocalStateButReturnsOnlyOriginalEnvelope(){
  val opened=open(create())
  assertArrayEquals(envelope,opened.envelope)
  assertEquals(state,opened.stateDigest)
  assertEquals(OwnershipSnapshotReceipt.digest(envelope),opened.envelopeDigest)
 }

 @Test fun rejectsTamperedStateAndCiphertextOrDifferentAcceptance(){
  val record=create()
  val stateOffset="HADER-OWNERSHIP-LOCAL-RECORD-v1".length
  val altered=record.clone().also{it[stateOffset]='b'.code.toByte()}
  assertThrows(IllegalArgumentException::class.java){open(altered)}
  assertThrows(IllegalArgumentException::class.java){open(record.clone().also{it[it.lastIndex]=5})}
  assertThrows(IllegalArgumentException::class.java){OwnershipOutgoingRecord.open(record,"c".repeat(64),::verify)}
 }

 @Test fun refusesLegacyAndTruncatedRecords(){
  assertThrows(IllegalArgumentException::class.java){open(envelope)}
  val record=create()
  assertThrows(IllegalArgumentException::class.java){open(record.copyOf(20))}
 }

 private fun create()=OwnershipOutgoingRecord.seal(envelope,state,acceptance,::sign)
 private fun open(bytes:ByteArray)=OwnershipOutgoingRecord.open(bytes,acceptance,::verify)
 private fun sign(message:String)=Base64.getEncoder().encodeToString(Signature.getInstance("SHA256withECDSA").run{
  initSign(pair.private);update(message.toByteArray(Charsets.US_ASCII));sign()
 })
 private fun verify(message:String,value:String)=Signature.getInstance("SHA256withECDSA").run{
  initVerify(pair.public);update(message.toByteArray(Charsets.US_ASCII));verify(Base64.getDecoder().decode(value))
 }
}
