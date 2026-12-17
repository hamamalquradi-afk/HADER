package com.hader.attendance

import java.io.DataInputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.StandardCopyOption
import java.util.Base64

/** Durable outgoing boundary for a future handover. Not an activation token and never backed up with Room. */
internal object OwnershipFreezeStore {
 private const val TYPE="HADER-OWNERSHIP-FREEZE-v1"
 private const val LIMIT=1536
 private val hash=Regex("[0-9a-f]{64}")
 private val id=Regex("[A-Za-z0-9_-]{1,128}")

 data class Scope(val groupId:String,val ownerId:String,val transferId:String,val revision:Long,
  val acceptanceDigest:String,val envelopeDigest:String,val sourceStateDigest:String) {
  fun canonical():String{
   require(listOf(groupId,ownerId,transferId).all(id::matches)&&revision>0&&
    listOf(acceptanceDigest,envelopeDigest,sourceStateDigest).all(hash::matches))
   return listOf(TYPE,groupId,ownerId,transferId,revision.toString(),acceptanceDigest,envelopeDigest,sourceStateDigest)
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

 /** Use only after all ordinary/restore paths consult the guard and a fresh source state is proven. */
 @Synchronized fun persist(root:File,scope:Scope,sign:(String)->String,verify:(String,String)->Boolean,
  syncDirectory:(File)->Unit){
  val canonical=scope.canonical()
  val directory=File(root,"ownership-freezes")
  if(attributes(directory)==null)require(directory.mkdir())
  require(attributes(directory)?.isDirectory==true)
  syncDirectory(root)
  val destination=marker(directory,scope.groupId)
  if(attributes(destination)==null){
   val sig=sign(canonical)
   require(signatureValid(sig)&&verify(canonical,sig))
   val bytes="$canonical|$sig".toByteArray(Charsets.US_ASCII)
   require(bytes.size in 1..LIMIT)
   val scratch=File(directory,destination.name+".tmp")
   try{
    FileOutputStream(scratch).use{it.write(bytes);it.fd.sync()}
    Files.move(scratch.toPath(),destination.toPath(),StandardCopyOption.ATOMIC_MOVE)
   }finally{if(scratch.exists())scratch.delete()}
  }
  syncDirectory(directory)
  require(canonical==readVerified(destination,verify)){"لا يطابق سجل التجميد هذا النقل"}
 }

 private fun marker(directory:File,groupId:String):File{
  require(id.matches(groupId))
  return File(directory,OwnershipSnapshotReceipt.digest(groupId.toByteArray(Charsets.US_ASCII))+".freeze")
 }

 private fun attributes(file:File):BasicFileAttributes?=try{
  Files.readAttributes(file.toPath(),BasicFileAttributes::class.java,LinkOption.NOFOLLOW_LINKS)
 }catch(_:NoSuchFileException){null}

 private fun readVerified(file:File,verify:(String,String)->Boolean):String{
  val metadata=requireNotNull(attributes(file))
  val length=metadata.size()
  require(metadata.isRegularFile&&length in 1..LIMIT.toLong())
  val bytes=ByteArray(length.toInt())
  DataInputStream(file.inputStream()).use{input->
   input.readFully(bytes)
   require(input.read()==-1)
  }
  val wire=String(bytes,Charsets.US_ASCII)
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
