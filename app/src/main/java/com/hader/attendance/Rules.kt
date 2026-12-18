package com.hader.attendance

import java.time.LocalDate
import java.time.DayOfWeek
import java.time.temporal.TemporalAdjusters
import java.util.Locale

object Rules {
 const val OWNER="OWNER"; const val DEPUTY="DEPUTY"; const val STUDENT="STUDENT"; const val TEACHER="TEACHER"
 val roles=listOf(OWNER,DEPUTY,STUDENT,TEACHER)
 const val ATTENDANCE="ATTENDANCE"
 val permissions=listOf("STUDENTS","TEACHERS","SUBJECTS","SCHEDULES",ATTENDANCE)
 val subjectPermissions=setOf("SUBJECTS","SCHEDULES",ATTENDANCE)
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
 private val nameMarks=Regex("\\p{M}+")
 fun normalized(value:String):String=java.text.Normalizer.normalize(value,java.text.Normalizer.Form.NFD).replace(nameMarks,"").replace('ٱ','ا').replace("ـ","").lowercase(Locale.ROOT).trim()
 fun matches(name:String,id:String,query:String):Boolean{
  val trimmed=query.trim()
  if(trimmed.isEmpty()||id.contains(trimmed,true))return true
  val search=normalized(trimmed)
  return search.isEmpty()||normalized(name).contains(search)
 }
 fun <T> sortedNames(items:List<T>,name:(T)->String,tie:(T)->String):List<T>{
  val collator=java.text.Collator.getInstance(Locale.forLanguageTag("ar")).apply{strength=java.text.Collator.PRIMARY}
  // Derive each Arabic collation key once rather than normalizing and collating on every comparison.
  return items.map{item->NameOrder(item,collator.getCollationKey(normalized(name(item))),tie(item))}
   .sortedWith(compareBy<NameOrder<T>>{it.key}.thenBy{it.tie})
   .map{it.item}
 }
 private data class NameOrder<T>(val item:T,val key:java.text.CollationKey,val tie:String)
 fun nextFriday(now:java.time.ZonedDateTime):java.time.ZonedDateTime{
  val day=now.toLocalDate().with(TemporalAdjusters.nextOrSame(DayOfWeek.FRIDAY));val at=day.atTime(9,0).atZone(now.zone)
  return if(at.isAfter(now))at else day.plusWeeks(1).atTime(9,0).atZone(now.zone)
 }
}
