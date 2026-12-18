package com.hader.attendance

import java.io.IOException
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OwnershipCancellationTest{
 @get:Rule val tmp=TemporaryFolder()
 private val key=KeyPairGenerator.getInstance("EC").apply{initialize(256)}.generateKeyPair()
 private val verifier=Base64.getEncoder().encodeToString(key.public.encoded)
 private val claim=OwnershipCancellation.Claim("group","owner","deputy","transfer",2,
  "1".repeat(64),"2".repeat(64),"3".repeat(64),"4".repeat(64))

 private fun sign(message:String):String=Base64.getEncoder().encodeToString(Signature.getInstance("SHA256withECDSA").run{
  initSign(key.private);update(message.toByteArray(Charsets.US_ASCII));sign()
 })
 private fun verify(message:String,sig:String)=DeviceIdentity.verify(verifier,message,sig)
 private fun issue(c:OwnershipCancellation.Claim=claim,sync:(java.io.File)->Unit={})=
  OwnershipFreezeStore.persistCancellation(tmp.root,c,::sign,::verify,sync)

 @Test fun exactRetryIsDurableAndDoesNotAffectDifferentOffers(){
  assertThrows(IOException::class.java){issue{if(it!=tmp.root)throw IOException("synthetic fsync")}}
  val wire=issue()
  assertEquals(claim,OwnershipCancellation.parse(wire,::verify))
  assertEquals(wire,issue())
  assertThrows(IllegalArgumentException::class.java){issue(claim.copy(receiptDigest="5".repeat(64)))}
  assertThrows(IllegalArgumentException::class.java){OwnershipFreezeStore.requireNotCancelled(tmp.root,"group","transfer")}
  OwnershipFreezeStore.requireNotCancelled(tmp.root,"group","other")
  OwnershipFreezeStore.requireNotCancelled(tmp.root,"other","transfer")
  OwnershipFreezeStore.requireNotFrozen(tmp.root,"group")
 }
 @Test fun recipientPersistsExactNoticeBeforeReturningAndFailsClosedOnDamage(){
  val wire=issue()
  fun receive(w:String=wire,sync:(java.io.File)->Unit={})=
   OwnershipFreezeStore.persistRecipientCancellation(tmp.root,claim,w,::verify,sync)
  assertThrows(IllegalArgumentException::class.java){receive(wire+"|extra")}
  OwnershipFreezeStore.requireRecipientNotCancelled(tmp.root,"group","transfer")
  assertThrows(IOException::class.java){
   receive{if(it!=tmp.root)throw IOException("synthetic recipient fsync")}
  }
  assertThrows(IllegalArgumentException::class.java){
   OwnershipFreezeStore.requireRecipientNotCancelled(tmp.root,"group","transfer")
  }
  receive()
  receive(claim.canonical()+"|"+sign(claim.canonical()))
  OwnershipFreezeStore.requireRecipientNotCancelled(tmp.root,"group","other")
  OwnershipFreezeStore.requireRecipientNotCancelled(tmp.root,"other","transfer")
  val marker=java.io.File(tmp.root,"ownership-recipient-cancellations").listFiles()!!.single()
  assertEquals(wire,marker.readText())
  marker.appendText("|extra")
  assertThrows(IllegalArgumentException::class.java){receive()}
  assertThrows(IllegalArgumentException::class.java){
   OwnershipFreezeStore.requireRecipientNotCancelled(tmp.root,"group","transfer")
  }
 }
 @Test fun wrongAuthorityAndMalformedWireAreRejected(){
  val wire=issue()
  for(bad in listOf(wire.replace("|2|","|02|"),wire.replace("|deputy|","|other|"),wire+"|extra")){
   assertThrows(IllegalArgumentException::class.java){OwnershipCancellation.parse(bad,::verify)}
  }
  assertThrows(IllegalArgumentException::class.java){OwnershipCancellation.parse(wire){_,_->false}}
 }
 @Test fun restoredPreparationCannotCommitAndFrozenGroupCannotIssueCancellation(){
  val activation=OwnershipActivation.Claim("group","owner","deputy","transfer",2,"2".repeat(64),
   "a".repeat(64),"b".repeat(64),"3".repeat(64),"4".repeat(64))
  OwnershipFreezeStore.prepareActivation(tmp.root,activation,::sign,::verify){}
  val scope=OwnershipFreezeStore.preparedScope(tmp.root,activation,::verify){}
  issue()
  assertThrows(IllegalArgumentException::class.java){
   OwnershipFreezeStore.persistCommitted(tmp.root,scope,100,{101},::sign,::verify){}
  }
  val other=activation.copy(transferId="other",groupId="second")
  OwnershipFreezeStore.prepareActivation(tmp.root,other,::sign,::verify){}
  val otherScope=OwnershipFreezeStore.preparedScope(tmp.root,other,::verify){}
  OwnershipFreezeStore.persistCommitted(tmp.root,otherScope,100,{101},::sign,::verify){}
  assertThrows(IllegalArgumentException::class.java){issue(claim.copy(groupId="second",transferId="other"))}
 }
}
