package com.hader.attendance

/** The signed offer must still name the exact active deputy and device. */
internal object OwnershipOffer {
 fun matches(fields:List<String>,groupId:String,candidateId:String,deviceKey:String,transferId:String,now:Long):Boolean {
  if(fields.size!=7||fields[0]!="HADER-TRANSFER-v1"||fields[1]!=groupId||
   fields[2]!=candidateId||fields[3]!=deviceKey||fields[4]!=transferId)return false
  val issued=fields[5].toLongOrNull()?:return false
  return issued>0L&&issued<=now&&now-issued<=86_400_000L&&fields[6].isNotBlank()
 }
}
