package com.hader.attendance

import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.StandardCopyOption
import java.util.Base64

/** Durable outgoing boundary for a future handover. Not an activation token and never backed up with Room. */
internal object OwnershipFreezeStore {
 private const val TYPE="HADER-OWNERSHIP-FREEZE-v2"
 private const val LIMIT=1536
 private const val COMMITTED_LIMIT=3072
 private const val OFFER_WINDOW_MS=86_400_000L
 private val hash=Regex("[0-9a-f]{64}")
 private val id=Regex("[A-Za-z0-9_-]{1,128}")

 data class Scope(val groupId:String,val ownerId:String,val transferId:String,val revision:Long,
  val acceptanceDigest:String,val envelopeDigest:String,val sourceStateDigest:String,val activationDigest:String) {
  fun canonical():String{
   require(listOf(groupId,ownerId,transferId).all(id::matches)&&revision>0&&
    listOf(acceptanceDigest,envelopeDigest,sourceStateDigest,activationDigest).all(hash::matches))
   return listOf(TYPE,groupId,ownerId,transferId,revision.toString(),acceptanceDigest,envelopeDigest,sourceStateDigest,activationDigest)
    .joinToString("|")
  }
 }

 /** Any marker, including a corrupt one, denies ordinary outgoing authority. */
 @Synchronized fun requireNotFrozen(root:File,groupId:String){
  val directory=File(root,"ownership-freezes")
  val directoryMetadata=attributes(directory)
  require(directoryMetadata==null||directoryMetadata.isDirectory){"تعذّر التحقق من حالة نقل الملكية"}
  require(attributes(marker(directory,groupId))==null){"صلاحيات المندوب مجمّدة لنقل الملكية"}
 }

 /** Use at the local database selector boundary; execute no DB queries while holding this lock. */
 @Synchronized fun <T> whileNotFrozen(root:File,groupId:String,action:()->T):T{
  requireNotFrozen(root,groupId)
  return action()
 }

 /** Legacy/test marker without a recoverable finalization attestation. Do not use for a live handover. */
 @Synchronized fun persist(root:File,scope:Scope,sign:(String)->String,verify:(String,String)->Boolean,
  syncDirectory:(File)->Unit){
  val canonical=scope.canonical()
  requireNotCancelled(root,scope.groupId,scope.transferId)
  val directory=File(root,"ownership-freezes")
  if(attributes(directory)==null)require(directory.mkdir())
  require(attributes(directory)?.isDirectory==true)
  syncDirectory(root)
  val destination=marker(directory,scope.groupId)
  // Never freeze from a stale in-memory scope after its recovery token was discarded or replaced.
  require(activationScope(directory,scope.groupId,verify)==scope){"لا يطابق سجل الاستئناف طلب التجميد"}
  syncDirectory(directory)
  if(attributes(destination)==null){
   val sig=sign(canonical)
   require(signatureValid(sig)&&verify(canonical,sig))
   val bytes="$canonical|$sig".toByteArray(Charsets.US_ASCII)
   require(bytes.size in 1..LIMIT)
   install(destination,bytes)
  }
  syncDirectory(directory)
  require(canonical==readVerified(destination,verify)){"لا يطابق سجل التجميد هذا النقل"}
 }

 data class Committed(val activationWire:String,val commitWire:String)

 /**
  * Atomically publish the freeze and its matching attestation privately. Before calling, the
  * authenticated service must validate the signed offer's issuance time and current Room state
  * while holding the transition gate. This function never returns an exportable token.
  */
 @Synchronized fun persistCommitted(root:File,expected:Scope,offerIssuedAt:Long,now:()->Long,
  sign:(String)->String,verify:(String,String)->Boolean,syncDirectory:(File)->Unit){
  requireNotCancelled(root,expected.groupId,expected.transferId)
  val directory=File(root,"ownership-freezes")
  require(attributes(directory)?.isDirectory==true)
  syncDirectory(root)
  val activation=verifiedActivation(directory,expected,verify)
  syncDirectory(directory)
  val destination=marker(directory,expected.groupId)
  if(attributes(destination)==null){
   val committedAt=now()
   require(inOfferWindow(offerIssuedAt,committedAt)){"انتهت صلاحية عرض نقل الملكية"}
   val attestation=OwnershipCommit.sign(activation,committedAt,sign)
   require(OwnershipCommit.verify(attestation,activation,committedAt,verify)==committedAt)
   val message=committedMarkerMessage(expected,attestation)
   val signature=sign(message)
   require(signatureValid(signature)&&verify(message,signature))
   val bytes="$message|$signature~$attestation".toByteArray(Charsets.US_ASCII)
   require(bytes.size in 1..COMMITTED_LIMIT)
   install(destination,bytes){
    val atRename=now()
    require(atRename>=committedAt&&inOfferWindow(offerIssuedAt,atRename)){"انتهت صلاحية عرض نقل الملكية"}
   }
  }
  syncDirectory(directory)
  val committed=readCommittedMarker(destination,expected,activation,verify)
  require(inOfferWindow(offerIssuedAt,OwnershipCommit.verify(committed.commitWire,activation,Long.MAX_VALUE,verify)))
 }

