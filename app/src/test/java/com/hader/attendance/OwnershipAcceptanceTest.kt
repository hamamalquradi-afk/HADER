package com.hader.attendance

import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

class OwnershipAcceptanceTest{
 private val digest="01".repeat(32)
 private val transport=Base64.getEncoder().encodeToString(KeyPairGenerator.getInstance("RSA").apply{initialize(2048)}.generateKeyPair().public.encoded)

 @Test fun newProofBindsExactOfferRevisionAndEncryptionRecipient(){
  val message=OwnershipAcceptance.message("transfer",digest,7,transport)
  val keys=KeyPairGenerator.getInstance("EC").apply{initialize(256)}.generateKeyPair()
  val signature=Signature.getInstance("SHA256withECDSA").apply{initSign(keys.private);update(message.toByteArray(Charsets.UTF_8))}.sign()
  val encoded=Base64.getEncoder().encodeToString(signature)
  val proof=requireNotNull(OwnershipAcceptance.parse(message+"|"+encoded))
  assertEquals(transport,proof.recipientKey)
  assertTrue(proof.matches(digest,7))
  assertFalse(proof.matches(digest,8))
  assertFalse(proof.matches("10".repeat(32),7))
  assertTrue(verifies(keys.public,proof.signedMessage,signature))
  val tampered=requireNotNull(OwnershipAcceptance.parse(message.replace("|7|","|8|")+"|"+encoded))
  assertFalse(verifies(keys.public,tampered.signedMessage,signature))
 }

 @Test fun malformedRecipientAndRevisionFailClosed(){
  assertNull(OwnershipAcceptance.parse("HADER-TRANSFER-ACCEPT-v2|transfer|"+digest+"|7|not-a-public-key|sig"))
  assertNull(OwnershipAcceptance.parse("HADER-TRANSFER-ACCEPT-v2|transfer|"+digest+"|07|"+transport+"|sig"))
  assertNull(OwnershipAcceptance.parse("x".repeat(2001)))
 }

 @Test fun legacyProofHasNoEncryptionRecipientAndCannotSupplyOne(){
  val wire="HADER-TRANSFER-ACCEPT-v1|transfer|"+digest+"|sig"
  val legacy=requireNotNull(OwnershipAcceptance.parse(wire))
  assertTrue(legacy.matches(digest,8))
  assertNull(legacy.recipientKey)
  assertNull(legacy.revision)
  assertNull(OwnershipAcceptance.parse(wire+"|"+transport))
 }

 private fun verifies(key:java.security.PublicKey,message:String,signature:ByteArray):Boolean =
  Signature.getInstance("SHA256withECDSA").apply{initVerify(key);update(message.toByteArray(Charsets.UTF_8))}.verify(signature)
}
