package com.hader.attendance

import java.security.MessageDigest
import java.io.DataOutputStream
import java.io.OutputStream
import java.security.DigestOutputStream
import java.util.Locale

internal data class ImportSourceMeta(val format:String,val digest:String,val profileVersion:String="structured-v1"){
 init{require(format in setOf("csv","xlsx")&&digest.matches(Regex("[0-9a-f]{64}"))&&profileVersion in setOf("structured-v1","structured-mapped-v1"))}
 companion object {
  fun from(bytes:ByteArray,format:String)=ImportSourceMeta(format.lowercase(Locale.ROOT),hex(MessageDigest.getInstance("SHA-256").digest(bytes)))
 }
}
private fun hex(bytes:ByteArray)=bytes.joinToString(""){(it.toInt() and 255).toString(16).padStart(2,'0')}
internal object ImportHistory {
 // Stable length-prefixed UTF-8 fields avoid separator collisions and do not store raw names/IDs.
 // A semantic plan hash is scoped separately in the DB by group, kind and target.
 fun planHash(rows:List<List<String>>):String{
  val digest=MessageDigest.getInstance("SHA-256")
  val sink=object:OutputStream(){override fun write(b:Int){};override fun write(b:ByteArray,off:Int,len:Int){}}
  DataOutputStream(DigestOutputStream(sink,digest)).use{out->
   out.writeInt(rows.size)
   rows.forEach{row->out.writeInt(row.size);row.forEach{field->val b=field.toByteArray(Charsets.UTF_8);out.writeInt(b.size);out.write(b)}}
  }
  return hex(digest.digest())
 }
}