 /** Reads only the exact pair after the authenticated committed marker is durable. */
 @Synchronized fun resumeCommitted(root:File,expected:Scope,verify:(String,String)->Boolean,
  syncDirectory:(File)->Unit):Committed{
  val directory=File(root,"ownership-freezes")
  require(attributes(directory)?.isDirectory==true)
  syncDirectory(root)
  syncDirectory(directory)
  val activation=verifiedActivation(directory,expected,verify)
  return readCommittedMarker(marker(directory,expected.groupId),expected,activation,verify)
 }

 /** Fail closed on a marker that exists but is not this sender's exact committed transfer. */
 @Synchronized fun readCommittedForSender(root:File,groupId:String,ownerId:String,transferId:String,
  verify:(String,String)->Boolean,syncDirectory:(File)->Unit):Committed?=
  readCommittedState(root,groupId,ownerId,transferId,verify,syncDirectory)?.second

 /** Authenticate the durable state at startup without returning either signed document. */
 @Synchronized fun inspectCommittedSender(root:File,groupId:String,ownerId:String,
  verify:(String,String)->Boolean,syncDirectory:(File)->Unit):Pair<OwnershipActivation.Claim,Long>?{
  val (claim,committed)=readCommittedState(root,groupId,ownerId,null,verify,syncDirectory)?:return null
  return claim to OwnershipCommit.verify(committed.commitWire,committed.activationWire,Long.MAX_VALUE,verify)
 }

 private fun readCommittedState(root:File,groupId:String,ownerId:String,transferId:String?,
  verify:(String,String)->Boolean,syncDirectory:(File)->Unit):Pair<OwnershipActivation.Claim,Committed>?{
  val directory=File(root,"ownership-freezes")
  val metadata=attributes(directory)?:return null
  require(metadata.isDirectory)
  val file=marker(directory,groupId)
  if(attributes(file)==null)return null
  syncDirectory(root)
  syncDirectory(directory)
  val wire=readWire(activationFile(directory,groupId),OwnershipActivation.MAX_WIRE)
  val claim=OwnershipActivation.parse(wire,verify)
  require(claim.groupId==groupId&&claim.ownerId==ownerId&&(transferId==null||claim.transferId==transferId))
  return claim to readCommittedMarker(file,OwnershipActivation.freezeScope(claim,wire),wire,verify)
 }

 private fun inOfferWindow(issued:Long,at:Long)=issued>0&&at>=issued&&at-issued<=OFFER_WINDOW_MS

 private fun verifiedActivation(directory:File,expected:Scope,verify:(String,String)->Boolean):String{
  val wire=readWire(activationFile(directory,expected.groupId),OwnershipActivation.MAX_WIRE)
  val claim=OwnershipActivation.parse(wire,verify)
  require(OwnershipActivation.freezeScope(claim,wire)==expected)
  return wire
 }

 private fun committedMarkerMessage(scope:Scope,attestation:String)=
  scope.canonical().replaceFirst(TYPE,"HADER-OWNERSHIP-FREEZE-COMMITTED-v1")+"|"+
   OwnershipSnapshotReceipt.digest(attestation.toByteArray(Charsets.US_ASCII))

 private fun readCommittedMarker(file:File,scope:Scope,activation:String,verify:(String,String)->Boolean):Committed{
  val pieces=readWire(file,COMMITTED_LIMIT).split('~')
  require(pieces.size==2)
  val attestation=pieces[1]
  require(verifiedMessage(pieces[0],verify)==committedMarkerMessage(scope,attestation))
  OwnershipCommit.verify(attestation,activation,Long.MAX_VALUE,verify)
  return Committed(activation,attestation)
 }

