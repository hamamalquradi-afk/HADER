package com.hader.attendance

import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import javax.crypto.BadPaddingException
import org.junit.Assert.*
import org.junit.Test

class OwnershipSnapshotWireTest{
 private val recipient=KeyPairGenerator.getInstance("RSA").apply{initialize(2048)}.generateKeyPair()
 private val owner=KeyPairGenerator.getInstance("EC").apply{initialize(256)}.generateKeyPair()
 private val receipt=OwnershipAcceptance.message("transfer","ab".repeat(32),2,b64(recipient.public.encoded))+"|signature"
 private val data=ByteArray(4096){(it and 255).toByte()}

 @Test fun selectedFileReaderRejectsEmptyAndNonProgressingProviders(){
  val wire=byteArrayOf(4,5,6)
  org.junit.Assert.assertArrayEquals(wire,OwnershipSnapshotWire.read(wire.inputStream()))
  org.junit.Assert.assertThrows(IllegalArgumentException::class.java){
   OwnershipSnapshotWire.read(byteArrayOf().inputStream())
  }
  val stalled=object:java.io.InputStream(){
   override fun read()=0
   override fun read(b:ByteArray,off:Int,len:Int)=0
  }
  org.junit.Assert.assertThrows(IllegalArgumentException::class.java){OwnershipSnapshotWire.read(stalled)}
 }

 @Test fun selectedFileReaderCapsAnUnboundedProvider(){
  var bytesRemaining=OwnershipSnapshotWire.maxWireSize+1
  val oversized=object:java.io.InputStream(){
   override fun read()=if(bytesRemaining-- >0)0 else -1
   override fun read(b:ByteArray,off:Int,len:Int):Int{
    if(bytesRemaining<=0)return -1
    val count=minOf(len,bytesRemaining)
    b.fill(0,off,off+count);bytesRemaining-=count
    return count
   }
  }
  org.junit.Assert.assertThrows(IllegalArgumentException::class.java){OwnershipSnapshotWire.read(oversized)}
  org.junit.Assert.assertEquals(0,bytesRemaining)
 }

 @Test fun usesRecipientKeyAndRoundTripsBinaryData(){
  val wire=seal()
  assertArrayEquals(data,OwnershipSnapshotWire.open(wire,receipt,recipient.private,::verify))
  val wrong=KeyPairGenerator.getInstance("RSA").apply{initialize(2048)}.generateKeyPair()
  assertThrows(BadPaddingException::class.java){OwnershipSnapshotWire.open(wire,receipt,wrong.private,::verify)}
  assertFalse(wire.contentEquals(seal()))
 }

 @Test fun rejectsTamperingWrongOwnerAndAnotherReceipt(){
  val wire=seal()
  val truncated=wire.copyOf(wire.size-1)
  val altered=wire.copyOf().apply{this[lastIndex]=(last().toInt() xor 1).toByte()}
  listOf(truncated,altered).forEach{
   assertThrows(IllegalArgumentException::class.java){OwnershipSnapshotWire.open(it,receipt,recipient.private,::verify)}
  }
  assertThrows(IllegalArgumentException::class.java){OwnershipSnapshotWire.open(wire,receipt,recipient.private){_,_->false}}
  val different=receipt.replace("|transfer|","|other|")
  assertThrows(IllegalArgumentException::class.java){OwnershipSnapshotWire.open(wire,different,recipient.private,::verify)}
 }

 @Test fun refusesLegacyAndOversizedSnapshots(){
  val legacy="HADER-TRANSFER-ACCEPT-v1|transfer|"+"ab".repeat(32)+"|sig"
  assertThrows(IllegalArgumentException::class.java){OwnershipSnapshotWire.seal(data,legacy,::sign)}
  assertThrows(IllegalArgumentException::class.java){
   OwnershipSnapshotWire.seal(ByteArray(OwnershipSnapshotWire.MAX_SNAPSHOT+1),receipt,::sign)
  }
 }

 private fun seal()=OwnershipSnapshotWire.seal(data,receipt,::sign)
 private fun b64(bytes:ByteArray)=Base64.getEncoder().encodeToString(bytes)
 private fun sign(value:String)=b64(Signature.getInstance("SHA256withECDSA").run{
  initSign(owner.private);update(value.toByteArray(Charsets.UTF_8));sign()
 })
 private fun verify(value:String,sig:String)=Signature.getInstance("SHA256withECDSA").run{
  initVerify(owner.public);update(value.toByteArray(Charsets.UTF_8));verify(Base64.getDecoder().decode(sig))
 }
}
