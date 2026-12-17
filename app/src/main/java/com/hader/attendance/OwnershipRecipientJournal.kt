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
  val message=expected.message()
  val destination=journal(root)
  if(attributes(destination)==null){
   val signature=sign(message)
   require(validSignature(signature)&&verify(message,signature))
   val bytes="$message|$signature".toByteArray(Charsets.US_ASCII)
   require(bytes.size in 1..MAX_BYTES)
   val temp=Files.createTempFile(root.toPath(),".ownership-recipient-",".tmp")
   try{
    FileChannel.open(temp,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS).use{channel->
     val buffer=ByteBuffer.wrap(bytes)
     while(buffer.hasRemaining())check(channel.write(buffer)>0)
     channel.force(true)
    }
    check(attributes(destination)==null)
    Files.move(temp,destination.toPath(),StandardCopyOption.ATOMIC_MOVE)
   }finally{Files.deleteIfExists(temp)}
  }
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
  val file=journal(root)
  syncDirectory(root)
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
  val f=message.split('|')
  require(f.size==12&&f[0]==TYPE)
  return Pending(f[1],f[2],f[3],f[4],f[5],f[6],f[7],f[8],f[9],f[10],f[11]).also{
   require(it.message()==message)
  }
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
