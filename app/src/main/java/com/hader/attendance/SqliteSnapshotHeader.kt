package com.hader.attendance

import java.nio.ByteBuffer

/** Cheap preflight only. Restores still require signature, integrity, schema and actor checks. */
internal object SqliteSnapshotHeader {
 private val magic="SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

 fun isComplete(bytes:ByteArray):Boolean{
  if(bytes.size<100||!magic.indices.all{bytes[it]==magic[it]})return false
  val header=ByteBuffer.wrap(bytes)
  val encodedPageSize=header.getShort(16).toInt() and 0xffff
  val pageSize=if(encodedPageSize==1)65536 else encodedPageSize
  if(pageSize !in 512..65536||(pageSize and (pageSize-1))!=0||bytes.size%pageSize!=0)return false
  // SQLite only trusts the in-header page count when these counters match and count is nonzero.
  val pages=header.getInt(28)
  return pages==0||header.getInt(24)!=header.getInt(92)||pages==bytes.size/pageSize
 }
}
