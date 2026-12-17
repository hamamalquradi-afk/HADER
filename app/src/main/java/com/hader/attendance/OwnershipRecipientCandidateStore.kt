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

/** One durable inactive candidate per installation. Never resolve this path as a selected Room DB. */
internal object OwnershipRecipientCandidateStore {
 @Synchronized fun persist(root:File,bytes:ByteArray,syncDirectory:(File)->Unit,verify:(ByteArray)->Boolean){
  require(attributes(root)?.isDirectory==true)
  require(bytes.size in 1..OwnershipSnapshotWire.MAX_SNAPSHOT&&SqliteSnapshotHeader.isComplete(bytes))
  val file=File(root,"ownership-recipient-candidate.db")
  if(attributes(file)==null){
   require(verify(bytes)){"الحالة المرشحة لا تطابق تجهيز النقل"}
   val temp=File(root,".ownership-recipient-candidate.tmp").toPath()
   Files.deleteIfExists(temp)
   try{
    FileChannel.open(temp,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS).use{channel->
     val buffer=ByteBuffer.wrap(bytes)
     while(buffer.hasRemaining())check(channel.write(buffer)>0)
     channel.force(true)
    }
    check(attributes(file)==null)
    Files.move(temp,file.toPath(),StandardCopyOption.ATOMIC_MOVE)
   }finally{Files.deleteIfExists(temp)}
  }
  read(root,syncDirectory){saved->require(verify(saved)){"النسخة المحفوظة لا تطابق هذا النقل"}}
 }

 /** Read only; callback may return derived metadata, but must not retain the cleared buffer. */
 @Synchronized fun <T> read(root:File,syncDirectory:(File)->Unit,review:(ByteArray)->T):T{
  require(attributes(root)?.isDirectory==true)
  val file=File(root,"ownership-recipient-candidate.db")
  syncDirectory(root)
  val metadata=requireNotNull(attributes(file))
  require(metadata.isRegularFile&&metadata.size() in 1..OwnershipSnapshotWire.MAX_SNAPSHOT.toLong())
  val readback=ByteArray(metadata.size().toInt())
  try{
   FileChannel.open(file.toPath(),StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS).use{channel->
    val dst=ByteBuffer.wrap(readback)
    while(dst.hasRemaining())check(channel.read(dst)>0)
    require(channel.read(ByteBuffer.allocate(1))==-1)
   }
   require(SqliteSnapshotHeader.isComplete(readback)){"النسخة المحفوظة غير مكتملة"}
   return review(readback)
  }finally{readback.fill(0)}
 }

 private fun attributes(file:File):BasicFileAttributes?=try{
  Files.readAttributes(file.toPath(),BasicFileAttributes::class.java,LinkOption.NOFOLLOW_LINKS)
 }catch(_:NoSuchFileException){null}
}
