package com.hader.attendance

import java.io.InputStream
import org.junit.Assert.*
import org.junit.Test

class OwnershipFinalizationFileTest{
 private val pair=OwnershipFreezeStore.Committed("signed-activation","signed-commit")

 @Test fun preservesExactBytesAcrossReadsAndRepeatedExport(){
  val file=OwnershipFinalizationFile.encode(pair)
  assertEquals(pair,OwnershipFinalizationFile.read(file.inputStream()))
  assertArrayEquals(file,OwnershipFinalizationFile.encode(OwnershipFinalizationFile.read(file.inputStream())))
  val maxPair=OwnershipFreezeStore.Committed("A".repeat(OwnershipActivation.MAX_WIRE),"C".repeat(OwnershipCommit.MAX_WIRE))
  assertEquals(maxPair,OwnershipFinalizationFile.read(OwnershipFinalizationFile.encode(maxPair).inputStream()))
 }

 @Test fun rejectsAlternateFramingNonAsciiAndOversize(){
  val valid=OwnershipFinalizationFile.encode(pair)
  for(bad in listOf(valid.copyOf(valid.size-1),valid+byteArrayOf(10),
   valid.copyOf().also{it[it.lastIndex-1]=0xff.toByte()},
   String(valid,Charsets.US_ASCII).replace("-v1","-v2").toByteArray(),
   ByteArray(4096){65})){
   assertThrows(IllegalArgumentException::class.java){OwnershipFinalizationFile.read(bad.inputStream())}
  }
  assertThrows(IllegalArgumentException::class.java){OwnershipFinalizationFile.encode(pair.copy(activationWire="two\nlines"))}
  val stalled=object:InputStream(){
   override fun read()=0
   override fun read(b:ByteArray,off:Int,len:Int)=0
  }
  assertThrows(IllegalArgumentException::class.java){OwnershipFinalizationFile.read(stalled)}
 }
}
