package com.hader.attendance

import org.junit.Assert.*
import org.junit.Test
import java.io.InputStream

class ImportSourceGuardTest {
 private val csv="name,university_id\nطالب,00007".toByteArray(Charsets.UTF_8)
 private val zip=byteArrayOf(0x50,0x4b,0x03,0x04,0,0)
 @Test fun contentAndMetadataMustAgree(){
  assertEquals("csv",ImportSourceGuard.resolve("Roster.CSV","application/octet-stream",csv))
  assertEquals("csv",ImportSourceGuard.resolve(null,"text/csv; charset=UTF-8",csv))
  assertEquals("xlsx",ImportSourceGuard.resolve("roster.xlsx",null,zip))
  assertThrows(IllegalArgumentException::class.java){ImportSourceGuard.resolve("roster.csv",null,zip)}
  assertThrows(IllegalArgumentException::class.java){ImportSourceGuard.resolve("roster.xlsx",null,csv)}
  assertThrows(IllegalArgumentException::class.java){ImportSourceGuard.resolve("roster.csv","application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",csv)}
  assertThrows(IllegalArgumentException::class.java){ImportSourceGuard.resolve("unknown",null,csv)}
 }
 @Test fun binaryAndUnsupportedSourcesNeverReachStructuredParser(){
  val inputs=listOf("%PDF-1.7".toByteArray(),byteArrayOf(0xff.toByte(),0xd8.toByte(),0xff.toByte()),byteArrayOf(0x89.toByte(),0x50,0x4e,0x47,0x0d,0x0a,0x1a,0x0a),byteArrayOf(0,1,2))
  for(bytes in inputs){
   assertThrows(IllegalArgumentException::class.java){ImportSourceGuard.read(bytes.inputStream(),"forged.csv","text/csv"){_,_->fail("Consumer called for unsupported file")}}
   assertThrows(IllegalArgumentException::class.java){StudentImport.readTable(bytes.inputStream(),"csv")}
  }
 }
 @Test fun sniffingPreservesEveryByteAndLeadingZeroes(){
  val data=("\uFEFFname,university_id\nطالب,00007\n"+(1..150).joinToString("\n"){"طالب,${it.toString().padStart(5,'0')}"}).toByteArray(Charsets.UTF_8)
  assertTrue(data.size>1024)
  ImportSourceGuard.read(data.inputStream(),"roster.csv",null){stream,format->
   assertEquals("csv",format);assertArrayEquals(data,stream.readBytes())
  }
  val preview=ImportSourceGuard.read(csv.inputStream(),"roster.csv",null){stream,format->StudentImport.read(stream,format,emptySet())}
  assertEquals("00007",preview.rows.single().number)
 }
 @Test fun zeroProgressStreamIsRejected(){
  val stalled=object:InputStream(){override fun read()=0;override fun read(b:ByteArray,off:Int,len:Int)=0}
  assertThrows(IllegalArgumentException::class.java){StudentImport.bytes(stalled)}
 }
}
