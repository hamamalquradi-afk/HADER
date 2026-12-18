package com.hader.attendance

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OwnershipRecipientCandidateStoreTest{
 @get:Rule val temp=TemporaryFolder()

 private fun snapshot(marker:Int)=ByteArray(512).also{bytes->
  "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII).copyInto(bytes)
  ByteBuffer.wrap(bytes).putShort(16,512.toShort()).putInt(28,1).putInt(100,marker)
 }

 @Test fun candidateSurvivesInterruptedDirectorySyncAndIsNeverReplaced(){
  val root=temp.newFolder()
  val original=snapshot(1)
  val other=snapshot(2)
  assertThrows(IOException::class.java){
   OwnershipRecipientCandidateStore.persist(root,original,{throw IOException("sync")}){it.contentEquals(original)}
  }
  OwnershipRecipientCandidateStore.persist(root,original,{}){it.contentEquals(original)}
  assertThrows(IllegalArgumentException::class.java){
   OwnershipRecipientCandidateStore.persist(root,other,{}){it.contentEquals(other)}
  }
  assertArrayEquals(original,File(root,"ownership-recipient-candidate.db").readBytes())
 }

 @Test fun materializesOnlyExactInactiveFileAndWillNotOverwrite(){
  val root=temp.newFolder()
  val destination=temp.newFolder()
  val original=snapshot(1)
  val name="hader-restored-aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee.db"
  val target=File(destination,name)
  OwnershipRecipientCandidateStore.persist(root,original,{}){it.contentEquals(original)}
  fun materialize()=OwnershipRecipientCandidateStore.materialize(root,destination,name,{}, {it.contentEquals(original)}){
   require(it.readBytes().contentEquals(original))
  }
  File(target.path+"-wal").writeText("orphan")
  assertThrows(IllegalArgumentException::class.java){materialize()}
  assertEquals(false,target.exists())
  Files.delete(File(target.path+"-wal").toPath())
  materialize()
  materialize()
  assertArrayEquals(original,target.readBytes())
  val different=snapshot(2)
  target.writeBytes(different)
  assertThrows(IllegalArgumentException::class.java){materialize()}
  assertArrayEquals(different,target.readBytes())
 }

 @Test fun linkedCandidateCannotBeFollowedOrOverwritten(){
  val root=temp.newFolder()
  val bytes=snapshot(1)
  val outside=temp.newFile().also{it.writeBytes(bytes)}
  Files.createSymbolicLink(File(root,"ownership-recipient-candidate.db").toPath(),outside.toPath())
  assertThrows(IllegalArgumentException::class.java){
   OwnershipRecipientCandidateStore.persist(root,bytes,{}){error("must not read link")}
  }
  assertArrayEquals(bytes,outside.readBytes())
 }
}