 /**
  * Stage one authenticated recovery record per group. It is not exported here.
  * A different claim cannot overwrite it; discard the exact obsolete record first.
  */
 @Synchronized fun prepareActivation(root:File,claim:OwnershipActivation.Claim,
  sign:(String)->String,verify:(String,String)->Boolean,syncDirectory:(File)->Unit){
  requireNotFrozen(root,claim.groupId)
  claim.canonical()
  val directory=File(root,"ownership-freezes")
  if(attributes(directory)==null)require(directory.mkdir())
  require(attributes(directory)?.isDirectory==true)
  syncDirectory(root)
  val file=activationFile(directory,claim.groupId)
  if(attributes(file)==null){
   val wire=OwnershipActivation.sign(claim,sign)
   require(OwnershipActivation.parse(wire,verify)==claim)
   install(file,wire.toByteArray(Charsets.US_ASCII))
  }
  syncDirectory(directory)
  require(OwnershipActivation.parse(readWire(file,OwnershipActivation.MAX_WIRE),verify)==claim)
 }

 /** Identify the sender's signed, unfrozen preparation without returning its activation token. */
 @Synchronized fun findPreparation(root:File,groupId:String,ownerId:String,
  verify:(String,String)->Boolean):Scope?{
  requireNotFrozen(root,groupId)
  val directory=File(root,"ownership-freezes")
  if(attributes(activationFile(directory,groupId))==null)return null
  val scope=activationScope(directory,groupId,verify)
  require(scope.ownerId==ownerId){"سجل التجهيز لا يطابق المندوب الحالي"}
  return scope
 }

 /**
  * Remove only the exact, verified pre-freeze bytes. No marker is ever removed.
  * Caller must reauthorize the current owner and cancelled/stale transfer under DatabaseTransition and Room.
  */
 @Synchronized fun discardPrepared(root:File,expected:Scope,verify:(String,String)->Boolean,
  syncDirectory:(File)->Unit){
  expected.canonical()
  requireNotFrozen(root,expected.groupId)
  val directory=File(root,"ownership-freezes")
  if(attributes(directory)==null)return
  syncDirectory(root)
  val file=activationFile(directory,expected.groupId)
  if(attributes(file)!=null){
   require(activationScope(directory,expected.groupId,verify)==expected){"تغيّر سجل التجهيز المطلوب إلغاؤه"}
   Files.delete(file.toPath())
  }
  // A retry after delete but before directory fsync must still make the deletion durable.
  syncDirectory(directory)
  require(attributes(file)==null)
 }

 private fun activationScope(directory:File,groupId:String,verify:(String,String)->Boolean):Scope{
  val wire=readWire(activationFile(directory,groupId),OwnershipActivation.MAX_WIRE)
  val claim=OwnershipActivation.parse(wire,verify)
  require(claim.groupId==groupId)
  return OwnershipActivation.freezeScope(claim,wire)
 }

 /** Read verified scope without exporting a token. Callers must still revalidate fresh Room state. */
 @Synchronized fun preparedScope(root:File,claim:OwnershipActivation.Claim,
  verify:(String,String)->Boolean,syncDirectory:(File)->Unit):Scope{
  val directory=File(root,"ownership-freezes")
  require(attributes(directory)?.isDirectory==true)
  syncDirectory(root)
  syncDirectory(directory)
  val wire=readWire(activationFile(directory,claim.groupId),OwnershipActivation.MAX_WIRE)
  require(OwnershipActivation.parse(wire,verify)==claim)
  return OwnershipActivation.freezeScope(claim,wire)
 }

 /** Resend the exact staged bytes only after the matching freeze is durable and authenticated. */
 @Synchronized fun resumeActivation(root:File,groupId:String,verify:(String,String)->Boolean,
  syncDirectory:(File)->Unit):String{
  val directory=File(root,"ownership-freezes")
  require(attributes(directory)?.isDirectory==true)
  syncDirectory(root)
  syncDirectory(directory)
  val wire=readWire(activationFile(directory,groupId),OwnershipActivation.MAX_WIRE)
  val claim=OwnershipActivation.parse(wire,verify)
  require(claim.groupId==groupId)
  val frozen=readVerified(marker(directory,groupId),verify)
  require(frozen==OwnershipActivation.freezeScope(claim,wire).canonical())
  return wire
 }

