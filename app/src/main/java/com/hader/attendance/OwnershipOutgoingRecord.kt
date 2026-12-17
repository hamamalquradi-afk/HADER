package com.hader.attendance

import java.nio.ByteBuffer
import java.util.Base64

/** Local-only authenticated metadata. The recipient receives the unchanged encrypted envelope. */
internal object OwnershipOutgoingRecord {
 private val magic="HADER-OWNERSHIP-LOCAL-RECORD-v1".toByteArray(Charsets.US_ASCII)
 private const val DIGEST_SIZE=64
 private const val MAX_SIGNATURE=512
 private val hexDigest=Regex("[0-9a-f]{64}")
 private val overhead=magic.size+DIGEST_SIZE+2
 val maxSize get()=OwnershipSnapshotWire.maxWireSize+overhead+MAX_SIGNATURE

 data class Prepared(val envelope:ByteArray,val envelopeDigest:String,val stateDigest:String)

 fun seal(envelope:ByteArray,stateDigest:String,acceptanceDigest:String,sign:(String)->String):ByteArray{
  require(envelope.size in 1..OwnershipSnapshotWire.maxWireSize)
  val message=message(stateDigest,acceptanceDigest,OwnershipSnapshotReceipt.digest(envelope))
  val signed=sign(message)
  require(validSignature(signed))
  val sig=signed.toByteArray(Charsets.US_ASCII)
  return ByteBuffer.allocate(overhead+sig.size+envelope.size).put(magic)
   .put(stateDigest.toByteArray(Charsets.US_ASCII)).putShort(sig.size.toShort()).put(sig).put(envelope).array()
 }

 fun open(record:ByteArray,acceptanceDigest:String,verify:(String,String)->Boolean):Prepared{
  require(record.size in (overhead+2)..maxSize&&record.copyOfRange(0,magic.size).contentEquals(magic)){
   "النسخة الصادرة لا تتضمن بصمة موثقة للمجموعة"
  }
  val state=String(record,magic.size,DIGEST_SIZE,Charsets.US_ASCII)
  val sigSize=ByteBuffer.wrap(record,overhead-2,2).short.toInt()
  val offset=overhead+sigSize
  require(sigSize in 1..MAX_SIGNATURE&&record.size-offset in 1..OwnershipSnapshotWire.maxWireSize)
  val sig=String(record,overhead,sigSize,Charsets.US_ASCII)
  require(validSignature(sig))
  val envelope=record.copyOfRange(offset,record.size)
  val digest=OwnershipSnapshotReceipt.digest(envelope)
  require(verify(message(state,acceptanceDigest,digest),sig)){"توقيع بصمة النسخة الصادرة غير صالح"}
  return Prepared(envelope,digest,state)
 }

 private fun message(state:String,acceptance:String,envelope:String):String{
  require(listOf(state,acceptance,envelope).all(hexDigest::matches))
  return "HADER-OWNERSHIP-LOCAL-STATE-SIGNED-v1|$acceptance|$envelope|$state"
 }

 private fun validSignature(value:String):Boolean{
  if(value.length !in 1..MAX_SIGNATURE)return false
  val decoded=try{Base64.getDecoder().decode(value)}catch(_:IllegalArgumentException){return false}
  return Base64.getEncoder().encodeToString(decoded)==value
 }
}
