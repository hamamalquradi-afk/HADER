package com.hader.attendance

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OwnershipRecipientJournalTest{
 @get:Rule val temp=TemporaryFolder()
 private val key=KeyPairGenerator.getInstance("EC").apply{initialize(256)}.generateKeyPair()
 private val tx=OwnershipRecipientJournal.Pending("group","old","next","offer","hader.db","1".repeat(64),
  "hader-restored-aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee.db","2".repeat(64),"3".repeat(64),"4".repeat(64),"5".repeat(64))

 @Test fun retriesExactScopeAfterSyncFailureWithoutResigning(){
  val root=temp.newFolder()
  rejects<IOException>{OwnershipRecipientJournal.persist(root,tx,::sign,::verify){throw IOException("sync")}}
  var syncs=0
  OwnershipRecipientJournal.persist(root,tx,{error("should not sign again")},::verify){syncs++}
  assertEquals(1,syncs)
  rejects<IllegalArgumentException>{OwnershipRecipientJournal.resume(root,tx.copy(commitDigest="6".repeat(64)),::verify){}}
  rejects<IllegalArgumentException>{OwnershipRecipientJournal.persist(root,tx.copy(transferId="replacement"),
   {error("should not replace pending")},::verify){}}
  OwnershipRecipientJournal.resume(root,tx,::verify){}
 }

 @Test fun selectorRejectsWrongDatabaseAndEitherStateDrift(){
  val j=OwnershipRecipientJournal
  assertEquals(OwnershipRecipientJournal.SelectorState.STILL_PRIOR,j.classify(tx,tx.priorName,tx.priorState,tx.candidateState))
  assertEquals(OwnershipRecipientJournal.SelectorState.ALREADY_CANDIDATE,j.classify(tx,tx.candidateName,tx.candidateState,tx.candidateState))
  rejects<IllegalArgumentException>{j.classify(tx,tx.priorName,tx.priorState,"0".repeat(64))}
  rejects<IllegalStateException>{j.classify(tx,tx.priorName,tx.candidateState,tx.candidateState)}
  rejects<IllegalStateException>{j.classify(tx,tx.candidateName,tx.priorState,tx.candidateState)}
  rejects<IllegalStateException>{j.classify(tx,tx.candidateName.replace("aaaa","bbbb"),tx.candidateState,tx.candidateState)}
 }

 @Test fun corruptOrLinkedFileCannotBeReadOrReplaced(){
  val root=temp.newFolder()
  val file=File(root,"ownership-recipient-pending")
  val unrelated=temp.newFile().apply{writeText("other")}
  Files.createSymbolicLink(file.toPath(),unrelated.toPath())
  rejects<IllegalArgumentException>{OwnershipRecipientJournal.persist(root,tx,
   {error("must never overwrite")},::verify){}}
  assertEquals("other",unrelated.readText())
  Files.delete(file.toPath())
  OwnershipRecipientJournal.persist(root,tx,::sign,::verify){}
  file.writeText(tx.message()+"|AA==")
  rejects<IllegalArgumentException>{OwnershipRecipientJournal.resume(root,tx,::verify){}}
 }

 @Test fun invalidNamesAndNoOpHandoverNeverPersist(){
  val root=temp.newFolder()
  listOf(tx.copy(candidateName="../hader.db"),tx.copy(priorName="outside.db"),
   tx.copy(candidateName="hader.db")).forEach{bad->
   rejects<IllegalStateException>{OwnershipRecipientJournal.persist(root,bad,::sign,::verify){}}
  }
  rejects<IllegalArgumentException>{OwnershipRecipientJournal.persist(root,
   tx.copy(candidateState=tx.priorState),::sign,::verify){}}
  assertEquals(0,root.listFiles()!!.size)
 }

 @Test fun recoveryBindsBothKeysAndExactWiresBeforeReadingCandidate(){
  val root=temp.newFolder()
  val oldKey=KeyPairGenerator.getInstance("EC").apply{initialize(256)}.generateKeyPair()
  val claim=OwnershipActivation.Claim(tx.groupId,tx.previousOwnerId,tx.recipientId,tx.transferId,1,
   "a".repeat(64),"b".repeat(64),"c".repeat(64),"d".repeat(64),tx.recipientKeyDigest)
  fun oldSign(msg:String)=signWith(msg,oldKey)
  fun oldVerify(msg:String,sig:String)=verifyWith(msg,sig,oldKey)
  fun digest(value:String)=OwnershipSnapshotReceipt.digest(value.toByteArray(Charsets.US_ASCII))
  val activation=OwnershipActivation.sign(claim,::oldSign)
  val commit=OwnershipCommit.sign(activation,10,::oldSign)
  val pending=tx.copy(activationDigest=digest(activation),commitDigest=digest(commit))
  val bytes=ByteArray(512)
  "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII).copyInto(bytes)
  java.nio.ByteBuffer.wrap(bytes).putShort(16,512.toShort()).putInt(28,1)
  OwnershipRecipientJournal.persist(root,pending,::sign,::verify){}
  OwnershipRecipientCandidateStore.persist(root,bytes,{}){it.contentEquals(bytes)}
  var reads=0
  val read:(ByteArray,OwnershipRecipientJournal.Pending)->String={saved,scope->
   check(saved.contentEquals(bytes)&&scope==pending); reads++;pending.candidateState
  }
  fun checkRecovery(attestation:String,keyHash:String,recipient:(String,String)->Boolean=::verify,
   owner:(String,String)->Boolean=::oldVerify)=OwnershipRecipientRecovery.verify(root,activation,attestation,
    keyHash,11,recipient,owner,{},read)
  assertEquals(OwnershipRecipientRecovery.Verified(pending,10),checkRecovery(commit,tx.recipientKeyDigest))
  rejects<IllegalArgumentException>{checkRecovery(commit,tx.recipientKeyDigest,recipient=::oldVerify)}
  rejects<IllegalArgumentException>{checkRecovery(commit,tx.recipientKeyDigest,owner=::verify)}
  rejects<IllegalArgumentException>{checkRecovery(commit,"0".repeat(64))}
  rejects<IllegalArgumentException>{checkRecovery(OwnershipCommit.sign(activation,11,::oldSign),tx.recipientKeyDigest)}
  assertEquals(1,reads)
  rejects<IllegalArgumentException>{
   OwnershipRecipientRecovery.verify(root,activation,commit,tx.recipientKeyDigest,11,::verify,::oldVerify,{}){_,_->"0".repeat(64)}
  }
 }

 @Test fun pendingDeniesOrdinaryUseAndAuthenticatedSettlementRejectsRollback(){
  val root=temp.newFolder()
  val journal=OwnershipRecipientJournal
  journal.requireOrdinarySelection(root,tx.priorName,::verify){}
  assertEquals(false,journal.hasState(root))
  assertEquals(false,journal.needsRecovery(root,::verify){})
  journal.persist(root,tx,::sign,::verify){}
  assertEquals(true,journal.hasState(root))
  assertEquals(true,journal.needsRecovery(root,::verify){})
  rejects<IllegalArgumentException>{journal.needsRecovery(root,{_,_->false}){}}
  rejects<IllegalStateException>{journal.requireOrdinarySelection(root,tx.priorName,::verify){}}
  rejects<IllegalStateException>{journal.requireOrdinarySelection(root,tx.candidateName,::verify){}}
  rejects<IllegalArgumentException>{
   journal.settle(root,tx,tx.priorName,tx.priorState,tx.candidateState,::sign,::verify){}
  }
  rejects<IllegalArgumentException>{
   journal.settle(root,tx,tx.candidateName,tx.candidateState,tx.priorState,::sign,::verify){}
  }
  journal.settle(root,tx,tx.candidateName,tx.candidateState,tx.candidateState,::sign,::verify){}
  assertEquals(false,journal.needsRecovery(root,::verify){})
  rejects<IOException>{journal.requireOrdinarySelection(root,tx.candidateName,::verify){throw IOException("sync")}}
  journal.requireOrdinarySelection(root,tx.candidateName,::verify){}
  rejects<IllegalStateException>{journal.requireOrdinarySelection(root,tx.priorName,::verify){}}
  journal.settle(root,tx,tx.candidateName,"e".repeat(64),tx.candidateState,{error("no re-signing")},::verify){}
  File(root,"ownership-recipient-settled").writeText("bad")
  rejects<IllegalArgumentException>{journal.requireOrdinarySelection(root,tx.candidateName,::verify){}}
 }

 @Test fun orphanSettlementCanNeverAllowOrdinaryAccess(){
  val root=temp.newFolder()
  File(root,"ownership-recipient-settled").writeText("orphan")
  rejects<IllegalStateException>{OwnershipRecipientJournal.requireOrdinarySelection(root,tx.priorName,::verify){}}
 }

 @Test fun restoreIntentRequiresSettlementAndExactSuccessorScope(){
  val root=temp.newFolder()
  val j=OwnershipRecipientJournal
  val target=tx.candidateName.replace("aaaa","dddd")
  val intent=OwnershipRecipientJournal.RestoreIntent(target,tx.groupId,tx.recipientId,tx.recipientKeyDigest,"a".repeat(64))
  j.persist(root,tx,::sign,::verify){}
  rejects<IllegalStateException>{j.stageRestore(root,tx,intent,::sign,::verify){}}
  j.settle(root,tx,tx.candidateName,tx.candidateState,tx.candidateState,::sign,::verify){}
  listOf(intent.copy(ownerId=tx.previousOwnerId),intent.copy(groupId="other"),intent.copy(ownerKeyDigest="9".repeat(64)),
   intent.copy(targetName=tx.candidateName)).forEach{bad->
   rejects<IllegalArgumentException>{j.stageRestore(root,tx,bad,::sign,::verify){}}
  }
  var syncs=0
  rejects<IOException>{j.stageRestore(root,tx,intent,::sign,::verify){if(++syncs==3)throw IOException("sync")}}
  j.stageRestore(root,tx,intent,{error("must reuse existing intent")},::verify){}
  rejects<IllegalArgumentException>{j.stageRestore(root,tx,intent.copy(stateDigest="b".repeat(64)),
   {error("must not overwrite intent")},::verify){}}
  j.verifyRestore(root,tx,intent,::verify){}
  j.requireOrdinarySelection(root,tx.candidateName,::verify){}
  rejects<IllegalStateException>{j.requireOrdinarySelection(root,target,::verify){}}
 }

 @Test fun restoreIntentRejectsCrossSlotCopiesAndLinkedRecords(){
  val root=temp.newFolder()
  val j=OwnershipRecipientJournal
  val target=tx.candidateName.replace("aaaa","dddd")
  val other=target.replace("dddd","ffff")
  val intent=OwnershipRecipientJournal.RestoreIntent(target,tx.groupId,tx.recipientId,tx.recipientKeyDigest,"a".repeat(64))
  j.persist(root,tx,::sign,::verify){}
  j.settle(root,tx,tx.candidateName,tx.candidateState,tx.candidateState,::sign,::verify){}
  j.stageRestore(root,tx,intent,::sign,::verify){}
  val record=File(root,"ownership-recipient-restore-$target")
  val otherRecord=File(root,"ownership-recipient-restore-$other")
  Files.copy(record.toPath(),otherRecord.toPath())
  rejects<IllegalArgumentException>{j.verifyRestore(root,tx,intent.copy(targetName=other),::verify){}}
  Files.delete(otherRecord.toPath())
  Files.createSymbolicLink(otherRecord.toPath(),record.toPath())
  rejects<IllegalArgumentException>{j.stageRestore(root,tx,intent.copy(targetName=other),
   {error("must not overwrite linked entry")},::verify){}}
  j.verifyRestore(root,tx,intent,::verify){}
 }

 @Test fun restoreHeadChecksCandidateAndRejectsStaleAdvances(){
  val root=temp.newFolder()
  val j=OwnershipRecipientJournal
  val first=tx.candidateName.replace("aaaa","dddd")
  val second=tx.candidateName.replace("aaaa","eeee")
  val intent=OwnershipRecipientJournal.RestoreIntent(first,tx.groupId,tx.recipientId,tx.recipientKeyDigest,"a".repeat(64))
  j.persist(root,tx,::sign,::verify){}
  j.settle(root,tx,tx.candidateName,tx.candidateState,tx.candidateState,::sign,::verify){}
  val original=j.readRestoreHead(root,tx,::verify){}
  j.stageRestore(root,tx,intent,::sign,::verify){}
  assertEquals(original,j.readRestoreHead(root,tx,::verify){})
  rejects<IllegalArgumentException>{
   j.advanceRestoreHead(root,tx,original,intent,{intent.copy(stateDigest="b".repeat(64))},::sign,::verify){}
  }
  val head=j.advanceRestoreHead(root,tx,original,intent,{intent},::sign,::verify){}
  assertEquals(1L,head.generation)
  val next=intent.copy(targetName=second,priorGeneration=1)
  j.stageRestore(root,tx,next,::sign,::verify){}
  var renamed=false
  val advancedSign:(String)->String={message->sign(message).also{renamed=true}}
  rejects<IOException>{
   j.advanceRestoreHead(root,tx,head,next,{next},advancedSign,::verify){if(renamed)throw IOException("sync")}
  }
  val latest=j.advanceRestoreHead(root,tx,head,next,{error("already published")},{error("already signed")},::verify){}
  assertEquals(2L,latest.generation)
  assertEquals(second,latest.name)
  rejects<IllegalStateException>{j.advanceRestoreHead(root,tx,original,intent,{intent},::sign,::verify){}}
  rejects<IllegalArgumentException>{j.stageRestore(root,tx,intent.copy(priorGeneration=2),::sign,::verify){}}
  File(root,"ownership-recipient-restore-head").writeText("bad")
  rejects<IllegalArgumentException>{j.readRestoreHead(root,tx,::verify){}}
 }

 @Test fun ordinaryOpenUsesSignedRestoreHeadNotStalePreferences(){
  val root=temp.newFolder()
  val j=OwnershipRecipientJournal
  val target=tx.candidateName.replace("aaaa","ffff")
  val intent=OwnershipRecipientJournal.RestoreIntent(target,tx.groupId,tx.recipientId,tx.recipientKeyDigest,"a".repeat(64))
  j.persist(root,tx,::sign,::verify){}
  j.settle(root,tx,tx.candidateName,tx.candidateState,tx.candidateState,::sign,::verify){}
  val initial=j.readRestoreHead(root,tx,::verify){}
  j.stageRestore(root,tx,intent,::sign,::verify){}
  assertEquals(tx.candidateName,j.ordinarySelection(root,{tx.candidateName},{it==tx.candidateName},::verify){})
  rejects<IllegalStateException>{j.ordinarySelection(root,{target},{true},::verify){}}
  j.advanceRestoreHead(root,tx,initial,intent,{intent},::sign,::verify){}
  assertEquals(target,j.ordinarySelection(root,{error("ignore stale preference")},{it==target},::verify){})
  rejects<IllegalStateException>{j.ordinarySelection(root,{tx.candidateName},{it!=target},::verify){}}
  rejects<IllegalStateException>{j.requireOrdinarySelection(root,tx.candidateName,::verify){}}
  Files.delete(File(root,"ownership-recipient-pending").toPath())
  Files.delete(File(root,"ownership-recipient-settled").toPath())
  assertEquals(true,j.hasState(root))
  rejects<IllegalStateException>{j.needsRecovery(root,::verify){}}
  rejects<IllegalStateException>{j.ordinarySelection(root,{tx.candidateName},{true},::verify){}}
 }

 private fun sign(value:String):String=signWith(value,key)

 private fun signWith(value:String,signingKey:java.security.KeyPair):String=Signature.getInstance("SHA256withECDSA").run{
  initSign(signingKey.private);update(value.toByteArray(Charsets.US_ASCII));Base64.getEncoder().encodeToString(sign())
 }

 private fun verify(value:String,proof:String):Boolean=verifyWith(value,proof,key)

 private fun verifyWith(value:String,proof:String,signingKey:java.security.KeyPair):Boolean=Signature.getInstance("SHA256withECDSA").run{
  initVerify(signingKey.public);update(value.toByteArray(Charsets.US_ASCII))
  try{verify(Base64.getDecoder().decode(proof))}catch(_:java.security.SignatureException){false}
 }

 private inline fun <reified T:Throwable> rejects(block:()->Unit){
  try{block()}catch(error:Throwable){if(error is T)return;throw error}
  throw AssertionError("Expected ${T::class.java.simpleName}")
 }
}
