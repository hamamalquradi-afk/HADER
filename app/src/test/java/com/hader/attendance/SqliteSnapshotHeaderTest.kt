package com.hader.attendance

import java.nio.ByteBuffer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SqliteSnapshotHeaderTest {
 private fun snapshot(pageSize:Int,pages:Int):ByteArray=ByteArray(pageSize*pages).also{
  ByteBuffer.wrap(it).apply{
   put("SQLite format 3\u0000".toByteArray(Charsets.US_ASCII))
   putShort(16,(if(pageSize==65536)1 else pageSize).toShort())
   putInt(24,7)
   putInt(28,pages)
   putInt(92,7)
  }
 }
 @Test fun recognizesAlignedOrdinaryAndMaximumSizePages(){
  assertTrue(SqliteSnapshotHeader.isComplete(snapshot(4096,3)))
  assertTrue(SqliteSnapshotHeader.isComplete(snapshot(65536,1)))
 }
 @Test fun rejectsWrongMagicMisalignedSnapshotsAndInvalidPageSizes(){
  val original=snapshot(4096,3)
  assertFalse(SqliteSnapshotHeader.isComplete(original.copyOf(99)))
  assertFalse(SqliteSnapshotHeader.isComplete(original.copyOf(original.size-1)))
  assertFalse(SqliteSnapshotHeader.isComplete(original.copyOf().also{it[0]=0}))
  assertFalse(SqliteSnapshotHeader.isComplete(original.copyOf().also{ByteBuffer.wrap(it).putShort(16,768)}))
 }
 @Test fun validatesTrustedCountAndDoesNotMistakeStaleCountsForCorruption(){
  val original=snapshot(4096,3)
  assertFalse(SqliteSnapshotHeader.isComplete(original.copyOf(8192)))
  assertFalse(SqliteSnapshotHeader.isComplete(original.copyOf(16384)))
  assertTrue(SqliteSnapshotHeader.isComplete(original.copyOf().also{ByteBuffer.wrap(it).putInt(28,0)}))
  assertTrue(SqliteSnapshotHeader.isComplete(original.copyOf().also{ByteBuffer.wrap(it).putInt(92,8).putInt(28,2)}))
 }
}
