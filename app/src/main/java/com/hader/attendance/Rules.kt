package com.hader.attendance

import java.time.LocalDate
import java.time.DayOfWeek
import java.time.temporal.TemporalAdjusters
import java.util.Locale

object Rules {
 const val OWNER="OWNER"; const val DEPUTY="DEPUTY"; const val STUDENT="STUDENT"; const val TEACHER="TEACHER"
 val roles=listOf(OWNER,DEPUTY,STUDENT,TEACHER)
 val permissions=listOf("STUDENTS","TEACHERS","SUBJECTS","SCHEDULES")
 fun allowed(role:String, permission:String, grants:List<Pair<String,String?>>, subject:String?=null):Boolean =
  role==OWNER || (role==DEPUTY && permission in permissions && grants.any { it.first==permission && (it.second==null || it.second==subject) })
 fun week(date:LocalDate):LocalDate=date.with(TemporalAdjusters.previousOrSame(DayOfWeek.SATURDAY))
 fun nextWeek(date:LocalDate)=week(date).plusDays(7)
 fun validDay(week:LocalDate,date:LocalDate)=!date.isBefore(week)&&!date.isAfter(week.plusDays(5))
 fun minute(value:String):Int {
  val parts=value.trim().split(":"); require(parts.size==2){"الوقت بصيغة 09:30"}
  val h=parts[0].toInt(); val m=parts[1].toInt(); require(h in 0..23 && m in 0..59){"وقت غير صالح"}; return h*60+m
 }
 fun overlap(aStart:Int,aEnd:Int,bStart:Int,bEnd:Int)=aStart<bEnd&&bStart<aEnd
 fun name(value:String)=value.trim().also{require(it.isNotEmpty()&&it.length<=200){"الاسم مطلوب (200 حرف كحد أقصى)"}}
 fun universityId(value:String)=value.trim().also{require(it.isNotEmpty()&&it.length<=80&&it.none{c->c.isISOControl()}){"رقم جامعي غير صالح"}}
 fun matches(name:String,id:String,query:String)=name.lowercase(Locale.ROOT).contains(query.trim().lowercase(Locale.ROOT))||id.contains(query.trim(),true)
}
