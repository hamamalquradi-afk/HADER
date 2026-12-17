package com.hader.attendance

import java.util.Base64

/** Terminal for one prepared transfer, never an authorization for another transfer. */
internal object OwnershipCancellation {
 const val MAX_WIRE=1536
 private const val TYPE="HADER-OWNERSHIP-CANCELLED-v1"
 private val id=Regex("[A-Za-z0-9_-]{1,128}")
 private val hash=Regex("[0-9a-f]{64}")

 data class Claim(val groupId:String,val ownerId:String,val successorId:String,val transferId:String,
  val revision:Long,val offerDigest:String,val acceptanceDigest:String,val receiptDigest:String,
  val successorKeyDigest:String){
  fun canonical():String{
   require(listOf(groupId,ownerId,successorId,transferId).all(id::matches)&&ownerId!=successorId&&revision>0)
   require(listOf(offerDigest,acceptanceDigest,receiptDigest,successorKeyDigest).all(hash::matches))
   return listOf(TYPE,groupId,ownerId,successorId,transferId,revision.toString(),offerDigest,
    acceptanceDigest,receiptDigest,successorKeyDigest).joinToString("|")
  }
 }

 fun parse(wire:String,verify:(String,String)->Boolean):Claim{
  require(wire.length in 1..MAX_WIRE)
  val fields=wire.split('|')
  require(fields.size==11&&fields[0]==TYPE)
  val claim=Claim(fields[1],fields[2],fields[3],fields[4],requireNotNull(fields[5].toLongOrNull()),
   fields[6],fields[7],fields[8],fields[9])
  val message=claim.canonical()
  val signature=fields[10]
  require(signature.length in 1..512&&Base64.getEncoder().encodeToString(Base64.getDecoder().decode(signature))==signature)
  require(wire.startsWith("$message|")&&verify(message,signature)){"إثبات إلغاء النقل غير موثوق"}
  return claim
 }
}
