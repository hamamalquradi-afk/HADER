package com.hader.attendance

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

class OwnershipCommitTest {
 private val owner=KeyPairGenerator.getInstance("EC").apply{initialize(256)}.generateKeyPair()
 private val other=KeyPairGenerator.getInstance("EC").apply{initialize(256)}.generateKeyPair()
 private val activation="synthetic-activation-token"
 private val offerAt=100_000L
 private val committedAt=offerAt+50L
 private val recoveredAt=offerAt+172_800_000L

 @Test fun delayedRecoveryChecksOfferAtAuthenticatedTime(){
  val offer=listOf("HADER-TRANSFER-v1","group","deputy","key","transfer",offerAt.toString(),"signed")
  val wire=OwnershipCommit.sign(activation,committedAt,::sign)
  val checkedAt=OwnershipCommit.verify(wire,activation,recoveredAt,::verify)
  assertEquals(committedAt,checkedAt)
  assertTrue(OwnershipOffer.matches(offer,"group","deputy","key","transfer",checkedAt))
  assertFalse(OwnershipOffer.matches(offer,"group","deputy","key","transfer",recoveredAt))
 }

 @Test fun mismatchedActivationKeyOrTimeIsRejected(){
  val wire=OwnershipCommit.sign(activation,committedAt,::sign)
  assertThrows(IllegalArgumentException::class.java){OwnershipCommit.verify(wire,"different",recoveredAt,::verify)}
  assertThrows(IllegalArgumentException::class.java){OwnershipCommit.verify(wire,activation,committedAt-1,::verify)}
  assertThrows(IllegalArgumentException::class.java){
   OwnershipCommit.verify(wire.replace("|$committedAt|","|${committedAt-1}|"),activation,recoveredAt,::verify)
  }
  val wrongSigner=OwnershipCommit.sign(activation,committedAt){sign(it,other)}
  assertThrows(IllegalArgumentException::class.java){OwnershipCommit.verify(wrongSigner,activation,recoveredAt,::verify)}
 }

 @Test fun noncanonicalOrUnboundedInputsFailClosed(){
  val wire=OwnershipCommit.sign(activation,committedAt,::sign)
  for(invalid in listOf("$wire|extra","x".repeat(769),wire.replace("|$committedAt|","|0$committedAt|"))){
   assertThrows(IllegalArgumentException::class.java){OwnershipCommit.verify(invalid,activation,recoveredAt,::verify)}
  }
  assertThrows(IllegalArgumentException::class.java){OwnershipCommit.sign(activation,0,::sign)}
 }

 private fun sign(message:String)=sign(message,owner)
 private fun sign(message:String,key:KeyPair)=Base64.getEncoder().encodeToString(Signature.getInstance("SHA256withECDSA").run{
  initSign(key.private);update(message.toByteArray(Charsets.US_ASCII));sign()
 })
 private fun verify(message:String,signature:String)=Signature.getInstance("SHA256withECDSA").run{
  initVerify(owner.public);update(message.toByteArray(Charsets.US_ASCII));verify(Base64.getDecoder().decode(signature))
 }
}
