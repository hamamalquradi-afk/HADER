package com.hader.attendance

/** Exact two-phase selection orchestration. All callbacks execute under the DB transition gate. */
internal object OwnershipRecipientSelection {
 fun complete(pending:OwnershipRecipientJournal.Pending,alreadySettled:()->Boolean,
  inspect:()->OwnershipRecipientJournal.SelectorState,materialize:()->String,select:(String)->Unit,
  settle:()->Unit):String=DatabaseTransition.exclusive{
  pending.message()
  if(!alreadySettled()){
   if(inspect()==OwnershipRecipientJournal.SelectorState.STILL_PRIOR){
    require(materialize()==pending.candidateName)
    check(inspect()==OwnershipRecipientJournal.SelectorState.STILL_PRIOR)
    select(pending.candidateName)
   }
   check(inspect()==OwnershipRecipientJournal.SelectorState.ALREADY_CANDIDATE)
   settle()
   check(alreadySettled())
  }
  pending.candidateName
 }
}