 /**
  * Called only for a verified terminal Room cancellation while holding DatabaseTransition.
  * The separate fsynced marker makes an older restored Room copy unable to finalize this offer.
  */
 @Synchronized fun persistCancellation(root:File,claim:OwnershipCancellation.Claim,sign:(String)->String,
  verify:(String,String)->Boolean,syncDirectory:(File)->Unit):String{
  requireNotFrozen(root,claim.groupId)
  val message=claim.canonical()
  val directory=File(root,"ownership-cancellations")
  if(attributes(directory)==null)require(directory.mkdir())
  require(attributes(directory)?.isDirectory==true)
  syncDirectory(root)
  val file=cancellationFile(directory,claim.groupId,claim.transferId)
  if(attributes(file)==null){
   val wire="$message|${sign(message)}"
   require(OwnershipCancellation.parse(wire,verify)==claim)
   install(file,wire.toByteArray(Charsets.US_ASCII))
  }
  syncDirectory(directory)
  val stored=readWire(file,OwnershipCancellation.MAX_WIRE)
  require(OwnershipCancellation.parse(stored,verify)==claim){"إثبات الإلغاء لا يطابق النقل المسجل"}
  return stored
 }

 @Synchronized fun requireNotCancelled(root:File,groupId:String,transferId:String){
  val directory=File(root,"ownership-cancellations")
  val info=attributes(directory)
  require(info==null||info.isDirectory){"تعذّر التحقق من حالة إلغاء النقل"}
  require(attributes(cancellationFile(directory,groupId,transferId))==null){"أُلغي عرض نقل الملكية"}
 }

 /** The recipient pins the sender's authenticated notice under a separate local terminal namespace. */
 @Synchronized fun persistRecipientCancellation(root:File,claim:OwnershipCancellation.Claim,wire:String,
  verify:(String,String)->Boolean,syncDirectory:(File)->Unit){
  require(OwnershipCancellation.parse(wire,verify)==claim)
  require(!OwnershipRecipientJournal.hasState(root)){"لا يمكن إلغاء نقل بعد بدء حفظ التفعيل"}
  val directory=File(root,"ownership-recipient-cancellations")
  if(attributes(directory)==null)require(directory.mkdir())
  require(attributes(directory)?.isDirectory==true)
  syncDirectory(root)
  val file=cancellationFile(directory,claim.groupId,claim.transferId)
  if(attributes(file)==null)install(file,wire.toByteArray(Charsets.US_ASCII))
  syncDirectory(directory)
  require(OwnershipCancellation.parse(readWire(file,OwnershipCancellation.MAX_WIRE),verify)==claim){
   "إثبات الإلغاء لا يطابق النقل المسجل"
  }
 }

 @Synchronized fun recipientCancellationMatches(root:File,claim:OwnershipCancellation.Claim,
  verify:(String,String)->Boolean,syncDirectory:(File)->Unit):Boolean{
  val directory=File(root,"ownership-recipient-cancellations")
  val metadata=attributes(directory)?:return false
  require(metadata.isDirectory)
  val file=cancellationFile(directory,claim.groupId,claim.transferId)
  if(attributes(file)==null)return false
  syncDirectory(root)
  syncDirectory(directory)
  require(OwnershipCancellation.parse(readWire(file,OwnershipCancellation.MAX_WIRE),verify)==claim){
   "إثبات الإلغاء لا يطابق النقل المسجل"
  }
  return true
 }

 @Synchronized fun requireRecipientNotCancelled(root:File,groupId:String,transferId:String){
  val directory=File(root,"ownership-recipient-cancellations")
  val metadata=attributes(directory)
  require(metadata==null||metadata.isDirectory){"تعذّر التحقق من حالة إلغاء النقل"}
  require(attributes(cancellationFile(directory,groupId,transferId))==null){"أُلغي عرض نقل الملكية"}
 }

 /**
  * Signed local hold; one per installation. Its absence does not retroactively impose holds on
  * existing receipts. Callers must establish it before publishing a newly guarded receipt.
  */
 @Synchronized fun persistRecipientHold(root:File,claim:OwnershipRecipientHold,sign:(String)->String,
  verify:(String,String)->Boolean,syncDirectory:(File)->Unit){
  val message=claim.canonical()
  val destination=recipientHold(root)
  if(attributes(destination)==null){
   val signature=sign(message)
   require(signatureValid(signature)&&verify(message,signature))
   install(destination,"$message|$signature".toByteArray(Charsets.US_ASCII))
  }
  require(readRecipientHold(root,verify,syncDirectory)==claim){"يوجد إقرار نقل آخر قيد الانتظار"}
 }

 @Synchronized fun readRecipientHold(root:File,verify:(String,String)->Boolean,
  syncDirectory:(File)->Unit):OwnershipRecipientHold?{
  val file=recipientHold(root)
  if(attributes(file)==null)return null
  syncDirectory(root)
  return OwnershipRecipientHold.parse(readVerified(file,verify))
 }

