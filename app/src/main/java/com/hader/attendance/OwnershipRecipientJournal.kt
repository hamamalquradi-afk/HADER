package com.hader.attendance

import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.Base64

/** Private restart checkpoint. It does not select a database or grant authority. */
internal object OwnershipRecipientJournal {
 private const val TYPE="HADER-OWNERSHIP-RECIPIENT-PENDING-v1"
 private const val MAX_BYTES=2048
 private val id=Regex("[A-Za-z0-9_-]{1,128}")
 private val hash=Regex("[a-f0-9]{64}")

 data class Pending(val groupId:String,val previousOwnerId:String,val recipientId:String,val transferId:String,
  val priorName:String,val priorState:String,val candidateName:String,val candidateState:String,
  val activationDigest:String,val commitDigest:String,val recipientKeyDigest:String){
  fun message():String{
   require(listOf(groupId,previousOwnerId,recipientId,transferId).all(id::matches)&&previousOwnerId!=recipientId)
   if(priorName!="hader.db")ActiveDatabaseSelection.requireRestored(priorName){true}
   ActiveDatabaseSelection.requireRestored(candidateName){true}
   require(priorName!=candidateName&&priorState!=candidateState)
   require(listOf(priorState,candidateState,activationDigest,commitDigest,recipientKeyDigest).all(hash::matches))
   return listOf(TYPE,groupId,previousOwnerId,recipientId,transferId,priorName,priorState,candidateName,
    candidateState,activationDigest,commitDigest,recipientKeyDigest).joinToString("|")
  }
 }

 enum class SelectorState { STILL_PRIOR, ALREADY_CANDIDATE }

 /** The caller holds the database transition lock and supplies freshly verified, canonical digests. */
 fun classify(expected:Pending,selectedName:String,selectedState:String,candidateState:String):SelectorState{
  expected.message()
  require(candidateState==expected.candidateState){"تغيّرت قاعدة البيانات المرشحة لنقل الملكية"}
  return when{
   selectedName==expected.priorName&&selectedState==expected.priorState -> SelectorState.STILL_PRIOR
   selectedName==expected.candidateName&&selectedState==expected.candidateState -> SelectorState.ALREADY_CANDIDATE
   else -> error("لا تطابق قاعدة البيانات الحالية نقطة استئناف نقل الملكية")
  }
 }

 /**
  * The authenticated recipient service constructs the expected scope from trusted local identity
  * and the verified handover. One pending transition per installation; no replacement on retry.
  */
 @Synchronized fun persist(root:File,expected:Pending,sign:(String)->String,verify:(String,String)->Boolean,
  syncDirectory:(File)->Unit){
  writeRecord(journal(root),expected.message(),sign,verify)
  resume(root,expected,verify,syncDirectory)
 }

 /** Existing different or invalid lineage is never overwritten. */
 @Synchronized fun verifyIfPresent(root:File,expected:Pending,verify:(String,String)->Boolean,syncDirectory:(File)->Unit){
  expected.message()
  if(attributes(journal(root))!=null)resume(root,expected,verify,syncDirectory)
 }

 /** Reject missing, corrupt or different pending data without changing the selected database. */
 @Synchronized fun resume(root:File,expected:Pending,verify:(String,String)->Boolean,syncDirectory:(File)->Unit){
  require(read(root,verify,syncDirectory)==expected){"لا يطابق سجل الاستئناف طلب النقل"}
 }

 /** Authenticate before using a single field. Callers must bind to the exact transfer proof. */
 @Synchronized fun read(root:File,verify:(String,String)->Boolean,syncDirectory:(File)->Unit):Pending{
  syncDirectory(root)
  val message=readMessage(journal(root),verify)
  val f=message.split('|')
  require(f.size==12&&f[0]==TYPE)
  return Pending(f[1],f[2],f[3],f[4],f[5],f[6],f[7],f[8],f[9],f[10],f[11]).also{
   require(it.message()==message)
  }
 }

