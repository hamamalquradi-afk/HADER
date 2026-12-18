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

 @Test fun readinessRejectsScopeChangesAndKeepsTheFirstSignedState(){
  val key=java.security.KeyPairGenerator.getInstance("EC").apply{initialize(256)}.generateKeyPair()
  val publicKey=java.util.Base64.getEncoder().encodeToString(key.public.encoded)
  val state=OwnershipSnapshotReceipt.digest(initial)
  val altered=OwnershipSnapshotReceipt.digest(other)
  val receipt=OwnershipSnapshotReceipt.message("transfer",1,state,altered)
  fun sign(value:String)=java.util.Base64.getEncoder().encodeToString(java.security.Signature.getInstance("SHA256withECDSA").run{
   initSign(key.private);update(value.toByteArray(Charsets.US_ASCII));sign()
  })
  fun verify(value:String,signature:String)=DeviceIdentity.verify(publicKey,value,signature)
  fun pin(digest:String)=OwnershipSnapshotStaging.pinRecipientReadiness(folder.root,"group","deputy","transfer",receipt,
   "hader.db",digest,::sign,::verify){}
  fun requirePin(message:String=receipt,database:String="hader.db",digest:String=state,user:String="deputy")=
   OwnershipSnapshotStaging.requireRecipientReadiness(folder.root,"group",user,"transfer",message,database,digest,::verify){}
  assertThrows(IllegalArgumentException::class.java){requirePin()}
  pin(state)
  val stored=sealedFiles().single()
  val original=stored.readBytes()
  pin(state)
  assertArrayEquals(original,stored.readBytes())
  requirePin()
  assertThrows(IllegalArgumentException::class.java){requirePin(database="hader-other.db")}
  assertThrows(IllegalArgumentException::class.java){requirePin(message=receipt.replace("|1|","|2|"))}
  assertThrows(IllegalArgumentException::class.java){requirePin(user="different")}
  assertThrows(IllegalArgumentException::class.java){pin(altered)}
  assertArrayEquals(original,stored.readBytes())
  requirePin()
  stored.appendText("x")
  assertThrows(IllegalArgumentException::class.java){requirePin()}
  assertThrows(IllegalArgumentException::class.java){pin(state)}
 }

 @Test fun cancelledCleanupValidatesBothFilesAndResumesAfterInterruptedDeletion(){
  val key=java.security.KeyPairGenerator.getInstance("EC").apply{initialize(256)}.generateKeyPair()
  val pub=java.util.Base64.getEncoder().encodeToString(key.public.encoded)
  fun sign(v:String)=java.util.Base64.getEncoder().encodeToString(java.security.Signature.getInstance("SHA256withECDSA").run{
   initSign(key.private);update(v.toByteArray(Charsets.US_ASCII));sign()
  })
  fun verify(m:String,s:String)=DeviceIdentity.verify(pub,m,s)
  val a="a".repeat(64)
  val digest=OwnershipSnapshotReceipt.digest(initial)
  val message=OwnershipSnapshotReceipt.message("transfer",1,a,digest)
  val receipt=requireNotNull(OwnershipSnapshotReceipt.parse("$message|${sign(message)}"))
  val claim=OwnershipCancellation.Claim("group","owner","deputy","transfer",1,"b".repeat(64),a,
   OwnershipSnapshotReceipt.digest(message.toByteArray(Charsets.US_ASCII)),"c".repeat(64))
  fun clean(db:String="hader.db",sync:(File)->Unit={})=
   OwnershipSnapshotStaging.cleanCancelledIncoming(folder.root,claim,receipt,db,::verify,::verify,sync)
  save("transfer",initial)
  val envelope=sealedFiles().single()
  save("another",other)
  OwnershipSnapshotStaging.pinRecipientReadiness(folder.root,"group","deputy","transfer",message,"hader.db",
   "d".repeat(64),::sign,::verify){}
  val pin=sealedFiles().single{it.parentFile?.name=="ownership-recipient-readiness"}
  assertThrows(IllegalArgumentException::class.java){clean()}
  val wire=claim.canonical()+"|"+sign(claim.canonical())
  OwnershipFreezeStore.persistRecipientCancellation(folder.root,claim,wire,::verify){}
  assertThrows(IllegalArgumentException::class.java){clean("another.db")}
  envelope.writeBytes(other)
  assertThrows(IllegalArgumentException::class.java){clean()}
  assertTrue(pin.exists())
  envelope.writeBytes(initial)
  assertThrows(IOException::class.java){
   clean{if(it.name=="ownership-prepared")throw IOException("synthetic interrupted fsync")}
  }
  assertFalse(envelope.exists())
  assertTrue(pin.exists())
  clean()
  clean()
  assertFalse(pin.exists())
  assertTrue(OwnershipFreezeStore.recipientCancellationMatches(folder.root,claim,::verify){})
  assertArrayEquals(other,sealedFiles().single().readBytes())
 }

 @Test fun outgoingCancellationReclaimsSlotsAndKeepsExactSignedReceiptBinding(){
  val key=java.security.KeyPairGenerator.getInstance("EC").apply{initialize(256)}.generateKeyPair()
  val pub=java.util.Base64.getEncoder().encodeToString(key.public.encoded)
  fun sign(v:String)=java.util.Base64.getEncoder().encodeToString(java.security.Signature.getInstance("SHA256withECDSA").run{
   initSign(key.private);update(v.toByteArray(Charsets.US_ASCII));sign()
  })
  fun verify(m:String,s:String)=DeviceIdentity.verify(pub,m,s)
  val acceptance="a".repeat(64)
  val record=OwnershipOutgoingRecord.seal(initial,"b".repeat(64),acceptance,::sign)
  fun saveOutgoing(id:String)=OwnershipSnapshotStaging.persist(folder.root,"group","owner",id,record,
   OwnershipSnapshotReceipt.digest(record),outgoing=true){}
  fun reclaim(id:String,sync:(File)->Unit={})=OwnershipSnapshotStaging.reclaimCancelledOutgoing(
   folder.root,"group","owner",id,acceptance,::sign,::verify,sync)
  fun proof(id:String,digest:String=acceptance)=OwnershipSnapshotStaging.cancelledOutgoingDigest(
   folder.root,"group","owner",id,digest,::verify){}
  saveOutgoing("active")
  for(i in 1..3)saveOutgoing("cancelled$i")
  assertThrows(IllegalArgumentException::class.java){saveOutgoing("cancelled4")}
  assertThrows(IOException::class.java){
   reclaim("cancelled1"){dir->
    if(dir.listFiles()?.any{it.name.endsWith(".cancelled")}==true)throw IOException("synthetic fsync interruption")
   }
  }
  assertNotNull(OwnershipSnapshotStaging.readOutgoing(folder.root,"group","owner","cancelled1"){})
  for(i in 1..3)reclaim("cancelled$i")
  for(i in 4..7){saveOutgoing("cancelled$i");reclaim("cancelled$i")}
  reclaim("cancelled1")
  assertEquals(1,sealedFiles().size)
  assertArrayEquals(record,OwnershipSnapshotStaging.readOutgoing(folder.root,"group","owner","active"){})
  assertNull(proof("active"))
  assertNull(OwnershipSnapshotStaging.cancelledOutgoingDigest(folder.root,"group","other","cancelled1",acceptance,::verify){})
  for(i in 1..7)assertEquals(OwnershipSnapshotReceipt.digest(initial),proof("cancelled$i"))
  assertThrows(IllegalArgumentException::class.java){proof("cancelled1","c".repeat(64))}
  val archives=folder.root.walkTopDown().filter{it.name.endsWith(".cancelled")}.toList()
  assertEquals(7,archives.size)
  // Swapping compact proofs for two transfers must fail even with the same ciphertext and acceptance digest.
  val first=archives[0].readBytes()
  val second=archives[1].readBytes()
  archives[0].writeBytes(second);archives[1].writeBytes(first)
  var rejected=0
  for(i in 1..7)try{proof("cancelled$i")}catch(_:IllegalArgumentException){rejected++}
  assertEquals(2,rejected)
 }

 private fun sealedFiles()=folder.root.walkTopDown().filter{it.name.endsWith(".sealed")}.toList()
 private fun save(id:String,bytes:ByteArray,sync:(File)->Unit={}){
  OwnershipSnapshotStaging.persist(folder.root,"group","deputy",id,bytes,OwnershipSnapshotReceipt.digest(bytes),syncDirectory=sync)
 }
}
