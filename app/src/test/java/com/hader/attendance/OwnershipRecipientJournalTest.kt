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

 private fun sign(value:String):String=Signature.getInstance("SHA256withECDSA").run{
  initSign(key.private);update(value.toByteArray(Charsets.US_ASCII));Base64.getEncoder().encodeToString(sign())
 }

 private fun verify(value:String,proof:String):Boolean=Signature.getInstance("SHA256withECDSA").run{
  initVerify(key.public);update(value.toByteArray(Charsets.US_ASCII))
  try{verify(Base64.getDecoder().decode(proof))}catch(_:java.security.SignatureException){false}
 }

 private inline fun <reified T:Throwable> rejects(block:()->Unit){
  try{block()}catch(error:Throwable){if(error is T)return;throw error}
  throw AssertionError("Expected ${T::class.java.simpleName}")
 }
}
