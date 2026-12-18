package com.hader.attendance

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Store authenticated ciphertext and local-only signed metadata; these files are not active databases or authorization. */
internal object OwnershipSnapshotStaging {
 private const val incomingFolder="ownership-prepared"
 private const val outgoingFolder="ownership-outgoing"
 private const val readinessFolder="ownership-recipient-readiness"
 private const val maxReadiness=4096
 private const val suffix=".sealed"
 private const val MAX_FILES=4
 private const val cancelledSuffix=".cancelled"
 private const val maxCancellationProof=1024
 private val hexDigest=Regex("[0-9a-f]{64}")

 @Synchronized fun persist(root:File,groupId:String,userId:String,transferId:String,envelope:ByteArray,
  expectedDigest:String,outgoing:Boolean=false,syncDirectory:(File)->Unit){
  val limit=if(outgoing)OwnershipOutgoingRecord.maxSize else OwnershipSnapshotWire.maxWireSize
  require(envelope.size in 1..limit&&OwnershipSnapshotReceipt.digest(envelope)==expectedDigest)
  persistRecord(root,if(outgoing)outgoingFolder else incomingFolder,groupId,userId,transferId,envelope,expectedDigest,syncDirectory)
 }

 /**
  * A local, signed record of the database that was verified before issuing this exact receipt.
  * It is never exported and does not grant authority, block ordinary writes or select a database.
  */
 @Synchronized fun pinRecipientReadiness(root:File,groupId:String,userId:String,transferId:String,
  receiptMessage:String,databaseName:String,stateDigest:String,sign:(String)->String,
  verify:(String,String)->Boolean,syncDirectory:(File)->Unit){
  val message=readinessMessage(groupId,userId,receiptMessage,databaseName,stateDigest)
  if(read(root,readinessFolder,groupId,userId,transferId,maxReadiness,syncDirectory)==null){
   val signature=sign(message)
   require(verify(message,signature))
   val bytes="$message|$signature".toByteArray(Charsets.US_ASCII)
   require(bytes.size in 1..maxReadiness)
   persistRecord(root,readinessFolder,groupId,userId,transferId,bytes,OwnershipSnapshotReceipt.digest(bytes),syncDirectory)
  }
  requireRecipientReadiness(root,groupId,userId,transferId,receiptMessage,databaseName,stateDigest,verify,syncDirectory)
 }

 @Synchronized fun requireRecipientReadiness(root:File,groupId:String,userId:String,transferId:String,
  receiptMessage:String,databaseName:String,stateDigest:String,verify:(String,String)->Boolean,syncDirectory:(File)->Unit){
  require(verifiedReadinessDigest(root,groupId,userId,transferId,receiptMessage,databaseName,verify,syncDirectory)==stateDigest){
   "تغيّرت بيانات النائب بعد إقرار الاستلام"
  }
 }

 /** Cancellation can authenticate the existing pin without requiring old data to remain unchanged. */
 @Synchronized fun verifiedReadinessDigest(root:File,groupId:String,userId:String,transferId:String,
  receiptMessage:String,databaseName:String,verify:(String,String)->Boolean,syncDirectory:(File)->Unit):String{
  val bytes=read(root,readinessFolder,groupId,userId,transferId,maxReadiness,syncDirectory)
  require(bytes!=null){"لا يوجد تحقق محلي مطابق لإقرار الاستلام"}
  val fields=String(bytes,Charsets.US_ASCII).split('|')
  require(fields.size==4&&fields[3].length in 1..512)
  val message=readinessMessage(groupId,userId,receiptMessage,databaseName,fields[2])
  require(fields.take(3).joinToString("|")==message&&verify(message,fields[3])){"تعذّر التحقق من إقرار الاستلام المحلي"}
  return fields[2]
 }

 private fun readinessMessage(groupId:String,userId:String,receipt:String,databaseName:String,stateDigest:String):String{
  require(stateDigest.matches(Regex("[0-9a-f]{64}")))
  val binding=listOf(groupId,userId,receipt,databaseName).joinToString(""){"${it.length}:$it"}
  return "HADER-RECIPIENT-READINESS-v1|${OwnershipSnapshotReceipt.digest(binding.toByteArray(Charsets.UTF_8))}|$stateDigest"
 }

