package com.hader.attendance

import java.io.IOException
import java.io.File
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OwnershipRecipientHoldTest{
 @get:Rule val tmp=TemporaryFolder()
 private val key=KeyPairGenerator.getInstance("EC").apply{initialize(256)}.generateKeyPair()
 private val pub=Base64.getEncoder().encodeToString(key.public.encoded)
 private val hold=OwnershipRecipientHold("group","deputy","transfer",2,"hader.db",
  "1".repeat(64),"2".repeat(64),"3".repeat(64),"4".repeat(64),"5".repeat(64),"6".repeat(64))

 private fun sign(m:String)=Base64.getEncoder().encodeToString(Signature.getInstance("SHA256withECDSA").run{
  initSign(key.private);update(m.toByteArray(Charsets.US_ASCII));sign()
 })
 private fun verify(m:String,s:String)=DeviceIdentity.verify(pub,m,s)
 private fun save(h:OwnershipRecipientHold=hold,sync:(File)->Unit={})=
  OwnershipFreezeStore.persistRecipientHold(tmp.root,h,::sign,::verify,sync)
 private fun load()=OwnershipFreezeStore.readRecipientHold(tmp.root,::verify){}

 @Test fun retriesAfterDirectorySyncFailureWithoutReplacingTheLocalHold(){
  assertNull(load())
  assertThrows(IOException::class.java){save{throw IOException("synthetic fsync failure")}}
  val marker=tmp.root.listFiles()!!.single()
  val bytes=marker.readBytes()
  save()
  assertEquals(hold,load())
  for(other in listOf(hold.copy(groupId="other"),hold.copy(deputyId="different"),
   hold.copy(acceptanceDigest="0".repeat(64)),hold.copy(receiptDigest="0".repeat(64)),
   hold.copy(databaseName="hader-restored-01234567-89ab-cdef-0123-456789abcdef.db"))){
   assertThrows(IllegalArgumentException::class.java){save(other)}
   assertArrayEquals(bytes,marker.readBytes())
  }
 }
 @Test fun corruptionAndWrongAuthorityDoNotLookLikeAnAbsentHold(){
  save()
  assertThrows(IllegalArgumentException::class.java){
   OwnershipFreezeStore.readRecipientHold(tmp.root,{_,_->false}){}
  }
  tmp.root.listFiles()!!.single().appendText("|extra")
  assertThrows(IllegalArgumentException::class.java){load()}
  assertThrows(IllegalArgumentException::class.java){save()}
 }
 @Test fun onlyDurableExactCancellationCanReleaseAndRetry(){
  save()
  val proof=OwnershipCancellation.Claim(hold.groupId,"owner",hold.deputyId,hold.transferId,hold.revision,
   hold.offerDigest,hold.acceptanceDigest,hold.receiptDigest,hold.deputyKeyDigest)
  fun release(pin:String=hold.ownerKeyDigest,p:OwnershipCancellation.Claim=proof)=
   OwnershipFreezeStore.releaseRecipientHoldAfterCancellation(tmp.root,p,pin,::verify,::verify){}
  fun record(p:OwnershipCancellation.Claim){
   val msg=p.canonical()
   OwnershipFreezeStore.persistRecipientCancellation(tmp.root,p,"$msg|${sign(msg)}",::verify){}
  }
  assertThrows(IllegalArgumentException::class.java){release()}
  val unrelated=proof.copy(transferId="new")
  record(unrelated)
  assertThrows(IllegalArgumentException::class.java){release(p=unrelated)}
  record(proof)
  assertThrows(IllegalArgumentException::class.java){release("f".repeat(64))}
  assertEquals(hold,load())
  release()
  release()
  assertNull(load())
  assertTrue(OwnershipFreezeStore.recipientCancellationMatches(tmp.root,proof,::verify){})
 }
 @Test fun bindsExactCancellationIdentityWithoutTreatingMatchingFieldsAsAuthority(){
  val c=OwnershipCancellation.Claim(hold.groupId,"owner",hold.deputyId,hold.transferId,hold.revision,
   hold.offerDigest,hold.acceptanceDigest,hold.receiptDigest,hold.deputyKeyDigest)
  assertTrue(hold.matchesCancellation(c))
  assertFalse(hold.matchesCancellation(c.copy(offerDigest="f".repeat(64))))
  assertFalse(hold.matchesCancellation(c.copy(receiptDigest="f".repeat(64))))
  assertFalse(hold.matchesCancellation(c.copy(revision=3)))
  assertFalse(hold.matchesCancellation(c.copy(groupId="other")))
  assertThrows(IllegalArgumentException::class.java){OwnershipRecipientHold.parse(hold.canonical().replace("|2|","|02|"))}
  assertThrows(IllegalArgumentException::class.java){hold.copy(databaseName="../hader.db").canonical()}
 }
}
