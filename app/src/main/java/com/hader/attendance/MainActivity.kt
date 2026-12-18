package com.hader.attendance

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.graphics.Color
import android.view.View
import android.view.Gravity
import android.widget.*
import android.provider.OpenableColumns
import java.time.LocalDate
import java.util.concurrent.Executors

private const val OWNERSHIP_PREPARE_EXPORT=81
private const val OWNERSHIP_PREPARE_IMPORT=82
private const val OWNERSHIP_FINALIZATION_IMPORT=83
private const val OWNERSHIP_PEER_TRUST_IMPORT=84
private const val OWNERSHIP_SETTLED_EXPORT=85
private const val OWNERSHIP_FROZEN_RETRY=86
private const val OWNERSHIP_FIRST_COMMIT=87

class MainActivity:Activity(){
 private val worker=Executors.newSingleThreadExecutor()
 private val bluetoothController=lazy{BluetoothAttendance(this,worker)}
 private val bluetoothAttendance by bluetoothController
 private var pendingBluetoothPermission:(()->Unit)?=null
 @Volatile private lateinit var service:Administration
 private lateinit var db:HaderDatabase
 private lateinit var root:LinearLayout
 private lateinit var body:LinearLayout
 private val navy=Color.rgb(18,61,101)
 private var temporalRefresh:(()->Unit)?=null
 private var lastTemporal=""
 private var pendingGrant:String?=null
 private data class AttendanceSyncSave(val actor:String,val token:String)
 private var pendingAttendanceSync:AttendanceSyncSave?=null
 private data class OwnershipFileRequest(val scope:ImportPickerScope,val acceptance:String,val exporting:Boolean)
 private var pendingOwnershipFile:OwnershipFileRequest?=null
 private data class OwnershipNoticeRequest(val scope:ImportPickerScope,val acceptance:String?)
 private var pendingOwnershipNotice:OwnershipNoticeRequest?=null
 private data class OwnershipSave(val scope:ImportPickerScope,val code:Int,val bytes:ByteArray)
 private var pendingOwnershipSave:OwnershipSave?=null
 private data class OwnershipCommitRequest(val scope:ImportPickerScope,val acceptance:String,val receipt:String)
 private var pendingOwnershipCommit:OwnershipCommitRequest?=null
 private var frozenOwnershipSender:String?=null
 private data class CatalogTarget(val kind:DraftKind,val scope:ImportPickerScope,val termId:String?,val scheduleId:String?)
 private var pendingCatalog:CatalogTarget?=null
 private var pendingMappedCatalog:CatalogTarget?=null
 private var pendingStudents:ImportPickerScope?=null
 private var pendingMappedStudents:ImportPickerScope?=null
 private data class SubjectCandidatePicker(val scope:ImportPickerScope,val subject:Subject,val type:String,val mapped:Boolean=false)
 private var pendingSubjectCandidates:SubjectCandidatePicker?=null
 private var pendingImportSummaryExport:ImportSummaryExportRequest?=null
 private var pendingStudentCsvTemplate:StudentCsvTemplateRequest?=null
 private var activeImportErrorPreview:ImportErrorPreview?=null
 private var pendingImportErrorExport:ImportErrorExportRequest?=null
 private val clockReceiver=object:BroadcastReceiver(){override fun onReceive(c:Context,i:Intent){refreshTemporal()}}
 private data class HomeState(val user:User?,val group:String?,val term:AcademicTerm?,val grants:Set<String>,val count:Int?,val canExportTrust:Boolean)
 private var subjectReviewControl:Button?=null
 private var busy=false
  set(value){
   field=value
   subjectReviewControl?.isEnabled=!value
  }
 private val navigation=NavigationState()
 private var displayed:Route?=null
 private var currentScroll:ScrollView?=null
 private var currentList:ListView?=null
 private var restoredPosition=Position()
 private var actorId:String?=null
 private var restoring=false
 private var platformBack:Any?=null
 private data class StudentFormDraft(val route:Route,val actorId:String,val values:List<String>)
 private data class LectureFormDraft(val route:Route,val actor:String,val subjectId:String,val lectureId:String?,val original:List<String>,val values:List<String>,val weekStart:String,val status:Int=-1,val teacherId:String?=null)
 private data class RetainedNav(val actorId:String?,val routes:List<RouteEntry>,val discardedPreview:Boolean,val studentDraft:StudentFormDraft?,val lectureDraft:LectureFormDraft?)
 private var pendingLectureDraft:LectureFormDraft?=null
 private var activeLectureDraft:LectureFormDraft?=null
 private var lectureDraftReader:(()->LectureFormDraft?)?=null
 private var lectureStepDialog:AlertDialog?=null
 private var lectureSavePending=false
 private fun sameLectureRoute(d:LectureFormDraft)=actorId==d.actor&&navigation.current.route==d.route&&d.route.page==Page.SCHEDULE_DETAIL
 private var pendingStudentDraft:StudentFormDraft?=null
 private var studentDraftReader:(()->StudentFormDraft?)?=null
 private var activeFormDialog:AlertDialog?=null
 private class FormSubmission(val dialog:AlertDialog,val edits:List<EditText>){
  var started=false
  fun pending(value:Boolean){
   edits.forEach{it.isEnabled=!value}
   dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled=!value
   dialog.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled=!value
   dialog.setCancelable(!value)
   dialog.setCanceledOnTouchOutside(!value)
  }
 }
 private var formSubmission:FormSubmission?=null
 @Suppress("DEPRECATION")
 override fun onRetainNonConfigurationInstance():Any{
  capturePosition()
  return RetainedNav(actorId,navigation.retainedEntries(),navigation.current.route.page==Page.IMPORT_PREVIEW,
    if(busy)null else studentDraftReader?.invoke(),
    if(lectureSavePending)null else (lectureDraftReader?.invoke()?:activeLectureDraft)?.takeIf{sameLectureRoute(it)})
 }
 private fun capturePosition(){
  if(displayed!=navigation.current.route)return
  val l=currentList
  navigation.remember(Position(currentScroll?.scrollY?:0,l?.firstVisiblePosition?:0,l?.getChildAt(0)?.top?:0))
 }
 override fun onSaveInstanceState(outState:Bundle){
  capturePosition()
  outState.putString("nav.actor",actorId)
  val routes=navigation.safeEntries()
  outState.putInt("nav.count",routes.size)
  routes.forEachIndexed{i,e->
   outState.putBundle("nav."+i,Bundle().apply{
    putString("page",e.route.page.name);putString("term",e.route.term);putString("id",e.route.id)
    putInt("offset",e.route.offset);putInt("scroll",e.position.scroll);putInt("first",e.position.first);putInt("top",e.position.top)
   })
  }
  super.onSaveInstanceState(outState)
 }
 private fun savedEntries(b:Bundle?):List<RouteEntry>{
  if(b==null)return emptyList()
  return try{
   val count=b.getInt("nav.count",0);require(count in 1..32)
   (0 until count).map{i->
    val e=requireNotNull(b.getBundle("nav."+i))
    val route=Route(Page.valueOf(requireNotNull(e.getString("page"))),e.getString("term"),e.getString("id"),offset=e.getInt("offset").coerceIn(0,100000))
    RouteEntry(route,Position(e.getInt("scroll").coerceAtLeast(0),e.getInt("first").coerceAtLeast(0),e.getInt("top")))
   }
  }catch(_:Exception){emptyList()}
 }
 @android.annotation.TargetApi(33)
 private fun registerPlatformBack(){
  val callback=android.window.OnBackInvokedCallback{handleBack()}
  onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,callback)
  platformBack=callback
 }
 @android.annotation.TargetApi(33)
 private fun unregisterPlatformBack(){
  (platformBack as? android.window.OnBackInvokedCallback)?.let{onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it)}
  platformBack=null
 }
 @Suppress("DEPRECATION")
 override fun onBackPressed(){handleBack()}
 private fun handleBack(){
  if(busy)return
  val parent=navigation.previous?.route
  if(parent==null){confirm("هل تريد الخروج من التطبيق؟"){finish()};return}
  leavePreview{renderRoute(parent)}
 }
 private fun leavePreview(action:()->Unit){
  if(busy)return
  if(navigation.current.route.page==Page.IMPORT_PREVIEW)confirm("تجاهل معاينة الاستيراد دون حفظ؟"){action()} else action()
 }
 private fun renderRoute(r:Route){
  when(r.page){
   Page.HOME->home()
   Page.JOIN->join()
   Page.STUDENTS->students(r.query)
   Page.CANDIDATES->candidateDrafts(r.query)
   Page.TEACHERS->teachers(r.query)
   Page.TERMS->terms()
   Page.SUBJECTS->subjects(r.term,r.query)
   Page.ADMINS->admins()
   Page.SCHEDULES->schedules(r.term)
   Page.SCHEDULE_DETAIL->scheduleDetail(requireNotNull(r.term),requireNotNull(r.id))
   Page.TODAY->viewSchedule(true)
   Page.WEEK->viewSchedule(false)
   Page.AUDIT->audit(r.offset)
   Page.IMPORT_HISTORY->importHistory()
   Page.SUBGROUPS->subgroups(requireNotNull(r.term))
   Page.SUBGROUP_MEMBERS->subgroupMembers(requireNotNull(r.term),requireNotNull(r.id))
   Page.SUBJECT_MEMBERS->subjectMembers(requireNotNull(r.term),requireNotNull(r.id))
   Page.SUBJECT_TEACHERS->subjectTeachers(requireNotNull(r.term),requireNotNull(r.id))
   Page.ROOMS->rooms()
   Page.ATTENDANCE->attendance(requireNotNull(r.id),r.query)
   Page.ATTENDANCE_ARCHIVE->attendanceArchive(r.query)
   Page.IMPORT_PREVIEW->students()
  }
 }
 private fun mayRestore(r:Route,u:User?):Boolean{
  if(u==null)return r.page==Page.HOME||r.page==Page.JOIN
  if(r.term!=null&&service.terms().none{it.id==r.term})return false
  return when(r.page){
   Page.HOME,Page.TODAY,Page.WEEK,Page.ATTENDANCE_ARCHIVE->true
   Page.ATTENDANCE->r.id?.let(service::canManageAttendance)==true
   Page.JOIN,Page.IMPORT_PREVIEW->false
   Page.TERMS,Page.ADMINS,Page.AUDIT,Page.IMPORT_HISTORY,Page.SUBGROUPS,Page.SUBGROUP_MEMBERS,Page.SUBJECT_MEMBERS,Page.SUBJECT_TEACHERS,Page.ROOMS->u.role==Rules.OWNER
   Page.STUDENTS,Page.CANDIDATES->service.canManage("STUDENTS")
   Page.TEACHERS->service.canManage("TEACHERS")
   Page.SUBJECTS->u.role==Rules.TEACHER||service.canManage("SUBJECTS")
   Page.SCHEDULES->service.canManage("SCHEDULES")
   Page.SCHEDULE_DETAIL->service.canManage("SCHEDULES")&&r.term!=null&&r.id!=null&&service.schedules(r.term).any{it.id==r.id}
  }
 }
 private val prefs by lazy{getSharedPreferences("enrollment",MODE_PRIVATE)}
 override fun onCreate(savedInstanceState:Bundle?){
  super.onCreate(savedInstanceState)
  screen("حاضر | HADER",Route(Page.HOME));note("جاري فتح قاعدة البيانات المحلية")
  @Suppress("DEPRECATION")
  val retained=lastNonConfigurationInstance as? RetainedNav
  val saved=retained?.routes?:savedEntries(savedInstanceState)
  val savedActor=if(retained!=null)retained.actorId else savedInstanceState?.getString("nav.actor")
  work({
   db=HaderDatabase.open(this);service=Administration(db,DeviceIdentity())
   val frozenSender=service.committedOwnershipSenderId()
   val u=if(frozenSender!=null)null else service.actor()
   val allowed=frozenSender==null&&saved.isNotEmpty()&&savedActor==u?.id&&saved.all{mayRestore(it.route,u)}
   Triple(frozenSender,u,if(allowed)saved else emptyList())
  }){(frozenSender,u,entries)->
   actorId=u?.id
   if(frozenSender!=null){
    frozenOwnershipSender=frozenSender
    screen("نقل المسؤولية",Route(Page.HOME))
    note("تم تثبيت قرار نقل المسؤولية على هذا الجهاز. صلاحيات المندوب السابق مجمّدة.")
    button("إعادة حفظ ملف تأكيد النقل"){retryFrozenOwnershipFile(frozenSender)}
    return@work
   }
   if(entries.isEmpty())home()
   else{
    try{
     navigation.restore(entries,inMemory=retained!=null);displayed=null;restoring=true
      pendingStudentDraft=retained?.studentDraft?.takeIf{it.actorId==u?.id&&it.route==navigation.current.route&&it.route.page==Page.STUDENTS}
      pendingLectureDraft=retained?.lectureDraft?.takeIf{it.actor==u?.id&&sameLectureRoute(it)}
      renderRoute(navigation.current.route)
     if(retained?.discardedPreview==true)Toast.makeText(this,"لم تُحفظ معاينة الاستيراد؛ اختر الملف مجددًا",Toast.LENGTH_LONG).show()
    }
    catch(_:Exception){pendingStudentDraft=null;pendingLectureDraft=null;restoring=false;home()}
   }
  }
 }
 override fun onStart(){super.onStart()
  if(Build.VERSION.SDK_INT>=33)registerPlatformBack()
  val f=IntentFilter().apply{addAction(Intent.ACTION_DATE_CHANGED);addAction(Intent.ACTION_TIME_CHANGED);addAction(Intent.ACTION_TIMEZONE_CHANGED)}
  if(Build.VERSION.SDK_INT>=33)registerReceiver(clockReceiver,f,Context.RECEIVER_NOT_EXPORTED)else registerReceiver(clockReceiver,f)
 }
 override fun onStop(){if(bluetoothController.isInitialized())bluetoothAttendance.close();if(Build.VERSION.SDK_INT>=33)unregisterPlatformBack();unregisterReceiver(clockReceiver);super.onStop()}
 override fun onResume(){super.onResume();refreshTemporal()}
 private fun refreshTemporal(){
  val t=LocalDate.now().toString()+"|"+java.time.ZoneId.systemDefault().id
  if(lastTemporal!=t){lastTemporal=t;if(!busy)temporalRefresh?.invoke()}
 }
 override fun onDestroy(){activeFormDialog?.dismiss();lectureStepDialog?.dismiss();studentDraftReader=null;pendingStudentDraft=null;lectureDraftReader=null;activeLectureDraft=null;pendingLectureDraft=null;worker.execute{if(::db.isInitialized)db.close()};worker.shutdown();super.onDestroy()}
 private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
 private fun screen(title:String,route:Route){
  if(bluetoothController.isInitialized()&&navigation.current.route.page==Page.ATTENDANCE&&route.page!=Page.ATTENDANCE)bluetoothAttendance.close()
  activeLectureDraft=null;lectureDraftReader=null
  activeImportErrorPreview=null
  subjectReviewControl=null
  capturePosition()
  val entry=navigation.visit(route);displayed=route;restoredPosition=entry.position;restoring=false
  currentList=null
  temporalRefresh=null
  root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;layoutDirection=View.LAYOUT_DIRECTION_RTL;setPadding(dp(16),dp(16),dp(16),dp(12));fitsSystemWindows=true}
  val heading=TextView(this).apply{text=title;textSize=24f;setTextColor(Color.WHITE);setBackgroundColor(navy);gravity=Gravity.CENTER;setPadding(dp(12),dp(16),dp(12),dp(16))}
  root.addView(heading)
  if(route.page!=Page.HOME){
   val bar=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
   bar.addView(Button(this).apply{text="رجوع";setOnClickListener{handleBack()}},LinearLayout.LayoutParams(0,-2,1f))
   bar.addView(Button(this).apply{text="الرئيسية";setOnClickListener{leavePreview{home()}}},LinearLayout.LayoutParams(0,-2,1f))
   root.addView(bar)
  }
  val scroll=ScrollView(this);currentScroll=scroll;body=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;layoutDirection=View.LAYOUT_DIRECTION_RTL}
  scroll.addView(body);root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f));setContentView(root)
  val y=entry.position.scroll
  scroll.post{if(currentScroll===scroll)scroll.scrollTo(0,y)}
 }
 private fun note(s:String){body.addView(TextView(this).apply{text=s;textSize=16f;setPadding(dp(4),dp(8),dp(4),dp(8));setTextIsSelectable(true)})}
 private fun button(text:String,reflectSubjectReviewBusy:Boolean=false,click:()->Unit){body.addView(Button(this).apply{
  this.text=text;isAllCaps=false
  if(reflectSubjectReviewBusy){subjectReviewControl=this;isEnabled=!busy}
  setOnClickListener{if(!busy)click()}
 })}
 private fun error(e:Throwable){if(!isFinishing)AlertDialog.Builder(this).setTitle("تعذر التنفيذ").setMessage(if(e is IllegalArgumentException||e is IllegalStateException)e.message?:"بيانات غير صالحة" else "تحقق من البيانات أو الملف ثم أعد المحاولة").setPositiveButton("حسنًا",null).show()}
 private fun <T> work(task:()->T,done:(T)->Unit){
  if(busy)return;busy=true
  // Only work started directly by this submit owns the form's dismissal.
  val submission=formSubmission
  if(submission!=null){submission.started=true;submission.pending(true);formSubmission=null}
  worker.execute{try{
   val result=task();runOnUiThread{busy=false;if(!isFinishing&&!isDestroyed){submission?.dialog?.dismiss();done(result)}}
  }catch(e:Exception){runOnUiThread{busy=false;if(!isFinishing&&!isDestroyed){
   submission?.takeIf{it.dialog.isShowing}?.let{it.started=false;it.pending(false)}
   if(restoring){pendingStudentDraft=null;pendingLectureDraft=null;restoring=false;home()}else error(e)
  }}}}
 }
 private fun form(title:String,fields:List<Pair<String,String>>,original:List<String> = fields.map{it.second},retainStudent:Boolean=false,captureLecture:((List<String>)->LectureFormDraft)?=null,done:(List<String>)->Unit){
  val layout=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(8),dp(20),dp(8))}
  val edits=fields.map{(hint,value)->EditText(this).apply{this.hint=hint;setText(value);maxLines=3;layoutDirection=View.LAYOUT_DIRECTION_RTL;isSaveEnabled=false}.also{layout.addView(it)}}
  val scroll=ScrollView(this).apply{addView(layout)}
  val dialog=AlertDialog.Builder(this).setTitle(title).setView(scroll).setPositiveButton("حفظ",null).setNegativeButton("إلغاء",null).create()
  val route=navigation.current.route
  val actor=actorId
  val submission=FormSubmission(dialog,edits)
  fun abandon(){
   val draft=edits.map{it.text.toString()}
   if(draft==original)return
   AlertDialog.Builder(this).setMessage("تجاهل التعديلات غير المحفوظة؟")
    .setPositiveButton("تجاهل",null).setNegativeButton("متابعة التحرير"){_,_->form(title,fields.mapIndexed{i,f->f.first to draft[i]},original,retainStudent,captureLecture,done)}
    .setOnCancelListener{form(title,fields.mapIndexed{i,f->f.first to draft[i]},original,retainStudent,captureLecture,done)}.show()
  }
  activeFormDialog=dialog
  studentDraftReader=if(retainStudent&&actor!=null&&route.page==Page.STUDENTS){
   {if(dialog.isShowing&&navigation.current.route==route&&actorId==actor)StudentFormDraft(route,actor,edits.map{it.text.toString()})else null}
  }else null
  lectureDraftReader=captureLecture?.let{capture->{if(dialog.isShowing)capture(edits.map{it.text.toString()}).takeIf{sameLectureRoute(it)}else null}}
  dialog.setOnDismissListener{if(activeFormDialog===dialog){activeFormDialog=null;studentDraftReader=null;lectureDraftReader=null}}
  dialog.setOnCancelListener{abandon()}
  dialog.show()
  dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
   if(!busy&&!submission.started){
    formSubmission=submission
    try{done(edits.map{it.text.toString()});if(!submission.started)dialog.dismiss()}
    catch(e:Exception){if(dialog.isShowing)submission.pending(false);error(e)}
    finally{formSubmission=null}
   }
  }
  dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener{if(!busy){dialog.dismiss();abandon()}}
 }
 private fun addStudentForm(values:List<String> = listOf("","")){
  form("طالب جديد",listOf("الاسم الكامل" to values[0],"الرقم الجامعي" to values[1]),original=listOf("",""),retainStudent=true){v->
   work({service.addStudent(v[0],v[1])}){students()}
  }
 }
 private fun confirm(message:String,done:()->Unit){AlertDialog.Builder(this).setMessage(message).setPositiveButton("تأكيد"){_,_->done()}.setNegativeButton("إلغاء",null).show()}
 private fun choose(title:String,labels:List<String>,done:(Int)->Unit){if(labels.isEmpty()){Toast.makeText(this,"لا توجد بيانات",Toast.LENGTH_SHORT).show();return};AlertDialog.Builder(this).setTitle(title).setItems(labels.toTypedArray()){_,i->done(i)}.setNegativeButton("إلغاء",null).show()}
 private fun showText(title:String,value:String){AlertDialog.Builder(this).setTitle(title).setMessage(value).setPositiveButton("نسخ"){_,_->(getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("HADER",value))}.setNegativeButton("إغلاق",null).show()}
 private fun listRows(labels:List<String>,click:(Int)->Unit){
  val lv=ListView(this).apply{adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_list_item_1,labels);setOnItemClickListener{_,_,i,_->if(!busy)click(i)};isNestedScrollingEnabled=true}
  body.addView(lv,LinearLayout.LayoutParams(-1,dp(minOf(400,maxOf(56,labels.size*56)))))
  currentList=lv
  val pos=restoredPosition
  if(labels.isNotEmpty())lv.post{if(currentList===lv)lv.setSelectionFromTop(pos.first.coerceIn(0,labels.lastIndex),pos.top)}
 }
 private fun home():Unit=work({val u=service.actor();val grants=if(u==null)emptySet() else Rules.permissions.filter{service.canManage(it)}.toSet();HomeState(u,u?.let{service.groupName()},u?.let{service.activeTerm()},grants,if("STUDENTS" in grants)service.studentCount() else null,u?.role==Rules.OWNER&&service.hasPeerOwnershipNotice(this))}){(u,g,t,grants,count,canExportTrust)->
  actorId=u?.id;screen("حاضر | HADER",Route(Page.HOME));temporalRefresh={home()};note("الإصدار "+BuildConfig.VERSION_NAME+" • يعمل دون إنترنت")
  prefs.edit().putBoolean("owner",u?.role==Rules.OWNER).apply()
  if(u==null){
   button("إنشاء مجموعة دراسية جديدة"){form("إنشاء مجموعة",listOf("اسم المجموعة" to "","اسم المندوب" to "")){v->work({service.createGroup(v[0],v[1])}){home()}}}
   button("الانضمام إلى مجموعة موجودة"){join()}
   button("استعادة نسخة المندوب"){chooseDatabaseBackup(true)}
  }else{
   note("المجموعة: "+g+"\nالحساب: "+u.name+"\n"+when(u.role){Rules.OWNER->"المندوب الرئيسي";Rules.DEPUTY->"مسؤول مفوض";Rules.STUDENT->"طالب";else->"دكتور"})
   note("الفصل النشط: "+(t?.name?:"غير محدد")+"\nالتاريخ: "+LocalDate.now())
   if(count!=null)note("عدد الطلاب: "+count)
   if("STUDENTS" in grants)button("إدارة الطلاب"){students()}
   if("TEACHERS" in grants)button("إدارة الدكاترة"){teachers()}
   if("SUBJECTS" in grants)button("إدارة المواد"){subjects()}
   if("SCHEDULES" in grants)button("إدارة الجداول"){schedules()}
   if(u.role==Rules.DEPUTY){
    button("قبول عرض نقل المسؤولية"){form("عرض المندوب الموقع",listOf("نص العرض" to "")){v->
     work({service.signTransferAcceptance(v[0],prepareRecipient=true)}){
      showText("إثبات القبول — احتفظ بالنص وأرسله للمندوب",it)
     }
    }}
    button("استلام ملف تجهيز نقل المسؤولية"){ownershipFile(false)}
    button("استلام تأكيد نقل المسؤولية"){receiveOwnershipFinalization()}
    button("تسجيل إلغاء نقل المسؤولية"){receiveOwnershipCancellation(u.id)}
   }
   if(u.role!=Rules.OWNER)button("تحديث هوية المندوب من ملف موقّع"){receivePeerTrust()}
   if(u.role==Rules.OWNER){
    if(canExportTrust)button("حفظ إشعار هوية المندوب الجديد"){saveSettledOwnershipNotice(u.id)}
    button("الفصول الدراسية"){terms()};button("إدارة المسؤولين"){admins()};button("سجل العمليات"){audit()};button("سجل الاستيراد"){importHistory()};button("إدارة القاعات"){rooms()}
    button("إعدادات البرنامج والمستوى"){work({service.groupConfiguration()}){g->
     form("إعدادات المجموعة",listOf("البرنامج" to g.program.orEmpty(),"المستوى" to g.level.orEmpty())){v->work({service.setGroupConfiguration(v[0],v[1])}){home()}}
    }}
    button("نسخ احتياطي واستعادة"){choose("بيانات حاضر",listOf("حفظ نسخة مشفّرة","استعادة نسخة المندوب")){i->chooseDatabaseBackup(i==1)}}
    button("الإعدادات وبصمة المندوب"){work({service.ownerFingerprint()}){showText("بصمة المندوب — تحقق منها مباشرة",it)}}
    FridayReminder.schedule(this)
    if(android.os.Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED&&!prefs.getBoolean("asked",false)){
     prefs.edit().putBoolean("asked",true).apply();requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),19)
    }
   }
   if(u.role==Rules.STUDENT){
    button("بياناتي وحالة الجهاز"){work({service.myStudent() to service.bindingStatus(u.id)}){(s,b)->showText("بياناتي",(s?.name?:"")+"\n"+(s?.universityId?:"")+"\n"+if(b)"الجهاز مرتبط محليًا" else "غير مرتبط")}}
    button("إثبات الحضور عبر البلوتوث"){findBluetoothAttendance()}
    button("تقديم إثبات حضور"){readExchange("تحدي الحضور"){value->
     work({service.respondToAttendance(value)}){showExchange("قدّم الإثبات للمندوب لتسجيل الحضور",it)}
    }}
   }
   if(u.role==Rules.TEACHER)button("المواد المرتبطة بي"){subjects()}
   if(u.role!=Rules.DEPUTY||Rules.ATTENDANCE in grants)button("سجل الحضور والتقارير"){attendanceArchive()}
   if(u.role==Rules.TEACHER||u.role==Rules.DEPUTY&&Rules.ATTENDANCE in grants)button("استلام ملف الحضور المشفّر"){receiveAttendanceSync()}
   if(u.role==Rules.STUDENT)button("استلام إيصال الحضور"){readExchange("الإيصال الموقّع"){token->
    work({service.importAttendanceReceipt(token)}){attendanceArchive()}
   }}
   button("محاضرات اليوم"){viewSchedule(true)};button("الجدول الأسبوعي"){viewSchedule(false)}
   if(u.role!=Rules.OWNER){
    button("استلام إلغاء ارتباط الجهاز"){readExchange("إلغاء ارتباط الجهاز"){value->
     confirm("التحقق من الإشعار وتطبيق الإلغاء على هذا الجهاز؟"){work({service.applyMyDeviceRevocation(value)}){home()}}
    }}
    note("بيانات التسجيل لقطة أولية؛ يمكن تطبيق إشعار إلغاء موقّع على هذا الجهاز.")
   }
  }
 }
 private data class DatabaseBackupRequest(val actor:String?,val restore:Boolean)
 private var pendingDatabaseBackup:DatabaseBackupRequest?=null
 private fun chooseDatabaseBackup(restore:Boolean){
  val request=DatabaseBackupRequest(actorId,restore)
  val intent=Intent(if(restore)Intent.ACTION_OPEN_DOCUMENT else Intent.ACTION_CREATE_DOCUMENT).apply{
   type=if(restore)"*/*" else "application/octet-stream"
   addCategory(Intent.CATEGORY_OPENABLE)
   if(!restore)putExtra(Intent.EXTRA_TITLE,"HADER-backup.hader")
  }
  pendingDatabaseBackup=request
  try{startActivityForResult(intent,71)}catch(e:Exception){pendingDatabaseBackup=null;error(e)}
 }
 private fun databaseBackupPassword(request:DatabaseBackupRequest,uri:android.net.Uri){
  val pass=EditText(this).apply{
   inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
   hint="12 حرفًا على الأقل"
   isSaveEnabled=false
  }
  val dialog=AlertDialog.Builder(this).setTitle(if(request.restore)"استعادة نسخة مشفّرة" else "احفظ كلمة مرور النسخة")
   .setMessage(if(request.restore)"تُستعاد نسخة موقّعة من هوية المندوب على هذا التثبيت. تُحتفظ قاعدة البيانات الحالية على الجهاز." else "تحتوي النسخة على بيانات المجموعة. يمكن استعادتها بهوية هذا التثبيت وكلمة المرور.")
   .setView(pass).setPositiveButton(if(request.restore)"استعادة" else "حفظ",null).setNegativeButton("إلغاء",null).create()
  dialog.show()
  dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
   if(busy)return@setOnClickListener
   val value=pass.text
   if(value.length !in 12..256){pass.error="أدخل كلمة مرور من 12 إلى 256 حرفًا";return@setOnClickListener}
   val password=CharArray(value.length){value[it]}
   value.clear()
   dialog.dismiss()
   work({
    try{
     val identity=DeviceIdentity()
     if(request.restore){
      if(request.actor!=null)service.authorizeOwner(request.actor) else require(service.actor()==null)
      val bytes=requireNotNull(contentResolver.openInputStream(uri)){"تعذر فتح ملف النسخة"}.use{DatabaseBackup.decrypt(it,password,identity)}
      val startingDb=db
      val startingService=service
      val next=try{DatabaseBackup.stage(this,bytes,identity,request.actor){
       check(db===startingDb&&service===startingService){"تغيّرت قاعدة البيانات أثناء الاستعادة"}
       startingDb.requireCurrentSelection()
       if(request.actor!=null)startingService.authorizeOwner(request.actor) else require(startingService.actor()==null)
      }}finally{bytes.fill(0)}
      val old=db
      db=next
      service=Administration(next,identity)
      old.close()
     }else{
      val actor=requireNotNull(request.actor)
      val snapshot=DatabaseBackup.snapshot(this,db){service.authorizeOwner(actor)}
      val bytes=try{DatabaseBackup.encrypt(snapshot,password,identity)}finally{snapshot.fill(0)}
      requireNotNull(contentResolver.openOutputStream(uri,"wt")){"تعذر فتح وجهة النسخة"}.use{it.write(bytes)}
     }
    }finally{password.fill('\u0000')}
   }){Toast.makeText(this,if(request.restore)"تمت استعادة النسخة" else "تم حفظ النسخة المشفرة",Toast.LENGTH_LONG).show();home()}
  }
 }
 private data class QrRequest(val route:Route,val actorId:String?,val receive:(String)->Unit)
 private var pendingQr:QrRequest?=null
 private fun scanQr(receive:(String)->Unit){
  if(!packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA))return
  pendingQr=QrRequest(navigation.current.route,actorId,receive)
  try{startActivityForResult(Intent(this,QrScannerActivity::class.java),69)}
  catch(e:Exception){pendingQr=null;error(e)}
 }
 private fun showExchange(title:String,value:String){
  val bitmap=QrExchange.bitmap(value)
  if(bitmap==null){showText(title,value);return}
  val image=android.widget.ImageView(this).apply{
   setImageBitmap(bitmap)
   adjustViewBounds=true
   contentDescription="رمز QR"
  }
  AlertDialog.Builder(this).setTitle(title).setView(image)
   .setPositiveButton("نسخ النص"){_,_->showText(title,value)}
   .setNegativeButton("إغلاق",null).show()
 }
 private fun readExchange(title:String,receive:(String)->Unit){
  val paste={form(title,listOf("الصق النص" to "")){receive(it[0])}}
  if(packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA))
   choose(title,listOf("مسح رمز QR","لصق النص")){i->if(i==0)scanQr(receive)else paste()}
  else paste()
 }
 private fun join(){
  screen("الانضمام إلى مجموعة",Route(Page.JOIN))
  note("اطلب تحديًا من المندوب. تحقق من بصمة مفتاحه عبر لقاء مباشر أو قناة موثوقة مستقلة. لا تختَر دورك بنفسك.")
  button("إنشاء إثبات الجهاز"){readExchange("تحدي المندوب"){value->
   work({service.proof(value)}){proof->
    val token=value.trim()
    prefs.edit().putString("challenge",token.split("|")[2]).putString("challengeContext",token).apply()
    showExchange("أرسل الإثبات للمندوب",proof)
   }
  }}
  button("فتح ملف التفويض المشفر"){startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{type="*/*";addCategory(Intent.CATEGORY_OPENABLE)},56)}
  button("قبول تفويض التسجيل"){readExchange("تفويض التسجيل"){token->
   form("تحقق من بصمة المندوب",listOf("SHA-256 من قناة موثوقة" to "")){v->acceptToken(token,v[0])}
  }}
 }
 private fun acceptToken(token:String,fingerprint:String){
  work({service.acceptGrant(token,prefs.getString("challenge","")!!,fingerprint,prefs.getString("challengeContext",null))}){prefs.edit().remove("challenge").remove("challengeContext").apply();home()}
 }
 private fun showGrant(token:String){
  val labels=if(token.length<32000)listOf("حفظ ملف التسجيل المشفر","عرض التفويض أو نسخ النص")else listOf("حفظ ملف التسجيل المشفر")
  choose("تفويض صالح لهذا الجهاز لمدة 10 دقائق",labels){i->
   if(i==0){pendingGrant=token;startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply{type="application/octet-stream";addCategory(Intent.CATEGORY_OPENABLE);putExtra(Intent.EXTRA_TITLE,"HADER-enrollment.hader")},57)}
   else showExchange("التفويض المشفر",token)
  }
 }
 private fun enroll(uid:String):Unit=work({service.deviceLinkState(uid)}){state->
  val actions=when(state){
   "LINKED"->listOf("استبدال الجهاز","إلغاء ارتباط الجهاز")
   "REVOKED"->listOf("استبدال الجهاز")
   else->listOf("ربط الجهاز")
  }
  choose("إدارة ارتباط الجهاز",actions){i->
   if(actions[i]=="إلغاء ارتباط الجهاز"){
    confirm("إلغاء ارتباط الجهاز؟ أرسل إشعار الإلغاء الموقع إلى الجهاز السابق.") {
     work({service.revokeDevice(uid)}){showExchange("إشعار الإلغاء الموقّع",it)}
    }
   }else deviceLink(uid,state!="UNLINKED")
  }
 }
 private fun deviceLink(uid:String,replace:Boolean){
  choose(if(replace)"استبدال الجهاز" else "ربط الجهاز",listOf("إرسال تحدي الربط","قبول إثبات الجهاز")){i->
   if(i==0)work({service.issueDeviceLink(uid,replace)}){showExchange("أرسل تحدي الربط للجهاز",it)}
   else readExchange("إثبات الجهاز"){value->
    confirm(if(replace)"استبدال الجهاز وإلغاء الارتباط السابق؟" else "ربط الجهاز بهذا الحساب؟"){
     work({service.approveDeviceLink(uid,value,replace)}){showGrant(it)}
    }
   }
  }
 }
 private fun students(query:String=""):Unit=work({Triple(service.students(query),service.boundUsers(),service.actor()?.role)}){(items,bound,role)->
  screen("إدارة الطلاب",Route(Page.STUDENTS,query=query));note("عدد النتائج: "+items.size)
  button("بحث بالاسم أو الرقم"){form("بحث",listOf("بحث" to query)){students(it[0])}}
  button("إضافة طالب"){addStudentForm()}
  button("استيراد CSV / XLSX"){pendingStudents=ImportPickerScope(navigation.current.route,actorId);startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{type="*/*";addCategory(Intent.CATEGORY_OPENABLE)},55)}
  button("لصق كشف CSV"){form("كشف الطلاب (CSV)",listOf("الاسم,الرقم الجامعي" to "")){v->
   work({service.prepareStudentReview(v[0].byteInputStream(),"csv")}){renderStudentReview(it)}
  }}
  button("حفظ قالب CSV للطلاب"){chooseStudentTemplateDestination(StudentTemplateFormat.CSV)}
  button("حفظ قالب Excel للطلاب"){chooseStudentTemplateDestination(StudentTemplateFormat.XLSX)}
  button("حفظ قالب PDF للطلاب"){chooseStudentTemplateDestination(StudentTemplateFormat.PDF)}
  button("تعيين أعمدة كشف الطلاب"){chooseStudentMappingSource()}
  button("المرشحون غير المعتمدين"){candidateDrafts()}
  listRows(items.map{it.name+" • "+it.universityId+(if(it.enrollmentScope==StudentEligibility.SUBJECT_ONLY)" • مقيد بمواد" else "")+(if(it.active)"" else " (معطل)")+" • "+(if(role!=Rules.OWNER)"حالة الجهاز غير متزامنة" else if(it.userId in bound)"مرتبط" else "غير مرتبط")}){i->val s=items[i]
   choose(s.name,if(role==Rules.OWNER)listOf("تعديل البيانات","تغيير حالة الحساب","إدارة ارتباط الجهاز","سجل إلغاء الجهاز","المواد المؤهل لها")else listOf("تعديل البيانات","تغيير حالة الحساب","المواد المؤهل لها")){action->when(action){
    0->form("تعديل الطالب",listOf("الاسم" to s.name,"الرقم الجامعي" to s.universityId)){v->work({service.updateStudent(s.id,v[0],v[1],s.active)}){students(query)}}
    1->confirm("تغيير حالة الحساب دون حذف السجلات؟"){work({service.updateStudent(s.id,s.name,s.universityId,!s.active)}){students(query)}}
    2->if(role==Rules.OWNER)enroll(s.userId)else work({service.activeStudentSubjects(s.id)}){showText("المواد المؤهل لها",it.joinToString("\n"){sub->sub.name}.ifEmpty{"لا توجد مواد مؤكدة"})}
    4->work({service.activeStudentSubjects(s.id)}){showText("المواد المؤهل لها",it.joinToString("\n"){sub->sub.name}.ifEmpty{"لا توجد مواد مؤكدة"})}
    3->work({service.signedRevocations(s.userId)}){showText("سجلات الإلغاء الموقعة",it.joinToString("\n\n").ifEmpty{"لا يوجد إلغاء"})}
   }}
  }
  val draft=pendingStudentDraft
  pendingStudentDraft=null
  if(draft!=null&&draft.actorId==actorId&&draft.route==navigation.current.route)addStudentForm(draft.values)
 }
 private fun chooseStudentMappingSource(){
  val route=navigation.current.route
  val actor=actorId
  if(route.page!=Page.STUDENTS||actor==null||pendingMappedStudents!=null)return
  choose("مصدر الكشف لتعيين الأعمدة",listOf("ملف CSV / XLSX","لصق CSV")){index->
   if(index==0){
    pendingMappedStudents=ImportPickerScope(route,actor)
    try{startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{type="*/*";addCategory(Intent.CATEGORY_OPENABLE)},STUDENT_MAPPING_REQUEST)}
    catch(e:Exception){pendingMappedStudents=null;error(e)}
   }else form("كشف الطلاب لتعيين الأعمدة",listOf("الصق CSV مع صف العناوين" to "")){v->
    work({service.prepareStudentMapping(v[0].byteInputStream(),"csv")}){chooseStudentMapping(it,route)}
   }
  }
 }
 private fun chooseStudentMapping(draft:StudentMappingDraft,route:Route){
  fun current()=navigation.current.route==route&&route.page==Page.STUDENTS&&actorId==draft.scope.actorId
  chooseStudentColumns(draft,::current){mapping->
   if(current())work({service.projectStudentMapping(draft,mapping)}){if(current())renderStudentReview(it)}
  }
 }
 private fun chooseSubjectMapping(target:SubjectMappingDraft){
  val route=Route(Page.SUBJECT_MEMBERS,term=target.subject.termId,id=target.subject.id)
  fun current()=navigation.current.route==route&&actorId==target.draft.scope.actorId
  chooseStudentColumns(target.draft,::current){mapping->
   if(current())work({service.projectSubjectMapping(target,mapping)}){if(current())confirmSubjectCandidateRows(it)}
  }
 }
 private fun chooseStudentColumns(draft:StudentMappingDraft,current:()->Boolean,done:(StudentColumnMapping)->Unit){
  if(!current())return
  val columns=draft.headers.indices.filter{StudentColumnMapping.allowed(draft.headers[it])}
  if(columns.isEmpty()){error(IllegalArgumentException("لا توجد أعمدة قابلة للتعيين"));return}
  fun label(i:Int)="عمود "+(i+1)+" • "+draft.headers[i].take(100)
  choose("حدد عمود الاسم الكامل",columns.map(::label)){n->
   val name=columns[n]
   val ids=columns.filter{it!=name}
   if(current())choose("حدد عمود الرقم الجامعي",ids.map(::label)+listOf("لا يوجد عمود رقم جامعي؛ مراجعة يدوية")){i->
    val id=ids.getOrNull(i)
    val mapping=StudentColumnMapping(name,id)
    val idLabel=id?.let(::label)?:"غير موجود؛ لا يمكن حفظ الطالب قبل إدخال رقم صحيح"
    confirm("الاسم: "+label(name)+"\nالرقم الجامعي: "+idLabel+"\nتأكد من الهوية؛ لا تستخدم الدرجات أو أرقام الصفوف. ستفتح معاينة دون حفظ.") {
     if(current())done(mapping)
    }
   }
  }
 }
 private fun chooseStudentTemplateDestination(format:StudentTemplateFormat){
  val route=navigation.current.route
  val expectedActor=actorId
  if(route.page!=Page.STUDENTS||expectedActor==null||pendingStudentCsvTemplate!=null)return
  work({service.studentCsvTemplateScope(expectedActor)}){scope->
   if(navigation.current.route!=route||actorId!=expectedActor||scope.actorId!=expectedActor){
    Toast.makeText(this,"تغير الحساب أو الشاشة؛ أعد حفظ القالب",Toast.LENGTH_LONG).show()
   }else{
    pendingStudentCsvTemplate=StudentCsvTemplateRequest(route,scope,format)
    val intent=Intent(Intent.ACTION_CREATE_DOCUMENT).apply{
     type=format.mime;addCategory(Intent.CATEGORY_OPENABLE)
     putExtra(Intent.EXTRA_TITLE,format.filename)
    }
    try{startActivityForResult(intent,STUDENT_CSV_TEMPLATE_REQUEST)}catch(e:Exception){
     pendingStudentCsvTemplate=null;error(e)
    }
   }
  }
 }
 private fun <T> withStructuredSource(uri:android.net.Uri,consume:(java.io.InputStream,String)->T):T{
  require(uri.scheme==android.content.ContentResolver.SCHEME_CONTENT){"مصدر ملف غير مدعوم"}
  val name=contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{if(it.moveToFirst())it.getString(0)else null}
  return ImportSourceGuard.read(requireNotNull(contentResolver.openInputStream(uri)){"تعذر فتح الملف"},name,contentResolver.getType(uri),consume)
 }
 private fun ownershipFile(exporting:Boolean){
  val scope=ImportPickerScope(navigation.current.route,actorId)
  if(scope.actorId==null||scope.route.page!=(if(exporting)Page.ADMINS else Page.HOME)||pendingOwnershipFile!=null||pendingOwnershipNotice!=null||pendingOwnershipCommit!=null)return
  form(if(exporting)"حفظ ملف النقل المشفّر" else "استلام ملف النقل المشفّر",
   listOf("نص إثبات القبول" to "")){v->
   val acceptance=v[0].trim()
   work({
    require(OwnershipAcceptance.parse(acceptance)?.recipientKey!=null){"ألصق إثبات قبول التجهيز الموقّع"}
    if(exporting)service.authorizeOwnershipPreparation(acceptance)
    Unit
   }){
    if(ImportPickerScope(navigation.current.route,actorId)!=scope||pendingOwnershipFile!=null||pendingOwnershipNotice!=null||pendingOwnershipCommit!=null)return@work
    pendingOwnershipFile=OwnershipFileRequest(scope,acceptance,exporting)
    val picker=Intent(if(exporting)Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT).apply{
     addCategory(Intent.CATEGORY_OPENABLE); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
     type=if(exporting)"application/octet-stream" else "*/*"
     if(exporting){
      addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
      putExtra(Intent.EXTRA_TITLE,"hader-ownership-prepared.hader")
     }
    }
    val openPicker={
     try{startActivityForResult(picker,if(exporting)OWNERSHIP_PREPARE_EXPORT else OWNERSHIP_PREPARE_IMPORT)}
     catch(e:Exception){pendingOwnershipFile=null;error(e)}
    }
    if(exporting)openPicker()
    else{
     pendingOwnershipFile=null
     confirm("بعد استلام الملف المطابق، ستظل البيانات قابلة للعرض، لكن تعديلها سيتوقف حتى إتمام النقل أو تسجيل إلغائه الموقّع."){
      if(!busy&&scope==ImportPickerScope(navigation.current.route,actorId)&&pendingOwnershipFile==null&&
       pendingOwnershipNotice==null&&pendingOwnershipSave==null&&pendingOwnershipCommit==null){
       pendingOwnershipFile=OwnershipFileRequest(scope,acceptance,false)
       openPicker()
      }
     }
    }
   }
  }
 }
 private fun handleOwnershipFile(requestCode:Int,resultCode:Int,uri:android.net.Uri?){
  val request=pendingOwnershipFile
  pendingOwnershipFile=null
  if(resultCode!=RESULT_OK||request==null||busy||
   request.exporting!=(requestCode==OWNERSHIP_PREPARE_EXPORT)||
   request.scope!=ImportPickerScope(navigation.current.route,actorId)||
   uri?.scheme!=android.content.ContentResolver.SCHEME_CONTENT)return
  val expected=request.scope.actorId?:return
  if(request.exporting)work({
   service.exportOwnershipSnapshot(this,request.acceptance,expected){sealed->
    writeVerifiedOwnershipDocument(uri){sealed}
   }
  }){
   if(request.scope==ImportPickerScope(navigation.current.route,actorId))
    showText("تم حفظ ملف التجهيز المشفّر","سلّم الملف للنائب المقصود، واطلب إقرار الاستلام. لم تُنقل الصلاحيات.")
  }else work({
   val bytes=requireNotNull(contentResolver.openInputStream(uri)){"تعذّر فتح الملف"}.use(OwnershipSnapshotWire::read)
   service.stageOwnershipSnapshot(this,bytes,request.acceptance,expected,guardedReceipt=true)
  }){receipt->
   if(request.scope==ImportPickerScope(navigation.current.route,actorId))
    showText("إقرار الاستلام المحمي — أرسله للمندوب",receipt)
  }
 }
 private fun commitOwnershipFile(expected:String){
  val scope=ImportPickerScope(navigation.current.route,actorId)
  if(scope.actorId!=expected||scope.route.page!=Page.ADMINS)return
  form("إتمام نقل المسؤولية",listOf("نص إثبات القبول" to "","إقرار الاستلام المحمي" to "")){v->
   val acceptance=v[0].trim()
   val receipt=v[1].trim()
   require(scope==ImportPickerScope(navigation.current.route,actorId)){"تغيّر الحساب؛ أعد فتح طلب النقل"}
   work({service.stageOwnershipActivation(this,acceptance,receipt,expected,requireGuardedReceipt=true)}){
    if(scope!=ImportPickerScope(navigation.current.route,actorId))return@work
    confirm("اختيار وجهة الملف وحفظه يثبّتان قرار النقل ويوقفان صلاحيات المندوب الحالي. سلّم الملف الموقّع للنائب لإتمام النقل. لا يمكن التراجع بعد التثبيت."){
     if(!busy&&scope==ImportPickerScope(navigation.current.route,actorId)&&pendingOwnershipFile==null&&
      pendingOwnershipNotice==null&&pendingOwnershipSave==null&&pendingOwnershipCommit==null){
      pendingOwnershipCommit=OwnershipCommitRequest(scope,acceptance,receipt)
      try{startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply{
       addCategory(Intent.CATEGORY_OPENABLE);addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
       type="application/octet-stream";putExtra(Intent.EXTRA_TITLE,"hader-ownership-finalization.hader")
      },OWNERSHIP_FIRST_COMMIT)}catch(e:Exception){pendingOwnershipCommit=null;error(e)}
     }
    }
   }
  }
 }

 private fun handleFirstOwnershipCommit(result:Int,uri:android.net.Uri?){
  val request=pendingOwnershipCommit
  pendingOwnershipCommit=null
  if(request==null||result!=RESULT_OK||busy||request.scope!=ImportPickerScope(navigation.current.route,actorId)||
   uri?.scheme!=android.content.ContentResolver.SCHEME_CONTENT)return
  val expected=request.scope.actorId?:return
  work({
   val engine=service
   try{
    engine.authorizeOwner(expected)
    writeVerifiedOwnershipDocument(uri){
     engine.finalizeOwnershipSenderFile(this,request.acceptance,request.receipt,expected)
    }
    true
   }catch(e:Exception){
    if(engine.committedOwnershipSenderId()!=expected)throw e
    false
   }
  }){saved->
   actorId=null
   Toast.makeText(this,if(saved)"حُفظ تأكيد النقل الموقّع" else
    "ثُبّت النقل، لكن لم يُحفظ الملف. استخدم إعادة حفظ ملف تأكيد النقل.",Toast.LENGTH_LONG).show()
   recreate()
  }
 }

 private fun writeVerifiedOwnershipDocument(uri:android.net.Uri,payload:()->ByteArray){
  writeVerifiedDocument({contentResolver.openOutputStream(uri,"wt")},
   {contentResolver.openInputStream(uri)},payload)
 }

 private fun saveSettledOwnershipNotice(expected:String){
  val scope=ImportPickerScope(navigation.current.route,actorId)
  if(scope.actorId!=expected||scope.route.page!=Page.HOME||pendingOwnershipSave!=null)return
  work({service.exportPeerOwnershipTrust(this,expected)}){bytes->
   chooseOwnershipSave(scope,OWNERSHIP_SETTLED_EXPORT,"hader-owner-notice.hader",bytes)
  }
 }
 private fun retryFrozenOwnershipFile(expected:String){
  val scope=ImportPickerScope(navigation.current.route,actorId)
  if(frozenOwnershipSender!=expected||scope.actorId!=null||scope.route.page!=Page.HOME||pendingOwnershipSave!=null)return
  form("إعادة حفظ التأكيد السابق",listOf("نص إثبات القبول" to "","إقرار استلام النائب" to "")){values->
   work({service.reexportCommittedOwnershipFile(this,values[0].trim(),values[1].trim(),expected)}){bytes->
    chooseOwnershipSave(scope,OWNERSHIP_FROZEN_RETRY,"hader-ownership-finalization.hader",bytes)
   }
  }
 }
 private fun chooseOwnershipSave(scope:ImportPickerScope,code:Int,name:String,bytes:ByteArray){
  if(busy||scope!=ImportPickerScope(navigation.current.route,actorId)||
   pendingOwnershipSave!=null||pendingOwnershipFile!=null||pendingOwnershipNotice!=null||pendingOwnershipCommit!=null)return
  pendingOwnershipSave=OwnershipSave(scope,code,bytes)
  try{
   startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply{
    addCategory(Intent.CATEGORY_OPENABLE);addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    type="application/octet-stream";putExtra(Intent.EXTRA_TITLE,name)
   },code)
  }catch(e:Exception){pendingOwnershipSave=null;error(e)}
 }
 private fun handleOwnershipSave(code:Int,result:Int,uri:android.net.Uri?){
  val request=pendingOwnershipSave?:return
  if(request.code!=code)return
  pendingOwnershipSave=null
  if(result!=RESULT_OK||busy||request.scope!=ImportPickerScope(navigation.current.route,actorId)||
   uri?.scheme!=android.content.ContentResolver.SCHEME_CONTENT)return
  val expectedFrozen=frozenOwnershipSender
  work({
   if(code==OWNERSHIP_FROZEN_RETRY){
    require(expectedFrozen!=null&&expectedFrozen==service.committedOwnershipSenderId())
   }else{
    service.authorizeOwner(requireNotNull(request.scope.actorId))
    require(service.hasPeerOwnershipNotice(this))
   }
   writeVerifiedOwnershipDocument(uri){request.bytes}
  }){
   if(request.scope==ImportPickerScope(navigation.current.route,actorId))
    Toast.makeText(this,"تم حفظ الملف الموقّع",Toast.LENGTH_LONG).show()
  }
 }
 private fun receiveOwnershipCancellation(expected:String){
  val scope=ImportPickerScope(navigation.current.route,actorId)
  if(scope.actorId!=expected||scope.route.page!=Page.HOME)return
  form("إلغاء النقل على جهاز النائب",listOf("نص إثبات القبول" to "","إقرار استلام النائب" to "",
   "إثبات الإلغاء الموقّع من المندوب" to "")){values->
   require(scope==ImportPickerScope(navigation.current.route,actorId)){"تغيّر الحساب؛ أعد فتح نموذج الإلغاء"}
   work({service.recordOwnershipCancellation(this,values[0].trim(),values[1].trim(),values[2].trim(),expected)}){
    if(scope==ImportPickerScope(navigation.current.route,actorId))
     AlertDialog.Builder(this).setTitle("حُفظ إلغاء النقل").setMessage(
      "لا يمكن تفعيل هذا العرض مرة أخرى. لم تتغيّر بيانات الحضور أو صلاحيات الحساب.").setPositiveButton("حسنًا",null).show()
   }
  }
 }
 private fun showOwnershipCancellation(expected:String){
  val scope=ImportPickerScope(navigation.current.route,actorId)
  if(scope.actorId!=expected||scope.route.page!=Page.ADMINS)return
  form("إثبات إلغاء عرض سابق",listOf("نص إثبات القبول" to "","إقرار استلام النائب" to "")){values->
   require(scope==ImportPickerScope(navigation.current.route,actorId)){"تغيّر الحساب؛ أعد فتح نموذج الإلغاء"}
   work({service.exportOwnershipCancellation(this,values[0].trim(),values[1].trim(),expected)}){wire->
    if(scope==ImportPickerScope(navigation.current.route,actorId))
     showText("إثبات الإلغاء الموقّع — سلّمه للنائب المعني",wire)
   }
  }
 }
 private fun receiveOwnershipFinalization(){
  val scope=ImportPickerScope(navigation.current.route,actorId)
  if(scope.actorId==null||scope.route.page!=Page.HOME||pendingOwnershipFile!=null||pendingOwnershipNotice!=null||pendingOwnershipCommit!=null)return
  form("استلام تأكيد نقل المسؤولية",listOf("نص إثبات القبول" to "")){values->
   val acceptance=values[0].trim()
   work({
    require(OwnershipAcceptance.parse(acceptance)?.recipientKey!=null){"ألصق إثبات قبول التجهيز الموقّع"}
   }){
    chooseOwnershipNotice(scope,acceptance)
   }
  }
 }
 private fun receivePeerTrust(){
  val scope=ImportPickerScope(navigation.current.route,actorId)
  if(scope.actorId==null||scope.route.page!=Page.HOME||pendingOwnershipFile!=null||pendingOwnershipNotice!=null||pendingOwnershipCommit!=null)return
  confirm("اختر الإشعار الموقّع الذي استلمته من المندوب الجديد. إذا صحّ التوقيع، ستُحدَّث هوية المندوب فقط."){
   chooseOwnershipNotice(scope,null)
  }
 }
 private fun chooseOwnershipNotice(scope:ImportPickerScope,acceptance:String?){
  if(busy||scope!=ImportPickerScope(navigation.current.route,actorId)||
   pendingOwnershipFile!=null||pendingOwnershipNotice!=null||pendingOwnershipCommit!=null)return
  pendingOwnershipNotice=OwnershipNoticeRequest(scope,acceptance)
  try{
   startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{
    addCategory(Intent.CATEGORY_OPENABLE);addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);type="*/*"
   },if(acceptance==null)OWNERSHIP_PEER_TRUST_IMPORT else OWNERSHIP_FINALIZATION_IMPORT)
  }catch(e:Exception){pendingOwnershipNotice=null;error(e)}
 }
 private fun handleOwnershipNotice(code:Int,result:Int,uri:android.net.Uri?){
  val request=pendingOwnershipNotice?:return
  if(code!=(if(request.acceptance==null)OWNERSHIP_PEER_TRUST_IMPORT else OWNERSHIP_FINALIZATION_IMPORT))return
  pendingOwnershipNotice=null
  if(result!=RESULT_OK||busy||request.scope!=ImportPickerScope(navigation.current.route,actorId)||
   uri?.scheme!=android.content.ContentResolver.SCHEME_CONTENT)return
  val expected=request.scope.actorId?:return
  val finalization=request.acceptance!=null
  work({
   requireNotNull(contentResolver.openInputStream(uri)){"تعذّر فتح الملف"}.use{input->
    val acceptance=request.acceptance
    if(acceptance!=null)service.stageCommittedOwnershipFile(this,acceptance,input,expected)
    else service.applyPeerOwnershipTrust(input,expected)
   }
  }){
   if(request.scope!=ImportPickerScope(navigation.current.route,actorId))return@work
   if(finalization){
    // The signed journal is durable. Reopen via the normal database selector to complete adoption.
    actorId=null
    screen("نقل المسؤولية",Route(Page.HOME));note("جاري التحقق من قاعدة المجموعة المستلمة")
    recreate()
   }else{
    Toast.makeText(this,"تم تحديث هوية المندوب دون تغيير حسابك",Toast.LENGTH_LONG).show()
    home()
   }
  }
 }
 @Deprecated("Android activity result API")
 override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
  super.onActivityResult(requestCode,resultCode,data)
  if(requestCode==OWNERSHIP_FIRST_COMMIT){
   handleFirstOwnershipCommit(resultCode,data?.data)
   return
  }
  if(requestCode==OWNERSHIP_SETTLED_EXPORT||requestCode==OWNERSHIP_FROZEN_RETRY){
   handleOwnershipSave(requestCode,resultCode,data?.data)
   return
  }
  if(requestCode==OWNERSHIP_FINALIZATION_IMPORT||requestCode==OWNERSHIP_PEER_TRUST_IMPORT){
   handleOwnershipNotice(requestCode,resultCode,data?.data)
   return
  }
  if(requestCode==OWNERSHIP_PREPARE_EXPORT||requestCode==OWNERSHIP_PREPARE_IMPORT){
   handleOwnershipFile(requestCode,resultCode,data?.data)
   return
  }
  if(requestCode==73||requestCode==74){
   val uri=data?.data
   val outgoing=pendingAttendanceSync
   if(requestCode==73)pendingAttendanceSync=null
   if(resultCode==RESULT_OK&&uri?.scheme==android.content.ContentResolver.SCHEME_CONTENT){
    if(requestCode==73&&outgoing!=null&&outgoing.actor==actorId)work({
     service.authorizeOwner(outgoing.actor)
     requireNotNull(contentResolver.openOutputStream(uri,"wt")){"تعذر فتح وجهة المزامنة"}.use{it.write(outgoing.token.toByteArray(Charsets.UTF_8))}
    }){Toast.makeText(this,"تم حفظ ملف الحضور المشفّر",Toast.LENGTH_LONG).show()}
    if(requestCode==74)work({
     val request=requireNotNull(prefs.getString("attendanceSyncRequest",null)){"أنشئ طلب مزامنة من المحاضرة أولًا"}
     service.importAttendanceSync(readWireFile(uri),request)
    }){count->
     prefs.edit().remove("attendanceSyncRequest").apply()
     Toast.makeText(this,"تم استلام "+count+" سجل حضور",Toast.LENGTH_LONG).show();attendanceArchive()
    }
   }
   return
  }
  if(requestCode==71){
   val request=pendingDatabaseBackup
   pendingDatabaseBackup=null
   val uri=data?.data
   if(resultCode==RESULT_OK&&request!=null&&uri?.scheme==android.content.ContentResolver.SCHEME_CONTENT&&request.actor==actorId&&navigation.current.route.page==Page.HOME)
    databaseBackupPassword(request,uri)
   return
  }
  if(requestCode==70){
   val request=pendingAttendanceExport
   pendingAttendanceExport=null
   val uri=data?.data
   if(resultCode==RESULT_OK&&request!=null&&uri?.scheme==android.content.ContentResolver.SCHEME_CONTENT&&
    request.actor==actorId&&request.route==navigation.current.route){
    work({
     val report=service.attendanceReport(requireNotNull(request.route.id),request.actor,request.status,request.route.query)
     val bytes=if(request.pdf)AttendanceReportExport.pdf(report) else AttendanceReportExport.csv(report)
     requireNotNull(contentResolver.openOutputStream(uri,"wt")){"تعذر فتح وجهة التقرير"}.use{it.write(bytes)}
    }){Toast.makeText(this,"تم حفظ تقرير الحضور",Toast.LENGTH_LONG).show()}
   }
   return
  }
  if(requestCode==69){
   val request=pendingQr
   pendingQr=null
   if(resultCode==RESULT_OK&&request!=null&&request.actorId==actorId&&request.route==navigation.current.route)
    data?.getStringExtra(QrExchange.RESULT)?.let(request.receive)
   return
  }
  if(requestCode==STUDENT_CSV_TEMPLATE_REQUEST){
   val request=pendingStudentCsvTemplate
   pendingStudentCsvTemplate=null
   val uri=data?.data?.takeIf{it.scheme==android.content.ContentResolver.SCHEME_CONTENT}
   val current=ImportPickerScope(navigation.current.route,actorId)
   when(decideStudentCsvTemplateResult(resultCode==RESULT_OK,uri!=null,busy,request,current)){
    ImportPickerDecision.IGNORE->return
    ImportPickerDecision.RETRY->{
     Toast.makeText(this,"لم يُحفظ القالب؛ افتح شاشة الطلاب وأعد المحاولة",Toast.LENGTH_LONG).show()
     return
    }
    ImportPickerDecision.OPEN->Unit
   }
   val selected=requireNotNull(request)
   val destination=requireNotNull(uri)
   work({
    val bytes=service.studentCsvTemplateBytes(selected.scope,selected.format)
    if(selected.format==StudentTemplateFormat.PDF){
     writeVerifiedStudentPdf(bytes,{contentResolver.openOutputStream(destination,"wt")},
      {contentResolver.openInputStream(destination)})
    }else{
     requireNotNull(contentResolver.openOutputStream(destination,"wt")){"تعذر فتح وجهة حفظ القالب"}.use{
      it.write(bytes);it.flush()
     }
    }
   }){
    Toast.makeText(this,selected.format.savedMessage,Toast.LENGTH_LONG).show()
   }
   return
  }
  if(requestCode==59){
   val pending=pendingImportSummaryExport
   pendingImportSummaryExport=null
   val uri=data?.data
   when(decideImportSummaryExportResult(resultCode==RESULT_OK,uri!=null,busy,pending,navigation.current.route,actorId)){
    ImportSummaryExportDecision.IGNORE->return
    ImportSummaryExportDecision.RETRY->{
     Toast.makeText(this,"تعذر إتمام التصدير؛ افتح سجل الاستيراد وابدأ من جديد",Toast.LENGTH_LONG).show()
     return
    }
    ImportSummaryExportDecision.WRITE->Unit
   }
   val request=requireNotNull(pending)
   val destination=requireNotNull(uri)
   work({
    val returnedScope=service.importHistoryExportScope(request.scope.actorId)
    require(returnedScope==request.scope){"تغيرت صلاحية المالك أو المجموعة؛ أعد التصدير"}
    writeRedactedImportSummary(
     prepare={service.redactedImportHistoryCsv(request.scope)},
     openDestination={contentResolver.openOutputStream(destination,"wt")}
    )
   }){
    Toast.makeText(this,"تم حفظ ملخص الاستيراد المنقح",Toast.LENGTH_LONG).show()
   }
   return
  }
  if(requestCode==IMPORT_ERROR_EXPORT_REQUEST){
   val pending=pendingImportErrorExport
   pendingImportErrorExport=null
   val uri=data?.data?.takeIf{it.scheme==android.content.ContentResolver.SCHEME_CONTENT}
   when(decideImportErrorExportResult(resultCode==RESULT_OK,uri!=null,busy,pending,activeImportErrorPreview,navigation.current.route,actorId)){
    ImportPickerDecision.IGNORE->return
    ImportPickerDecision.RETRY->{Toast.makeText(this,"تغيرت المعاينة؛ أعد اختيار وجهة التصدير",Toast.LENGTH_LONG).show();return}
    ImportPickerDecision.OPEN->Unit
   }
   val request=requireNotNull(pending)
   val destination=requireNotNull(uri)
   work({
    writeVerifiedImportErrors(
     prepare={service.redactedImportErrors(request.preview)},
     openOutput={contentResolver.openOutputStream(destination,"wt")},
     openInput={contentResolver.openInputStream(destination)}
    )
   }){Toast.makeText(this,"تم حفظ تقرير أخطاء الاستيراد المنقح",Toast.LENGTH_LONG).show()}
   return
  }
  if(requestCode==64){
   val pending=pendingSubjectCandidates
   pendingSubjectCandidates=null
   val uri=data?.data?.takeIf{it.scheme==android.content.ContentResolver.SCHEME_CONTENT}
   when(decideImportPickerResult(resultCode==RESULT_OK,uri!=null,busy,pending?.scope,ImportPickerScope(navigation.current.route,actorId))){
    ImportPickerDecision.IGNORE->return
    ImportPickerDecision.RETRY->{Toast.makeText(this,"تغير الحساب أو المادة؛ اختر الكشف مجددًا",Toast.LENGTH_LONG).show();return}
    ImportPickerDecision.OPEN->Unit
   }
   val target=requireNotNull(pending);val selected=requireNotNull(uri)
   if(target.mapped){
    work({
     withStructuredSource(selected){input,format->service.prepareSubjectMapping(target.subject.id,target.type,input,format)}
    }){mapped->if(mapped.subject==target.subject)chooseSubjectMapping(mapped)else error(IllegalArgumentException("تغيرت المادة؛ أعد الاختيار"))}
   }else work({
    withStructuredSource(selected){input,format->service.prepareSubjectCandidateReview(target.subject.id,target.type,input,format)}
   }){preview->if(preview.subject==target.subject)confirmSubjectCandidateRows(preview)else error(IllegalArgumentException("تغيرت المادة؛ أعد الاختيار"))}
   return
  }
  if(requestCode==CATALOG_MAPPING_REQUEST){
   val pending=pendingMappedCatalog
   pendingMappedCatalog=null
   val uri=data?.data?.takeIf{it.scheme==android.content.ContentResolver.SCHEME_CONTENT}
   when(decideImportPickerResult(resultCode==RESULT_OK,uri!=null,busy,pending?.scope,ImportPickerScope(navigation.current.route,actorId))){
    ImportPickerDecision.IGNORE->return
    ImportPickerDecision.RETRY->{Toast.makeText(this,"تغير الحساب أو الشاشة؛ اختر الكشف مجددًا",Toast.LENGTH_LONG).show();return}
    ImportPickerDecision.OPEN->Unit
   }
   val target=requireNotNull(pending);val selected=requireNotNull(uri)
   work({
    withStructuredSource(selected){input,format->service.prepareCatalogMapping(input,format,target.kind,target.termId,target.scheduleId)}
   }){chooseCatalogMapping(it,target)}
   return
  }
  if(requestCode==STUDENT_MAPPING_REQUEST){
   val pending=pendingMappedStudents
   pendingMappedStudents=null
   val uri=data?.data?.takeIf{it.scheme==android.content.ContentResolver.SCHEME_CONTENT}
   when(decideImportPickerResult(resultCode==RESULT_OK,uri!=null,busy,pending,ImportPickerScope(navigation.current.route,actorId))){
    ImportPickerDecision.IGNORE->return
    ImportPickerDecision.RETRY->{Toast.makeText(this,"تغير الحساب أو الشاشة؛ اختر الكشف مجددًا",Toast.LENGTH_LONG).show();return}
    ImportPickerDecision.OPEN->Unit
   }
   val selected=requireNotNull(uri);val route=requireNotNull(pending).route
   work({
    withStructuredSource(selected){input,format->service.prepareStudentMapping(input,format)}
   }){chooseStudentMapping(it,route)}
   return
  }
  if(requestCode==55||requestCode==58){
   val target=if(requestCode==58)pendingCatalog else null
   val scope=if(requestCode==55)pendingStudents else target?.scope
   if(requestCode==55)pendingStudents=null else pendingCatalog=null
   val uri=data?.data?.takeIf{it.scheme==android.content.ContentResolver.SCHEME_CONTENT}
   val current=ImportPickerScope(navigation.current.route,actorId)
   when(decideImportPickerResult(resultCode==RESULT_OK,uri!=null,busy,scope,current)){
    ImportPickerDecision.IGNORE->return
    ImportPickerDecision.RETRY->{
     Toast.makeText(this,"لم يُقرأ ملف الاستيراد؛ افتح شاشة الاستيراد واختر الملف مجددًا",Toast.LENGTH_LONG).show()
     return
    }
    ImportPickerDecision.OPEN->Unit
   }
   val selectedUri=requireNotNull(uri)
   if(requestCode==58){
    val catalog=requireNotNull(target)
    work({
     withStructuredSource(selectedUri){input,format->service.prepareCatalogReview(input,format,catalog.kind,catalog.termId,catalog.scheduleId)}
    }){renderCatalogReview(it)}
   }else{
    work({
     withStructuredSource(selectedUri){input,format->service.prepareStudentReview(input,format)}
    }){renderStudentReview(it)}
   }
   return
  }
  if(resultCode!=RESULT_OK){if(requestCode==57)pendingGrant=null;return}
  val uri=data?.data?:return
  if(requestCode==56){work({requireNotNull(contentResolver.openInputStream(uri)).use{input->val out=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192);while(true){val n=input.read(buffer);if(n<0)break;require(out.size()+n<2_000_000);out.write(buffer,0,n)};String(out.toByteArray(),Charsets.UTF_8)}}){token->form("تحقق من بصمة المندوب",listOf("SHA-256 من قناة موثوقة" to "")){v->acceptToken(token,v[0])}};return}
  if(requestCode==57){val token=pendingGrant?:return;pendingGrant=null;work({requireNotNull(contentResolver.openOutputStream(uri)).use{it.write(token.toByteArray(Charsets.UTF_8))}}){Toast.makeText(this,"تم حفظ ملف التسجيل المشفر",Toast.LENGTH_LONG).show()};return}
 }
 private fun chooseImportErrorDestination(preview:ImportErrorPreview){
  val route=navigation.current.route
  if(activeImportErrorPreview!==preview||route.page!=Page.IMPORT_PREVIEW||actorId!=preview.scope.actorId||pendingImportErrorExport!=null)return
  work({service.redactedImportErrors(preview)}){_ ->
   if(activeImportErrorPreview!==preview||navigation.current.route!=route||actorId!=preview.scope.actorId)return@work
   pendingImportErrorExport=ImportErrorExportRequest(route,preview)
   val intent=Intent(Intent.ACTION_CREATE_DOCUMENT).apply{
    type="text/csv";addCategory(Intent.CATEGORY_OPENABLE);putExtra(Intent.EXTRA_TITLE,"hader-import-errors.csv")
   }
   try{startActivityForResult(intent,IMPORT_ERROR_EXPORT_REQUEST)}
   catch(e:Exception){pendingImportErrorExport=null;error(e)}
  }
 }
 private fun reviewOptions(state:ReviewViewState,display:ReviewDisplay,
  change:(ReviewViewState)->Unit,selectVisible:()->Unit,clearVisible:()->Unit){
  note("المرشح: "+state.filter.label+" • النتائج: "+display.visible.size+" • مخفية: "+display.hidden)
  note("محددة: "+display.selected+" • غير محددة: "+display.unselected+" • محددة معروضة: "+display.selectedVisible)
  button("بحث وتصفية المعاينة"){
   choose("خيارات المعاينة",listOf("بحث في المعاينة","اختيار المرشح","مسح البحث والمرشح",
    "تحديد الصفوف الصالحة المعروضة","استبعاد الصفوف المعروضة / إلغاء تحديدها")){action->
    when(action){
     0->form("بحث في المعاينة",listOf("اسم أو رقم أو صف 2" to state.query)){v->change(state.copy(query=v[0]))}
     1->choose("اختيار المرشح",ReviewFilter.entries.map{it.label}){i->change(state.copy(filter=ReviewFilter.entries[i]))}
     2->change(ReviewViewState())
     3->selectVisible()
     4->clearVisible()
    }
   }
  }
  if(display.visible.isEmpty())note("لا توجد صفوف مطابقة")
 }
 private fun reviewEditNotice(sourceRow:Int,before:ReviewDisplayRow,after:ReviewDisplayRow,visible:Boolean){
  val message=when{
   before.issues.isNotEmpty()&&after.issues.isEmpty()->"أصبح الصف صالحًا"
   before.issues.isEmpty()&&after.issues.isNotEmpty()->"أصبح الصف يحتاج مراجعة"
   before.duplicate!=after.duplicate->"تغيرت حالة التكرار"
   else->"تم تحديث التحقق"
  }
  Toast.makeText(this,"صف "+sourceRow+": "+message+(if(!visible)"؛ لم يعد يطابق العرض الحالي" else ""),Toast.LENGTH_LONG).show()
 }
 private fun chooseCandidateRows(rows:List<ReviewRow>,done:(Set<Int>)->Unit){
  val checked=BooleanArray(rows.size)
  AlertDialog.Builder(this).setTitle("حدد المرشحين للحفظ لاحقًا")
   .setMultiChoiceItems(rows.map{"صف "+it.sourceRow+" • "+it.name+" • "+it.number}.toTypedArray(),checked){_,i,v->checked[i]=v}
   .setPositiveButton("متابعة"){_,_->
    val selected=rows.filterIndexed{i,_->checked[i]}.map{it.sourceRow}.toSet()
    if(selected.isEmpty())error(IllegalArgumentException("لم تحدد أي مرشح"))else done(selected)
   }.setNegativeButton("إلغاء",null).show()
 }
 private fun candidateDrafts(query:String="",reason:String?=null):Unit=work({service.unresolvedCandidates(query,reason)}){items->
  screen("المرشحون غير المعتمدين",Route(Page.CANDIDATES,query=query))
  note("مسودات محلية منفصلة عن الطلاب والحسابات والتحضير. النتائج: "+items.size)
  button("بحث في المرشحين"){form("بحث",listOf("الاسم أو الرقم أو الصف" to query)){candidateDrafts(it[0],reason)}}
  button("تصفية المرشحين"){
   val codes=listOf(null,"MISSING_ID","INVALID_ID","EXISTING_ID","DUPLICATE_ID","UNVERIFIED_ID")
   choose("سبب المراجعة",codes.map{if(it==null)"الجميع" else CandidateRules.label(it)}){i->candidateDrafts(query,codes[i])}
  }
  listRows(items.map{c->c.item.candidateName.orEmpty()+" • "+c.item.candidateNumber.orEmpty()+"\n"+CandidateRules.label(c.item.reasonCode)+" • صف "+c.item.sourceRow}){i->
   val candidate=items[i];val item=candidate.item
   choose("مراجعة المرشح",listOf("تصحيح البيانات","اعتماد طالب جديد","ربط بسجل طالب موجود","رفض ومسح بيانات المسودة")){action->
    when(action){
     0->form("تصحيح المرشح",listOf("الاسم" to item.candidateName.orEmpty(),"الرقم الجامعي المقترح" to item.candidateNumber.orEmpty())){v->
      work({service.editUnresolvedCandidate(candidate,v[0],v[1])}){candidateDrafts(query,reason)}
     }
     1->form("الهوية المتحقق منها",listOf("الاسم الكامل" to item.candidateName.orEmpty(),"الرقم الجامعي" to item.candidateNumber.orEmpty())){v->
      confirm("هل تحققت من هوية الطالب ورقمه الجامعي؟ سيتم إنشاء طالب جديد دون ربط جهاز أو مادة."){
       work({service.promoteUnresolvedCandidate(candidate,v[0],v[1],true)}){candidateDrafts(query,reason)}
      }
     }
     2->form("رقم الطالب الموجود بعد التحقق",listOf("الرقم الجامعي" to item.candidateNumber.orEmpty())){v->
      work({service.candidateLinkOptions(candidate,v[0])}){matches->
       if(matches.size!=1){error(IllegalArgumentException("لا يوجد سجل فريد مطابق للرقم؛ لا يمكن الربط"))}
       else {
        val student=matches.single()
        confirm("ربط المرشح بالسجل الموجود: "+student.name+" • "+student.universityId+"؟ تحقق من الهوية؛ لن يتم إنشاء حساب جديد."){
         work({service.linkUnresolvedCandidate(candidate,student.id,v[0],true)}){candidateDrafts(query,reason)}
        }
       }
      }
     }
     3->confirm("رفض المرشح ومسح اسمه ورقمه المقترح؟ يبقى أثر تدقيق منقح دون بيانات الهوية."){
      work({service.discardUnresolvedCandidate(candidate,true)}){candidateDrafts(query,reason)}
     }
    }
   }
  }
 }
 private fun renderStudentReview(review:StudentReview,state:ReviewViewState=ReviewViewState()){
  screen("معاينة الاستيراد",Route(Page.IMPORT_PREVIEW))
  val errorPreview=ImportErrorPreview.Students(review)
  activeImportErrorPreview=errorPreview
  button("حفظ تقرير أخطاء الاستيراد المنقح"){chooseImportErrorDestination(errorPreview)}
  val issues=review.issues()
  val count=review.rows.count{it.selected}
  val invalid=review.rows.count{issues[it.sourceRow].orEmpty().isNotEmpty()}
  note("إجمالي الصفوف: "+review.rows.size+" • محددة: "+count+" • تحتاج مراجعة: "+invalid)
  note("راجع الاسم والرقم الجامعي بنفسك. لن تحفظ الدرجات أو التوقيعات. اضغط الصف لتعديله أو تحديده.")
  val display=ImportReviewDisplay.filter(ImportReviewDisplay.students(review),state)
  reviewOptions(state,display,{renderStudentReview(review,it)},
   {renderStudentReview(ImportReviewDisplay.selectVisible(review,display.ids),state)},
   {renderStudentReview(ImportReviewDisplay.clearVisible(review,display.ids),state)})
  note("التأكيد وتقرير الأخطاء يشملان المعاينة كاملة؛ المرشح للعرض فقط.")
  button("تحديد الصفوف الصالحة"){renderStudentReview(review.selectValid(),state)}
  button("إلغاء تحديد الجميع"){renderStudentReview(review.clearSelection(),state)}
  if(CandidateRules.eligible(review).isNotEmpty()){
   button("حفظ غير المحددة كمسودات مرشحين"){
    val options=CandidateRules.eligible(review)
    chooseCandidateRows(options){draftRows->
     val mixed=count>0
     confirm("حفظ "+draftRows.size+" مرشحًا مختارًا صراحة، و"+count+" طالبًا محددًا، واستبعاد "+(review.rows.size-draftRows.size-count)+" صفًا؟"){
      work({service.saveUnresolvedCandidates(review,draftRows,mixed)}){result->
       Toast.makeText(this,"طلاب: "+result.committed+" • مسودات: "+result.drafts,Toast.LENGTH_LONG).show()
       students(navigation.previous?.route?.query.orEmpty())
      }
     }
    }
   }
  }
  button("تأكيد الاستيراد النهائي"){
   try{
    val plan=review.plan()
    confirm("حفظ "+plan.size+" طالبًا واستبعاد "+(review.rows.size-plan.size)+" صفًا؟"){work({service.commitStudentReview(review)}){n->
     Toast.makeText(this,"تم استيراد "+n,Toast.LENGTH_LONG).show()
     students(navigation.previous?.route?.query.orEmpty())
    }}
   }catch(e:IllegalArgumentException){error(e)}
  }
  val byRow=review.rows.associateBy{it.sourceRow}
  val visible=display.visible.map{byRow.getValue(it.sourceRow)}
  listRows(visible.map{r->
   val errors=issues[r.sourceRow].orEmpty()
   (if(r.selected)"محدد" else "غير محدد")+" • صف "+r.sourceRow+"\n"+r.name+" • "+r.number+
    if(errors.isEmpty())"" else "\n"+errors.joinToString("، ")
  }){i->
   val row=visible[i]
   choose("صف "+row.sourceRow,listOf("تعديل الصف",if(row.selected)"استبعاد الصف" else "تحديد الصف")){action->
    if(action==0)form("تعديل الصف",listOf("الاسم" to row.name,"الرقم الجامعي" to row.number)){v->
     val updated=review.edit(row.sourceRow,v[0],v[1])
     val after=ImportReviewDisplay.students(updated)
     reviewEditNotice(row.sourceRow,display.visible[i],after.single{it.sourceRow==row.sourceRow},row.sourceRow in ImportReviewDisplay.filter(after,state).ids)
     renderStudentReview(updated,state)
    }
    else renderStudentReview(review.toggle(row.sourceRow),state)
   }
  }

 }
 private fun catalogImport(kind:DraftKind,termId:String?=null,scheduleId:String?=null){
  val target=CatalogTarget(kind,ImportPickerScope(navigation.current.route,actorId),termId,scheduleId)
  choose("مصدر الاستيراد",listOf("ملف CSV / XLSX","لصق CSV","تعيين أعمدة ملف CSV / XLSX","تعيين أعمدة CSV الملصق")){index->
   when(index){
    0->{
     pendingCatalog=target
     startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{type="*/*";addCategory(Intent.CATEGORY_OPENABLE)},58)
    }
    1->form("لصق كشف CSV",listOf(CatalogDraftReader.fields(kind).joinToString(",") to "")){v->
     work({service.prepareCatalogReview(v[0].byteInputStream(),"csv",kind,termId,scheduleId)}){renderCatalogReview(it)}
    }
    2->{
     if(pendingMappedCatalog!=null)return@choose
     pendingMappedCatalog=target
     try{startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{type="*/*";addCategory(Intent.CATEGORY_OPENABLE)},CATALOG_MAPPING_REQUEST)}
     catch(e:Exception){pendingMappedCatalog=null;error(e)}
    }
    3->form("كشف لتعيين الأعمدة",listOf("الصق CSV مع صف العناوين" to "")){v->
     work({service.prepareCatalogMapping(v[0].byteInputStream(),"csv",kind,termId,scheduleId)}){chooseCatalogMapping(it,target)}
    }
   }
  }
 }
 private fun chooseCatalogMapping(draft:CatalogMappingDraft,target:CatalogTarget){
  fun current()=target.scope==ImportPickerScope(navigation.current.route,actorId)&&actorId==draft.context.scope.actorId
  if(!current())return
  val fields=CatalogDraftReader.fields(draft.kind)
  val eligible=draft.headers.indices.filter{StudentColumnMapping.allowed(draft.headers[it])}
  if(eligible.size<fields.size){error(IllegalArgumentException("عدد الأعمدة الصالحة أقل من الحقول الإجبارية"));return}
  fun label(i:Int)="عمود "+(i+1)+" • "+draft.headers[i].take(100)
  fun step(chosen:Map<String,Int>){
   if(!current())return
   if(chosen.size==fields.size){
    val mapping=CatalogColumnMapping(chosen.toMap())
    confirm(chosen.entries.joinToString("\n"){CatalogColumnMapping.label(it.key)+": "+label(it.value)}+
     "\nالأعمدة الأخرى مستبعدة. راجع الصفوف قبل الحفظ.") {
     if(current())work({service.projectCatalogMapping(draft,mapping)}){if(current())renderCatalogReview(it)}
    }
    return
   }
   val field=fields[chosen.size]
   val remaining=eligible.filter{it !in chosen.values}
   choose("حدد "+CatalogColumnMapping.label(field)+" (إجباري)",remaining.map(::label)){i->step(chosen+(field to remaining[i]))}
  }
  step(emptyMap())
 }
 private fun renderCatalogReview(review:CatalogReview,state:ReviewViewState=ReviewViewState()){
  screen("معاينة الاستيراد",Route(Page.IMPORT_PREVIEW))
  val errorPreview=ImportErrorPreview.Catalog(review)
  activeImportErrorPreview=errorPreview
  button("حفظ تقرير أخطاء الاستيراد المنقح"){chooseImportErrorDestination(errorPreview)}
  val kind=review.draft.kind
  note(when(kind){DraftKind.TEACHERS->"إضافة دكاترة جدد فقط";DraftKind.SUBJECTS->"إضافة مواد وربطها بدكاترة موجودين";DraftKind.TIMETABLE->"إضافة محاضرات إلى المسودة فقط؛ لن يعتمد الجدول تلقائيًا"})
  note("إجمالي الصفوف: "+review.rows.size+" • محددة: "+review.rows.count{it.selected})
  val display=ImportReviewDisplay.filter(ImportReviewDisplay.catalog(review),state)
  reviewOptions(state,display,{renderCatalogReview(review,it)},
   {renderCatalogReview(ImportReviewDisplay.selectVisible(review,display.ids),state)},
   {renderCatalogReview(ImportReviewDisplay.clearVisible(review,display.ids),state)})
  note("التأكيد وتقرير الأخطاء يشملان المعاينة كاملة؛ المرشح للعرض فقط.")
  button("تحديد الصفوف الصالحة"){renderCatalogReview(review.selectValid(),state)}
  button("إلغاء تحديد الجميع"){renderCatalogReview(review.clear(),state)}
  if(kind==DraftKind.TIMETABLE&&review.draft.context.scope.actorId==actorId&&review.draft.context.ownerCanPropose){
   button("مراجعة السجلات والتعيينات المقترحة"){work({service.proposeTimetableCatalog(review)}){proposal->
    if(!proposal.hasChanges){note("السجلات المطلوبة موجودة؛ استخدم تأكيد الاستيراد النهائي.");return@work}
    val items=proposal.teachers.map{"إضافة دكتور: "+it}+proposal.subjects.map{(subject,teacher)->"إضافة مادة: "+subject+" ← "+teacher}+
     proposal.additionalLinks.map{(subject,teacher)->"ربط دكتور إضافي: "+subject+" ← "+teacher}+
     proposal.jointLectures.map{"محاضرة مشتركة: "+it}
    val parent=requireNotNull(navigation.previous?.route)
    choose("راجع السجلات المقترحة ("+items.size+")",listOf("تأكيد إنشاء السجلات وحفظ المحاضرات")+items){i->
     if(i==0)confirm("حفظ السجلات المقترحة والصفوف المحددة في المسودة؟ يعتمد الجدول بخطوة مستقلة."){
      work({service.commitTimetableCatalog(review,proposal)}){n->
       Toast.makeText(this,"تم حفظ "+n+" صفًا",Toast.LENGTH_LONG).show();renderRoute(parent)
      }
     }
    }
   }}
  }
  button("تأكيد الاستيراد النهائي"){
   try{
    val plan=review.plan()
    val parent=requireNotNull(navigation.previous?.route)
    confirm("حفظ "+plan.size+" صفًا واستبعاد "+(review.rows.size-plan.size)+"؟"){work({service.commitCatalogReview(review)}){n->
     Toast.makeText(this,"تم حفظ "+n+" صفًا",Toast.LENGTH_LONG).show();renderRoute(parent)
    }}
   }catch(e:IllegalArgumentException){error(e)}
  }
  val byRow=review.rows.associateBy{it.sourceRow}
  val visible=display.visible.map{byRow.getValue(it.sourceRow)}
  listRows(visible.map{r->
   (if(r.selected)"محدد" else "غير محدد")+" • صف "+r.sourceRow+"\n"+
    r.fields.values.joinToString(" • ")+(if(r.issues.isEmpty())"" else "\n"+r.issues.joinToString("، "))
  }){i->
   val r=visible[i]
   choose("صف "+r.sourceRow,listOf("تعديل الصف",if(r.selected)"استبعاد الصف" else "تحديد الصف")){action->
    if(action==0){
     val fields=CatalogDraftReader.fields(kind)
     form("تعديل الصف",fields.map{it to r.fields.getValue(it)}){v->
      val updated=review.edit(r.sourceRow,fields.zip(v).toMap())
      val after=ImportReviewDisplay.catalog(updated)
      reviewEditNotice(r.sourceRow,display.visible[i],after.single{it.sourceRow==r.sourceRow},r.sourceRow in ImportReviewDisplay.filter(after,state).ids)
      renderCatalogReview(updated,state)
     }
    }else renderCatalogReview(review.toggle(r.sourceRow),state)
   }
  }
 }
 private fun teachers(q:String=""):Unit=work({service.teachers(q) to service.actor()?.role}){(items,role)->
  screen("الدكاترة",Route(Page.TEACHERS,query=q));button("بحث"){form("بحث",listOf("الاسم" to q)){teachers(it[0])}}
  button("إضافة دكتور"){form("دكتور",listOf("الاسم" to "")){v->work({service.addTeacher(v[0])}){teachers()}}}
  button("استيراد الدكاترة"){catalogImport(DraftKind.TEACHERS)}
  listRows(items.map{it.name}){i->val t=items[i];choose(t.name,if(role==Rules.OWNER)listOf("تعديل الاسم","اعتماد الجهاز")else listOf("تعديل الاسم")){a->if(a==0)form("تعديل",listOf("الاسم" to t.name)){v->work({service.updateTeacher(t.id,v[0])}){teachers()}}else enroll(t.userId)}}
 }
 private fun terms():Unit=work({service.terms()}){items->
  screen("الفصول الدراسية",Route(Page.TERMS))
  button("إنشاء فصل نشط"){form("فصل جديد",listOf("اسم الفصل" to "")){v->work({service.createTerm(v[0])}){terms()}}}
  listRows(items.map{it.name+" • "+it.status}){i->val t=items[i];choose(t.name,listOf("عرض المواد","عرض الجداول","أرشفة الفصل","إغلاق الفصل","تنشيط فصل مغلق","المجموعات الفرعية")){a->when(a){5->subgroups(t.id);0->subjects(t.id);1->schedules(t.id);2->confirm("أرشفة الفصل دون حذف أي بيانات؟"){work({service.archiveTerm(t.id)}){terms()}};3->confirm("إغلاق الفصل دون حذف سجلاته؟"){work({service.closeTerm(t.id)}){terms()}};4->confirm("تنشيط هذا الفصل؟"){work({service.activateTerm(t.id)}){terms()}}}}}
 }
 private fun subjects(termId:String?=null,query:String=""):Unit=work({val t=termId?:service.activeTerm()?.id; t to (t?.let{service.subjects(it).filter{s->Rules.matches(s.name,"",query)}}?:emptyList())}){(t,items)->
  screen("المواد",Route(Page.SUBJECTS,term=t,query=query))
  if(t==null){note("لا يوجد فصل نشط");return@work}
  button("بحث عن مادة"){form("بحث",listOf("اسم المادة" to query)){subjects(t,it[0])}}
  work({service.canManage("SUBJECTS")}){manage->
   if(manage){
    button("استيراد المواد"){catalogImport(DraftKind.SUBJECTS,t)}
    button("إضافة مادة"){work({service.teacherChoices()}){ts->choose("الدكتور",ts.map{it.name}){i->form("مادة جديدة",listOf("اسم المادة" to "")){v->work({service.addSubject(t,ts[i].id,v[0])}){subjects(t)}}}}}
   }
   listRows(items.map{it.name+if(it.active)"" else " (مؤرشفة)"}){i->val s=items[i];if(manage)work({service.actor()?.role==Rules.OWNER}){owner->
    val options=listOf("تعديل الاسم والدكتور","تغيير حالة المادة")+(if(owner)listOf("تسجيل الطلاب في المادة","دكاترة المادة")else emptyList())
    choose(s.name,options){a->
    if(a==3)subjectTeachers(t,s.id)
    else if(a==2)subjectMembers(t,s.id)
    else if(a==1)confirm("تغيير حالة المادة مع الحفاظ على السجلات؟"){work({service.updateSubject(s.id,s.teacherId,s.name,!s.active)}){subjects(t)}}
    else work({service.teacherChoices()}){ts->choose("الدكتور",ts.map{it.name}){k->form("تعديل المادة",listOf("الاسم" to s.name)){v->work({service.updateSubject(s.id,ts[k].id,v[0],s.active)}){subjects(t)}}}}
   }}}
  }
 }
 private fun subgroups(tid:String):Unit=work({service.subgroups(tid)}){items->
  screen("المجموعات الفرعية",Route(Page.SUBGROUPS,term=tid))
  button("إضافة مجموعة فرعية"){form("مجموعة جديدة",listOf("اسم المجموعة" to "")){v->work({service.addSubgroup(tid,v[0])}){subgroups(tid)}}}
  listRows(items.map{it.label+if(it.active)"" else " (مؤرشفة)"}){i->val g=items[i];choose(g.label,listOf("الطلاب","أرشفة المجموعة")){k->
   if(k==0)subgroupMembers(tid,g.id) else confirm("أرشفة المجموعة وإنهاء عضوياتها دون حذف التاريخ؟"){work({service.archiveSubgroup(g.id)}){subgroups(tid)}}
  }}
 }
 private fun subgroupMembers(tid:String,gid:String):Unit=work({service.subgroupMembers(gid)}){items->
  screen("طلاب المجموعة الفرعية",Route(Page.SUBGROUP_MEMBERS,term=tid,id=gid))
  note("عدد المسجلين: "+items.size)
  button("إضافة طالب للمجموعة"){work({service.regularStudents().filter{it.active&&items.none{m->m.id==it.id}}}){ss->choose("اختر الطالب",ss.map{it.name+" • "+it.universityId}){i->
   confirm("إضافة الطالب المحدد؟"){work({service.setSubgroupMember(gid,ss[i].id,true)}){subgroupMembers(tid,gid)}}
  }}}
  listRows(items.map{it.name+" • "+it.universityId}){i->confirm("إنهاء العضوية مع حفظ التاريخ؟"){work({service.setSubgroupMember(gid,items[i].id,false)}){subgroupMembers(tid,gid)}}}
 }
 private fun subjectMembers(tid:String,sid:String):Unit=work({service.membershipSubject(sid) to service.subjectMembers(sid)}){(s,items)->
  screen("تسجيل الطلاب في المادة",Route(Page.SUBJECT_MEMBERS,term=tid,id=sid));note(s.name)
  note("نمط التسجيل: "+when(s.membershipMode){"EXPLICIT"->"طلاب محددون";"ALL_GROUP"->"جميع طلاب المجموعة";else->"غير مؤكد"})
  note("العضويات محلية؛ لا يُرسل تفويض قديم يفقد بيانات التسجيل")
  if(s.membershipMode=="EXPLICIT"){
   button("استيراد مرشحي المادة"){choose("نوع كشف المادة",listOf("منتظم","مادة محمولة")){k->
    val type=if(k==0)"REGULAR" else "CARRYOVER"
    choose("مصدر كشف المادة",listOf("ملف CSV / XLSX","لصق CSV","تعيين أعمدة ملف CSV / XLSX","تعيين أعمدة CSV الملصق")){source->
     if(source==0||source==2){
      if(pendingSubjectCandidates==null){
       pendingSubjectCandidates=SubjectCandidatePicker(ImportPickerScope(navigation.current.route,actorId),s,type,source==2)
       try{startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{this.type="*/*";addCategory(Intent.CATEGORY_OPENABLE)},64)}
       catch(e:Exception){pendingSubjectCandidates=null;error(e)}
      }
     }else if(source==3)form("كشف المادة لتعيين الأعمدة",listOf("الصق CSV مع صف العناوين" to "")){v->
      work({service.prepareSubjectMapping(sid,type,v[0].byteInputStream(),"csv")}){mapped->
       if(mapped.subject==s)chooseSubjectMapping(mapped)else error(IllegalArgumentException("تغيرت المادة؛ أعد الاختيار"))
      }
     }else form("لصق كشف CSV للمادة",listOf("الاسم,الرقم الجامعي" to "")){v->
      work({service.prepareSubjectCandidateReview(sid,type,v[0].byteInputStream(),"csv")}){preview->
       if(preview.subject==s)confirmSubjectCandidateRows(preview)else error(IllegalArgumentException("تغيرت المادة؛ أعد الاختيار"))
      }
     }
    }
   }}
   button("مراجعة مرشحي المادة",reflectSubjectReviewBusy=true){showSubjectCandidates(tid,sid)}
  }
  button("تحديد نمط التسجيل"){choose("نمط التسجيل",listOf("غير مؤكد","جميع طلاب المجموعة","طلاب محددون")){i->
   confirm("تأكيد نمط تسجيل المادة؟"){work({service.setMembershipMode(sid,listOf("UNVERIFIED","ALL_GROUP","EXPLICIT")[i])}){subjectMembers(tid,sid)}}
  }}
  button("تسجيل طالب"){work({service.students().filter{it.active}}){ss->choose("اختر الطالب",ss.map{it.name+" • "+it.universityId}){i->choose("نوع التسجيل",listOf("منتظم","مادة محمولة")){k->
   confirm("حفظ التسجيل المحدد؟"){work({service.setSubjectMember(sid,ss[i].id,if(k==0)"REGULAR" else "CARRYOVER")}){subjectMembers(tid,sid)}}
  }}}}
  listRows(items.map{it.first.name+" • "+it.first.universityId+" • "+if(it.second=="CARRYOVER")"محمولة" else "منتظم"}){i->confirm("إنهاء تسجيل الطالب مع حفظ التاريخ؟"){work({service.setSubjectMember(sid,items[i].first.id,null)}){subjectMembers(tid,sid)}}}
 }
 private fun confirmSubjectCandidateRows(preview:SubjectCandidateReview){
  val s=preview.subject
  val route=Route(Page.SUBJECT_MEMBERS,term=s.termId,id=s.id)
  if(navigation.current.route!=route||actorId!=preview.review.scope.actorId)return
  chooseCandidateRows(CandidateRules.eligible(preview.review)){chosen->
   confirm("حفظ "+chosen.size+" مرشحًا للمادة "+s.name+" ("+(if(preview.type=="CARRYOVER")"محمولة" else "منتظم")+") واستبعاد "+(preview.review.rows.size-chosen.size)+" صفًا؟ لا يتم إنشاء طالب أو حساب."){
    if(navigation.current.route==route&&actorId==preview.review.scope.actorId)
     work({service.saveSubjectCandidates(preview,chosen)}){subjectMembers(s.termId,s.id)}
   }
  }
 }
 private fun showSubjectCandidates(tid:String,sid:String,query:String=""):Unit=work({service.subjectCandidates(sid,query)}){items->
  val labels=items.map{c->c.item.candidateName.orEmpty()+" • "+c.item.candidateNumber.orEmpty()+"\n"+(if(c.type=="CARRYOVER")"محمولة" else "منتظم")+" • "+CandidateRules.label(c.item.reasonCode)}
  choose("مرشحو المادة • "+items.size,listOf("بحث في مرشحي المادة")+labels){i->
   if(i==0)form("بحث",listOf("الاسم أو الرقم أو الصف" to query)){showSubjectCandidates(tid,sid,it[0])}
   else{
    val candidate=items[i-1];val item=candidate.item
    choose("مراجعة هوية مرشح المادة",listOf("تصحيح البيانات","ربط بطالب موجود","رفض المرشح","اعتماد هوية مقيدة بمادة")){action->
     when(action){
      0->form("تصحيح الهوية",listOf("الاسم" to item.candidateName.orEmpty(),"الرقم الجامعي" to item.candidateNumber.orEmpty())){v->
       work({service.editSubjectCandidate(candidate,v[0],v[1])}){showSubjectCandidates(tid,sid,query)}
      }
      1->form("رقم جامعي متحقق منه",listOf("الرقم الجامعي" to item.candidateNumber.orEmpty())){v->
       work({service.subjectCandidateLinkOptions(candidate,v[0])}){matches->
        if(matches.size!=1)error(IllegalArgumentException("الهوية غير موجودة أو ملتبسة. لا يُنشأ طالب مجموعة من كشف مادة."))
        else{val st=matches.single()
         confirm("تحققت من هوية "+st.name+" • "+st.universityId+"؟ ربط بالمادة فقط دون إنشاء حساب جديد."){
          work({service.resolveSubjectCandidate(candidate,st.id,v[0],true)}){showSubjectCandidates(tid,sid,query)}
         }
        }
       }
      }
      2->confirm("رفض المرشح ومسح بيانات هويته؟"){work({service.rejectSubjectCandidate(candidate,true)}){showSubjectCandidates(tid,sid,query)}}
      3->form("هوية مقيدة بمادة",listOf("الاسم المتحقق منه" to item.candidateName.orEmpty(),"الرقم الجامعي المتحقق منه" to item.candidateNumber.orEmpty())){v->
       confirm("هل تحققت من الهوية؟ اعتماد طالب مقيد بهذه المادة فقط دون تسجيل مجموعة أو جهاز. اعتماد جهازه لاحقًا باستخدام تحدي الطالب المقيد (V4)."){
        work({service.promoteSubjectCandidate(candidate,v[0],v[1],true)}){showSubjectCandidates(tid,sid,query)}
       }
      }
     }
    }
   }
  }
 }
 private fun subjectTeachers(tid:String,sid:String):Unit=work({service.assignedTeachers(sid)}){items->
  screen("دكاترة المادة",Route(Page.SUBJECT_TEACHERS,term=tid,id=sid))
  note("تكليفات محلية؛ المحاضرات الحالية تظل مرتبطة بالدكتور المحدد لها")
  button("إضافة دكتور للمادة"){work({service.teacherChoices().filter{t->t.active&&items.none{it.first.id==t.id}}}){ts->
   choose("اختر الدكتور",ts.map{it.name}){i->confirm("إضافة التكليف؟"){work({service.setAdditionalTeacher(sid,ts[i].id,true)}){subjectTeachers(tid,sid)}}}
  }}
  listRows(items.map{it.first.name+" • "+if(it.second)"أساسي" else "إضافي"}){i->
   if(items[i].second)Toast.makeText(this,"يُعدّل الدكتور الأساسي من المادة",Toast.LENGTH_SHORT).show()
   else confirm("إنهاء التكليف دون حذف التاريخ؟"){work({service.setAdditionalTeacher(sid,items[i].first.id,false)}){subjectTeachers(tid,sid)}}
  }
 }
 private fun rooms():Unit=work({service.rooms()}){items->
  screen("إدارة القاعات",Route(Page.ROOMS));button("إضافة قاعة"){form("قاعة جديدة",listOf("اسم القاعة" to "")){v->work({service.addRoom(v[0])}){rooms()}}}
  listRows(items.map{it.label+if(it.active)"" else " (مؤرشفة)"}){i->val r=items[i];confirm(if(r.active)"أرشفة القاعة؟" else "تنشيط القاعة؟"){work({service.setRoomActive(r.id,!r.active)}){rooms()}}}
 }
 private fun admins():Unit=work({service.admins()}){items->
  screen("المسؤولون",Route(Page.ADMINS))
  button("إضافة مسؤول لمادة محددة"){
   work({service.activeTerm()?.let{service.subjects(it.id)}.orEmpty().filter{it.active}}){ss->
    choose("اختر المادة",ss.map{it.name}){i->
     form("المسؤول",listOf("الاسم" to "")){v->
      choose("التفويض",listOf("جدول المادة فقط","المادة وجدولها","حضور المادة فقط")){x->
       work({service.createDeputy(v[0],when(x){0->setOf("SCHEDULES");1->setOf("SUBJECTS","SCHEDULES");else->setOf(Rules.ATTENDANCE)},ss[i].id)}){admins()}
      }
     }
    }
   }
  }
  button("تسجيل قبول نقل المسؤولية"){form("إثبات القبول الموقع",listOf("نص الإثبات" to "")){v->work({service.verifyTransferAcceptance(v[0])}){showText("تم التحقق","القبول مسجل؛ النقل النهائي معلق حتى تسليم البيانات والتحقق من المالك الجديد.")}}}
  button("حفظ ملف تجهيز نقل المسؤولية"){ownershipFile(true)}
  button("التحقق من إقرار استلام ملف النقل"){
   val expected=actorId?:return@button
   form("تحقق دون نقل الصلاحيات",listOf("نص إثبات القبول" to "","إقرار استلام النائب" to "")){v->
    work({service.stageOwnershipActivation(this,v[0].trim(),v[1].trim(),expected)}){
     if(actorId==expected&&navigation.current.route.page==Page.ADMINS)
      showText("تم التحقق من الاستلام","التجهيز محفوظ. لم تُغيّر صلاحيات المندوب أو النائب.")
    }
   }
  }
  button("إتمام نقل المسؤولية وحفظ التأكيد"){actorId?.let{commitOwnershipFile(it)}}
  button("عرض إثبات إلغاء نقل المسؤولية"){actorId?.let{showOwnershipCancellation(it)}}
  button("إدارة عروض نقل المسؤولية"){
   work({service.openOwnershipTransfers()}){offers->
    if(offers.isEmpty())Toast.makeText(this,"لا توجد عروض نقل مفتوحة",Toast.LENGTH_SHORT).show()
    else choose("إلغاء عرض قبل التسليم",offers.map{(t,name)->
     name+" • "+if(t.status=="ACCEPTED_PENDING_HANDOVER")"قبول معلق" else "عرض معلق"
    }){index->
     val id=offers[index].first.id
     confirm("إلغاء العرض؟ يبقى المندوب الحالي مسؤولًا عن المجموعة."){
      work({service.cancelOwnershipTransfer(id)}){admins()}
     }
    }
   }
  }
  button("إضافة مسؤول مفوض"){form("المسؤول",listOf("الاسم" to "")){v->
   val selected=BooleanArray(Rules.permissions.size)
   AlertDialog.Builder(this).setTitle("نطاق الصلاحيات").setMultiChoiceItems(arrayOf("الطلاب","الدكاترة","المواد","الجداول","الحضور"),selected){_,i,b->selected[i]=b}.setPositiveButton("اعتماد"){_,_->work({service.createDeputy(v[0],Rules.permissions.filterIndexed{i,_->selected[i]}.toSet())}){admins()}}.setNegativeButton("إلغاء",null).show()
  }}
  listRows(items.map{it.name+if(it.active)"" else " (ملغى)"}){i->val u=items[i];choose(u.name,listOf("إدارة ارتباط الجهاز","إلغاء الصلاحيات","إعداد عرض نقل المسؤولية")){a->when(a){0->enroll(u.id);1->confirm("إلغاء جميع صلاحياته محليًا؟"){work({service.revokeDeputy(u.id)}){admins()}};2->confirm("إنشاء عرض موقع معلق دون نقل الملكية؟"){work({service.pendingTransfer(u.id)}){showText("عرض معلق — لا يغير الملكية",it.signedOffer)}}}}}
 }
 private fun schedules(termId:String?=null):Unit=work({val t=termId?:service.activeTerm()?.id;t to (t?.let{service.schedules(it)}?:emptyList())}){(t,items)->
  screen("الجداول الأسبوعية",Route(Page.SCHEDULES,term=t))
  if(t==null){note("أنشئ فصلًا نشطًا أولًا");return@work}
  button("إنشاء جدول الأسبوع القادم"){work({service.newSchedule(t,Rules.nextWeek(LocalDate.now()),false)}){schedules(t)}}
  button("نسخ الأسبوع السابق كمسودة"){work({service.newSchedule(t,Rules.nextWeek(LocalDate.now()),true)}){schedules(t)}}
  button("إنشاء جدول الأسبوع الحالي"){work({service.newSchedule(t,Rules.week(LocalDate.now()),false)}){schedules(t)}}
  listRows(items.map{it.weekStart+" • الإصدار "+it.revision+" • "+scheduleStateLabel(it.status)}){i->scheduleDetail(items[i])}
 }
 private data class ScheduleState(val schedule:WeeklySchedule,val lectures:List<Lecture>,val subjects:List<Subject>,val approve:Boolean,val assignments:Map<String,List<LectureAssignment>>?)
 private fun scheduleDetail(s:WeeklySchedule):Unit=scheduleDetail(s.termId,s.id)
 private fun scheduleDetail(termId:String,id:String):Unit=work({
  val s=requireNotNull(service.schedules(termId).firstOrNull{it.id==id}){"الجدول غير متاح"}
  ScheduleState(s,service.lectures(s.id),service.subjects(s.termId),service.canApproveSchedule(),if(service.actor()?.role==Rules.OWNER)service.academicDisplayRows(s.id)else null)
 }){(s,ls,ss,approve,assignments)->
  screen("جدول "+s.weekStart,Route(Page.SCHEDULE_DETAIL,term=s.termId,id=s.id));note(scheduleStateLabel(s.status))
  if(s.status!="DRAFT")note(scheduleApprovalNote(s))
  if(s.status=="APPROVED"&&approve)button("نسخ الجدول المعتمد للتعديل"){work({service.reviseApproved(s.id)}){scheduleDetail(it)}}
  if(s.status=="DRAFT"){button("إضافة محاضرة"){editLecture(s,null,ss)};if(approve)button("استيراد محاضرات المسودة"){catalogImport(DraftKind.TIMETABLE,s.termId,s.id)};if(approve)button("اعتماد الجدول"){confirm("اعتماد بعد فحص التعارض؟"){work({service.approve(s.id)}){schedules(s.termId)}}}}
  if(s.status=="DRAFT"&&s.baseScheduleId!=null&&approve)button(getString(R.string.schedule_diff_title)){
   work({service.scheduleRevisionPreview(s.id)}){preview->
    if(navigation.current.route==Route(Page.SCHEDULE_DETAIL,term=s.termId,id=s.id))
     ScheduleRevisionPreviewDialog.show(this,preview)
   }
  }
  if(s.status=="DRAFT"&&assignments!=null)button("تعديل التعيينات الأكاديمية والامتحانات"){
   choose("اختر المحاضرة",ls.map{scheduleSubjectLabel(s,it,ss)+" • "+lectureText(it)}){i->openAcademicEditor(ls[i].id)}
  }
  listRows(ls.map{l->
   val rows=assignments?.get(l.id)
   scheduleSubjectLabel(s,l,ss)+" • "+lectureText(l)+
    if(rows!=null&&!AcademicAssignments.isLegacy(l,rows))" • "+(if(l.eventType=="EXAM")"اختبار" else "تعيينات متعددة/جمهور")+" ("+rows.size+")" else ""
  }){i->
   val l=ls[i];val rows=assignments?.get(l.id)
   if(s.status=="DRAFT"){if(rows!=null&&!AcademicAssignments.isLegacy(l,rows))openAcademicEditor(l.id)else editLecture(s,l,ss)}
   else if(rows!=null&&!AcademicAssignments.isLegacy(l,rows))showText("التعيينات التاريخية",rows.joinToString("\n"){row->listOf(row.teacherLabelSnapshot?:"—",row.roomLabelSnapshot?:"—",row.subgroupLabelSnapshot?:"كل المجموعة").joinToString(" • ")})
  }
  val retained=pendingLectureDraft
  pendingLectureDraft=null
  if(retained!=null&&s.status=="DRAFT"&&sameLectureRoute(retained))openLectureEditor(retained)
 }
 private fun openAcademicEditor(lectureId:String){
  val route=navigation.current.route;val actor=actorId
  work({service.academicEditor(lectureId)}){state->
   if(navigation.current.route!=route||actorId!=actor||state.actorId!=actor)return@work
   if(state.teachers.isEmpty()||state.rooms.isEmpty()){error(IllegalArgumentException("أضف دكتورًا مرتبطًا بالمادة وقاعة نشطة أولًا"));return@work}
   val content=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;layoutDirection=View.LAYOUT_DIRECTION_RTL;setPadding(dp(16),dp(8),dp(16),dp(8))}
   fun label(text:String){content.addView(TextView(this).apply{this.text=text})}
   fun edit(hint:String,value:String)=EditText(this).apply{this.hint=hint;setText(value);isSingleLine=true;isSaveEnabled=false}.also{content.addView(it)}
   fun spinner(parent:LinearLayout,items:List<String>,selected:Int):Spinner=Spinner(this).apply{
    adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_item,items).apply{setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)}
    setSelection(selected.coerceIn(items.indices));isSaveEnabled=false
   }.also{parent.addView(it)}
   label("نوع الحدث الأكاديمي")
   val type=spinner(content,listOf("محاضرة","اختبار"),if(state.lecture.eventType=="EXAM")1 else 0)
   val date=edit("التاريخ YYYY-MM-DD",state.lecture.date);val start=edit("البداية HH:mm",time(state.lecture.startMinute));val end=edit("النهاية HH:mm",time(state.lecture.endMinute))
   val statuses=listOf("SCHEDULED","MAKEUP","CANCELLED");val status=spinner(content,listOf("عادية","تعويضية","ملغاة"),statuses.indexOf(state.lecture.status))
   label("حدد الدكتور والقاعة والجمهور لكل تعيين بصورة مستقلة. لا يتم اعتماد الجدول تلقائيًا.")
   val rowsBox=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL};content.addView(rowsBox)
   data class Row(val box:LinearLayout,val teacher:Spinner,val room:Spinner,val group:Spinner)
   val rows=mutableListOf<Row>()
   fun add(row:LectureAssignment?){
    if(rows.size>=32)return
    val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(0,dp(8),0,dp(8))};rowsBox.addView(box)
    val teacher=spinner(box,listOf("اختر الدكتور")+state.teachers.map{it.name},state.teachers.indexOfFirst{it.id==row?.teacherId}+1)
    val room=spinner(box,listOf("اختر القاعة")+state.rooms.map{it.label},state.rooms.indexOfFirst{it.id==row?.roomId}+1)
    val group=spinner(box,listOf("اختر الجمهور","كل المجموعة")+state.groups.map{it.label},if(row==null)0 else if(row.subgroupId==null)1 else state.groups.indexOfFirst{it.id==row.subgroupId}.let{if(it<0)0 else it+2})
    val item=Row(box,teacher,room,group);rows.add(item)
    box.addView(Button(this).apply{text="حذف التعيين";isAllCaps=false;setOnClickListener{if(!busy&&rows.size>1){rows.remove(item);rowsBox.removeView(box)}}})
   }
   state.assignments.forEach{add(it)};if(rows.isEmpty())add(null)
   content.addView(Button(this).apply{text="إضافة تعيين";isAllCaps=false;setOnClickListener{if(!busy)add(null)}})
   val scroll=ScrollView(this).apply{addView(content)}
   val dialog=AlertDialog.Builder(this).setTitle("التعيينات الأكاديمية").setView(scroll).setPositiveButton("حفظ",null).setNegativeButton("إلغاء",null).create()
   activeFormDialog=dialog;dialog.setOnDismissListener{if(activeFormDialog===dialog)activeFormDialog=null};dialog.show()
   dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
    if(busy)return@setOnClickListener
    try{
     require(rows.all{it.teacher.selectedItemPosition>0&&it.room.selectedItemPosition>0&&it.group.selectedItemPosition>0}){"حدد جميع التعيينات"}
     val choices=rows.map{row->AcademicAssignmentChoice(state.teachers[row.teacher.selectedItemPosition-1].id,state.rooms[row.room.selectedItemPosition-1].id,if(row.group.selectedItemPosition==1)null else state.groups[row.group.selectedItemPosition-2].id)}
     val day=try{LocalDate.parse(date.text.toString())}catch(_:java.time.format.DateTimeParseException){throw IllegalArgumentException("تاريخ غير صالح")}
     val from=Rules.minute(start.text.toString());val to=Rules.minute(end.text.toString());val event=if(type.selectedItemPosition==1)"EXAM"else "LECTURE";val statusValue=statuses[status.selectedItemPosition]
     val submission=FormSubmission(dialog,listOf(date,start,end))
     formSubmission=submission
     try{work({service.configureAcademicAssignments(state.actorId,lectureId,choices,event,day,from,to,statusValue)}){if(navigation.current.route==route&&actorId==actor)scheduleDetail(requireNotNull(route.term),requireNotNull(route.id))}}
     finally{formSubmission=null}
    }catch(e:Exception){error(e)}
   }
  }
 }
 private fun scheduleSubjectLabel(s:WeeklySchedule?,l:Lecture,ss:List<Subject>):String =
  ScheduleHistory.subjectLabel(s?.status=="DRAFT",l.subjectLabelSnapshot,ss.find{it.id==l.subjectId}?.name)
 private fun scheduleStateLabel(status:String)=when(status){
  "APPROVED"->"معتمد"
  "SUPERSEDED"->"استُبدل بإصدار أحدث"
  else->"مسودة غير معتمدة"
 }
 private fun scheduleApprovalNote(s:WeeklySchedule):String =
  s.approvedAt?.let{"وقت الاعتماد: "+java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM,java.text.DateFormat.SHORT,java.util.Locale.forLanguageTag("ar")).format(java.util.Date(it))}
   ?:"وقت الاعتماد غير موثق؛ التسميات المحفوظة تعكس البيانات المتاحة عند حفظها أو ترحيلها"
 private fun time(m:Int)=String.format(java.util.Locale.ROOT,"%02d:%02d",m/60,m%60)
 private fun lectureText(l:Lecture)=l.date+" "+time(l.startMinute)+"–"+time(l.endMinute)+" "+l.room+" "+when(l.status){
  "CANCELLED"->"ملغاة"
  "MAKEUP"->"تعويضية"
  else->"مجدولة"
 }
 private fun editLecture(s:WeeklySchedule,l:Lecture?,ss:List<Subject>){
  val actor=actorId?:return
  val route=navigation.current.route
  val active=ss.filter{it.active}
  choose("المادة",active.map{it.name}){i->
   val original=listOf(l?.date?:s.weekStart,l?.let{time(it.startMinute)}?:"08:00",l?.let{time(it.endMinute)}?:"09:00",l?.room?:"")
   val status=listOf("SCHEDULED","MAKEUP","CANCELLED").indexOf(l?.status)
   openLectureEditor(LectureFormDraft(route,actor,active[i].id,l?.id,original,original,s.weekStart,status,l?.teacherId))
  }
 }
 private fun checkLectureEditor(d:LectureFormDraft){
  service.validateLectureEditor(d.actor,requireNotNull(d.route.id),d.lectureId,d.subjectId)
 }
 private fun openLectureEditor(d:LectureFormDraft){
  if(!sameLectureRoute(d)||busy)return
  activeLectureDraft=d
  work({try{checkLectureEditor(d);true}catch(_:Exception){false}}){allowed->
   activeLectureDraft=null
   if(sameLectureRoute(d)){
    if(allowed)renderLectureEditor(d)
    else error(IllegalArgumentException("لم تعد مسودة المحاضرة متاحة لهذا الحساب"))
   }
  }
 }
 private fun renderLectureEditor(d:LectureFormDraft){
  if(!sameLectureRoute(d))return
  activeLectureDraft=null
  val hints=listOf("التاريخ YYYY-MM-DD","البداية HH:mm","النهاية HH:mm","القاعة")
  form("المحاضرة",hints.zip(d.values),original=d.original,captureLecture={d.copy(values=it)}){v->
   val date=try{LocalDate.parse(v[0])}catch(_:java.time.format.DateTimeParseException){throw IllegalArgumentException("تاريخ غير صالح")}
   val start=Rules.minute(v[1]);val end=Rules.minute(v[2]);require(Rules.validDay(LocalDate.parse(d.weekStart),date)&&start<end){"تاريخ أو وقت غير صالح"}
   val edited=d.copy(values=v)
   chooseLectureStep(edited,"الحالة",listOf("عادية","تعويضية","ملغاة"),edited.status){status->
    val selected=edited.copy(status=status)
    activeLectureDraft=selected
    work({try{checkLectureEditor(selected);service.teacherChoices()}catch(_:Exception){null}}){teachers->
     if(!sameLectureRoute(selected)){activeLectureDraft=null;return@work}
     if(teachers==null){activeLectureDraft=null;error(IllegalArgumentException("لم تعد مسودة المحاضرة متاحة لهذا الحساب"));return@work}
     chooseLectureStep(selected,"الدكتور",teachers.map{it.name},teachers.indexOfFirst{it.id==selected.teacherId}){index->
      val ready=selected.copy(teacherId=teachers[index].id)
      activeLectureDraft=null
      lectureSavePending=true
      work({
       try{
        service.putLecture(requireNotNull(ready.route.id),ready.lectureId,ready.subjectId,date,start,end,ready.values[3],listOf("SCHEDULED","MAKEUP","CANCELLED")[status],ready.teacherId,ready.actor)
        null to false
       }catch(e:Exception){
        val allowed=try{checkLectureEditor(ready);true}catch(_:Exception){false}
        e to allowed
       }
      }){(failure,allowed)->
       lectureSavePending=false
       if(sameLectureRoute(ready)){
        if(failure==null)scheduleDetail(requireNotNull(ready.route.term),requireNotNull(ready.route.id))
        else{
         if(allowed)renderLectureEditor(ready)
         error(failure)
        }
       }
      }
     }
    }
   }
  }
 }
 private fun chooseLectureStep(d:LectureFormDraft,title:String,labels:List<String>,selected:Int,done:(Int)->Unit){
  if(!sameLectureRoute(d)){activeLectureDraft=null;return}
  if(labels.isEmpty()){renderLectureEditor(d);error(IllegalArgumentException("لا توجد بيانات"));return}
  activeLectureDraft=d
  val dialog=AlertDialog.Builder(this).setTitle(title)
   .setSingleChoiceItems(labels.toTypedArray(),selected){win,i->win.dismiss();lectureStepDialog=null;if(!busy&&sameLectureRoute(d))done(i)}
   .setNegativeButton("رجوع للتعديل"){_,_->lectureStepDialog=null;openLectureEditor(d)}
   .setOnCancelListener{lectureStepDialog=null;activeLectureDraft=null}
   .create()
  lectureStepDialog=dialog;dialog.show()
 }
 private fun readWireFile(uri:android.net.Uri):String{
  require(uri.scheme==android.content.ContentResolver.SCHEME_CONTENT)
  return requireNotNull(contentResolver.openInputStream(uri)).use{input->
   val out=java.io.ByteArrayOutputStream()
   val buffer=ByteArray(8192)
   while(true){
    val n=input.read(buffer)
    if(n<0)break
    require(AttendanceSyncWire.canAppend(out.size(),n)){"ملف المزامنة غير صالح أو كبير"}
    out.write(buffer,0,n)
   }
   String(out.toByteArray(),Charsets.UTF_8)
  }
 }
 private fun requestAttendanceSync(lectureId:String){
  work({service.requestAttendanceSync(lectureId)}){token->
   prefs.edit().putString("attendanceSyncRequest",token).apply()
   showExchange("أرسل طلب المزامنة إلى المندوب",token)
  }
 }
 private fun receiveAttendanceSync(){
  startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{
   type="*/*";addCategory(Intent.CATEGORY_OPENABLE)
  },74)
 }
 private fun sendAttendanceSync(sessionId:String){
  val expectedActor=actorId?:return
  readExchange("طلب مزامنة من الدكتور أو المفوض"){request->
   confirm("إنشاء ملف مشفّر للجهاز المصرح له إذا طابق الطلب هذه الجلسة؟"){
    work({service.exportAttendanceSync(sessionId,request)}){token->
     pendingAttendanceSync=AttendanceSyncSave(expectedActor,token)
     try{startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply{
      type="application/octet-stream";addCategory(Intent.CATEGORY_OPENABLE);putExtra(Intent.EXTRA_TITLE,"HADER-attendance-sync.hader")
     },73)}catch(e:Exception){pendingAttendanceSync=null;error(e)}
    }
   }
  }
 }
 private fun withAttendanceBluetooth(host:Boolean,action:()->Unit){
  if(!packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_BLUETOOTH_LE)){
   error(IllegalStateException("هذا الجهاز لا يدعم BLE؛ استخدم رمز QR"));return
  }
  val permissions=if(Build.VERSION.SDK_INT>=31)listOf(android.Manifest.permission.BLUETOOTH_CONNECT,
   if(host)android.Manifest.permission.BLUETOOTH_ADVERTISE else android.Manifest.permission.BLUETOOTH_SCAN)
   else if(host)emptyList() else listOf(android.Manifest.permission.ACCESS_FINE_LOCATION,android.Manifest.permission.ACCESS_COARSE_LOCATION)
  val missing=permissions.filter{checkSelfPermission(it)!=android.content.pm.PackageManager.PERMISSION_GRANTED}
  if(missing.isEmpty()){action();return}
  val route=navigation.current.route
  val actor=actorId
  pendingBluetoothPermission={if(route==navigation.current.route&&actor==actorId)action()}
  requestPermissions(permissions.toTypedArray(),72)
 }
 override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,grantResults:IntArray){
  super.onRequestPermissionsResult(requestCode,permissions,grantResults)
  if(requestCode!=72)return
  val next=pendingBluetoothPermission
  pendingBluetoothPermission=null
  if(grantResults.isNotEmpty()&&grantResults.all{it==android.content.pm.PackageManager.PERMISSION_GRANTED})next?.invoke()
  else Toast.makeText(this,"إذن البلوتوث غير متاح؛ استخدم رمز QR",Toast.LENGTH_LONG).show()
 }
 private fun hostBluetoothAttendance(sessionId:String){
  val expectedActor=actorId
  val route=navigation.current.route
  withAttendanceBluetooth(true){
   try{
    val host=service
    val lease=AttendanceHostLease(host,requireNotNull(expectedActor),{service},{it.actor()?.id})
    bluetoothAttendance.host(
     authorize=lease::requireCurrent,
     issue={host.attendanceChallenge(sessionId)},
     accept={proof->host.acceptAttendanceProof(sessionId,proof)},
     events={message->if(route==navigation.current.route)Toast.makeText(this,message,Toast.LENGTH_SHORT).show()}
    )
   }catch(e:Exception){bluetoothAttendance.close();error(e)}
  }
 }
 @android.annotation.SuppressLint("MissingPermission")
 private fun findBluetoothAttendance(){
  val route=navigation.current.route
  val actor=actorId
  withAttendanceBluetooth(false){
   Toast.makeText(this,"جارٍ البحث عن جلسة حضور قريبة",Toast.LENGTH_SHORT).show()
   try{bluetoothAttendance.find(found={devices->
    if(route!=navigation.current.route||actor!=actorId)return@find
    if(devices.isEmpty()){error(IllegalStateException("لم تُعثر على جلسة قريبة؛ استخدم رمز QR"));return@find}
    choose("اختر جهاز المندوب",devices.map{"جهاز قريب • "+it.address.takeLast(8)}){i->
     try{bluetoothAttendance.submit(devices[i],{token->
      require(service.actor()?.id==actor)
      service.respondToAttendance(token)
     }){ok->
      if(route==navigation.current.route)Toast.makeText(this,
       if(ok)"أكد جهاز المندوب تسجيل الحضور" else "تعذر إثبات الحضور؛ استخدم رمز QR أو اسأل المندوب",
       Toast.LENGTH_LONG).show()
     }}catch(e:Exception){bluetoothAttendance.close();error(e)}
    }
   },failed={error(IllegalStateException(it))})}catch(e:Exception){bluetoothAttendance.close();error(e)}
  }
 }
 private fun attendanceArchive(query:String=""):Unit=work({service.attendanceArchive(query)}){rows->
  screen("سجل الحضور",Route(Page.ATTENDANCE_ARCHIVE,query=query))
  button("تصفية حسب المادة أو التاريخ"){form("بحث في سجل الحضور",listOf("اسم المادة أو التاريخ" to query)){attendanceArchive(it[0])}}
  if(rows.isEmpty())note("لا توجد سجلات مطابقة")
  listRows(rows.map{it.subject+" • "+it.lecture.date+(it.ownStatus?.let{status->" • "+attendanceStatusLabel(status)}?:"")}){i->
   val row=rows[i]
   if(row.ownStatus==null)attendance(row.lecture.id)
  }
 }
 private data class ScheduleAttendanceDisplay(val schedule:WeeklySchedule?,val lectures:List<Lecture>,val subjects:List<Subject>,val attendanceIds:Set<String>)
 private data class AttendanceExportRequest(val route:Route,val actor:String,val status:String?,val pdf:Boolean)
 private var pendingAttendanceExport:AttendanceExportRequest?=null
 private fun chooseAttendanceExport(status:String?){
  val route=navigation.current.route
  val actor=actorId?:return
  choose("تصدير تقرير الحضور",listOf("PDF","CSV")){format->
   val pdf=format==0
   confirm("حفظ تقرير يحتوي على أسماء الطلاب وأرقامهم وحالة الحضور في الموقع الذي تختاره؟"){
    pendingAttendanceExport=AttendanceExportRequest(route,actor,status,pdf)
    try{
     startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply{
      addCategory(Intent.CATEGORY_OPENABLE)
      type=if(pdf)"application/pdf" else "text/csv"
      putExtra(Intent.EXTRA_TITLE,if(pdf)"HADER-attendance.pdf" else "HADER-attendance.csv")
     },70)
    }catch(e:Exception){pendingAttendanceExport=null;error(e)}
   }
  }
 }
 private fun attendance(lectureId:String,query:String=""):Unit=work({service.attendanceView(lectureId) to (service.actor()?.role==Rules.OWNER)}){(view,isOwner)->
  val (lecture,session,rows)=view
  screen("حضور المحاضرة",Route(Page.ATTENDANCE,id=lectureId,query=query))
  note(lectureText(lecture))
  if(!isOwner)button("طلب مزامنة حضور المحاضرة"){requestAttendanceSync(lectureId)}
  if(session==null){
   button("فتح جلسة الحضور"){confirm("فتح جلسة الحضور لهذه المحاضرة؟ فترة الحضور في الموعد 30 دقيقة.") {
    work({service.openAttendance(lectureId)}){attendance(lectureId)}
   }}
   return@work
  }
  val open=session.status==AttendanceRules.OPEN
  note(if(open)"الجلسة مفتوحة" else "الجلسة مغلقة")
  if(open&&isOwner){
   button("بدء الحضور عبر البلوتوث"){hostBluetoothAttendance(session.id)}
   button("إيقاف الحضور عبر البلوتوث"){bluetoothAttendance.close();Toast.makeText(this,"توقف إعلان البلوتوث",Toast.LENGTH_SHORT).show()}
   button("عرض تحدي الحضور"){work({service.attendanceChallenge(session.id)}){showExchange("رمز حضور صالح لدقيقتين",it)}}
   button("قبول إثبات الحضور"){readExchange("إثبات الطالب"){value->
    work({service.acceptAttendanceProof(session.id,value)}){attendance(lectureId,query)}
   }}
  }
  if(!open&&isOwner)button("مزامنة الحضور مع دكتور أو مفوض"){sendAttendanceSync(session.id)}
  if(!open)button("تصدير تقرير الحضور"){choose("حالات التقرير",listOf("جميع الحالات")+AttendanceRules.finalStates.map(::attendanceStatusLabel)){i->
   chooseAttendanceExport(AttendanceRules.finalStates.getOrNull(i-1))
  }}
  if(open)button("إنهاء الجلسة"){confirm("إنهاء الجلسة وتسجيل الطلاب الذين لم يحضروا غائبين؟"){
   bluetoothAttendance.close()
   work({service.closeAttendance(session.id)}){attendance(lectureId)}
  }}
  button("بحث في الحضور"){form("بحث",listOf("الاسم أو الرقم الجامعي" to query)){attendance(lectureId,it[0])}}
  val filtered=rows.filter{Rules.matches(it.student.name,it.student.universityId,query)}
  listRows(filtered.map{it.student.name+" • "+it.student.universityId+" • "+attendanceStatusLabel(it.record.status)}){i->
   val row=filtered[i]
   if(open&&row.record.status==AttendanceRules.PENDING)confirm("تسجيل حضور "+row.student.name+" يدويًا؟"){
    work({service.markManualAttendance(session.id,row.student.id)}){attendance(lectureId,query)}
   }
   if(!open){
    fun reviewRecord(){
     val choices=AttendanceRules.finalStates.filter{it!=row.record.status&&(it!=AttendanceRules.EXCUSED||row.record.status==AttendanceRules.ABSENT)}
     choose("إعادة التحقق من حضور "+row.student.name,choices.map(::attendanceStatusLabel)){n->
      form("توثيق تعديل الحضور",listOf("سبب التعديل" to "")){v->
       work({service.reviseAttendance(session.id,row.student.id,choices[n],v[0])}){attendance(lectureId,query)}
      }
     }
    }
    if(isOwner)choose(row.student.name,listOf("إعادة التحقق","إصدار إيصال للطالب")){action->
     if(action==0)reviewRecord() else work({service.attendanceReceipt(session.id,row.student.id)}){showExchange("إيصال الحضور الموقّع",it)}
    }else reviewRecord()
   }
  }
 }
 private fun viewSchedule(today:Boolean):Unit=work({
  val t=service.activeTerm()?.id
  val now=LocalDate.now();val week=Rules.week(now).toString()
  val all=t?.let{service.schedules(it)}.orEmpty().filter{it.status=="APPROVED"&&it.weekStart<=week}
  val s=all.firstOrNull();val ls=s?.let{service.lectures(it.id)}.orEmpty()
  val referenceDay=s?.let{LocalDate.parse(it.weekStart).plusDays(java.time.temporal.ChronoUnit.DAYS.between(Rules.week(now),now))}?:now
  val visible=if(today)ls.filter{it.date==referenceDay.toString()}else ls
  ScheduleAttendanceDisplay(s,visible,t?.let{service.subjects(it)}.orEmpty(),visible.filter{service.canManageAttendance(it.id)}.map{it.id}.toSet())
 }){(s,ls,ss,attendanceIds)->
  screen(if(today)"محاضرات اليوم" else "الجدول الأسبوعي",Route(if(today)Page.TODAY else Page.WEEK));temporalRefresh={viewSchedule(today)}
  if(s==null)note("لا يوجد جدول معتمد")else if(s.weekStart!=Rules.week(LocalDate.now()).toString())note("تنبيه: جدول سابق للمرجع فقط، ليس جدول الأسبوع الحالي")
  s?.let{note(scheduleApprovalNote(it))}
  ls.forEach{l->
   val label=scheduleSubjectLabel(s,l,ss)+" • "+lectureText(l)
   if(l.id in attendanceIds)button(label+" • الحضور"){attendance(l.id)} else note(label)
  }
  if(ls.isEmpty())note("لا توجد محاضرات متاحة")
 }
 private fun exportImportHistory(){
  val route=navigation.current.route
  val expectedActor=actorId
  if(expectedActor==null){
   Toast.makeText(this,"تعذر التحقق من حساب المالك؛ أعد فتح سجل الاستيراد",Toast.LENGTH_LONG).show()
   return
  }
  work({service.importHistoryExportScope(expectedActor)}){scope->
   if(navigation.current.route!=route||actorId!=expectedActor||scope.actorId!=expectedActor){
    Toast.makeText(this,"تغير الحساب أو الشاشة؛ أعد بدء التصدير",Toast.LENGTH_LONG).show()
   }else{
    pendingImportSummaryExport=ImportSummaryExportRequest(route,scope)
    val intent=Intent(Intent.ACTION_CREATE_DOCUMENT).apply{
     addCategory(Intent.CATEGORY_OPENABLE)
     type="text/csv"
     putExtra(Intent.EXTRA_TITLE,"hader-import-summary.csv")
    }
    try{startActivityForResult(intent,59)}catch(e:Exception){pendingImportSummaryExport=null;error(e)}
   }
  }
 }
 private fun importHistory():Unit=work({service.importHistory()}){items->
  screen("سجل الاستيراد",Route(Page.IMPORT_HISTORY));note("آخر 100 عملية حفظ مؤكدة")
  if(items.isEmpty())note("لا توجد عمليات استيراد محفوظة")
  else{
   button("تصدير ملخص CSV منقح"){exportImportHistory()}
   note("يحتوي الملف على النوع والتنسيق واليوم والأعداد الإجمالية فقط")
  }
  items.forEach{b->note(when(b.kind){"STUDENTS"->"الطلاب";"TEACHERS"->"الدكاترة";"SUBJECTS"->"المواد";"TIMETABLE"->"المحاضرات";else->"استيراد"}+" • "+b.format.uppercase(java.util.Locale.ROOT)+"\n"+java.util.Date(b.createdAt)+" • محفوظ: "+b.savedCount+" • مستبعد: "+b.rejectedCount)}
 }
 private fun audit(offset:Int=0):Unit=work({service.auditLogs(offset)}){items->screen("سجل العمليات",Route(Page.AUDIT,offset=offset));if(offset>0)button("الصفحة السابقة"){audit(maxOf(0,offset-100))};if(items.size==100)button("الصفحة التالية"){audit(offset+100)};items.forEach{note(it.operation+" • "+it.actorId+"\n"+java.util.Date(it.createdAt)+" • "+it.targetId+"\n"+it.reason)}}
}