 private fun persistRecord(root:File,folder:String,groupId:String,userId:String,transferId:String,envelope:ByteArray,
  expectedDigest:String,syncDirectory:(File)->Unit,recordSuffix:String=suffix){
  val space=File(root,folder)
  require((space.isDirectory||space.mkdir())&&space.isDirectory){"تعذّر تجهيز مساحة نقل الملكية"}
  // A restored database cannot redirect or roll back this app-private, no-backup directory.
  syncDirectory(root)
  val target=target(space,groupId,userId,transferId,recordSuffix)
  val scratch=File(space,"pending.tmp")
  if(target.exists()){
   require(matches(target,envelope.size,expectedDigest)){"حُفظ ملف آخر لهذا النقل بالفعل"}
  }else{
   val files=requireNotNull(space.listFiles())
   require(recordSuffix!=suffix||files.count{it.name.endsWith(suffix)}<MAX_FILES){"لا توجد مساحة لنقل ملكية جديد"}
   try{
    FileOutputStream(scratch).use{stream->stream.write(envelope);stream.fd.sync()}
    Files.move(scratch.toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE)
   }finally{if(scratch.exists())scratch.delete()}
  }
  syncDirectory(space)
  require(matches(target,envelope.size,expectedDigest)){"تعذّر التحقق من ملف النقل المحفوظ"}
 }

 @Synchronized fun readOutgoing(root:File,groupId:String,userId:String,transferId:String,
  syncDirectory:(File)->Unit):ByteArray?=
  read(root,outgoingFolder,groupId,userId,transferId,OwnershipOutgoingRecord.maxSize,syncDirectory)

 /** The caller holds the DB transition guard and has proved this outgoing transfer is CANCELLED. */
 @Synchronized fun reclaimCancelledOutgoing(root:File,groupId:String,ownerId:String,transferId:String,
  acceptanceDigest:String,sign:(String)->String,verify:(String,String)->Boolean,syncDirectory:(File)->Unit){
  val record=readOutgoing(root,groupId,ownerId,transferId,syncDirectory)?:return
  val digest=OwnershipOutgoingRecord.open(record,acceptanceDigest,verify).envelopeDigest
  if(cancelledOutgoingDigest(root,groupId,ownerId,transferId,acceptanceDigest,verify,syncDirectory)==null){
   val message=cancellationProofMessage(groupId,ownerId,transferId,acceptanceDigest,digest)
   val signature=sign(message)
   require(signature.length in 1..512&&'|' !in signature&&verify(message,signature))
   val bytes="$message|$signature".toByteArray(Charsets.US_ASCII)
   require(bytes.size<=maxCancellationProof)
   persistRecord(root,outgoingFolder,groupId,ownerId,transferId,bytes,OwnershipSnapshotReceipt.digest(bytes),
    syncDirectory,cancelledSuffix)
  }
  // Read and sync the authenticated proof before unlinking ciphertext. A retry cannot overwrite it.
  require(cancelledOutgoingDigest(root,groupId,ownerId,transferId,acceptanceDigest,verify,syncDirectory)==digest)
  val space=File(root,outgoingFolder)
  val file=target(space,groupId,ownerId,transferId)
  require(matches(file,record.size,OwnershipSnapshotReceipt.digest(record)))
  Files.delete(file.toPath())
  syncDirectory(space)
 }

 @Synchronized fun cancelledOutgoingDigest(root:File,groupId:String,ownerId:String,transferId:String,
  acceptanceDigest:String,verify:(String,String)->Boolean,syncDirectory:(File)->Unit):String?{
  val bytes=read(root,outgoingFolder,groupId,ownerId,transferId,maxCancellationProof,syncDirectory,cancelledSuffix)
   ?:return null
  val fields=String(bytes,Charsets.US_ASCII).split('|')
  require(fields.size==4&&fields[3].length in 1..512)
  val message=cancellationProofMessage(groupId,ownerId,transferId,acceptanceDigest,fields[2])
  require(message==fields.take(3).joinToString("|")&&verify(message,fields[3])){
   "تعذّر التحقق من سجل النقل الصادر الملغى"
  }
  return fields[2]
 }

 private fun cancellationProofMessage(groupId:String,ownerId:String,transferId:String,
  acceptance:String,envelope:String):String{
  require(hexDigest.matches(acceptance)&&hexDigest.matches(envelope))
  val scope=listOf(groupId,ownerId,transferId,acceptance).joinToString(""){"${it.length}:$it"}
  val binding=OwnershipSnapshotReceipt.digest(scope.toByteArray(Charsets.UTF_8))
  return "HADER-CANCELLED-OUTGOING-v1|$binding|$envelope"
 }

 @Synchronized fun readIncoming(root:File,groupId:String,userId:String,transferId:String,expectedDigest:String,
  syncDirectory:(File)->Unit):ByteArray?=
  read(root,incomingFolder,groupId,userId,transferId,OwnershipSnapshotWire.maxWireSize,syncDirectory)?.also{
   require(OwnershipSnapshotReceipt.digest(it)==expectedDigest){"النسخة المستلمة لا تطابق إقرار النقل"}
  }

