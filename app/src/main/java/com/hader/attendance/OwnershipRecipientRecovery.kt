package com.hader.attendance

import java.io.File

/** Pinned, read-only recovery preflight. Never trust keys or DB digests supplied by a file picker. */
internal object OwnershipRecipientRecovery {
 data class Verified(val pending:OwnershipRecipientJournal.Pending,val committedAt:Long)

 /**
  * Verification callbacks must use pinned keys: the installation's current recipient key, and
  * the previous owner's trusted key from validated prior lineage, not from the pending record.
  * A production caller still verifies the original offer, current selector, and DB scopes.
  */
 fun verify(root:File,activation:String,commit:String,recipientKeyDigest:String,now:Long,
  verifyRecipient:(String,String)->Boolean,verifyPriorOwner:(String,String)->Boolean,
  syncDirectory:(File)->Unit,candidateState:(ByteArray,OwnershipRecipientJournal.Pending)->String):Verified{
  // Keep the signed journal and private candidate read under the caller's DB transition boundary.
  val pending=OwnershipRecipientJournal.read(root,verifyRecipient,syncDirectory)
  val claim=OwnershipActivation.parse(activation,verifyPriorOwner)
  val committedAt=OwnershipCommit.verify(commit,activation,now,verifyPriorOwner)
  require(pending.groupId==claim.groupId&&pending.previousOwnerId==claim.ownerId&&pending.recipientId==claim.successorId&&
   pending.transferId==claim.transferId&&pending.recipientKeyDigest==recipientKeyDigest&&
   claim.successorKeyDigest==recipientKeyDigest&&pending.activationDigest==digest(activation)&&pending.commitDigest==digest(commit)){
   "لا يطابق سجل الاستئناف إثبات نقل الملكية الحالي"
  }
  OwnershipRecipientCandidateStore.read(root,syncDirectory){bytes->
   require(candidateState(bytes,pending)==pending.candidateState){"تغيّرت بيانات نسخة النقل المحفوظة"}
  }
  return Verified(pending,committedAt)
 }

 private fun digest(wire:String)=OwnershipSnapshotReceipt.digest(wire.toByteArray(Charsets.US_ASCII))
}
