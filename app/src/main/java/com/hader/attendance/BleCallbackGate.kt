package com.hader.attendance

import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException

/** Android may deliver queued GATT callbacks after the activity closes or permission changes. */
internal object BleCallbackGate {
 fun enqueue(worker:Executor,isCurrent:()->Boolean,action:()->Unit){
  if(!isCurrent())return
  try{worker.execute{if(isCurrent())action()}}
  catch(e:RejectedExecutionException){if(isCurrent())throw e}
 }

 fun request(isCurrent:()->Boolean,action:()->Boolean,failed:()->Unit){
  if(!isCurrent())return
  val accepted=try{action()}catch(_:SecurityException){false}catch(_:IllegalStateException){false}
  if(!accepted&&isCurrent())failed()
 }
}
