package com.hader.attendance

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Base64

/** Offline trust notice. Contains no roster, acceptance, receipt, or database content. */
internal object OwnershipPeerTrust {
 private const val TYPE="HADER-OWNERSHIP-PEER-TRUST-v1"
 private const val OFFER_LIMIT=1600
 private const val SIGNATURE_LIMIT=512
 private const val KEY_LIMIT=512
 private const val MAX_BYTES=TYPE.length+5+OFFER_LIMIT+OwnershipActivation.MAX_WIRE+
  OwnershipCommit.MAX_WIRE+SIGNATURE_LIMIT

 data class Notice(val offer:String,val activation:String,val commit:String,val successorSignature:String)
 data class Verified(val groupId:String,val previousOwnerId:String,val successorId:String,
  val transferId:String,val successorKey:String,val revision:Long,val committedAt:Long)

 /** Caller must first verify the local recipient activation is durably settled. */
 fun sign(offer:String,activation:String,commit:String,groupId:String,pinnedPreviousKey:String,
  localSuccessorKey:String,now:Long,signer:(String)->String):Notice{
  val context=authenticate(offer,activation,commit,groupId,pinnedPreviousKey,now)
  require(context.successorKey==localSuccessorKey)
  val proof=proof(offer,activation,commit)
  val signature=signer(proof)
  requireCanonicalBase64(signature,SIGNATURE_LIMIT)
  require(DeviceIdentity.verify(localSuccessorKey,proof,signature))
  return Notice(offer,activation,commit,signature)
 }

 /** Verification uses the locally pinned old owner key, never a caller-supplied replacement pin. */
 fun verify(notice:Notice,groupId:String,pinnedPreviousKey:String,now:Long):Verified{
  val context=authenticate(notice.offer,notice.activation,notice.commit,groupId,pinnedPreviousKey,now)
  requireCanonicalBase64(notice.successorSignature,SIGNATURE_LIMIT)
  require(DeviceIdentity.verify(context.successorKey,proof(notice.offer,notice.activation,notice.commit),
   notice.successorSignature)){"توقيع المندوب الجديد غير صالح"}
  return context
 }

 private fun authenticate(offer:String,activation:String,commit:String,groupId:String,
  pinnedPreviousKey:String,now:Long):Verified{
  checkLine(offer,OFFER_LIMIT)
  checkLine(activation,OwnershipActivation.MAX_WIRE)
  checkLine(commit,OwnershipCommit.MAX_WIRE)
  val oldKey=requireCanonicalBase64(pinnedPreviousKey,KEY_LIMIT)
  val verifyOld:(String,String)->Boolean={message,signature->DeviceIdentity.verify(pinnedPreviousKey,message,signature)}
  val claim=OwnershipActivation.parse(activation,verifyOld)
  require(claim.groupId==groupId)
  val committedAt=OwnershipCommit.verify(commit,activation,now,verifyOld)
  val fields=offer.split('|')
  require(fields.size==7)
  val successor=requireCanonicalBase64(fields[3],KEY_LIMIT)
  require(!oldKey.contentEquals(successor)&&OwnershipSnapshotReceipt.digest(successor)==claim.successorKeyDigest)
  require(OwnershipOffer.matches(fields,groupId,claim.successorId,fields[3],claim.transferId,committedAt))
  requireCanonicalBase64(fields[6],SIGNATURE_LIMIT)
  require(verifyOld(fields.take(6).joinToString("|"),fields[6]))
  return Verified(groupId,claim.ownerId,claim.successorId,claim.transferId,fields[3],claim.revision,committedAt)
 }

 fun encode(notice:Notice):ByteArray{
  checkLine(notice.offer,OFFER_LIMIT)
  checkLine(notice.activation,OwnershipActivation.MAX_WIRE)
  checkLine(notice.commit,OwnershipCommit.MAX_WIRE)
  requireCanonicalBase64(notice.successorSignature,SIGNATURE_LIMIT)
  return "$TYPE\n${notice.offer}\n${notice.activation}\n${notice.commit}\n${notice.successorSignature}\n"
   .toByteArray(Charsets.US_ASCII)
 }

 fun read(input:InputStream):Notice{
  val out=ByteArrayOutputStream(MAX_BYTES)
  val buffer=ByteArray(1024)
  while(true){
   val n=input.read(buffer)
   if(n<0)break
   require(n in 1..minOf(buffer.size,MAX_BYTES-out.size())){"ملف نقل الثقة كبير أو غير صالح"}
   out.write(buffer,0,n)
  }
  val lines=String(out.toByteArray(),Charsets.US_ASCII).split('\n')
  require(lines.size==6&&lines[0]==TYPE&&lines[5].isEmpty()){"ملف نقل الثقة غير صالح"}
  checkLine(lines[1],OFFER_LIMIT)
  checkLine(lines[2],OwnershipActivation.MAX_WIRE)
  checkLine(lines[3],OwnershipCommit.MAX_WIRE)
  requireCanonicalBase64(lines[4],SIGNATURE_LIMIT)
  return Notice(lines[1],lines[2],lines[3],lines[4])
 }

 private fun proof(vararg lines:String)=listOf(TYPE,*lines.map{
  OwnershipSnapshotReceipt.digest(it.toByteArray(Charsets.US_ASCII))
 }.toTypedArray()).joinToString("|")

 private fun checkLine(value:String,max:Int){
  require(value.length in 1..max&&value.all{it.code in 32..126}){"ملف نقل الثقة غير صالح"}
 }
 private fun requireCanonicalBase64(value:String,max:Int):ByteArray{
  checkLine(value,max)
  return Base64.getDecoder().decode(value).also{require(Base64.getEncoder().encodeToString(it)==value)}
 }
}
