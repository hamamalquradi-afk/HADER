package com.hader.attendance

import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ScheduleTimeOnlyWarningAndroidTest {
 private val inst get()=InstrumentationRegistry.getInstrumentation()

 private fun nodes(root:AccessibilityNodeInfo?):List<AccessibilityNodeInfo>{
  if(root==null)return emptyList()
  return listOf(root)+(0 until root.childCount).flatMap{nodes(root.getChild(it))}
 }
 private fun waitNode(label:String, predicate:(AccessibilityNodeInfo)->Boolean):AccessibilityNodeInfo {
  val deadline=SystemClock.uptimeMillis()+12_000
  while(SystemClock.uptimeMillis()<deadline){
   nodes(inst.uiAutomation.rootInActiveWindow).firstOrNull(predicate)?.let{return it}
   SystemClock.sleep(100)
  }
  error("Missing visible node: "+label)
 }
 private fun row(id:String,group:String,teacher:String,room:String,start:Int,end:Int)=ScheduleRevisionDiff.Row(
  Lecture(id,"draft","subject-$id",teacher,"2026-12-05",start,end,"","SCHEDULED",subjectLabelSnapshot="مقرر تجريبي "+id),
  listOf(LectureAssignment(id,id,teacher,room,group,null,null,null))
 )
 @Test fun timeOnlyOverlapShowsArabicWarningAndDialogCanCloseWithoutApproval(){
  val context=inst.targetContext
  val activity=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
  val left=row("a","s1","t1","r1",540,600)
  fun renderAndCheck(second:ScheduleRevisionDiff.Row, expectedWarning:Boolean){
   val preview=ScheduleRevisionDiff.compare("base","draft",emptyList(),listOf(left,second))
   assertEquals(0L,preview.conflicts.total)
   assertEquals(if(expectedWarning)1L else 0L,preview.conflicts.timeOnlyCount)
   inst.runOnMainSync{ScheduleRevisionPreviewDialog.show(activity,preview)}
   val body=waitNode("read-only dialog body"){it.viewIdResourceName=="android:id/message"&&
       it.text?.toString()?.contains(context.getString(R.string.schedule_diff_read_only))==true}.text.toString()
   assertEquals(expectedWarning,body.contains(context.getString(R.string.schedule_diff_time_only,1L)))
   assertFalse(body.contains(context.getString(R.string.schedule_diff_conflicts,1L)))
   val close=waitNode("close without approving"){it.text?.toString()==context.getString(R.string.schedule_diff_close)&&it.isClickable}
   assertTrue(close.performAction(AccessibilityNodeInfo.ACTION_CLICK))
   val deadline=SystemClock.uptimeMillis()+5_000
   while(SystemClock.uptimeMillis()<deadline&&nodes(inst.uiAutomation.rootInActiveWindow).any{it.viewIdResourceName=="android:id/message"&&
      it.text?.toString()?.contains(context.getString(R.string.schedule_diff_read_only))==true})SystemClock.sleep(100)
   assertFalse(nodes(inst.uiAutomation.rootInActiveWindow).any{it.viewIdResourceName=="android:id/message"&&
      it.text?.toString()?.contains(context.getString(R.string.schedule_diff_read_only))==true})
  }
  try{
   renderAndCheck(row("b","s2","t2","r2",550,620),true)
   renderAndCheck(row("c","s3","t3","r3",600,650),false)
  }finally{inst.runOnMainSync{activity.finish()}}
 }
}
