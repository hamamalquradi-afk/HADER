package com.hader.attendance

import java.io.File
import java.io.IOException
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OwnershipFreezeStoreTest {
 @get:Rule val folder=TemporaryFolder()
 private val pair=KeyPairGenerator.getInstance("EC").apply{initialize(256)}.generateKeyPair()


 @Test fun freezeSurvivesRetryAndDoesNotAffectAnotherGroup(){
  OwnershipFreezeStore.requireNotFrozen(folder.root,"group")
  persist()
  assertThrows(IllegalArgumentException::class.java){OwnershipFreezeStore.requireNotFrozen(folder.root,"group")}
  OwnershipFreezeStore.requireNotFrozen(folder.root,"different")
  val before=record().readBytes()
  persist()
  assertArrayEquals(before,record().readBytes())
 }

 @Test fun freezeBindsTransferRevisionAndExactDataState(){
  persist()
  val before=record().readBytes()
  val scope=prepared()
  for(changed in listOf(scope.copy(transferId="other"),scope.copy(revision=4),scope.copy(sourceStateDigest="4".repeat(64)),
   scope.copy(ownerId="new-owner"),scope.copy(acceptanceDigest="5".repeat(64)),scope.copy(envelopeDigest="6".repeat(64)))){
   assertThrows(IllegalArgumentException::class.java){persist(changed)}
  }
  assertArrayEquals(before,record().readBytes())
 }

 @Test fun corruptedMarkerDeniesAuthorityAndCannotBeOverwritten(){
  persist()
  record().writeBytes(byteArrayOf(1,2,3))
  assertThrows(IllegalArgumentException::class.java){OwnershipFreezeStore.requireNotFrozen(folder.root,"group")}
  assertThrows(IllegalArgumentException::class.java){persist()}
  assertArrayEquals(byteArrayOf(1,2,3),record().readBytes())
 }

 @Test fun postRenameSyncFailureDeniesAuthorityAndSupportsRetry(){
  prepare()
  var directorySyncs=0
  assertThrows(IOException::class.java){
   persist(prepared(),sync={if(it!=folder.root&&++directorySyncs==2)throw IOException("synthetic fsync")})
  }
  assertThrows(IllegalArgumentException::class.java){OwnershipFreezeStore.requireNotFrozen(folder.root,"group")}
  persist()
 }

 @Test fun frozenGroupCannotChangeDatabaseSelector(){
  var activated=false
  OwnershipFreezeStore.whileNotFrozen(folder.root,"group"){activated=true}
  assertTrue(activated)
  activated=false
  persist()
  assertThrows(IllegalArgumentException::class.java){
   OwnershipFreezeStore.whileNotFrozen(folder.root,"group"){activated=true}
  }
  assertFalse(activated)
 }

 @Test fun invalidSignerOrScopeCannotWriteFreeze(){
  prepare()
  val scope=prepared()
  assertThrows(IllegalArgumentException::class.java){persist(scope.copy(transferId="../other"))}
  assertThrows(IllegalArgumentException::class.java){
   OwnershipFreezeStore.persist(folder.root,scope,::sign,{_,_->false}){}
  }
  OwnershipFreezeStore.requireNotFrozen(folder.root,"group")
 }

 private val claim=OwnershipActivation.Claim("group","owner","deputy","transfer",3,
  "1".repeat(64),"2".repeat(64),"3".repeat(64),"4".repeat(64),"5".repeat(64))

 @Test fun preparedActivationResumesOnlyAfterItsExactFreeze(){
  prepare()
  val stored=activation().readText()
  assertThrows(IllegalArgumentException::class.java){resume()}
  OwnershipFreezeStore.requireNotFrozen(folder.root,"group")
  prepare(sign={error("A retry must use the original bytes")})
  val prepared=OwnershipFreezeStore.preparedScope(folder.root,claim,::verify){}
  persist(prepared)
  assertEquals(stored,resume())
  assertEquals(claim,OwnershipActivation.parse(resume(),::verify))
  assertThrows(IllegalArgumentException::class.java){prepare()}
 }

 @Test fun freezeForDifferentActivationCannotReleaseStagedToken(){
  prepare()
  assertThrows(IllegalArgumentException::class.java){persist(prepared().copy(activationDigest="7".repeat(64)))}
  OwnershipFreezeStore.requireNotFrozen(folder.root,"group")
  assertThrows(IllegalArgumentException::class.java){resume()}
 }

 @Test fun wrongReceiptOrSuccessorCannotReplaceStagedRecord(){
  prepare()
  val stored=activation().readText()
  for(wrong in listOf(claim.copy(receiptDigest="a".repeat(64)),claim.copy(successorId="other"),
   claim.copy(successorKeyDigest="b".repeat(64)),claim.copy(revision=4))){
   assertThrows(IllegalArgumentException::class.java){prepare(wrong)}
   assertThrows(IllegalArgumentException::class.java){
    OwnershipFreezeStore.preparedScope(folder.root,wrong,::verify){}
   }
  }
  assertEquals(stored,activation().readText())
  OwnershipFreezeStore.requireNotFrozen(folder.root,"group")
 }

 @Test fun invalidTokenOrSyncDoesNotExportOrEraseFreeze(){
  prepare()
  persist(OwnershipFreezeStore.preparedScope(folder.root,claim,::verify){})
  assertThrows(IOException::class.java){
   OwnershipFreezeStore.resumeActivation(folder.root,"group",::verify){throw IOException("synthetic sync")}
  }
  val otherSigned=OwnershipActivation.sign(claim,::sign)
  // A different signed byte sequence with the same claim does not match the frozen token.
  assertNotEquals(otherSigned,activation().readText())
  activation().writeText(otherSigned)
  assertThrows(IllegalArgumentException::class.java){resume()}
  assertThrows(IllegalArgumentException::class.java){OwnershipFreezeStore.requireNotFrozen(folder.root,"group")}
 }

 private fun prepare(candidate:OwnershipActivation.Claim=claim,sign:(String)->String=::sign)=
  OwnershipFreezeStore.prepareActivation(folder.root,candidate,sign,::verify){}
 private fun resume()=OwnershipFreezeStore.resumeActivation(folder.root,"group",::verify){}
 private fun activation()=folder.root.walkTopDown().single{it.name.endsWith(".activation")}
 private fun record()=folder.root.walkTopDown().single{it.name.endsWith(".freeze")}
 private fun prepared(candidate:OwnershipActivation.Claim=claim)=
  OwnershipFreezeStore.preparedScope(folder.root,candidate,::verify){}
 private fun persist(target:OwnershipFreezeStore.Scope?=null,sync:(File)->Unit={}){
  val scope=target?:run{
   if(folder.root.walkTopDown().none{it.name.endsWith(".activation")})prepare()
   prepared()
  }
  OwnershipFreezeStore.persist(folder.root,scope,::sign,::verify,sync)
 }
 private fun discard(scope:OwnershipFreezeStore.Scope,sync:(File)->Unit={})=
  OwnershipFreezeStore.discardPrepared(folder.root,scope,::verify,sync)

 @Test fun discardIsDurableAndStaleScopeCannotFreezeReplacement(){
  prepare()
  val old=prepared()
  discard(old)
  discard(old)
  assertThrows(IllegalArgumentException::class.java){persist(old)}
  val successor=claim.copy(transferId="transfer2")
  prepare(successor)
  assertThrows(IllegalArgumentException::class.java){discard(old)}
  assertThrows(IllegalArgumentException::class.java){persist(old)}
  OwnershipFreezeStore.requireNotFrozen(folder.root,"group")
  persist(prepared(successor))
  assertEquals(successor,OwnershipActivation.parse(resume(),::verify))
 }

 @Test fun discardCannotEraseRecoveryAfterFreezeEvenIfMarkerIsCorrupt(){
  prepare()
  val scope=prepared()
  val saved=activation().readBytes()
  persist(scope)
  assertThrows(IllegalArgumentException::class.java){discard(scope)}
  record().writeText("invalid")
  assertThrows(IllegalArgumentException::class.java){discard(scope)}
  assertArrayEquals(saved,activation().readBytes())
 }

 @Test fun interruptedDiscardCanRetryAndDoesNotFreeze(){
  prepare()
  val scope=prepared()
  assertThrows(IOException::class.java){
   discard(scope){if(it!=folder.root)throw IOException("synthetic fsync")}
  }
  discard(scope)
  assertThrows(IllegalArgumentException::class.java){persist(scope)}
  OwnershipFreezeStore.requireNotFrozen(folder.root,"group")
  prepare()
  assertNotEquals(scope,prepared())
 }

 private fun sign(message:String)=Base64.getEncoder().encodeToString(Signature.getInstance("SHA256withECDSA").run{
  initSign(pair.private);update(message.toByteArray(Charsets.US_ASCII));sign()
 })
 private fun verify(message:String,signature:String)=Signature.getInstance("SHA256withECDSA").run{
  initVerify(pair.public);update(message.toByteArray(Charsets.US_ASCII));verify(Base64.getDecoder().decode(signature))
 }
}