 /**
  * Record completion only after the exact candidate is durably selected and revalidated.
  * The caller must hold DatabaseTransition and supply canonical SQLite digests, not wire claims.
  */
 @Synchronized fun settle(root:File,expected:Pending,selectedName:String,selectedState:String,
  candidateState:String,sign:(String)->String,verify:(String,String)->Boolean,syncDirectory:(File)->Unit){
  resume(root,expected,verify,syncDirectory)
  val terminal=settlement(root)
  require(selectedName==expected.candidateName){"لم تُحدد قاعدة النقل المتحققة"}
  if(attributes(terminal)==null){
   require(classify(expected,selectedName,selectedState,candidateState)==SelectorState.ALREADY_CANDIDATE)
   writeRecord(terminal,settlementMessage(expected),sign,verify)
  }
  syncDirectory(root)
  require(readMessage(terminal,verify)==settlementMessage(expected)){"سجل إتمام النقل لا يطابق التجهيز"}
 }

 /** An already published, authenticated terminal record is reusable after normal data changes. */
 @Synchronized fun isSettled(root:File,expected:Pending,selectedName:String,verify:(String,String)->Boolean,
  syncDirectory:(File)->Unit):Boolean{
  resume(root,expected,verify,syncDirectory)
  val terminal=settlement(root)
  if(attributes(terminal)==null)return false
  require(readMessage(terminal,verify)==settlementMessage(expected))
  check(selectedName==expected.candidateName){"تغيّر اختيار قاعدة البيانات بعد إتمام النقل"}
  return true
 }

 /**
  * Original handover still uses the durably verified legacy selector. After a restore is published,
  * only its signed head is authoritative; a stale preference cannot select an older database.
  */
 @Synchronized fun ordinarySelection(root:File,legacy:()->String,exists:(String)->Boolean,
  verify:(String,String)->Boolean,syncDirectory:(File)->Unit):String{
  if(attributes(journal(root))==null){
   check(attributes(settlement(root))==null&&attributes(restoreHead(root))==null){"سجل إتمام النقل بلا نقطة استئناف"}
   return legacy()
  }
  val pending=read(root,verify,syncDirectory)
  val head=readRestoreHead(root,pending,verify,syncDirectory)
  if(head.generation==0L)check(legacy()==head.name){"لا يمكن إعادة اختيار قاعدة قديمة بعد نقل الملكية"}
  return ActiveDatabaseSelection.requireRestored(head.name,exists)
 }

 @Synchronized fun requireOrdinarySelection(root:File,selectedName:String,verify:(String,String)->Boolean,syncDirectory:(File)->Unit){
  check(ordinarySelection(root,{selectedName},{true},verify,syncDirectory)==selectedName){"لا يمكن إعادة اختيار قاعدة قديمة بعد نقل الملكية"}
 }

 /**
  * Authorize one exact, newly staged backup after authenticating the terminal handover.
  * The caller must verify the signed backup and obtain owner, group, key and state from the
  * actual candidate. This intent alone neither authorizes ordinary access nor changes selection.
  */
 data class RestoreIntent(val targetName:String,val groupId:String,val ownerId:String,
  val ownerKeyDigest:String,val stateDigest:String,val priorGeneration:Long=0)

 @Synchronized fun stageRestore(root:File,expected:Pending,intent:RestoreIntent,
  sign:(String)->String,verify:(String,String)->Boolean,syncDirectory:(File)->Unit){
  val message=restoreMessage(expected,intent)
  requireTerminal(root,expected,verify,syncDirectory)
  val head=readRestoreHead(root,expected,verify,syncDirectory)
  check(intent.priorGeneration==head.generation&&intent.targetName!=head.name)
  writeRecord(restoreFile(root,intent.targetName),message,sign,verify)
  verifyRestore(root,expected,intent,verify,syncDirectory)
 }

 /** Interrupted callers may reuse an exact signed intent, never sign over an existing slot. */
 @Synchronized fun verifyRestore(root:File,expected:Pending,intent:RestoreIntent,
  verify:(String,String)->Boolean,syncDirectory:(File)->Unit){
  val message=restoreMessage(expected,intent)
  requireTerminal(root,expected,verify,syncDirectory)
  require(readMessage(restoreFile(root,intent.targetName),verify)==message){"سجل الاستعادة لا يطابق النسخة"}
 }