 /**
  * Called under the DB transition gate after authenticating the local actor and the exact notice.
  * Keep the pin until the ciphertext deletion is durable, so interrupted cleanup can authenticate again.
  */
 @Synchronized fun cleanCancelledIncoming(root:File,claim:OwnershipCancellation.Claim,receipt:OwnershipSnapshotReceipt.Proof,
  databaseName:String,verifyOwner:(String,String)->Boolean,verifyDeputy:(String,String)->Boolean,syncDirectory:(File)->Unit){
  require(receipt.transferId==claim.transferId&&receipt.revision==claim.revision&&
   receipt.acceptanceDigest==claim.acceptanceDigest&&
   OwnershipSnapshotReceipt.digest(receipt.message.toByteArray(Charsets.US_ASCII))==claim.receiptDigest&&
   verifyDeputy(receipt.message,receipt.signature))
  require(OwnershipFreezeStore.recipientCancellationMatches(root,claim,verifyOwner,syncDirectory))
  val incoming=File(root,incomingFolder)
  val readiness=File(root,readinessFolder)
  val envelope=target(incoming,claim.groupId,claim.successorId,claim.transferId)
  val pin=target(readiness,claim.groupId,claim.successorId,claim.transferId)
  val parentEnvelope=metadata(incoming)
  val parentPin=metadata(readiness)
  require((parentEnvelope==null||parentEnvelope.isDirectory)&&(parentPin==null||parentPin.isDirectory))
  val envelopeInfo=metadata(envelope)
  val pinInfo=metadata(pin)
  require(envelopeInfo==null||pinInfo!=null){"تعذّر التحقق من ملف الإقرار قبل تنظيف النقل"}
  if(pinInfo!=null)verifiedReadinessDigest(root,claim.groupId,claim.successorId,claim.transferId,
   receipt.message,databaseName,verifyDeputy,syncDirectory)
  if(envelopeInfo!=null){
   require(envelopeInfo.isRegularFile&&envelopeInfo.size() in 1..OwnershipSnapshotWire.maxWireSize.toLong()&&
    matches(envelope,envelopeInfo.size().toInt(),receipt.snapshotDigest)){"ملف النقل الملغى لا يطابق الإقرار"}
   Files.delete(envelope.toPath())
  }
  if(parentEnvelope!=null)syncDirectory(incoming)
  if(pinInfo!=null)Files.delete(pin.toPath())
  if(parentPin!=null)syncDirectory(readiness)
 }

 private fun read(root:File,folder:String,groupId:String,userId:String,transferId:String,limit:Int,
  syncDirectory:(File)->Unit,recordSuffix:String=suffix):ByteArray?{
  val space=File(root,folder)
  val directory=metadata(space)?:return null
  require(directory.isDirectory){"مساحة النقل المحفوظة غير صالحة"}
  val file=target(space,groupId,userId,transferId,recordSuffix)
  val info=metadata(file)?:return null
  val length=info.size()
  require(info.isRegularFile&&length in 1..limit.toLong()){"ملف النقل المحفوظ غير صالح"}
  syncDirectory(root)
  syncDirectory(space)
  val bytes=ByteArray(length.toInt())
  java.io.DataInputStream(file.inputStream()).use{input->
   input.readFully(bytes)
   require(input.read()==-1){"تغيّر حجم ملف النقل المحفوظ"}
  }
  return bytes
 }

 private fun metadata(file:File):BasicFileAttributes?=try{
  Files.readAttributes(file.toPath(),BasicFileAttributes::class.java,LinkOption.NOFOLLOW_LINKS)
 }catch(_:NoSuchFileException){null}

 private fun target(space:File,groupId:String,userId:String,transferId:String,recordSuffix:String=suffix):File{
  val slot=OwnershipSnapshotReceipt.digest(
   listOf(groupId,userId,transferId).joinToString(""){"${it.length}:$it"}.toByteArray(Charsets.UTF_8))
  return File(space,slot+recordSuffix)
 }

 private fun matches(file:File,length:Int,digest:String):Boolean{
  if(!file.isFile||file.length()!=length.toLong())return false
  val hash=MessageDigest.getInstance("SHA-256")
  val block=ByteArray(8192)
  file.inputStream().use{input->
   var remaining=length
   while(remaining>0){
    val n=input.read(block,0,minOf(remaining,block.size))
    if(n<1)return false
    remaining-=n
    hash.update(block,0,n)
   }
   if(input.read()!=-1)return false
  }
  return OwnershipSnapshotReceipt.hex(hash.digest())==digest
 }
}
