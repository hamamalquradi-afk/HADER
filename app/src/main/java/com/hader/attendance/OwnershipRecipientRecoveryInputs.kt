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

/** Only the local installation can open these restart inputs. The private record never selects a DB. */
internal object OwnershipRecipientRecoveryInputs {
 const val DOMAIN="HADER-RECIPIENT-RECOVERY-v1"
 private const val MAX_SEALED=16384
 data class Inputs(val acceptance:String,val activation:String,val commit:String){
  fun wire():String{
   require(listOf(acceptance to 4096,activation to OwnershipActivation.MAX_WIRE,commit to 768).all{(value,limit)->
    value.length in 1..limit&&value.all{it.code in 32..126}
   })
   return listOf(DOMAIN,acceptance,activation,commit).joinToString("\n")
  }

  fun match(pending:OwnershipRecipientJournal.Pending){
   wire()
   val fields=activation.split('|')
   require(fields.size==12&&digest(acceptance)==fields[6]&&
    digest(activation)==pending.activationDigest&&digest(commit)==pending.commitDigest){
    "ملف الاستئناف لا يطابق سجل النقل"
   }
  }

  private fun digest(value:String)=OwnershipSnapshotReceipt.digest(value.toByteArray(Charsets.US_ASCII))
 }

 @Synchronized fun persist(root:File,expected:Inputs,pending:OwnershipRecipientJournal.Pending,seal:(String)->String,
  open:(String)->String,syncDirectory:(File)->Unit){
  expected.match(pending)
  val file=file(root)
  if(attributes(file)==null){
   val sealed=seal(expected.wire())
   require(sealed.length in 1..MAX_SEALED&&sealed.all{it.code in 32..126}&&open(sealed)==expected.wire())
   val temp=File(root,".ownership-recipient-proof.tmp").toPath()
   Files.deleteIfExists(temp)
   try{
    FileChannel.open(temp,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS).use{channel->
     val buffer=ByteBuffer.wrap(sealed.toByteArray(Charsets.US_ASCII))
     while(buffer.hasRemaining())check(channel.write(buffer)>0)
     channel.force(true)
    }
    check(attributes(file)==null)
    Files.move(temp,file.toPath(),StandardCopyOption.ATOMIC_MOVE)
   }finally{Files.deleteIfExists(temp)}
  }
  require(read(root,pending,open,syncDirectory)==expected){"لا يمكن استبدال ملف استئناف نقل محفوظ"}
 }

 @Synchronized fun read(root:File,pending:OwnershipRecipientJournal.Pending,open:(String)->String,
  syncDirectory:(File)->Unit):Inputs{
  val file=file(root)
  syncDirectory(root)
  val metadata=requireNotNull(attributes(file))
  require(metadata.isRegularFile&&metadata.size() in 1..MAX_SEALED.toLong())
  val dst=ByteBuffer.allocate(metadata.size().toInt()+1)
  FileChannel.open(file.toPath(),StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS).use{channel->
   while(dst.hasRemaining()){
    val count=channel.read(dst)
    if(count<0)break
    check(count>0)
   }
  }
  require(dst.position()==metadata.size().toInt()&&(0 until dst.position()).all{dst.array()[it].toInt() in 32..126})
  val plain=open(String(dst.array(),0,dst.position(),Charsets.US_ASCII))
  require(plain.length<=7000)
  val fields=plain.split('\n')
  require(fields.size==4&&fields[0]==DOMAIN)
  return Inputs(fields[1],fields[2],fields[3]).also{it.match(pending)}
 }

 private fun file(root:File):File{
  require(attributes(root)?.isDirectory==true)
  return File(root,"ownership-recipient-proof.sealed")
 }
 private fun attributes(file:File):BasicFileAttributes?=try{
  Files.readAttributes(file.toPath(),BasicFileAttributes::class.java,LinkOption.NOFOLLOW_LINKS)
 }catch(_:NoSuchFileException){null}
}