 /**
  * Remove only the hold proven cancelled by the currently pinned owner. The terminal notice is
  * retained permanently so a retry or an older Room copy cannot restage the transfer.
  */
 @Synchronized fun releaseRecipientHoldAfterCancellation(root:File,claim:OwnershipCancellation.Claim,
  ownerKeyDigest:String,verifyOwner:(String,String)->Boolean,verifyDeputy:(String,String)->Boolean,
  syncDirectory:(File)->Unit){
  require(recipientCancellationMatches(root,claim,verifyOwner,syncDirectory))
  val hold=readRecipientHold(root,verifyDeputy,syncDirectory)
  if(hold!=null){
   require(hold.ownerKeyDigest==ownerKeyDigest&&hold.matchesCancellation(claim)){
    "إثبات الإلغاء لا يطابق إقرار النقل قيد الانتظار"
   }
   Files.delete(recipientHold(root).toPath())
  }
  syncDirectory(root)
 }

 /** Only the exact hold verified by the recipient recovery path can be retired after settlement. */
 @Synchronized fun releaseSettledRecipientHold(root:File,expected:OwnershipRecipientHold,
  pending:OwnershipRecipientJournal.Pending,selectedName:String,verify:(String,String)->Boolean,
  syncDirectory:(File)->Unit){
  require(OwnershipRecipientJournal.isSettled(root,pending,selectedName,verify,syncDirectory))
  val current=readRecipientHold(root,verify,syncDirectory)
  require(current==null||current==expected){"تغيّر إقرار النقل قيد الانتظار"}
  if(current!=null)Files.delete(recipientHold(root).toPath())
  syncDirectory(root)
 }

 private fun recipientHold(root:File):File{
  require(attributes(root)?.isDirectory==true){"مساحة نقل الملكية غير صالحة"}
  return File(root,"ownership-recipient-hold")
 }

 private fun cancellationFile(directory:File,groupId:String,transferId:String):File{
  require(id.matches(groupId)&&id.matches(transferId))
  val slot=OwnershipSnapshotReceipt.digest("$groupId|$transferId".toByteArray(Charsets.US_ASCII))
  return File(directory,"$slot.cancelled")
 }

 private fun activationFile(directory:File,groupId:String)=
  File(directory,marker(directory,groupId).nameWithoutExtension+".activation")

 private fun install(destination:File,bytes:ByteArray,beforeRename:()->Unit={}){
  val scratch=File(destination.parentFile,destination.name+".tmp")
  try{
   // Use a fresh inode; never follow a leftover temporary symlink.
   Files.deleteIfExists(scratch.toPath())
   FileChannel.open(scratch.toPath(),StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE).use{channel->
    val buffer=ByteBuffer.wrap(bytes)
    while(buffer.hasRemaining())check(channel.write(buffer)>0)
    channel.force(true)
   }
   beforeRename()
   Files.move(scratch.toPath(),destination.toPath(),StandardCopyOption.ATOMIC_MOVE)
  }finally{Files.deleteIfExists(scratch.toPath())}
 }

 private fun marker(directory:File,groupId:String):File{
  require(id.matches(groupId))
  return File(directory,OwnershipSnapshotReceipt.digest(groupId.toByteArray(Charsets.US_ASCII))+".freeze")
 }

 private fun attributes(file:File):BasicFileAttributes?=try{
  Files.readAttributes(file.toPath(),BasicFileAttributes::class.java,LinkOption.NOFOLLOW_LINKS)
 }catch(_:NoSuchFileException){null}

 private fun readWire(file:File,limit:Int):String{
  val metadata=requireNotNull(attributes(file))
  val length=metadata.size()
  require(metadata.isRegularFile&&length in 1..limit.toLong())
  val bytes=ByteArray(length.toInt())
  DataInputStream(file.inputStream()).use{input->
   input.readFully(bytes)
   require(input.read()==-1)
  }
  require(bytes.all{it.toInt() in 32..126})
  return String(bytes,Charsets.US_ASCII)
 }

 private fun readVerified(file:File,verify:(String,String)->Boolean):String=
  verifiedMessage(readWire(file,LIMIT),verify)

 private fun verifiedMessage(wire:String,verify:(String,String)->Boolean):String{
  val split=wire.lastIndexOf('|')
  require(split>0)
  val message=wire.substring(0,split)
  val signature=wire.substring(split+1)
  require(signatureValid(signature)&&verify(message,signature)){"توقيع سجل التجميد غير صالح"}
  return message
 }

 private fun signatureValid(value:String):Boolean{
  if(value.length !in 1..512)return false
  val bytes=try{Base64.getDecoder().decode(value)}catch(_:IllegalArgumentException){return false}
  return Base64.getEncoder().encodeToString(bytes)==value
 }
}
