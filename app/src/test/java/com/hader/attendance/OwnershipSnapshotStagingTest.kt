package com.hader.attendance

import java.io.File
import java.io.IOException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OwnershipSnapshotStagingTest{
 @get:Rule val folder=TemporaryFolder()
 private val initial=byteArrayOf(0,12,39)
 private val other=byteArrayOf(0,38,12)

 @Test fun storesExactCiphertextAndAllowsIdenticalRetry(){
  val synced=mutableListOf<File>()
  save("transfer",initial){synced.add(it)}
  val file=sealedFiles().single()
  assertArrayEquals(initial,file.readBytes())
  save("transfer",initial){synced.add(it)}
  assertEquals(listOf(folder.root,file.parentFile,folder.root,file.parentFile),synced)
  assertEquals(file,sealedFiles().single())
 }

 @Test fun rejectsDifferentOrCorruptDataWithoutReplacingIt(){
  save("transfer",initial)
  val file=sealedFiles().single()
  assertThrows(IllegalArgumentException::class.java){save("transfer",other)}
  assertArrayEquals(initial,file.readBytes())
  file.writeBytes(other)
  assertThrows(IllegalArgumentException::class.java){save("transfer",initial)}
  assertArrayEquals(other,file.readBytes())
 }

 @Test fun syncFailureCannotReportSuccessAndAnIdenticalRetryRecovers(){
  assertThrows(IOException::class.java){
   save("transfer",initial){if(it!=folder.root)throw IOException("synthetic failure")}
  }
  assertEquals(1,sealedFiles().size)
  save("transfer",initial)
  assertArrayEquals(initial,sealedFiles().single().readBytes())
 }

 @Test fun refusesOverQuotaAndMismatchedInputDigest(){
  for(i in 1..4)save("transfer$i",initial)
  assertThrows(IllegalArgumentException::class.java){save("transfer5",initial)}
  assertThrows(IllegalArgumentException::class.java){
   OwnershipSnapshotStaging.persist(folder.root,"group","deputy","transfer1",other,
    OwnershipSnapshotReceipt.digest(initial)){}
  }
  assertEquals(4,sealedFiles().size)
 }

 @Test fun outgoingCopiesAreSeparatedAndReloadedExactly(){
  save("transfer",other)
  assertNull(OwnershipSnapshotStaging.readOutgoing(folder.root,"group","deputy","transfer"){})
  OwnershipSnapshotStaging.persist(folder.root,"group","deputy","transfer",initial,
   OwnershipSnapshotReceipt.digest(initial),outgoing=true){}
  assertArrayEquals(initial,OwnershipSnapshotStaging.readOutgoing(folder.root,"group","deputy","transfer"){})
  assertNull(OwnershipSnapshotStaging.readOutgoing(folder.root,"other","deputy","transfer"){})
  assertNull(OwnershipSnapshotStaging.readOutgoing(folder.root,"group","other","transfer"){})
  assertEquals(2,sealedFiles().size)
 }

 @Test fun incomingReadRequiresExactDurableSlotAndCiphertext(){
  val digest=OwnershipSnapshotReceipt.digest(initial)
  OwnershipSnapshotStaging.persist(folder.root,"group","deputy","transfer",other,
   OwnershipSnapshotReceipt.digest(other),outgoing=true){}
  fun read(id:String="transfer",user:String="deputy",sync:(File)->Unit={})=
   OwnershipSnapshotStaging.readIncoming(folder.root,"group",user,id,digest,sync)
  assertNull(read())
  save("transfer",initial)
  assertArrayEquals(initial,read())
  assertNull(read(id="other"))
  assertNull(read(user="other"))
  assertThrows(IOException::class.java){read(sync={throw IOException("synthetic fsync")})}
  val file=sealedFiles().single{it.parentFile?.name=="ownership-prepared"}
  file.writeBytes(other)
  assertThrows(IllegalArgumentException::class.java){read()}
  assertArrayEquals(other,file.readBytes())
 }

 @Test fun receiptBindsExactAcceptanceRevisionAndCiphertext(){
  val acceptance=OwnershipSnapshotReceipt.digest(byteArrayOf(20))
  val snapshot=OwnershipSnapshotReceipt.digest(initial)
  val msg=OwnershipSnapshotReceipt.message("transfer",4,acceptance,snapshot)
  val key=java.security.KeyPairGenerator.getInstance("EC").apply{initialize(256)}.generateKeyPair()
  fun signature()=java.util.Base64.getEncoder().encodeToString(java.security.Signature.getInstance("SHA256withECDSA").run{
   initSign(key.private);update(msg.toByteArray());sign()
  })
  val sig=signature()
  fun verifies(wire:String):Boolean{
   val proof=OwnershipSnapshotReceipt.parse(wire)?:return false
   return DeviceIdentity.verify(java.util.Base64.getEncoder().encodeToString(key.public.encoded),proof.message,proof.signature)
  }
  val token="$msg|$sig"
  val proof=requireNotNull(OwnershipSnapshotReceipt.parse(token))
  assertEquals(4L,proof.revision)
  assertEquals(acceptance,proof.acceptanceDigest)
  assertEquals(snapshot,proof.snapshotDigest)
  assertTrue(verifies(token))
  assertFalse(verifies(token.replace("|transfer|","|other|")))
  assertFalse(verifies(token.replace("|4|","|5|")))
  assertFalse(verifies(token.replace(acceptance,"1".repeat(64))))
  assertFalse(verifies(token.replace(snapshot,OwnershipSnapshotReceipt.digest(other))))
  assertNull(OwnershipSnapshotReceipt.parse(token.replace("|4|","|04|")))
  assertNull(OwnershipSnapshotReceipt.parse("$token|unexpected"))
 }

 private fun sealedFiles()=folder.root.walkTopDown().filter{it.name.endsWith(".sealed")}.toList()
 private fun save(id:String,bytes:ByteArray,sync:(File)->Unit={}){
  OwnershipSnapshotStaging.persist(folder.root,"group","deputy",id,bytes,OwnershipSnapshotReceipt.digest(bytes),syncDirectory=sync)
 }
}
