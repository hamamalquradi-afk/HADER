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
 private fun screenView(activity:MainActivity):android.view.View{
  var root:android.view.View?=null
  inst.runOnMainSync{root=activity.findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0)}
  return requireNotNull(root)
 }
 private fun waitForScreenReplacement(activity:MainActivity,previous:android.view.View){
  val end=android.os.SystemClock.elapsedRealtime()+25000
  while(android.os.SystemClock.elapsedRealtime()<end){
   if(screenView(activity)!==previous)return
   android.os.SystemClock.sleep(150)
  }
  throw AssertionError("Subject member screen was not redrawn after saving")
 }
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
  require(name in setOf("hader-qa-template-first.pdf","hader-qa-template-repeat.pdf","hader-qa-template-cancel.pdf",
   "hader-qa-errors-first.csv","hader-qa-errors-repeat.csv","hader-qa-errors-cancel.csv","hader-qa-commit.hader"))
  return android.os.ParcelFileDescriptor.AutoCloseInputStream(
   automation.executeShellCommand("/system/bin/cat /sdcard/Download/"+name)
  ).use{it.readBytes()}
 }
 private fun openPdfPicker(name:String,action:String?="حفظ قالب PDF للطلاب"){
  if(action!=null)click(action)
  waitNode{it.packageName?.toString()?.contains("documentsui",ignoreCase=true)==true}
  // Wait for the actual CREATE_DOCUMENT form, not an early window event.
  // Do not reopen the Downloads root if it is already selected (all API levels).
  waitNode{n->n.className=="android.widget.EditText"&&n.isVisibleToUser&&n.isEnabled&&
   n.packageName?.toString()?.contains("documentsui",true)==true}
  val alreadyAtDownloads=nodes(automation.rootInActiveWindow).any{n->
   n.isVisibleToUser&&n.text?.toString()?.equals("Downloads",true)==true&&
    generateSequence(n){it.parent}.take(7).any{it.className=="android.widget.Toolbar"||
     it.viewIdResourceName?.endsWith(":id/toolbar")==true}
  }
  if(!alreadyAtDownloads){
   clickMatching("DocumentsUI roots"){n->
    val d=n.contentDescription?.toString().orEmpty()
    d.contains("Show roots",true)||d.contains("Open navigation drawer",true)||d.contains("Open drawer",true)
   }
   val deadline=android.os.SystemClock.elapsedRealtime()+15000
   var selected=false
   while(!selected&&android.os.SystemClock.elapsedRealtime()<deadline){
    val label=nodes(automation.rootInActiveWindow).firstOrNull { n->
     n.text?.toString()?.equals("Downloads",true)==true&&n.isVisibleToUser&&n.isEnabled&&
      generateSequence(n){it.parent}.take(9).any{it.viewIdResourceName?.endsWith(":id/roots_list")==true}
    }
    // The accessible text can be a child of the actual clickable root row.
    val row=label?.let{generateSequence(it){n->n.parent}.take(5)
     .takeWhile{n->n.viewIdResourceName?.endsWith(":id/roots_list")!=true}
     .firstOrNull{n->n.isVisibleToUser&&n.isEnabled&&n.isClickable}}
    selected=row?.performAction(AccessibilityNodeInfo.ACTION_CLICK)==true
    if(!selected)android.os.SystemClock.sleep(150)
   }
   assertTrue("Unable to activate the Downloads root row",selected)
  }
  waitNode{n->n.className=="android.widget.EditText"&&n.isVisibleToUser&&n.isEnabled&&
   nodes(automation.rootInActiveWindow).none{it.viewIdResourceName?.endsWith(":id/roots_list")==true&&it.isVisibleToUser}}
  enter(0,name)
  waitNode{n->n.className=="android.widget.EditText"&&n.text?.toString()==name&&n.isVisibleToUser}
 }
 private fun pickerState(expectedScreen:String,expectedDetail:String?):String{
  val root=automation.rootInActiveWindow
  val ui=nodes(root)
  val info=automation.serviceInfo
  val windows=if(info.flags and android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS!=0)
   automation.windows.joinToString(","){w->"${w.type}:${w.isActive}:${w.isFocused}"} else "unavailable"
  var resumed=false
  inst.runOnMainSync{resumed=ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).any{it is MainActivity}}
  // Synthetic diagnostics only: no arbitrary node text, filenames or student values.
  return "pkg=${root?.packageName} class=${root?.className} resumed=$resumed windows=$windows "+
   "drawer=${ui.any{it.isVisibleToUser&&it.viewIdResourceName?.endsWith(":id/roots_list")==true}} "+
   "edit=${ui.any{it.isVisibleToUser&&it.className=="android.widget.EditText"}} "+
   "screen=${ui.any{it.text?.toString()==expectedScreen}} detail=${ui.any{it.text?.toString()==expectedDetail}}"
 }
 private fun dismissDocumentPicker(expectedScreen:String,expectedDetail:String?=null,ownershipActivity:MainActivity?=null){
  val service=automation.serviceInfo
  val oldFlags=service.flags
  service.flags=oldFlags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
  automation.serviceInfo=service
  val deadline=android.os.SystemClock.elapsedRealtime()+20000
  var sent=0
  var last=""
  try{
   while(android.os.SystemClock.elapsedRealtime()<deadline){
    val root=automation.rootInActiveWindow
    val ui=nodes(root)
    if(root?.packageName?.toString()==inst.targetContext.packageName&&
     ui.any{it.text?.toString()==expectedScreen}&&(expectedDetail==null||ui.any{it.text?.toString()==expectedDetail})){
     android.util.Log.i("HADER-QA-PICKER","cancel returned; back actions=$sent")
     return
    }
    val state=pickerState(expectedScreen,expectedDetail)
    if(state!=last){android.util.Log.i("HADER-QA-PICKER",state);last=state}
    val ime=automation.windows.any{it.type==android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD&&it.isActive}
    val picker=root?.packageName?.toString()?.contains("documentsui",true)==true
    // Do not send Back to HADER: a late extra Back would pop the student route.
    // Input keyevent is synchronous; unlike global accessibility Back on API35
    // it follows the same system key path used by the other navigation tests.
    if(sent<4&&(picker||(ime&&root?.packageName?.toString()!=inst.targetContext.packageName))){
     if(ownershipActivity!=null){
      // Oreo can briefly return an old accessibility root after HADER has already resumed.
      // Re-check the actual Activity before sending any further Back to the system.
      var ownerResumed=false
      inst.runOnMainSync{
       ownerResumed=ownershipActivity.hasWindowFocus()||
        ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).any{it===ownershipActivity}
      }
      val currentPackage=automation.rootInActiveWindow?.packageName?.toString()
      if(ownerResumed||currentPackage==inst.targetContext.packageName){
       android.os.SystemClock.sleep(150)
       continue
      }
     }
     val now=android.os.SystemClock.uptimeMillis()
     assertTrue("DocumentsUI Back down failed",automation.injectInputEvent(android.view.KeyEvent(now,now,android.view.KeyEvent.ACTION_DOWN,android.view.KeyEvent.KEYCODE_BACK,0),true))
     assertTrue("DocumentsUI Back up failed",automation.injectInputEvent(android.view.KeyEvent(now,android.os.SystemClock.uptimeMillis(),android.view.KeyEvent.ACTION_UP,android.view.KeyEvent.KEYCODE_BACK,0),true))
     sent++
     android.util.Log.i("HADER-QA-PICKER","cancel Back $sent")
     // Let the current window transition finish before observing another Back.
     try{automation.waitForIdle(300,3000)}catch(_:java.util.concurrent.TimeoutException){android.util.Log.i("HADER-QA-PICKER","window did not become idle; re-observe")}
    }
    android.os.SystemClock.sleep(200)
   }
   throw AssertionError("DocumentsUI cancellation did not return to expected screen '$expectedScreen'; back actions=$sent; "+pickerState(expectedScreen,expectedDetail))
  }finally{
   val restored=automation.serviceInfo
   restored.flags=oldFlags
   automation.serviceInfo=restored
  }
 }
 private fun launchOwnershipFixture():MainActivity{
  val c=inst.targetContext
  // Keep fixture launches independent of a previous test's task or document picker.
  // Observe the new Activity lifecycle rather than wait for the entire main queue to go idle.
  val existing=mutableSetOf<MainActivity>()
  inst.runOnMainSync{
   val monitor=ActivityLifecycleMonitorRegistry.getInstance()
   Stage.values().filter{it!=Stage.DESTROYED}.forEach{stage->
    existing.addAll(monitor.getActivitiesInStage(stage).filterIsInstance<MainActivity>())
   }
  }
  c.startActivity(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
  val deadline=android.os.SystemClock.elapsedRealtime()+15000
  while(android.os.SystemClock.elapsedRealtime()<deadline){
   var activity:MainActivity?=null
   inst.runOnMainSync{
    activity=ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
     .filterIsInstance<MainActivity>().firstOrNull{it !in existing}
   }
   activity?.let{return it}
   android.os.SystemClock.sleep(150)
  }
  throw AssertionError("Fresh HADER ownership fixture did not reach RESUMED")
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
 private fun saveAndInspectErrors(name:String){
  assertTrue(readQaDownload(name).isEmpty())
  openPdfPicker(name,"حفظ تقرير أخطاء الاستيراد المنقح")
  val save=Runnable{
   clickMatching("DocumentsUI Save"){it.text?.toString()?.equals("Save",true)==true||
    it.viewIdResourceName?.endsWith(":id/action_menu_select")==true}
  }
  // Bytes can be visible before the app has verified the stream and cleared its busy state.
  // Await the actual Oreo completion announcement, then still compare every byte.
  if(android.os.Build.VERSION.SDK_INT==26){
   automation.executeAndWaitForEvent(save,{event->
    event.eventType==android.view.accessibility.AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED&&
     event.packageName?.toString()==inst.targetContext.packageName&&
     event.text.any{it.toString()=="تم حفظ تقرير أخطاء الاستيراد المنقح"}
   },45000).recycle()
  }else save.run()
  val expected=("\"source_row\",\"source_page\",\"error_category\",\"validation_reason\",\"resolution_status\"\r\n"+
   "\"2\",\"\",\"invalid_name\",\"اسم ناقص أو غير صالح\",\"unselected_needs_review\"\r\n").toByteArray(Charsets.UTF_8)
  val deadline=android.os.SystemClock.elapsedRealtime()+90000
  var bytes=byteArrayOf()
  while(android.os.SystemClock.elapsedRealtime()<deadline){
   bytes=readQaDownload(name)
   if(bytes.contentEquals(expected))break
   android.os.SystemClock.sleep(500)
  }
  assertArrayEquals("Native error export must contain exactly the allowlisted CSV",expected,bytes)
  text("معاينة الاستيراد")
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
 @Test fun cancellingOwnershipDocumentPickerDoesNotPublishOrFreeze(){
  val c=inst.targetContext
  val ownerName="hader-restored-"+java.util.UUID.randomUUID()+".db"
  val deputyName="qa-ownership-deputy-"+java.util.UUID.randomUUID()+".db"
  val prefs=c.getSharedPreferences("hader-database",android.content.Context.MODE_PRIVATE)
  val prior=prefs.getString("active",null)
  val ownerDb=HaderDatabase.openNamed(c,ownerName)
  val deputyDb=HaderDatabase.openNamed(c,deputyName)
  val keyAlias="hader.qa.ui."+java.util.UUID.randomUUID()
  var activity:MainActivity?=null
  try{
   val owner=Administration(ownerDb,DeviceIdentity())
   val actor=owner.createGroup("QA Transfer Group","QA Transfer Owner")
   val deputy=owner.createDeputy("QA Transfer Deputy",setOf("STUDENTS"))
   val recipient=Administration(deputyDb,DeviceIdentity(keyAlias))
   val request=recipient.proof(owner.challengeText(deputy.id)).split("|")
   recipient.acceptGrant(owner.approveDevice(request[0],request[1],request[2],request[3],false),request[0],owner.ownerFingerprint())
   val offer=owner.pendingTransfer(deputy.id)
   val acceptance=recipient.signTransferAcceptance(offer.signedOffer,prepareRecipient=true)
   owner.verifyTransferAcceptance(acceptance)
   assertTrue(prefs.edit().putString("active",ownerName).commit())
   activity=launchOwnershipFixture()
   click("إدارة المسؤولين")
   click("حفظ ملف تجهيز نقل المسؤولية")
   enter(0,acceptance);click("حفظ")
   waitNode{it.packageName?.toString()?.contains("documentsui",ignoreCase=true)==true}
   dismissDocumentPicker("حفظ ملف تجهيز نقل المسؤولية",ownershipActivity=activity)
   assertEquals("ACCEPTED_PENDING_HANDOVER",ownerDb.dao().transfer(offer.id)?.status)
   assertEquals(actor.id,owner.actor()?.id)
   val files=c.noBackupFilesDir
   assertNull(OwnershipSnapshotStaging.readOutgoing(files,actor.groupId,actor.id,offer.id){})
   OwnershipFreezeStore.requireNotFrozen(files,actor.groupId)
  }finally{
   activity?.let{a->inst.runOnMainSync{a.finish()};inst.waitForIdleSync()}
   assertTrue(prefs.edit().apply{if(prior==null)remove("active")else putString("active",prior)}.commit())
   ownerDb.close();deputyDb.close()
   c.deleteDatabase(ownerName);c.deleteDatabase(deputyName)
   val keys=java.security.KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
   java.util.Collections.list(keys.aliases()).filter{it.startsWith(keyAlias)}.forEach(keys::deleteEntry)
  }
 }

 @Test fun cancellingIncomingOwnershipNoticeDoesNotChangeRoleOrTrust(){
  val c=inst.targetContext
  val deputyName="hader-restored-"+java.util.UUID.randomUUID()+".db"
  val ownerName="qa-ownership-old-"+java.util.UUID.randomUUID()+".db"
  val prefs=c.getSharedPreferences("hader-database",android.content.Context.MODE_PRIVATE)
  val prior=prefs.getString("active",null)
  val ownerDb=HaderDatabase.openNamed(c,ownerName)
  val deputyDb=HaderDatabase.openNamed(c,deputyName)
  val ownerAlias="hader.qa.ui."+java.util.UUID.randomUUID()
  var activity:MainActivity?=null
  try{
   val key=DeviceIdentity(ownerAlias)
   val owner=Administration(ownerDb,key)
   val actor=owner.createGroup("QA Notice Group","QA Notice Owner")
   val deputy=owner.createDeputy("QA Notice Deputy",setOf("STUDENTS"))
   val recipient=Administration(deputyDb,DeviceIdentity())
   val request=recipient.proof(owner.challengeText(deputy.id)).split("|")
   recipient.acceptGrant(owner.approveDevice(request[0],request[1],request[2],request[3],false),
    request[0],owner.ownerFingerprint())
   val offer=owner.pendingTransfer(deputy.id)
   val acceptance=recipient.signTransferAcceptance(offer.signedOffer,prepareRecipient=true)
   assertTrue(prefs.edit().putString("active",deputyName).commit())
   activity=inst.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
   fun cancelPicker(){
    waitNode{it.packageName?.toString()?.contains("documentsui",ignoreCase=true)==true}
    automation.executeShellCommand("input keyevent 4").use{android.os.ParcelFileDescriptor.AutoCloseInputStream(it).use{input->input.readBytes()}}
    text("استلام تأكيد نقل المسؤولية")
   }
   click("استلام تأكيد نقل المسؤولية")
   enter(0,acceptance);click("حفظ");cancelPicker()
   click("تحديث هوية المندوب من ملف موقّع");click("تأكيد");cancelPicker()
   click("تسجيل إلغاء نقل المسؤولية")
   text("إلغاء النقل على جهاز النائب");click("إلغاء")
   assertEquals(Rules.DEPUTY,recipient.actor()?.role)
   val before=deputyDb.dao().group(actor.groupId)
   owner.verifyTransferAcceptance(acceptance)
   val sealed=owner.prepareOwnershipSnapshot(c,acceptance,actor.id)
   val receipt=recipient.stageOwnershipSnapshot(c,sealed,acceptance,deputy.id)
   owner.cancelOwnershipTransfer(offer.id)
   val notice=owner.exportOwnershipCancellation(c,acceptance,receipt,actor.id)
   val localKey=DeviceIdentity()
   val verifyDeputy:(String,String)->Boolean={message,signature->DeviceIdentity.verify(localKey.publicKey,message,signature)}
   val cancelled=OwnershipCancellation.parse(notice){message,signature->DeviceIdentity.verify(key.publicKey,message,signature)}
   val parsedReceipt=requireNotNull(OwnershipSnapshotReceipt.parse(receipt))
   val syncRoot:(java.io.File)->Unit={folder->
    val fd=android.system.Os.open(folder.absolutePath,android.system.OsConstants.O_RDONLY,0)
    try{android.system.Os.fsync(fd)}finally{android.system.Os.close(fd)}
   }
   val state=OwnershipSnapshotStaging.verifiedReadinessDigest(c.noBackupFilesDir,actor.groupId,deputy.id,offer.id,
    parsedReceipt.message,deputyName,verifyDeputy,syncRoot)
   val hold=OwnershipRecipientHold(actor.groupId,deputy.id,offer.id,cancelled.revision,deputyName,state,
    OwnershipSnapshotReceipt.digest(java.util.Base64.getDecoder().decode(key.publicKey)),cancelled.successorKeyDigest,
    cancelled.offerDigest,cancelled.acceptanceDigest,cancelled.receiptDigest)
   OwnershipFreezeStore.persistRecipientHold(c.noBackupFilesDir,hold,localKey::sign,verifyDeputy,syncRoot)
   click("تسجيل إلغاء نقل المسؤولية")
   enter(0,acceptance);enter(1,receipt);enter(2,notice+"|extra");click("حفظ")
   text("تعذر التنفيذ");click("حسنًا")
   OwnershipFreezeStore.requireRecipientNotCancelled(c.noBackupFilesDir,actor.groupId,offer.id)
   assertEquals(hold,OwnershipFreezeStore.readRecipientHold(c.noBackupFilesDir,verifyDeputy,syncRoot))
   enter(2,notice);click("حفظ")
   text("حُفظ إلغاء النقل");click("حسنًا")
   assertNull(OwnershipFreezeStore.readRecipientHold(c.noBackupFilesDir,verifyDeputy,syncRoot))
   assertThrows(IllegalArgumentException::class.java){
    OwnershipFreezeStore.requireRecipientNotCancelled(c.noBackupFilesDir,actor.groupId,offer.id)
   }
   assertEquals(before,deputyDb.dao().group(actor.groupId))
   assertEquals(Rules.DEPUTY,recipient.actor()?.role)
   assertEquals(key.publicKey,deputyDb.dao().group(actor.groupId)?.ownerKey)
   assertEquals(deputyName,HaderDatabase.selectedName(c))
  }finally{
   activity?.let{a->inst.runOnMainSync{a.finish()};inst.waitForIdleSync()}
   assertTrue(prefs.edit().apply{if(prior==null)remove("active")else putString("active",prior)}.commit())
   ownerDb.close();deputyDb.close()
   c.deleteDatabase(ownerName);c.deleteDatabase(deputyName)
   val keys=java.security.KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
   java.util.Collections.list(keys.aliases()).filter{it.startsWith(ownerAlias)}.forEach(keys::deleteEntry)
  }
 }

 @Test fun firstOwnershipCommitRequiresRealDestinationAndExportsVerifiableFile(){
  val c=inst.targetContext
  val ownerName="hader-restored-"+java.util.UUID.randomUUID()+".db"
  val deputyName="hader-restored-"+java.util.UUID.randomUUID()+".db"
  val deputyRoot=java.io.File(c.noBackupFilesDir,"qa-commit-"+java.util.UUID.randomUUID()).apply{check(mkdir())}
  val deputyContext=object:android.content.ContextWrapper(c){
   override fun getNoBackupFilesDir()=deputyRoot
  }
  val alias="hader.qa.commit."+java.util.UUID.randomUUID()
  val ownerDb=HaderDatabase.openNamed(c,ownerName)
  val deputyDb=HaderDatabase.openNamed(deputyContext,deputyName)
  val prefs=c.getSharedPreferences("hader-database",android.content.Context.MODE_PRIVATE)
  val prior=prefs.getString("active",null)
  var activity:MainActivity?=null
  val filename="hader-qa-commit.hader"
  fun removeTestDownload(){
   automation.executeShellCommand("rm -f /sdcard/Download/"+filename).use{
    android.os.ParcelFileDescriptor.AutoCloseInputStream(it).use{input->input.readBytes()}
   }
  }
  try{
   removeTestDownload()
   val owner=Administration(ownerDb,DeviceIdentity())
   val actor=owner.createGroup("QA Commit Group","QA Commit Owner")
   owner.addStudent("QA Retained Student","00491")
   val deputy=owner.createDeputy("QA Successor",setOf("STUDENTS"))
   val receiver=Administration(deputyDb,DeviceIdentity(alias))
   val request=owner.issueDeviceLink(deputy.id,false)
   receiver.acceptGrant(owner.approveDeviceLink(deputy.id,receiver.proof(request),false),
    request.split("|")[2],owner.ownerFingerprint(),request)
   val offer=owner.pendingTransfer(deputy.id)
   val acceptance=receiver.signTransferAcceptance(offer.signedOffer,prepareRecipient=true)
   owner.verifyTransferAcceptance(acceptance)
   val sealed=owner.prepareOwnershipSnapshot(c,acceptance,actor.id)
   val receipt=receiver.stageOwnershipSnapshot(deputyContext,sealed,acceptance,deputy.id,guardedReceipt=true)
   assertTrue(prefs.edit().putString("active",ownerName).commit())
   activity=launchOwnershipFixture()
   click("إدارة المسؤولين")
   fun open(){
    click("إتمام نقل المسؤولية وحفظ التأكيد")
    enter(0,acceptance);enter(1,receipt);click("حفظ")
    click("تأكيد")
    waitNode{it.packageName?.toString()?.contains("documentsui",true)==true}
   }
   open()
   dismissDocumentPicker("إتمام نقل المسؤولية وحفظ التأكيد",ownershipActivity=activity)
   assertFalse(owner.isCommittedOwnershipSender())
   assertEquals(actor.id,owner.actor()?.id)
   assertEquals("00491",owner.students().single().universityId)
   open()
   openPdfPicker(filename,action=null)
   clickMatching("DocumentsUI Save"){it.text?.toString()?.equals("Save",true)==true&&
    it.packageName?.toString()?.contains("documentsui",true)==true}
   val deadline=android.os.SystemClock.elapsedRealtime()+35000
   var recovered=false
   var detail=""
   while(!recovered&&android.os.SystemClock.elapsedRealtime()<deadline){
    val screen=nodes(automation.rootInActiveWindow)
    if(screen.any{it.text?.toString()=="تعذر التنفيذ"}){
     detail=screen.mapNotNull{it.text?.toString()}.joinToString(" | ")
     break
    }
    recovered=screen.any{it.text?.toString()=="إعادة حفظ ملف تأكيد النقل"}
    if(!recovered)android.os.SystemClock.sleep(200)
   }
   assertTrue("Expected frozen-sender screen; marker="+owner.committedOwnershipSenderId()+"; "+detail,recovered)
   assertEquals(actor.id,owner.committedOwnershipSenderId())
   assertArrayEquals(owner.reexportCommittedOwnershipFile(c,acceptance,receipt,actor.id),readQaDownload(filename))
   assertEquals(offer.id,receiver.stageCommittedOwnershipFile(deputyContext,acceptance,readQaDownload(filename).inputStream(),deputy.id))
  }finally{
   activity?.let{a->inst.runOnMainSync{a.finish()};inst.waitForIdleSync()}
   assertTrue(prefs.edit().apply{if(prior==null)remove("active")else putString("active",prior)}.commit())
   ownerDb.close();deputyDb.close()
   c.deleteDatabase(ownerName);c.deleteDatabase(deputyName);deputyRoot.deleteRecursively()
   val store=java.security.KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
   java.util.Collections.list(store.aliases()).filter{it.startsWith(alias)}.forEach(store::deleteEntry)
   removeTestDownload()
  }
 }

 @Test fun recipientOpensGuardedFilesAndAdoptsOwnershipThroughDocumentsUi(){
  val c=inst.targetContext
  val token=java.util.UUID.randomUUID().toString()
  val ownerName="qa-guarded-owner-$token.db"
  val deputyName="hader-restored-$token.db"
  val ownerRoot=java.io.File(c.noBackupFilesDir,"qa-guarded-owner-$token").apply{check(mkdir())}
  val ownerContext=object:android.content.ContextWrapper(c){
   override fun getNoBackupFilesDir()=ownerRoot
  }
  val alias="hader.qa.guarded.$token"
  val ownerDb=HaderDatabase.openNamed(ownerContext,ownerName)
  val deputyDb=HaderDatabase.openNamed(c,deputyName)
  val prefs=c.getSharedPreferences("hader-database",android.content.Context.MODE_PRIVATE)
  val prior=prefs.getString("active",null)
  val prepared="hader-qa-prepared-$token.hader"
  val finalized="hader-qa-finalized-$token.hader"
  fun shell(command:String):String=android.os.ParcelFileDescriptor.AutoCloseInputStream(
   automation.executeShellCommand(command)).use{it.readBytes().toString(Charsets.UTF_8)}
  // Seed synthetic files for the real OPEN_DOCUMENT picker. No activity results are injected.
  fun seedDownload(name:String,bytes:ByteArray){
   val path="/sdcard/Download/"+name
   val privateFile=java.io.File(requireNotNull(c.getExternalFilesDir(null)),name)
   try{
    privateFile.writeBytes(bytes)
    shell("mkdir -p /sdcard/Download")
    shell("cp "+privateFile.absolutePath+" "+path)
   }finally{privateFile.delete()}
   assertArrayEquals(bytes,android.os.ParcelFileDescriptor.AutoCloseInputStream(
    automation.executeShellCommand("cat "+path)).use{it.readBytes()})
  }
  fun activateDocumentLabel(label:AccessibilityNodeInfo){
   val row=generateSequence(label){it.parent}.take(5)
    .firstOrNull{it.isClickable&&it.isEnabled&&it.isVisibleToUser}
   if(row?.performAction(AccessibilityNodeInfo.ACTION_CLICK)==true)return
   // Older DocumentsUI exposes the label without an accessible click action.
   val bounds=android.graphics.Rect()
   label.getBoundsInScreen(bounds)
   assertFalse("Empty bounds for "+label.text,bounds.isEmpty)
   shell("input tap "+bounds.centerX()+" "+bounds.centerY())
  }
  fun openDownload(name:String){
   waitNode{it.packageName?.toString()?.contains("documentsui",true)==true}
   val visible=nodes(automation.rootInActiveWindow)
   if(visible.none{it.text?.toString()==name&&it.isVisibleToUser}){
    val atDownloads=visible.any{n->n.isVisibleToUser&&n.text?.toString()?.equals("Downloads",true)==true&&
     generateSequence(n){it.parent}.take(7).any{it.className=="android.widget.Toolbar"||
      it.viewIdResourceName?.endsWith(":id/toolbar")==true}}
    if(!atDownloads){
     clickMatching("DocumentsUI roots"){n->
      val d=n.contentDescription?.toString().orEmpty()
      d.contains("Show roots",true)||d.contains("Open navigation drawer",true)||d.contains("Open drawer",true)
     }
     val label=waitNode{n->n.text?.toString()?.equals("Downloads",true)==true&&n.isVisibleToUser&&
      generateSequence(n){it.parent}.take(9).any{it.viewIdResourceName?.endsWith(":id/roots_list")==true}}
     activateDocumentLabel(label)
    }
   }
   val label=waitNode{it.text?.toString()==name&&it.isVisibleToUser&&
    it.packageName?.toString()?.contains("documentsui",true)==true}
   activateDocumentLabel(label)
  }
  val localKey=DeviceIdentity()
  val verify:(String,String)->Boolean={message,signature->DeviceIdentity.verify(localKey.publicKey,message,signature)}
  val sync:(java.io.File)->Unit={folder->
   val fd=android.system.Os.open(folder.absolutePath,android.system.OsConstants.O_RDONLY,0)
   try{android.system.Os.fsync(fd)}finally{android.system.Os.close(fd)}
  }
  val root=c.noBackupFilesDir
  val newFiles=setOf("ownership-recipient-pending","ownership-recipient-settled","ownership-recipient-hold",
   "ownership-recipient-candidate.db","ownership-recipient-proof.sealed")
  assertTrue("The test must not replace an existing ownership journal",newFiles.none{java.io.File(root,it).exists()})
  val beforeDatabases=c.databaseList().toSet()
  try{
   val owner=Administration(ownerDb,DeviceIdentity(alias))
   val actor=owner.createGroup("QA Guarded Group","QA Current Owner")
   owner.addStudent("QA Retained Student","00493")
   val deputy=owner.createDeputy("QA New Owner",setOf("STUDENTS"))
   val recipient=Administration(deputyDb,localKey)
   val request=owner.issueDeviceLink(deputy.id,false)
   recipient.acceptGrant(owner.approveDeviceLink(deputy.id,recipient.proof(request),false),
    request.split("|")[2],owner.ownerFingerprint(),request)
   val offer=owner.pendingTransfer(deputy.id)
   val acceptance=recipient.signTransferAcceptance(offer.signedOffer,prepareRecipient=true)
   owner.verifyTransferAcceptance(acceptance)
   seedDownload(prepared,owner.prepareOwnershipSnapshot(ownerContext,acceptance,actor.id))
   assertTrue(prefs.edit().putString("active",deputyName).commit())
   inst.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
   fun prepare(){
    click("استلام ملف تجهيز نقل المسؤولية")
    enter(0,acceptance);click("حفظ")
   }
   prepare();click("إلغاء")
   assertNull(OwnershipFreezeStore.readRecipientHold(root,verify,sync))
   prepare();click("تأكيد")
   waitNode{it.packageName?.toString()?.contains("documentsui",true)==true}
   shell("input keyevent 4")
   text("استلام ملف تجهيز نقل المسؤولية")
   assertNull(OwnershipFreezeStore.readRecipientHold(root,verify,sync))
   prepare();click("تأكيد");openDownload(prepared)
   text("إقرار الاستلام المحمي — أرسله للمندوب")
   val receipt=waitNode{n->n.viewIdResourceName=="android:id/message"&&
    OwnershipSnapshotReceipt.parse(n.text?.toString().orEmpty())!=null}.text.toString()
   click("إغلاق")
   assertNotNull(OwnershipFreezeStore.readRecipientHold(root,verify,sync))
   assertEquals(Rules.DEPUTY,recipient.actor()?.role)
   assertEquals(deputyName,HaderDatabase.selectedName(c))
   owner.stageOwnershipActivation(ownerContext,acceptance,receipt,actor.id,requireGuardedReceipt=true)
   seedDownload(finalized,owner.finalizeOwnershipSenderFile(ownerContext,acceptance,receipt,actor.id))
   click("استلام تأكيد نقل المسؤولية")
   enter(0,acceptance);click("حفظ");openDownload(finalized)
   val deadline=android.os.SystemClock.elapsedRealtime()+35000
   var adopted=false
   var detail=""
   while(!adopted&&android.os.SystemClock.elapsedRealtime()<deadline){
    val all=nodes(automation.rootInActiveWindow)
    adopted=all.any{it.text?.toString()?.contains("الحساب: QA New Owner\nالمندوب الرئيسي")==true}
    if(all.any{it.text?.toString()=="تعذر التنفيذ"}){
     detail=all.mapNotNull{it.text?.toString()}.joinToString(" | ");break
    }
    if(!adopted)android.os.SystemClock.sleep(200)
   }
   assertTrue("The restarted app did not adopt the received group: "+detail,adopted)
   assertNotEquals(deputyName,HaderDatabase.selectedName(c))
   val opened=HaderDatabase.openNamed(c,HaderDatabase.selectedName(c))
   try{
    val newOwner=Administration(opened,localKey)
    assertEquals(deputy.id,newOwner.actor()?.id)
    assertEquals(Rules.OWNER,newOwner.actor()?.role)
    assertEquals("00493",newOwner.students().single().universityId)
   }finally{opened.close()}
   assertNull(OwnershipFreezeStore.readRecipientHold(root,verify,sync))
  }finally{
   inst.runOnMainSync{
    ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
     .filterIsInstance<MainActivity>().forEach{it.finish()}
   };inst.waitForIdleSync()
   newFiles.forEach{java.io.File(root,it).delete()}
   assertTrue(prefs.edit().apply{if(prior==null)remove("active")else putString("active",prior)}.commit())
   ownerDb.close();deputyDb.close()
   (c.databaseList().toSet()-beforeDatabases).filter{it.startsWith("hader-restored-")}.forEach{c.deleteDatabase(it)}
   c.deleteDatabase(ownerName);c.deleteDatabase(deputyName);ownerRoot.deleteRecursively()
   val keys=java.security.KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
   java.util.Collections.list(keys.aliases()).filter{it.startsWith(alias)}.forEach(keys::deleteEntry)
   shell("rm -f /sdcard/Download/"+prepared+" /sdcard/Download/"+finalized)
  }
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
   click("إدارة الطلاب");click("إضافة طالب");enter(0,"طالب اصطناعي");enter(1,"");click("حفظ")
   text("تعذر التنفيذ");click("حسنًا")
   waitNode{it.className=="android.widget.EditText"&&it.text?.toString()=="طالب اصطناعي"}
   activity=recreate(activity)
   text("طالب جديد")
   waitNode{it.className=="android.widget.EditText"&&it.text?.toString()=="طالب اصطناعي"}
   enter(1,"00007");click("حفظ")
   text("عدد النتائج: 1")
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
   val draft=waitNode{it.text?.toString()?.contains("• الإصدار 1 • مسودة غير معتمدة")==true}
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
   dismissDocumentPicker("إدارة الطلاب","عدد النتائج: 1")
   text("إدارة الطلاب");text("عدد النتائج: 1")
   waitNode{it.text?.toString()?.contains("طالب اصطناعي • 00007")==true}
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
   // Explicit unknown header mapping is RAM-only, and leaving it writes no student.
   click("تعيين أعمدة كشف الطلاب");click("لصق CSV")
   enter(0,"اسم مسجل,رمز التسجيل\nطالب تعيين اصطناعي,00099");click("حفظ")
   click("عمود 1 • اسم مسجل");click("عمود 2 • رمز التسجيل");click("تأكيد")
   text("معاينة الاستيراد")
   waitNode{it.text?.toString()?.contains("طالب تعيين اصطناعي • 00099")==true}
   click("رجوع");text("تجاهل معاينة الاستيراد دون حفظ؟");click("تأكيد")
   text("عدد النتائج: 1")
   // Editable review: missing name, explicit edit and selection, cancel final confirm.
   click("لصق كشف CSV");enter(0,"name,university_id,grade\n,00008,98\nطالب آخر,00009,90");click("حفظ")
   text("معاينة الاستيراد")
   saveAndInspectErrors("hader-qa-errors-first.csv")
   assertTrue(readQaDownload("hader-qa-errors-cancel.csv").isEmpty())
   openPdfPicker("hader-qa-errors-cancel.csv","حفظ تقرير أخطاء الاستيراد المنقح")
   dismissDocumentPicker("معاينة الاستيراد","إجمالي الصفوف: 2 • محددة: 0 • تحتاج مراجعة: 1")
   assertTrue(readQaDownload("hader-qa-errors-cancel.csv").isEmpty())
   saveAndInspectErrors("hader-qa-errors-repeat.csv")
   click("بحث وتصفية المعاينة");click("بحث في المعاينة")
   enter(0,"٠٠٠٠٩");click("حفظ")
   text("المرشح: جميع الصفوف • النتائج: 1 • مخفية: 1")
   click("بحث وتصفية المعاينة");click("تحديد الصفوف الصالحة المعروضة")
   text("محددة: 1 • غير محددة: 1 • محددة معروضة: 1")
   click("بحث وتصفية المعاينة");click("مسح البحث والمرشح")
   click("بحث وتصفية المعاينة");click("اختيار المرشح");click("غير الصالحة / تحتاج مراجعة")
   text("المرشح: غير الصالحة / تحتاج مراجعة • النتائج: 1 • مخفية: 1")
   clickMatching("صف 2"){it.text?.toString()?.contains("صف 2")==true}
   click("تعديل الصف");enter(0,"طالب معدل");click("حفظ")
   text("المرشح: غير الصالحة / تحتاج مراجعة • النتائج: 0 • مخفية: 2")
   text("محددة: 1 • غير محددة: 1 • محددة معروضة: 0")
   click("بحث وتصفية المعاينة");click("مسح البحث والمرشح")
   click("تحديد الصفوف الصالحة")
   click("تأكيد الاستيراد النهائي");click("إلغاء")
   click("تأكيد الاستيراد النهائي");click("تأكيد")
   text("عدد النتائج: 3")
   waitNode{it.text?.toString()?.contains("طالب معدل • 00008")==true}
   // Explicit draft save and new Activity reopen; never appears in student list.
   click("لصق كشف CSV");enter(0,"name,university_id\nمرشح اصطناعي,\nمستبعد نهائيا,00056");click("حفظ")
   text("معاينة الاستيراد");click("حفظ غير المحددة كمسودات مرشحين")
   text("حدد المرشحين للحفظ لاحقًا");clickMatching("مرشح اصطناعي"){it.text?.toString()?.contains("مرشح اصطناعي")==true};click("متابعة");click("تأكيد")
   text("عدد النتائج: 3");click("المرشحون غير المعتمدين")
   waitNode{it.text?.toString()?.contains("مرشح اصطناعي")==true}
   inst.runOnMainSync{activity.finish()};inst.waitForIdleSync()
   activity=inst.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
   text("إدارة الجداول");click("إدارة الطلاب");text("عدد النتائج: 3");click("المرشحون غير المعتمدين")
   clickMatching("مرشح اصطناعي"){it.text?.toString()?.contains("مرشح اصطناعي")==true}
   click("اعتماد طالب جديد");enter(1,"00055");click("حفظ");click("إلغاء")
   waitNode{it.text?.toString()?.contains("مرشح اصطناعي")==true}
   clickMatching("مرشح اصطناعي"){it.text?.toString()?.contains("مرشح اصطناعي")==true}
   click("اعتماد طالب جديد");enter(1,"00055");click("حفظ");click("تأكيد")
   text("مسودات محلية منفصلة عن الطلاب والحسابات والتحضير. النتائج: 0")
   click("رجوع");text("عدد النتائج: 4")
   waitNode{it.text?.toString()?.contains("مرشح اصطناعي • 00055")==true}
   click("الرئيسية");text("إدارة الجداول")
   click("إدارة الدكاترة");click("استيراد الدكاترة");click("لصق CSV")
   enter(0,"teacher\nدكتور اصطناعي");click("حفظ")
   text("معاينة الاستيراد");click("تحديد الصفوف الصالحة");click("تأكيد الاستيراد النهائي");click("تأكيد")
   text("الدكاترة");text("دكتور اصطناعي")
   click("استيراد الدكاترة");click("تعيين أعمدة CSV الملصق")
   enter(0,"مدرس مسجل\nدكتور تعيين اصطناعي");click("حفظ")
   click("عمود 1 • مدرس مسجل");click("تأكيد")
   text("معاينة الاستيراد");waitNode{it.text?.toString()?.contains("دكتور تعيين اصطناعي")==true}
   click("رجوع");text("تجاهل معاينة الاستيراد دون حفظ؟");click("تأكيد")
   text("الدكاترة");text("دكتور اصطناعي");click("الرئيسية");text("إدارة الجداول")
   click("إدارة المواد");click("استيراد المواد");click("لصق CSV")
   enter(0,"subject,teacher\nمادة اصطناعية,دكتور اصطناعي");click("حفظ")
   text("معاينة الاستيراد");click("تحديد الصفوف الصالحة");click("تأكيد الاستيراد النهائي");click("تأكيد")
   click("مادة اصطناعية");click("تسجيل الطلاب في المادة")
   click("تحديد نمط التسجيل");click("طلاب محددون");click("تأكيد")
   val previousDirectReview=screenView(activity)
   click("استيراد مرشحي المادة");click("مادة محمولة");click("لصق CSV")
   enter(0,"name,university_id\nطالب اصطناعي,00007\nمرشح مستبعد,00057");click("حفظ")
   clickMatching("طالب اصطناعي"){it.text?.toString()?.contains("طالب اصطناعي • 00007")==true}
   click("متابعة");click("تأكيد")
   waitForScreenReplacement(activity,previousDirectReview)
   click("مراجعة مرشحي المادة");text("مرشحو المادة • 1")
   clickMatching("طالب اصطناعي"){it.text?.toString()?.contains("طالب اصطناعي • 00007")==true}
   click("ربط بطالب موجود");click("حفظ");click("تأكيد")
   text("مرشحو المادة • 0");click("إلغاء")
   val previousMappedReview=screenView(activity)
   click("استيراد مرشحي المادة");click("مادة محمولة");click("تعيين أعمدة CSV الملصق")
   enter(0,"اسم مسجل\nطالب مادة فقط");click("حفظ")
   click("عمود 1 • اسم مسجل");click("لا يوجد عمود رقم جامعي؛ مراجعة يدوية");click("تأكيد")
   clickMatching("طالب مادة فقط"){it.text?.toString()?.contains("طالب مادة فقط")==true}
   click("متابعة");click("تأكيد")
   waitForScreenReplacement(activity,previousMappedReview)
   click("مراجعة مرشحي المادة");clickMatching("طالب مادة فقط"){it.text?.toString()?.contains("طالب مادة فقط")==true}
   click("اعتماد هوية مقيدة بمادة");enter(1,"00061");click("حفظ");click("إلغاء")
   // Cancelled confirmation leaves the candidate unresolved.
   click("مراجعة مرشحي المادة");clickMatching("طالب مادة فقط"){it.text?.toString()?.contains("طالب مادة فقط")==true}
   click("اعتماد هوية مقيدة بمادة");enter(1,"00061");click("حفظ");click("تأكيد")
   text("مرشحو المادة • 0");click("إلغاء")
   click("الرئيسية");text("إدارة الجداول")
   activity=lectureFormRecoveryFromScheduleDetail(activity)
   scheduleRevisionPreviewFromScheduleDetail()
   inst.runOnMainSync{assertEquals(android.view.View.LAYOUT_DIRECTION_RTL,activity.findViewById<android.view.View>(android.R.id.content).let{(it as android.view.ViewGroup).getChildAt(0).layoutDirection})}
  }finally{inst.runOnMainSync{activity.finish()};inst.waitForIdleSync()}
 }
 private fun lectureFormRecoveryFromScheduleDetail(initial:MainActivity):MainActivity{
  var activity=initial
  val c=inst.targetContext
  val db=HaderDatabase.open(c)
  try{
   val svc=Administration(db,DeviceIdentity());val term=svc.activeTerm()!!
   val teacher=svc.addTeacher("دكتور استعادة النموذج");val subject=svc.addSubject(term.id,teacher.id,"مادة استعادة النموذج")
   val room=svc.addRoom("قاعة مؤرشفة للاختبار");svc.setRoomActive(room.id,false)
   val week=Rules.week(java.time.LocalDate.now()).minusWeeks(3)
   val draft=svc.newSchedule(term.id,week,false)
   click("إدارة الجداول");clickMatching("editor draft"){it.text?.toString()=="$week • الإصدار 1 • مسودة غير معتمدة"}
   click("إضافة محاضرة");click(subject.name)
   enter(1,"10:00");enter(2,"09:00");enter(3,room.label);click("حفظ")
   text("تاريخ أو وقت غير صالح");click("حسنًا")
   waitNode{it.className=="android.widget.EditText"&&it.text?.toString()==room.label}
   enter(2,"11:00");click("حفظ");text("الحالة")
   activity=recreate(activity)
   text("المحاضرة");waitNode{it.className=="android.widget.EditText"&&it.text?.toString()==room.label}
   click("حفظ");click("عادية");click(teacher.name)
   text("القاعة مؤرشفة");click("حسنًا")
   waitNode{it.className=="android.widget.EditText"&&it.text?.toString()==room.label}
   assertTrue(svc.lectures(draft.id).isEmpty())
   enter(3,"قاعة تصحيح");click("حفظ");click("عادية");click(teacher.name)
   text("مسودة غير معتمدة")
   waitNode{it.text?.toString()?.contains("قاعة تصحيح")==true}
   assertEquals(1,svc.lectures(draft.id).size);assertEquals("قاعة تصحيح",svc.lectures(draft.id).single().room)
   click("الرئيسية");text("إدارة الجداول")
   return activity
  }finally{db.close()}
 }
 private fun scheduleRevisionPreviewFromScheduleDetail(){
  val c=inst.targetContext
  val week=Rules.week(java.time.LocalDate.now()).minusWeeks(2)
  val db=HaderDatabase.open(c)
  try{
   val svc=Administration(db,DeviceIdentity())
   val term=svc.activeTerm()!!
   val teacher=svc.addTeacher("دكتور اختبار الجدول")
   val subject=svc.addSubject(term.id,teacher.id,"مادة اختبار الجدول")
   val otherTeacher=svc.addTeacher("دكتور اختبار ثان")
   val otherSubject=svc.addSubject(term.id,otherTeacher.id,"مادة اختبار ثانية")
   val base=svc.newSchedule(term.id,week,false)
   svc.putLecture(base.id,null,subject.id,week,480,540,"قاعة 001","SCHEDULED")
   svc.putLecture(base.id,null,subject.id,week,540,600,"قاعة 002","SCHEDULED")
   svc.approve(base.id)
   val draft=svc.reviseApproved(base.id)
   val competing=svc.reviseApproved(base.id)
   val edited=svc.lectures(draft.id).first()
   svc.putLecture(draft.id,edited.id,subject.id,week,480,540,"قاعة 001","CANCELLED")
   svc.putLecture(draft.id,null,subject.id,week,600,660,"قاعة 003","MAKEUP")
   val conflict=svc.putLecture(draft.id,null,otherSubject.id,week,570,595,"قاعة 002","SCHEDULED")
   val schedules=svc.schedules(term.id)
   val approved=svc.lectures(base.id)
   val proposed=svc.lectures(draft.id)
   val audit=svc.auditLogs()
   click("إدارة الجداول")
   clickMatching("revision 2"){it.text?.toString()=="$week • الإصدار 2 • مسودة غير معتمدة"}
   text("مسودة غير معتمدة")
   click("معاينة فروق الجدول")
   text("معاينة فروق الجدول")
   waitNode{n->n.isVisibleToUser&&n.text?.toString()?.let{body->
    body.contains(c.getString(R.string.schedule_diff_counts,2,1,1,0)) &&
     body.contains("تداخلات تحتاج مراجعة: 1") && body.contains("طلاب مشتركون، قاعة مشتركة") &&
     body.contains("الموعد الأول: مادة اختبار الجدول") &&
     body.contains("الموعد الثاني: مادة اختبار ثانية") &&
     body.contains("09:00–10:00") && body.contains("09:30–09:55") && !body.contains(conflict.id) &&
     body.contains("المعتمد:")&&body.contains("المسودة:")&&body.contains("مجدولة")&&
     body.contains("ملغاة")&&body.contains("تعويضية")&&body.contains("قاعة 003")
   }==true}
   assertFalse(nodes(automation.rootInActiveWindow).any{it.isVisibleToUser&&it.text?.toString()=="اعتماد الجدول"})
   click("إغلاق المعاينة")
   text("مسودة غير معتمدة")
   assertEquals(schedules,svc.schedules(term.id))
   assertEquals(approved,svc.lectures(base.id));assertEquals(proposed,svc.lectures(draft.id))
   assertEquals(audit,svc.auditLogs())
   svc.approve(competing.id)
   click("معاينة فروق الجدول")
   text("المسودة قديمة؛ انسخ الجدول الحالي");click("حسنًا")
   text("مسودة غير معتمدة")
   assertNull(db.dao().schedule(draft.id)!!.approvedAt)
   click("الرئيسية");text("إدارة الجداول")
  }finally{db.close()}
 }

}
