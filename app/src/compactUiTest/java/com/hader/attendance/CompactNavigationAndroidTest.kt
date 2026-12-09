package com.hader.attendance

import android.content.Intent
import android.app.UiAutomation
import android.content.res.Configuration
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CompactNavigationAndroidTest {
 private val inst get()=InstrumentationRegistry.getInstrumentation()
 private val automation get()=inst.uiAutomation
 private fun nodes(root:AccessibilityNodeInfo?):List<AccessibilityNodeInfo>{
  if(root==null)return emptyList()
  return listOf(root)+(0 until root.childCount).flatMap{nodes(root.getChild(it))}
 }
 private fun waitNode(predicate:(AccessibilityNodeInfo)->Boolean):AccessibilityNodeInfo {
  val end=android.os.SystemClock.elapsedRealtime()+15000
  while(android.os.SystemClock.elapsedRealtime()<end){
   nodes(automation.rootInActiveWindow).firstOrNull(predicate)?.let{return it}
   android.os.SystemClock.sleep(150)
  }
  throw AssertionError("Expected UI node not found")
 }
 private fun text(s:String)=waitNode{it.text?.toString()==s}
 private fun clickMatching(label:String,predicate:(AccessibilityNodeInfo)->Boolean){
  val end=android.os.SystemClock.elapsedRealtime()+15000
  var scrolls=0
  while(android.os.SystemClock.elapsedRealtime()<end){
   val all=nodes(automation.rootInActiveWindow)
   val node=all.firstOrNull{predicate(it)&&it.isVisibleToUser&&it.isEnabled}
   if(node!=null&&node.performAction(AccessibilityNodeInfo.ACTION_CLICK))return
   if(node==null&&scrolls<10){
    val scroll=all.firstOrNull{it.isVisibleToUser&&it.className=="android.widget.ScrollView"&&it.isScrollable}
    if(scroll!=null&&scroll.performAction(if(scrolls<5)AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD))scrolls++
   }
   android.os.SystemClock.sleep(200)
  }
  throw AssertionError("Unable to click visible enabled control: "+label)
 }
 private fun click(s:String)=clickMatching(s){it.text?.toString()==s}
 private fun enter(index:Int,value:String){
  val end=android.os.SystemClock.elapsedRealtime()+10000
  while(android.os.SystemClock.elapsedRealtime()<end){
   val edits=nodes(automation.rootInActiveWindow).filter{it.className=="android.widget.EditText"}
   if(edits.size>index){
    assertTrue(edits[index].performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,Bundle().apply{putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value)}));return
   }
   android.os.SystemClock.sleep(150)
  }
  throw AssertionError("EditText missing")
 }
 private fun recreate(old:MainActivity):MainActivity{
  inst.runOnMainSync{old.recreate()}
  val end=android.os.SystemClock.elapsedRealtime()+15000
  while(android.os.SystemClock.elapsedRealtime()<end){
   var resumed:MainActivity?=null
   inst.runOnMainSync{
    resumed=ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
     .filterIsInstance<MainActivity>().firstOrNull{it!==old}
   }
   resumed?.let{return it}
   android.os.SystemClock.sleep(150)
  }
  throw AssertionError("Activity recreation not observed")
 }

 private fun rotate(old:MainActivity, rotation:Int, expected:Int):MainActivity{
  assertTrue("Display rotation request rejected",automation.setRotation(rotation))
  val end=android.os.SystemClock.elapsedRealtime()+20000
  while(android.os.SystemClock.elapsedRealtime()<end){
   var resumed:MainActivity?=null
   inst.runOnMainSync{
    resumed=ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
     .filterIsInstance<MainActivity>()
     .firstOrNull{it!==old&&it.resources.configuration.orientation==expected}
   }
   resumed?.let{current->
    inst.runOnMainSync{
     val c=current.resources.configuration
     assertEquals(Configuration.UI_MODE_NIGHT_YES,c.uiMode and Configuration.UI_MODE_NIGHT_MASK)
     val compactEdge=if(expected==Configuration.ORIENTATION_LANDSCAPE)c.screenHeightDp else c.screenWidthDp
     assertTrue("Compact display edge outside expected bounds", compactEdge in 200..360)
     val content=current.findViewById<android.view.ViewGroup>(android.R.id.content)
     assertEquals(android.view.View.LAYOUT_DIRECTION_RTL,content.getChildAt(0).layoutDirection)
     android.util.Log.i("HADER-QA-COMPACT","rotated orientation="+expected+" edgeDp="+compactEdge)
    }
    return current
   }
   android.os.SystemClock.sleep(150)
  }
  throw AssertionError("No recreated Activity with orientation "+expected)
 }
 @Test fun compactRtlRosterSurvivesDisplayRotation()=verifyRoster(true)
 @Test fun compactRtlRosterSurvivesRecreation()=verifyRoster(false)

 private fun verifyRoster(rotateDisplay:Boolean){
  val c=inst.targetContext
  assertFalse(c.getDatabasePath("hader.db").exists())
  if(android.os.Build.VERSION.SDK_INT>=33){
   automation.executeShellCommand("pm grant "+c.packageName+" android.permission.POST_NOTIFICATIONS").close()
  }
  var activity=inst.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
  try{
   inst.runOnMainSync{
    val width=activity.resources.configuration.screenWidthDp
    assertTrue("Expected configured compact display, got "+width,width in 280..360)
    val content=activity.findViewById<android.view.ViewGroup>(android.R.id.content)
    assertEquals(android.view.View.LAYOUT_DIRECTION_RTL,content.getChildAt(0).layoutDirection)
    val night=activity.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
    assertEquals(android.content.res.Configuration.UI_MODE_NIGHT_YES,night)
    val background=android.util.TypedValue()
    assertTrue(activity.theme.resolveAttribute(android.R.attr.colorBackground,background,true))
    val color=if(background.resourceId!=0)activity.getColor(background.resourceId) else background.data
    val luminance=android.graphics.Color.luminance(color)
    assertTrue("Expected a dark window background",luminance<0.25f)
    android.util.Log.i("HADER-QA-COMPACT","widthDp="+width+" night="+night+" luminance="+luminance)
   }
   click("إنشاء مجموعة دراسية جديدة")
   enter(0,"QA Compact");enter(1,"QA Owner");click("حفظ")
   click("إدارة الطلاب");click("إضافة طالب");enter(0,"طالب اصطناعي");enter(1,"00007");click("حفظ")
   waitNode{it.text?.toString()?.contains("طالب اصطناعي • 00007")==true}
   click("بحث بالاسم أو الرقم");enter(0,"999999");click("حفظ");text("عدد النتائج: 0")
   activity=if(rotateDisplay)rotate(activity, UiAutomation.ROTATION_FREEZE_90,Configuration.ORIENTATION_LANDSCAPE) else recreate(activity)
   text("عدد النتائج: 0")
   if(rotateDisplay){
    activity=rotate(activity,UiAutomation.ROTATION_FREEZE_0,Configuration.ORIENTATION_PORTRAIT)
    text("عدد النتائج: 0")
   }
   automation.executeShellCommand("input keyevent 4").close()
   text("إدارة الجداول")
   click("إدارة الطلاب");text("عدد النتائج: 1")
   waitNode{it.text?.toString()?.contains("طالب اصطناعي • 00007")==true}
  }finally{
   inst.runOnMainSync{activity.finish()}
   if(rotateDisplay)automation.setRotation(UiAutomation.ROTATION_UNFREEZE)
  }
 }
}
