package com.hader.attendance

/** Durable binding for the specific local database and receipt; no wall-clock expiry. */
internal data class OwnershipRecipientHold(val groupId:String,val deputyId:String,val transferId:String,
 val revision:Long,val databaseName:String,val stateDigest:String,val ownerKeyDigest:String,
 val deputyKeyDigest:String,val offerDigest:String,val acceptanceDigest:String,val receiptDigest:String){
 fun canonical():String{
  require(listOf(groupId,deputyId,transferId).all(id::matches)&&revision>0&&database.matches(databaseName))
  require(listOf(stateDigest,ownerKeyDigest,deputyKeyDigest,offerDigest,acceptanceDigest,receiptDigest).all(hash::matches))
  return listOf(TYPE,groupId,deputyId,transferId,revision.toString(),databaseName,stateDigest,ownerKeyDigest,
   deputyKeyDigest,offerDigest,acceptanceDigest,receiptDigest).joinToString("|")
 }

 /** Identity comparison only; the notice still needs verification against the pinned owner key. */
 fun matchesCancellation(claim:OwnershipCancellation.Claim):Boolean=
  groupId==claim.groupId&&deputyId==claim.successorId&&transferId==claim.transferId&&revision==claim.revision&&
   deputyKeyDigest==claim.successorKeyDigest&&offerDigest==claim.offerDigest&&acceptanceDigest==claim.acceptanceDigest&&
   receiptDigest==claim.receiptDigest

 fun matchesActivation(pending:OwnershipRecipientJournal.Pending,claim:OwnershipActivation.Claim,
  pinnedOwnerDigest:String,signedOfferDigest:String):Boolean=
  groupId==pending.groupId&&groupId==claim.groupId&&deputyId==pending.recipientId&&deputyId==claim.successorId&&
   transferId==pending.transferId&&transferId==claim.transferId&&revision==claim.revision&&
   databaseName==pending.priorName&&stateDigest==pending.priorState&&ownerKeyDigest==pinnedOwnerDigest&&
   deputyKeyDigest==pending.recipientKeyDigest&&deputyKeyDigest==claim.successorKeyDigest&&
   offerDigest==signedOfferDigest&&acceptanceDigest==claim.acceptanceDigest&&receiptDigest==claim.receiptDigest

 companion object{
  private const val TYPE="HADER-OWNERSHIP-RECIPIENT-HOLD-v1"
  private val id=Regex("[A-Za-z0-9_-]{1,128}")
  private val hash=Regex("[0-9a-f]{64}")
  private val database=Regex("(?:hader|hader-restored-[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})\\.db")

  fun parse(message:String):OwnershipRecipientHold{
   require(message.length in 1..1024)
   val fields=message.split('|')
   require(fields.size==12&&fields[0]==TYPE)
   val parsed=OwnershipRecipientHold(fields[1],fields[2],fields[3],requireNotNull(fields[4].toLongOrNull()),fields[5],
    fields[6],fields[7],fields[8],fields[9],fields[10],fields[11])
   require(parsed.canonical()==message)
   return parsed
  }
 }
}
