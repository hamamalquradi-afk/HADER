package com.hader.attendance

import org.junit.Assert.*
import org.junit.Test

class AttendanceHostLeaseTest {
 @Test fun doesNotFollowSameOwnerToAnotherDatabase(){
  val origin=Any()
  var selected=origin
  var calls=0
  val lease=AttendanceHostLease(origin,"owner",{selected},{calls++;"owner"})
  lease.requireCurrent()
  selected=Any()
  assertThrows(IllegalArgumentException::class.java){lease.requireCurrent()}
  assertEquals(1,calls)
 }

 @Test fun revalidatesEveryAuthorizationAndRejectsFrozenOwner(){
  val origin=Any()
  var actor:String?="owner"
  var frozen=false
  val lease=AttendanceHostLease(origin,"owner",{origin},{
   check(!frozen)
   actor
  })
  lease.requireCurrent()
  actor="different"
  assertThrows(IllegalArgumentException::class.java){lease.requireCurrent()}
  actor="owner"
  frozen=true
  assertThrows(IllegalStateException::class.java){lease.requireCurrent()}
 }
}
