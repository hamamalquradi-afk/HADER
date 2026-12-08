package com.hader.attendance

import android.content.Intent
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
class NativeUiAcceptanceTest {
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
 private fun readQaDownload(name:String):ByteArray {
  require(name in setOf("hader-qa-template-first.pdf","hader-qa-template-repeat.pdf","hader-qa-template-cancel.pdf"))
  return android.os.ParcelFileDescriptor.AutoCloseInputStream(
   automation.executeShellCommand("cat /sdcard/Download/"+name+" 2>/dev/null")
  ).use{it.readBytes()}
 }
 private fun openPdfPicker(name:String){
  click("حفظ قالب PDF للطلاب")
  waitNode{it.packageName?.toString()?.contains("documentsui",ignoreCase=true)==true}
  // Select the Downloads root explicitly. Both AOSP and Google DocumentsUI expose it.
  val current=nodes(automation.rootInActiveWindow)
  if(current.none{it.text?.toString()?.equals("Downloads",true)==true&&it.isVisibleToUser}){
   clickMatching("DocumentsUI roots"){n->
    val d=n.contentDescription?.toString().orEmpty()
    d.contains("Show roots",true)||d.contains("Open navigation drawer",true)||d.contains("Open drawer",true)
   }
  }
  val visible=nodes(automation.rootInActiveWindow)
  val root=visible.firstOrNull{it.text?.toString()?.equals("Downloads",true)==true&&it.isVisibleToUser}
  if(root!=null&&root.isClickable){assertTrue(root.performAction(AccessibilityNodeInfo.ACTION_CLICK))}
  else if(visible.any{it.viewIdResourceName?.endsWith(":id/roots_list")==true}){
   clickMatching("Downloads root"){it.text?.toString()?.equals("Downloads",true)==true}
  }
  enter(0,name)
 }
 private fun saveAndInspectPdf(name:String){
  assertTrue(readQaDownload(name).isEmpty())
  openPdfPicker(name)
  clickMatching("DocumentsUI Save"){it.text?.toString()?.equals("Save",true)==true||
   it.viewIdResourceName?.endsWith(":id/action_menu_select")==true}
  val deadline=android.os.SystemClock.elapsedRealtime()+90000
  var bytes=byteArrayOf()
  while(android.os.SystemClock.elapsedRealtime()<deadline){
   bytes=readQaDownload(name)
   if(bytes.size>1024&&bytes.takeLast(32).toByteArray().toString(Charsets.US_ASCII).contains("%%EOF"))break
   android.os.SystemClock.sleep(500)
  }
  assertTrue("Native PDF destination empty or incomplete: "+name,bytes.size>1024)
  val file=java.io.File(inst.targetContext.cacheDir,"hader-native-qa-"+name)
  try{
   file.writeBytes(bytes)
   val bitmap=renderStudentQaPdf(file)
   try{assertStudentQaPdfLayout(bitmap)}finally{bitmap.recycle()}
  }finally{file.delete()}
  text("إدارة الطلاب");text("عدد النتائج: 1")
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
 @Test fun firstLaunchCreateGroupAndStudent(){
  val c=inst.targetContext
  // Fresh emulator installation; only synthetic records, no clear-data on a user device.
  assertFalse(c.getDatabasePath("hader.db").exists())
  if(android.os.Build.VERSION.SDK_INT>=33){
   automation.executeShellCommand("pm grant "+c.packageName+" android.permission.POST_NOTIFICATIONS").close()
  }
  var activity=inst.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
  try{
   text("الانضمام إلى مجموعة موجودة")
   click("إنشاء مجموعة دراسية جديدة")
   enter(0,"QA Group");enter(1,"QA Owner");click("حفظ")
   click("إدارة الطلاب");click("إضافة طالب");enter(0,"طالب اصطناعي");enter(1,"00007");click("حفظ")
   waitNode{it.text?.toString()?.contains("طالب اصطناعي • 00007")==true}
   click("بحث بالاسم أو الرقم");enter(0,"00007");click("حفظ")
   waitNode{it.text?.toString()?.contains("طالب اصطناعي • 00007")==true}
   // System back (not a direct call to Activity) must leave the account and data intact.
   automation.executeShellCommand("input keyevent 4").close()
   text("إدارة الجداول")
   click("إدارة الطلاب");waitNode{it.text?.toString()?.contains("طالب اصطناعي • 00007")==true}
   click("رجوع");text("إدارة الجداول")
   automation.executeShellCommand("input keyevent 4").close()
   text("هل تريد الخروج من التطبيق؟");click("إلغاء");text("إدارة الجداول")
   click("إدارة الطلاب")
   click("بحث بالاسم أو الرقم");enter(0,"999999");click("حفظ");text("عدد النتائج: 0")
   activity=recreate(activity)
   text("عدد النتائج: 0")
   click("بحث بالاسم أو الرقم");enter(0,"00007");click("حفظ")
   waitNode{it.text?.toString()?.contains("طالب اصطناعي • 00007")==true}
   click("الرئيسية");text("إدارة الجداول")
   click("الفصول الدراسية");click("إنشاء فصل نشط");enter(0,"QA Term");click("حفظ")
   click("QA Term • ACTIVE");click("عرض الجداول")
   click("إنشاء جدول الأسبوع الحالي")
   val draft=waitNode{it.text?.toString()?.contains("• v1 • DRAFT")==true}
   assertTrue(draft.performAction(AccessibilityNodeInfo.ACTION_CLICK))
   text("مسودة غير معتمدة")
   activity=recreate(activity);text("مسودة غير معتمدة")
   click("رجوع");text("الجداول الأسبوعية");click("رجوع");text("الفصول الدراسية")
   click("رجوع");text("إدارة الجداول")
   // New cases: dirty form cancellation is reversible, discard writes nothing.
   click("إدارة الطلاب");click("إضافة طالب")
   enter(0,"مسودة اختبارية");enter(1,"00099");click("إلغاء")
   text("تجاهل التعديلات غير المحفوظة؟");click("متابعة التحرير")
   waitNode{it.className=="android.widget.EditText"&&it.text?.toString()=="مسودة اختبارية"}
   waitNode{it.className=="android.widget.EditText"&&it.text?.toString()=="00099"}
   click("إلغاء");text("تجاهل التعديلات غير المحفوظة؟");click("تجاهل")
   text("عدد النتائج: 1");waitNode{it.text?.toString()?.contains("طالب اصطناعي • 00007")==true}
   // First observed PDF picker save in this fresh app session, then cancel and warm repeat.
   // These are real DocumentsUI destinations, not injected callbacks or temporary mock streams.
   saveAndInspectPdf("hader-qa-template-first.pdf")
   assertTrue(readQaDownload("hader-qa-template-cancel.pdf").isEmpty())
   openPdfPicker("hader-qa-template-cancel.pdf")
   automation.executeShellCommand("input keyevent 4").close()
   // If the keyboard consumed back, dismiss the picker with a second back.
   if(nodes(automation.rootInActiveWindow).any{it.packageName?.toString()?.contains("documentsui",true)==true}){
    automation.executeShellCommand("input keyevent 4").close()
   }
   text("إدارة الطلاب");text("عدد النتائج: 1")
   assertTrue(readQaDownload("hader-qa-template-cancel.pdf").isEmpty())
   saveAndInspectPdf("hader-qa-template-repeat.pdf")
   // SAF cancellation: no file selected, no import preview or DB write.
   click("استيراد CSV / XLSX")
   waitNode{it.packageName?.toString()?.contains("documentsui",ignoreCase=true)==true}
   automation.executeShellCommand("input keyevent 4").close()
   text("إدارة الطلاب");text("عدد النتائج: 1")
   // Finish and launch a new Activity (not a full process-death claim).
   inst.runOnMainSync{activity.finish()};inst.waitForIdleSync()
   activity=inst.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
   text("إدارة الجداول");click("إدارة الطلاب")
   text("عدد النتائج: 1");waitNode{it.text?.toString()?.contains("طالب اصطناعي • 00007")==true}
   // Editable review: missing name, explicit edit and selection, cancel final confirm.
   click("لصق كشف CSV");enter(0,"name,university_id,grade\n,00008,98\nطالب آخر,00009,90");click("حفظ")
   text("معاينة الاستيراد")
   clickMatching("صف 2"){it.text?.toString()?.contains("صف 2")==true}
   click("تعديل الصف");enter(0,"طالب معدل");click("حفظ")
   click("تحديد الصفوف الصالحة")
   click("تأكيد الاستيراد النهائي");click("إلغاء")
   click("تأكيد الاستيراد النهائي");click("تأكيد")
   text("عدد النتائج: 3")
   waitNode{it.text?.toString()?.contains("طالب معدل • 00008")==true}
   click("الرئيسية");text("إدارة الجداول")
   click("إدارة الدكاترة");click("استيراد الدكاترة");click("لصق CSV")
   enter(0,"teacher\nدكتور اصطناعي");click("حفظ")
   text("معاينة الاستيراد");click("تحديد الصفوف الصالحة");click("تأكيد الاستيراد النهائي");click("تأكيد")
   text("الدكاترة");text("دكتور اصطناعي");click("الرئيسية");text("إدارة الجداول")
   click("إدارة المواد");click("استيراد المواد");click("لصق CSV")
   enter(0,"subject,teacher\nمادة اصطناعية,دكتور اصطناعي");click("حفظ")
   text("معاينة الاستيراد");click("تحديد الصفوف الصالحة");click("تأكيد الاستيراد النهائي");click("تأكيد")
   text("مادة اصطناعية");click("الرئيسية");text("إدارة الجداول")
   inst.runOnMainSync{assertEquals(android.view.View.LAYOUT_DIRECTION_RTL,activity.findViewById<android.view.View>(android.R.id.content).let{(it as android.view.ViewGroup).getChildAt(0).layoutDirection})}
  }finally{inst.runOnMainSync{activity.finish()};inst.waitForIdleSync()}
 }
}
