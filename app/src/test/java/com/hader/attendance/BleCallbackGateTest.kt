package com.hader.attendance

import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import org.junit.Assert.*
import org.junit.Test

class BleCallbackGateTest {
 @Test fun staleCallbackDoesNotEnqueueOrRequest(){
  BleCallbackGate.enqueue(Executor{fail("queued stale work")},{false}){fail("ran stale work")}
  BleCallbackGate.request({false},{fail("issued stale request");true}){fail("reported stale failure")}
 }
 @Test fun queuedCallbackChecksSessionAgain(){
  var current=true
  var queued:Runnable?=null
  BleCallbackGate.enqueue(Executor{queued=it},{current}){fail("ran callback after close")}
  current=false
  requireNotNull(queued).run()
 }
 @Test fun dropsOnlyRejectionRacingWithClose(){
  var current=true
  BleCallbackGate.enqueue(Executor{current=false;throw RejectedExecutionException()},{current}){fail()}
  assertThrows(RejectedExecutionException::class.java){
   BleCallbackGate.enqueue(Executor{throw RejectedExecutionException()},{true}){fail()}
  }
 }
 @Test fun rejectedAndUnavailableGattRequestsFailOnce(){
  var failures=0
  val fail={failures++;Unit}
  BleCallbackGate.request({true},{true},fail)
  BleCallbackGate.request({true},{false},fail)
  BleCallbackGate.request({true},{throw SecurityException()},fail)
  BleCallbackGate.request({true},{throw IllegalStateException()},fail)
  assertEquals(3,failures)
  assertThrows(UnsupportedOperationException::class.java){
   BleCallbackGate.request({true},{throw UnsupportedOperationException()},fail)
  }
 }
 @Test fun failureFromClosedSessionDoesNotReport(){
  var current=true
  BleCallbackGate.request({current},{current=false;false}){fail("reported failure from closed session")}
 }
}
