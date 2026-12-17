package com.hader.attendance

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

class OwnershipPeerTrustTest {
 private val previous=key()
 private val successor=key()
 private val unrelated=key()
 private val group="group"
 private val now=90_000_000L
 private val activation=activation()
 private val commit=commit()
 private val offer=offer()
 private fun key()=KeyPairGenerator.getInstance("EC").run{
  initialize(ECGenParameterSpec("secp256r1"));generateKeyPair()
 }
 private fun pub(key:KeyPair)=Base64.getEncoder().encodeToString(key.public.encoded)
 private fun sign(key:KeyPair,msg:String)=Base64.getEncoder().encodeToString(Signature.getInstance("SHA256withECDSA").run{
  initSign(key.private);update(msg.toByteArray(Charsets.US_ASCII));sign()
 })
 private fun activation(candidate:KeyPair=successor):String=OwnershipActivation.sign(
  OwnershipActivation.Claim(group,"old","next","transfer",7,"a".repeat(64),"b".repeat(64),
   "c".repeat(64),"d".repeat(64),OwnershipSnapshotReceipt.digest(candidate.public.encoded))
 ){sign(previous,it)}
 private fun commit(wire:String=activation,time:Long=2000)=OwnershipCommit.sign(wire,time){sign(previous,it)}
 private fun offer(candidate:KeyPair=successor,issued:Long=1000,transfer:String="transfer"):String{
  val msg="HADER-TRANSFER-v1|$group|next|${pub(candidate)}|$transfer|$issued"
  return "$msg|${sign(previous,msg)}"
 }
 private fun notice()=OwnershipPeerTrust.sign(offer,activation,commit,group,pub(previous),pub(successor),now){
  sign(successor,it)
 }
 private fun inspect(notice:OwnershipPeerTrust.Notice,scope:String=group,pin:String=pub(previous),time:Long=now)=
  OwnershipPeerTrust.verify(notice,scope,pin,time)
 private fun rejects(action:()->Unit){assertThrows(IllegalArgumentException::class.java,action)}

 @Test fun actualEcSignaturesRoundTripAfterOfferExpires(){
  val original=notice()
  val decoded=OwnershipPeerTrust.read(OwnershipPeerTrust.encode(original).inputStream())
  assertEquals(original,decoded)
  assertEquals(OwnershipPeerTrust.Verified(group,"old","next","transfer",pub(successor),7,2000),inspect(decoded))
 }

 @Test fun thirdPartyCannotSubstituteAKeyOrSignForTheSuccessor(){
  val n=notice()
  rejects{inspect(n.copy(offer=offer(unrelated)))}
  rejects{inspect(n.copy(successorSignature=sign(unrelated,"not-authorized")))}
  rejects{OwnershipPeerTrust.sign(offer,activation,commit,group,pub(previous),pub(unrelated),now){sign(unrelated,it)}}
  rejects{OwnershipPeerTrust.sign(offer,activation,commit,group,pub(previous),pub(successor),now){sign(unrelated,it)}}
 }

 @Test fun noticeRequiresExactPinnedOldKeyLocalGroupAndCommittedTransfer(){
  val n=notice()
  rejects{inspect(n,"other-group")}
  rejects{inspect(n,pin=pub(unrelated))}
  rejects{inspect(n,pin=pub(successor))}
  rejects{inspect(n,time=1999)}
  rejects{inspect(n.copy(commit=commit(time=3000)))}
  rejects{inspect(n.copy(offer=offer(transfer="different")))}
  val otherClaim=activation(unrelated)
  rejects{inspect(n.copy(activation=otherClaim,commit=commit(otherClaim)))}
 }

 @Test fun noTrustNoticeFromAnOfferThatExpiredBeforeCommitOrNamesTheOldKey(){
  rejects{OwnershipPeerTrust.sign(offer,activation,commit(time=86_401_001),group,pub(previous),pub(successor),now){sign(successor,it)}}
  val sameKey=activation(previous)
  rejects{OwnershipPeerTrust.sign(offer(previous),sameKey,commit(sameKey),group,pub(previous),pub(previous),now){sign(previous,it)}}
 }

 @Test fun documentRejectsTrailingGarbageTruncationAndOversize(){
  val bytes=OwnershipPeerTrust.encode(notice())
  rejects{OwnershipPeerTrust.read((bytes+"x".toByteArray()).inputStream())}
  rejects{OwnershipPeerTrust.read(bytes.copyOf(bytes.size-1).inputStream())}
  rejects{OwnershipPeerTrust.read(ByteArray(6000){65}.inputStream())}
  rejects{OwnershipPeerTrust.read(object:java.io.InputStream(){
   override fun read()=0
   override fun read(b:ByteArray,off:Int,len:Int)=0
  })}
 }
}
