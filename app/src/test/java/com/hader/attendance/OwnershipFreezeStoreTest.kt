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

 @Test fun discoverPreparationReturnsOnlyScopedSignedUnfrozenState(){
  fun find(group:String="group",owner:String="owner")=
   OwnershipFreezeStore.findPreparation(folder.root,group,owner,::verify)
  assertNull(find())
  prepare()
  assertEquals(prepared(),find())
  assertNull(find(group="other"))
  assertThrows(IllegalArgumentException::class.java){find(owner="unrelated")}
  val wire=activation().readText()
  activation().writeText("invalid")
  assertThrows(IllegalArgumentException::class.java){find()}
  activation().writeText(wire)
  commit(prepared())
  assertThrows(IllegalArgumentException::class.java){find()}
  assertEquals(wire,resumeCommitted(prepared()).activationWire)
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

 @Test fun committedAttestationRecoversExactPairOnlyAfterDurableFreeze(){
  prepare()
  val scope=prepared()
  assertThrows(IllegalArgumentException::class.java){resumeCommitted(scope)}
  commit(scope)
  val evidence=resumeCommitted(scope)
  assertEquals(2000L,OwnershipCommit.verify(evidence.commitWire,evidence.activationWire,3000,::verify))
  commit(scope,now={86_402_000},sign={error("must not re-sign the marker")})
  assertEquals(evidence,resumeCommitted(scope))
  assertThrows(IllegalArgumentException::class.java){resumeCommitted(scope.copy(revision=4))}
 }

 @Test fun startupRecognizesOnlyTheAuthenticatedCommittedSender(){
  fun inspect(owner:String="owner",verify:(String,String)->Boolean=::verify)=
   OwnershipFreezeStore.inspectCommittedSender(folder.root,"group",owner,verify){}
  assertNull(inspect())
  prepare()
  assertNull(inspect())
  val scope=prepared()
  commit(scope)
  val (claim,at)=requireNotNull(inspect())
  assertEquals(2000L,at)
  assertEquals(scope.transferId,claim.transferId)
  assertThrows(IllegalArgumentException::class.java){inspect("other-owner")}
  assertThrows(IllegalArgumentException::class.java){inspect(verify={_,_->false})}
  record().writeText("corrupt")
  assertThrows(IllegalArgumentException::class.java){inspect()}
  assertThrows(IllegalArgumentException::class.java){OwnershipFreezeStore.requireNotFrozen(folder.root,"group")}
 }

 @Test fun scopedSenderReadbackOnlyReleasesExactCommittedBytes(){
  fun read(group:String="group",owner:String="owner",transfer:String="transfer",sync:(File)->Unit={})=
   OwnershipFreezeStore.readCommittedForSender(folder.root,group,owner,transfer,::verify,sync)
  assertNull(read())
  prepare()
  assertNull(read())
  commit(prepared())
  val expected=resumeCommitted(prepared())
  assertEquals(expected,read())
  assertNull(read(group="other"))
  assertThrows(IllegalArgumentException::class.java){read(owner="other")}
  assertThrows(IllegalArgumentException::class.java){read(transfer="other")}
  assertThrows(IOException::class.java){read(sync={throw IOException("synthetic fsync")})}
  assertEquals(expected,read())
  record().writeText("corrupt")
  assertThrows(IllegalArgumentException::class.java){read()}
  assertThrows(IllegalArgumentException::class.java){OwnershipFreezeStore.requireNotFrozen(folder.root,"group")}
 }

 @Test fun commitRejectsExpiryWhileStagingAndLeavesOwnerUnfrozen(){
  prepare()
  val scope=prepared()
  var clock=0
  assertThrows(IllegalArgumentException::class.java){commit(scope,now={if(clock++==0)2000 else 86_402_000})}
  OwnershipFreezeStore.requireNotFrozen(folder.root,"group")
  assertThrows(IllegalArgumentException::class.java){resumeCommitted(scope)}
  commit(scope)
  assertEquals(claim,OwnershipActivation.parse(resumeCommitted(scope).activationWire,::verify))
 }

 @Test fun committedMarkerCannotSwapProofEvenForSameActivation(){
  prepare()
  val scope=prepared()
  commit(scope)
  val evidence=resumeCommitted(scope)
  val replacement=OwnershipCommit.sign(evidence.activationWire,3000,::sign)
  record().writeText(record().readText().substringBefore('~')+"~"+replacement)
  assertThrows(IllegalArgumentException::class.java){resumeCommitted(scope)}
  assertThrows(IllegalArgumentException::class.java){OwnershipFreezeStore.requireNotFrozen(folder.root,"group")}
 }

 @Test fun failedSyncNeverReportsCommitButCanResumeExactBytesAfterRetry(){
  prepare()
  val scope=prepared()
  var syncs=0
  assertThrows(IOException::class.java){
   commit(scope,sync={if(it!=folder.root&&++syncs==2)throw IOException("synthetic fsync")})
  }
  assertThrows(IllegalArgumentException::class.java){OwnershipFreezeStore.requireNotFrozen(folder.root,"group")}
  assertThrows(IOException::class.java){
   OwnershipFreezeStore.resumeCommitted(folder.root,scope,::verify){throw IOException("synthetic fsync")}
  }
  commit(scope,sign={error("must not re-sign after rename")})
  assertEquals(2000L,OwnershipCommit.verify(resumeCommitted(scope).commitWire,activation().readText(),3000,::verify))
 }

 private fun commit(scope:OwnershipFreezeStore.Scope,now:()->Long={2000},sign:(String)->String=::sign,
  sync:(File)->Unit={})=OwnershipFreezeStore.persistCommitted(folder.root,scope,1000,now,sign,::verify,sync)
 private fun resumeCommitted(scope:OwnershipFreezeStore.Scope)=OwnershipFreezeStore.resumeCommitted(folder.root,scope,::verify){}

 private fun sign(message:String)=Base64.getEncoder().encodeToString(Signature.getInstance("SHA256withECDSA").run{
  initSign(pair.private);update(message.toByteArray(Charsets.US_ASCII));sign()
 })
 private fun verify(message:String,signature:String)=Signature.getInstance("SHA256withECDSA").run{
  initVerify(pair.public);update(message.toByteArray(Charsets.US_ASCII));verify(Base64.getDecoder().decode(signature))
 }
}