 private fun requireTerminal(root:File,expected:Pending,verify:(String,String)->Boolean,syncDirectory:(File)->Unit){
  resume(root,expected,verify,syncDirectory)
  check(attributes(settlement(root))!=null){"لم يكتمل نقل الملكية"}
  require(readMessage(settlement(root),verify)==settlementMessage(expected))
 }

 private fun restoreMessage(expected:Pending,intent:RestoreIntent):String{
  ActiveDatabaseSelection.requireRestored(intent.targetName){true}
  require(intent.targetName!=expected.priorName&&intent.targetName!=expected.candidateName)
  require(intent.groupId==expected.groupId&&intent.ownerId==expected.recipientId&&
   intent.ownerKeyDigest==expected.recipientKeyDigest&&hash.matches(intent.stateDigest)&&intent.priorGeneration>=0)
  val lineage=OwnershipSnapshotReceipt.digest(expected.message().toByteArray(Charsets.US_ASCII))
  return listOf("HADER-OWNERSHIP-RECIPIENT-RESTORE-v1",lineage,intent.targetName,intent.groupId,
   intent.ownerId,intent.ownerKeyDigest,intent.stateDigest,intent.priorGeneration).joinToString("|")
 }

 private fun restoreFile(root:File,name:String)=File(requireNotNull(journal(root).parentFile),"ownership-recipient-restore-$name")

 /** An intent is not a selection. Only this authenticated, atomically advanced head can select a restore. */
 data class RestoreHead(val generation:Long,val name:String,val stateDigest:String)

 @Synchronized fun readRestoreHead(root:File,expected:Pending,verify:(String,String)->Boolean,
  syncDirectory:(File)->Unit):RestoreHead{
  requireTerminal(root,expected,verify,syncDirectory)
  val file=restoreHead(root)
  if(attributes(file)==null)return RestoreHead(0,expected.candidateName,expected.candidateState)
  val message=readMessage(file,verify)
  val fields=message.split('|')
  require(fields.size==5)
  val result=RestoreHead(fields[2].toLong(),fields[3],fields[4])
  require(result.generation>0&&restoreHeadMessage(expected,result)==message)
  verifyRestore(root,expected,RestoreIntent(result.name,expected.groupId,expected.recipientId,
   expected.recipientKeyDigest,result.stateDigest,result.generation-1),verify,syncDirectory)
  return result
 }

 /**
  * Caller holds DatabaseTransition and has made the exact candidate durable. The old head is
  * unchanged until the atomic rename. Never delete a target after an uncertain publication.
  */
 @Synchronized fun advanceRestoreHead(root:File,expected:Pending,previous:RestoreHead,intent:RestoreIntent,
  inspect:()->RestoreIntent,sign:(String)->String,verify:(String,String)->Boolean,
  syncDirectory:(File)->Unit):RestoreHead{
  check(previous.generation in 0 until Long.MAX_VALUE&&previous.name!=intent.targetName&&intent.priorGeneration==previous.generation)
  val current=readRestoreHead(root,expected,verify,syncDirectory)
  val next=RestoreHead(previous.generation+1,intent.targetName,intent.stateDigest)
  if(current==next)return current // Exact retry after publication; legitimate data may since have changed.
  check(current==previous){"تغيّرت قاعدة البيانات قبل اعتماد الاستعادة"}
  verifyRestore(root,expected,intent,verify,syncDirectory)
  require(inspect()==intent){"تغيرت النسخة قبل اعتماد الاستعادة"}
  writeRecord(restoreHead(root),restoreHeadMessage(expected,next),sign,verify,replace=true)
  return readRestoreHead(root,expected,verify,syncDirectory).also{check(it==next)}
 }

 private fun restoreHead(root:File)=File(requireNotNull(journal(root).parentFile),"ownership-recipient-restore-head")

 private fun restoreHeadMessage(expected:Pending,head:RestoreHead):String{
  val lineage=OwnershipSnapshotReceipt.digest(expected.message().toByteArray(Charsets.US_ASCII))
  return listOf("HADER-OWNERSHIP-RECIPIENT-RESTORE-HEAD-v1",lineage,head.generation,head.name,head.stateDigest).joinToString("|")
 }

