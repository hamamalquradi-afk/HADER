package com.hader.attendance

import java.util.Base64

/** Finalization attestation, deliberately separate from the prepared activation. */
internal object OwnershipCommit {
 private const val TYPE="HADER-OWNERSHIP-COMMITTED-v1"
 internal const val MAX_WIRE=768
 private const val SIGNATURE_LIMIT=512

 /** Caller must only release the resulting attestation after the matching sender freeze is durable. */
 fun sign(activationWire:String,committedAt:Long,signer:(String)->String):String{
  val message=message(activationWire,committedAt)
  val signature=signer(message)
  require(canonicalSignature(signature))
  return "$message|$signature"
 }

 /** The caller still verifies the original signed offer at this time and verifies local scope. */
 fun verify(wire:String,activationWire:String,now:Long,verifier:(String,String)->Boolean):Long{
  require(wire.length in 1..MAX_WIRE)
  val fields=wire.split('|')
  require(fields.size==4&&fields[0]==TYPE)
  val committedAt=requireNotNull(fields[2].toLongOrNull())
  val message=message(activationWire,committedAt)
  require(committedAt<=now&&fields.take(3).joinToString("|")==message&&canonicalSignature(fields[3])&&
   verifier(message,fields[3])){"إثبات إتمام النقل غير صالح"}
  return committedAt
 }

 private fun message(activationWire:String,time:Long):String{
  require(time>0&&activationWire.length in 1..OwnershipActivation.MAX_WIRE&&activationWire.all{it.code in 32..126})
  return "$TYPE|${OwnershipSnapshotReceipt.digest(activationWire.toByteArray(Charsets.US_ASCII))}|$time"
 }

 private fun canonicalSignature(value:String):Boolean{
  if(value.length !in 1..SIGNATURE_LIMIT)return false
  val bytes=try{Base64.getDecoder().decode(value)}catch(_:IllegalArgumentException){return false}
  return Base64.getEncoder().encodeToString(bytes)==value
 }
}
