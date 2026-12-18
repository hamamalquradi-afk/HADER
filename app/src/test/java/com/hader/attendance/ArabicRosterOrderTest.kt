package com.hader.attendance

import java.text.Collator
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

class ArabicRosterOrderTest {
 private data class Row(val name:String,val id:String,val sequence:Int)

 @Test fun mixedArabicRosterMatchesPreviousComparator(){
  val names=listOf("أحمد","احمد","آلاء","ٱحمد","إيمان","اِيمَان","يحيى","يحيي","هبة","هِبَة","هـبة","حاضر",
   "Élodie","Elodie"," A ","a","طالب 10","طالب 2","Arabic طالب","مُحَمَّد","محمد","😀","")
  val rows=List(500){Row(names[it%names.size],(it%123).toString().padStart(5,'0'),it)}.shuffled(kotlin.random.Random(61))
  val col=Collator.getInstance(Locale.forLanguageTag("ar")).apply{strength=Collator.PRIMARY}
  val expected=rows.sortedWith(Comparator{a,b->
   val compare=col.compare(Rules.normalized(a.name),Rules.normalized(b.name))
   if(compare!=0)compare else a.id.compareTo(b.id)
  })
  assertEquals(expected,Rules.sortedNames(rows,{it.name},{it.id}))
 }

 @Test fun equivalentNamesUseIdentifierAndPreserveStableTies(){
  val a=Row("أحمد","00300",0)
  val b=Row("احمد","00100",1)
  val c=Row("أحمد","00100",2)
  assertEquals(listOf(c,b,a),Rules.sortedNames(listOf(a,c,b),{it.name},{it.id}))
 }

 @Test fun sourceFieldsAreComputedOncePerRow(){
  val input=List(500){Row("طالب ${500-it}",it.toString(),it)}
  var names=0
  var ties=0
  assertEquals(500,Rules.sortedNames(input,{names++;it.name},{ties++;it.id}).size)
  assertEquals(500,names)
  assertEquals(500,ties)
 }

 @Test fun searchKeepsArabicNormalizationAndIdentifierBehavior(){
  assertTrue(Rules.matches("إيـمَان أحمد","00012","ايمان"))
  assertTrue(Rules.matches("طالب","AB001"," ab0 "))
  assertTrue(Rules.matches("طالب","00012"," ـ "))
  assertTrue(Rules.matches("طالب","00012"," "))
  assertFalse(Rules.matches("طالب","00012","00013"))
 }
}
