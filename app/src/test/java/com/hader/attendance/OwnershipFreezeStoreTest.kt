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
 private val scope=OwnershipFreezeStore.Scope("group","owner","transfer",3,"1".repeat(64),"2".repeat(64),"3".repeat(64))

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
  assertThrows(IOException::class.java){persist(sync={if(it!=folder.root)throw IOException("synthetic fsync")})}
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
  assertThrows(IllegalArgumentException::class.java){persist(scope.copy(transferId="../other"))}
  assertThrows(IllegalArgumentException::class.java){
   OwnershipFreezeStore.persist(folder.root,scope,::sign,{_,_->false}){}
  }
  OwnershipFreezeStore.requireNotFrozen(folder.root,"group")
 }

 private fun record()=folder.root.walkTopDown().single{it.name.endsWith(".freeze")}
 private fun persist(target:OwnershipFreezeStore.Scope=scope,sync:(File)->Unit={}){
  OwnershipFreezeStore.persist(folder.root,target,::sign,::verify,sync)
 }
 private fun sign(message:String)=Base64.getEncoder().encodeToString(Signature.getInstance("SHA256withECDSA").run{
  initSign(pair.private);update(message.toByteArray(Charsets.US_ASCII));sign()
 })
 private fun verify(message:String,signature:String)=Signature.getInstance("SHA256withECDSA").run{
  initVerify(pair.public);update(message.toByteArray(Charsets.US_ASCII));verify(Base64.getDecoder().decode(signature))
 }
}
