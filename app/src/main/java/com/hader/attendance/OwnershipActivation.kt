package com.hader.attendance

import java.util.Base64

/** Outgoing handover authorization. Signing or staging it alone does not release authority. */
internal object OwnershipActivation {
 private const val TYPE="HADER-OWNERSHIP-ACTIVATE-v1"
 private val id=Regex("[A-Za-z0-9_-]{1,128}")
 private val hash=Regex("[0-9a-f]{64}")
 const val MAX_WIRE=2048

 data class Claim(val groupId:String,val ownerId:String,val successorId:String,val transferId:String,
  val revision:Long,val acceptanceDigest:String,val envelopeDigest:String,val stateDigest:String,
  val receiptDigest:String,val successorKeyDigest:String){
  fun canonical():String{
   require(listOf(groupId,ownerId,successorId,transferId).all(id::matches)&&ownerId!=successorId&&revision>0)
   require(listOf(acceptanceDigest,envelopeDigest,stateDigest,receiptDigest,successorKeyDigest).all(hash::matches))
   return listOf(TYPE,groupId,ownerId,successorId,transferId,revision.toString(),
    acceptanceDigest,envelopeDigest,stateDigest,receiptDigest,successorKeyDigest).joinToString("|")
  }
 }

 fun parse(wire:String,verify:(String,String)->Boolean):Claim{
  require(wire.length in 1..MAX_WIRE)
  val f=wire.split('|')
  require(f.size==12&&f[0]==TYPE)
  val claim=Claim(f[1],f[2],f[3],f[4],requireNotNull(f[5].toLongOrNull()),f[6],f[7],f[8],f[9],f[10])
  val message=claim.canonical()
  require(wire.startsWith("$message|")&&validSignature(f[11])&&verify(message,f[11]))
  return claim
 }

 fun sign(claim:Claim,signer:(String)->String):String{
  val message=claim.canonical()
  val signature=signer(message)
  require(validSignature(signature))
  return "$message|$signature"
 }

 fun freezeScope(claim:Claim,wire:String):OwnershipFreezeStore.Scope=OwnershipFreezeStore.Scope(
  claim.groupId,claim.ownerId,claim.transferId,claim.revision,claim.acceptanceDigest,claim.envelopeDigest,
  claim.stateDigest,OwnershipSnapshotReceipt.digest(wire.toByteArray(Charsets.US_ASCII)))

 private fun validSignature(value:String):Boolean{
  if(value.length !in 1..512)return false
  val decoded=try{Base64.getDecoder().decode(value)}catch(_:IllegalArgumentException){return false}
  return Base64.getEncoder().encodeToString(decoded)==value
 }
}