 /** Avoid loading the device key during ordinary startup when no handover exists. */
 @Synchronized fun hasState(root:File):Boolean=
  attributes(journal(root))!=null||attributes(settlement(root))!=null||attributes(restoreHead(root))!=null

 /** Reads only the local signed phase; callers must verify the selector independently. */
 @Synchronized fun needsRecovery(root:File,verify:(String,String)->Boolean,syncDirectory:(File)->Unit):Boolean{
  val pendingFile=journal(root)
  val terminal=settlement(root)
  if(attributes(pendingFile)==null){
   check(attributes(terminal)==null&&attributes(restoreHead(root))==null){"سجل إتمام النقل بلا نقطة استئناف"}
   return false
  }
  val pending=read(root,verify,syncDirectory)
  if(attributes(terminal)==null){
   check(attributes(restoreHead(root))==null){"سجل استعادة بلا نقل مكتمل"}
   return true
  }
  require(readMessage(terminal,verify)==settlementMessage(pending)){"سجل إتمام النقل لا يطابق التجهيز"}
  return false
 }

 private fun settlement(root:File)=File(requireNotNull(journal(root).parentFile),"ownership-recipient-settled")

 private fun settlementMessage(pending:Pending):String=
  "HADER-OWNERSHIP-RECIPIENT-SETTLED-v1|"+OwnershipSnapshotReceipt.digest(pending.message().toByteArray(Charsets.US_ASCII))

 private fun writeRecord(destination:File,message:String,sign:(String)->String,verify:(String,String)->Boolean,replace:Boolean=false){
  if(replace||attributes(destination)==null){
   val signature=sign(message)
   require(validSignature(signature)&&verify(message,signature))
   val bytes="$message|$signature".toByteArray(Charsets.US_ASCII)
   require(bytes.size in 1..MAX_BYTES)
   val temp=Files.createTempFile(requireNotNull(destination.parentFile).toPath(),".ownership-recipient-",".tmp")
   try{
    FileChannel.open(temp,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS).use{channel->
     val buffer=ByteBuffer.wrap(bytes)
     while(buffer.hasRemaining())check(channel.write(buffer)>0)
     channel.force(true)
    }
    if(replace)Files.move(temp,destination.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
    else{
     check(attributes(destination)==null)
     Files.move(temp,destination.toPath(),StandardCopyOption.ATOMIC_MOVE)
    }
   }finally{Files.deleteIfExists(temp)}
  }
 }

 private fun readMessage(file:File,verify:(String,String)->Boolean):String{
  val metadata=requireNotNull(attributes(file))
  require(metadata.isRegularFile&&metadata.size() in 1..MAX_BYTES.toLong())
  val buffer=ByteBuffer.allocate(metadata.size().toInt()+1)
  FileChannel.open(file.toPath(),StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS).use{channel->
   while(buffer.hasRemaining()){
    val read=channel.read(buffer)
    if(read<0)break
    check(read>0)
   }
  }
  require(buffer.position()==metadata.size().toInt())
  val raw=buffer.array()
  require((0 until buffer.position()).all{raw[it].toInt() in 32..126})
  val wire=String(raw,0,buffer.position(),Charsets.US_ASCII)
  val split=wire.lastIndexOf('|')
  require(split>0)
  val message=wire.substring(0,split)
  val signature=wire.substring(split+1)
  require(validSignature(signature)&&verify(message,signature)){"توقيع نقطة استئناف نقل الملكية غير صالح"}
  return message
 }

 private fun journal(root:File):File{
  require(attributes(root)?.isDirectory==true)
  return File(root,"ownership-recipient-pending")
 }

 private fun attributes(file:File):BasicFileAttributes?=try{
  Files.readAttributes(file.toPath(),BasicFileAttributes::class.java,LinkOption.NOFOLLOW_LINKS)
 }catch(_:NoSuchFileException){null}

 private fun validSignature(signature:String):Boolean{
  if(signature.length !in 1..512)return false
  return try{Base64.getEncoder().encodeToString(Base64.getDecoder().decode(signature))==signature}
  catch(_:IllegalArgumentException){false}
 }
}
