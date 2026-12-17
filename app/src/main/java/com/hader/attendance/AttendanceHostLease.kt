package com.hader.attendance

/** One radio session must never follow a replacement database service, even for the same actor. */
internal class AttendanceHostLease<T:Any>(
 private val origin:T,private val actorId:String,private val current:()->T,private val authorizedActor:(T)->String?
){
 fun requireCurrent(){
  require(current()===origin&&authorizedActor(origin)==actorId){"تغيّر حساب أو قاعدة بيانات مضيف الحضور"}
 }
}
