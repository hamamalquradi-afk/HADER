package com.hader.attendance

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.graphics.Color
import android.view.View
import android.view.Gravity
import android.widget.*
import android.provider.OpenableColumns
import java.time.LocalDate
import java.util.concurrent.Executors

class MainActivity:Activity(){
 private val worker=Executors.newSingleThreadExecutor()
 private lateinit var service:Administration
 private lateinit var db:HaderDatabase
 private lateinit var root:LinearLayout
 private lateinit var body:LinearLayout
 private val navy=Color.rgb(18,61,101)
 private var back:()->Unit={home()}
 private var busy=false
 private val prefs by lazy{getSharedPreferences("enrollment",MODE_PRIVATE)}
 override fun onCreate(savedInstanceState:Bundle?){
  super.onCreate(savedInstanceState)
  screen("حاضر | HADER",false);note("جاري فتح قاعدة البيانات المحلية")
  work({db=HaderDatabase.open(this);service=Administration(db,DeviceIdentity());service.actor()}){home()}
 }
 override fun onResume(){super.onResume();if(::service.isInitialized&&!busy)home()}
 override fun onDestroy(){worker.shutdown();super.onDestroy()}
 private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
 private fun screen(title:String,returnHome:Boolean=true){
  root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;layoutDirection=View.LAYOUT_DIRECTION_RTL;setPadding(dp(16),dp(16),dp(16),dp(12));fitsSystemWindows=true}
  val heading=TextView(this).apply{text=title;textSize=24f;setTextColor(Color.WHITE);setBackgroundColor(navy);gravity=Gravity.CENTER;setPadding(dp(12),dp(16),dp(12),dp(16))}
  root.addView(heading)
  if(returnHome)root.addView(Button(this).apply{text="الرئيسية";setOnClickListener{home()}})
  val scroll=ScrollView(this);body=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;layoutDirection=View.LAYOUT_DIRECTION_RTL}
  scroll.addView(body);root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f));setContentView(root)
 }
 private fun note(s:String){body.addView(TextView(this).apply{text=s;textSize=16f;setPadding(dp(4),dp(8),dp(4),dp(8));setTextIsSelectable(true)})}
 private fun button(text:String,click:()->Unit){body.addView(Button(this).apply{this.text=text;isAllCaps=false;setOnClickListener{if(!busy)click()}})}
 private fun error(e:Throwable){if(!isFinishing)AlertDialog.Builder(this).setTitle("تعذر التنفيذ").setMessage(if(e is IllegalArgumentException||e is IllegalStateException)e.message?:"بيانات غير صالحة" else "تحقق من البيانات أو الملف ثم أعد المحاولة").setPositiveButton("حسنًا",null).show()}
 private fun <T> work(task:()->T,done:(T)->Unit){
  if(busy)return;busy=true
  worker.execute{try{val result=task();runOnUiThread{busy=false;if(!isFinishing&&!isDestroyed)done(result)}}catch(e:Exception){runOnUiThread{busy=false;if(!isDestroyed)error(e)}}}
 }
 private fun form(title:String,fields:List<Pair<String,String>>,done:(List<String>)->Unit){
  val layout=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(8),dp(20),dp(8))}
  val edits=fields.map{(hint,value)->EditText(this).apply{this.hint=hint;setText(value);maxLines=3;layoutDirection=View.LAYOUT_DIRECTION_RTL}.also{layout.addView(it)}}
  val scroll=ScrollView(this).apply{addView(layout)}
  AlertDialog.Builder(this).setTitle(title).setView(scroll).setPositiveButton("حفظ"){_,_->done(edits.map{it.text.toString()})}.setNegativeButton("إلغاء",null).show()
 }
 private fun confirm(message:String,done:()->Unit){AlertDialog.Builder(this).setMessage(message).setPositiveButton("تأكيد"){_,_->done()}.setNegativeButton("إلغاء",null).show()}
 private fun choose(title:String,labels:List<String>,done:(Int)->Unit){if(labels.isEmpty()){Toast.makeText(this,"لا توجد بيانات",Toast.LENGTH_SHORT).show();return};AlertDialog.Builder(this).setTitle(title).setItems(labels.toTypedArray()){_,i->done(i)}.setNegativeButton("إلغاء",null).show()}
 private fun showText(title:String,value:String){AlertDialog.Builder(this).setTitle(title).setMessage(value).setPositiveButton("نسخ"){_,_->(getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("HADER",value))}.setNegativeButton("إغلاق",null).show()}
 private fun listRows(labels:List<String>,click:(Int)->Unit){
  val lv=ListView(this).apply{adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_list_item_1,labels);setOnItemClickListener{_,_,i,_->if(!busy)click(i)};isNestedScrollingEnabled=true}
  body.addView(lv,LinearLayout.LayoutParams(-1,dp(minOf(400,maxOf(56,labels.size*56)))))
 }
 private fun home():Unit=work({val u=service.actor();Triple(u,u?.let{service.groupName()},u?.let{service.activeTerm()})}){(u,g,t)->
  screen("حاضر | HADER",false);note("الإصدار "+BuildConfig.VERSION_NAME+" • يعمل دون إنترنت")
  prefs.edit().putBoolean("owner",u?.role==Rules.OWNER).apply()
  if(u==null){
   button("إنشاء مجموعة دراسية جديدة"){form("إنشاء مجموعة",listOf("اسم المجموعة" to "","اسم المندوب" to "")){v->work({service.createGroup(v[0],v[1])}){home()}}}
   button("الانضمام إلى مجموعة موجودة"){join()}
  }else{
   note("المجموعة: "+g+"\nالحساب: "+u.name+"\n"+when(u.role){Rules.OWNER->"المندوب الرئيسي";Rules.DEPUTY->"مسؤول مفوض";Rules.STUDENT->"طالب";else->"دكتور"})
   note("الفصل النشط: "+(t?.name?:"غير محدد")+"\nالتاريخ: "+LocalDate.now())
   if(u.role==Rules.OWNER||u.role==Rules.DEPUTY){
    button("إدارة الطلاب"){students()};button("إدارة الدكاترة"){teachers()};button("إدارة المواد"){subjects()}
    button("إدارة الجداول"){schedules()}
   }
   if(u.role==Rules.OWNER){
    button("الفصول الدراسية"){terms()};button("إدارة المسؤولين"){admins()};button("سجل العمليات"){audit()}
    button("الإعدادات وبصمة المندوب"){work({service.ownerFingerprint()}){showText("بصمة المندوب — تحقق منها مباشرة",it)}}
    FridayReminder.schedule(this)
    if(android.os.Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED&&!prefs.getBoolean("asked",false)){
     prefs.edit().putBoolean("asked",true).apply();requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),19)
    }
   }
   if(u.role==Rules.STUDENT){button("بياناتي وحالة الجهاز"){work({service.myStudent() to service.bindingStatus(u.id)}){(s,b)->showText("بياناتي",(s?.name?:"")+"\n"+(s?.universityId?:"")+"\n"+if(b)"الجهاز مرتبط محليًا" else "غير مرتبط")}};note("سجل الحضور غير مفعّل بعد")}
   if(u.role==Rules.TEACHER){button("المواد المرتبطة بي"){subjects()};note("التقارير غير مفعّلة بعد")}
   button("محاضرات اليوم"){viewSchedule(true)};button("الجدول الأسبوعي"){viewSchedule(false)}
   if(u.role!=Rules.OWNER)note("مزامنة بيانات المجموعة والجداول وتحديث الإلغاء بين الأجهزة غير متاحة بعد.")
  }
 }
 private fun join(){
  screen("الانضمام إلى مجموعة")
  note("اطلب تحديًا من المندوب. تحقق من بصمة مفتاحه عبر لقاء مباشر أو قناة موثوقة مستقلة. لا تختَر دورك بنفسك.")
  button("إنشاء إثبات الجهاز"){form("تحدي المندوب",listOf("نص التحدي" to "")){v->work({service.proof(v[0])}){proof->prefs.edit().putString("challenge",v[0].trim().split("|")[2]).apply();showText("أرسل الإثبات للمندوب",proof)}}}
  button("قبول التفويض الموقّع"){form("تفويض التسجيل",listOf("نص التفويض" to "","بصمة المندوب الموثوقة SHA-256" to "")){v->work({service.acceptGrant(v[0],prefs.getString("challenge","")!!,v[1])}){prefs.edit().remove("challenge").apply();home()}}}
 }
 private fun enroll(uid:String){
  choose("اعتماد جهاز",listOf("إنشاء تحدي جديد (10 دقائق)","اعتماد إثبات الجهاز","اعتماد جهاز بديل وإلغاء السابق محليًا")){i->
   if(i==0)work({service.challengeText(uid)}){showText("أرسل التحدي",it)}
   else form("إثبات الجهاز",listOf("النص الموقّع" to "")){v->confirm(if(i==2)"تغيير الجهاز يلغي الاعتماد السابق محليًا؛ يلزم إيصال الإلغاء للأجهزة الأخرى." else "اعتماد الجهاز لهذا الحساب؟"){
    work({val p=v[0].trim().split("|");require(p.size==3);service.approveDevice(p[0],p[1],p[2],i==2,uid)}){showText("التفويض الموقّع — أرسله للمستخدم",it)}
   }}
  }
 }
 private fun students(query:String=""):Unit=work({service.students(query)}){items->
  screen("إدارة الطلاب");note("عدد النتائج: "+items.size)
  button("بحث بالاسم أو الرقم"){form("بحث",listOf("بحث" to query)){students(it[0])}}
  button("إضافة طالب"){form("طالب جديد",listOf("الاسم الكامل" to "","الرقم الجامعي" to "")){v->work({service.addStudent(v[0],v[1])}){students()}}}
  button("استيراد CSV / XLSX"){startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{type="*/*";addCategory(Intent.CATEGORY_OPENABLE)},55)}
  listRows(items.map{it.name+" • "+it.universityId+if(it.active)"" else " (معطل)"}){i->val s=items[i]
   choose(s.name,listOf("تعديل البيانات","تغيير حالة الحساب","اعتماد جهاز")){action->when(action){
    0->form("تعديل الطالب",listOf("الاسم" to s.name,"الرقم الجامعي" to s.universityId)){v->work({service.updateStudent(s.id,v[0],v[1],s.active)}){students(query)}}
    1->confirm("تغيير حالة الحساب دون حذف السجلات؟"){work({service.updateStudent(s.id,s.name,s.universityId,!s.active)}){students(query)}}
    2->enroll(s.userId)
   }}
  }
 }
 @Deprecated("Android activity result API")
 override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
  super.onActivityResult(requestCode,resultCode,data)
  if(requestCode!=55||resultCode!=RESULT_OK)return
  val uri=data?.data?:return
  work({
   val file=contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{if(it.moveToFirst())it.getString(0) else ""}.orEmpty()
   val existing=service.students().map{it.universityId}.toSet()
   requireNotNull(contentResolver.openInputStream(uri)).use{StudentImport.read(it,file.substringAfterLast('.',""),existing)}
  }){preview->
   screen("معاينة الاستيراد");note("صالحة: "+preview.rows.size+" • غير صالحة: "+preview.issues.size)
   listRows(preview.rows.map{it.name+" • "+it.number}+preview.issues.map{"صف "+it.row+": "+it.reason}){}
   if(preview.rows.isNotEmpty())button("استيراد الصفوف الصالحة فقط"){confirm("تأكيد استيراد "+preview.rows.size+" طالبًا؟"){work({service.importStudents(preview.rows)}){n->Toast.makeText(this,"تم استيراد "+n,Toast.LENGTH_LONG).show();students()}}}
  }
 }
 private fun teachers(q:String=""):Unit=work({service.teachers(q)}){items->
  screen("الدكاترة");button("بحث"){form("بحث",listOf("الاسم" to q)){teachers(it[0])}}
  button("إضافة دكتور"){form("دكتور",listOf("الاسم" to "")){v->work({service.addTeacher(v[0])}){teachers()}}}
  listRows(items.map{it.name}){i->val t=items[i];choose(t.name,listOf("تعديل الاسم","اعتماد الجهاز")){a->if(a==0)form("تعديل",listOf("الاسم" to t.name)){v->work({service.updateTeacher(t.id,v[0])}){teachers()}}else enroll(t.userId)}}
 }
 private fun terms():Unit=work({service.terms()}){items->
  screen("الفصول الدراسية")
  button("إنشاء فصل نشط"){form("فصل جديد",listOf("اسم الفصل" to "")){v->work({service.createTerm(v[0])}){terms()}}}
  listRows(items.map{it.name+" • "+it.status}){i->val t=items[i];choose(t.name,listOf("عرض المواد","عرض الجداول","أرشفة الفصل")){a->when(a){0->subjects(t.id);1->schedules(t.id);2->confirm("أرشفة الفصل دون حذف أي بيانات؟"){work({service.archiveTerm(t.id)}){terms()}}}}}
 }
 private fun subjects(termId:String?=null):Unit=work({val t=termId?:service.activeTerm()?.id; t to (t?.let{service.subjects(it)}?:emptyList())}){(t,items)->
  screen("المواد")
  if(t==null){note("لا يوجد فصل نشط");return@work}
  work({service.actor()}){u->
   if(u?.role in listOf(Rules.OWNER,Rules.DEPUTY)){
    button("إضافة مادة"){work({service.teachers()}){ts->choose("الدكتور",ts.map{it.name}){i->form("مادة جديدة",listOf("اسم المادة" to "")){v->work({service.addSubject(t,ts[i].id,v[0])}){subjects(t)}}}}}
   }
   listRows(items.map{it.name+if(it.active)"" else " (مؤرشفة)"}){i->val s=items[i];if(u?.role in listOf(Rules.OWNER,Rules.DEPUTY))choose(s.name,listOf("تعديل الاسم والدكتور","تغيير حالة المادة")){a->
    if(a==1)confirm("تغيير حالة المادة مع الحفاظ على السجلات؟"){work({service.updateSubject(s.id,s.teacherId,s.name,!s.active)}){subjects(t)}}
    else work({service.teachers()}){ts->choose("الدكتور",ts.map{it.name}){k->form("تعديل المادة",listOf("الاسم" to s.name)){v->work({service.updateSubject(s.id,ts[k].id,v[0],s.active)}){subjects(t)}}}}
   }}
  }
 }
 private fun admins():Unit=work({service.admins()}){items->
  screen("المسؤولون")
  button("إضافة مسؤول مفوض"){form("المسؤول",listOf("الاسم" to "")){v->
   val selected=BooleanArray(Rules.permissions.size)
   AlertDialog.Builder(this).setTitle("نطاق الصلاحيات").setMultiChoiceItems(arrayOf("الطلاب","الدكاترة","المواد","الجداول"),selected){_,i,b->selected[i]=b}.setPositiveButton("اعتماد"){_,_->work({service.createDeputy(v[0],Rules.permissions.filterIndexed{i,_->selected[i]}.toSet())}){admins()}}.setNegativeButton("إلغاء",null).show()
  }}
  listRows(items.map{it.name+if(it.active)"" else " (ملغى)"}){i->val u=items[i];choose(u.name,listOf("اعتماد الجهاز","إلغاء الصلاحيات","إعداد عرض نقل المسؤولية")){a->when(a){0->enroll(u.id);1->confirm("إلغاء جميع صلاحياته محليًا؟"){work({service.revokeDeputy(u.id)}){admins()}};2->confirm("إنشاء عرض موقع معلق دون نقل الملكية؟"){work({service.pendingTransfer(u.id)}){showText("عرض معلق — لا يغير الملكية",it.signedOffer)}}}}}
 }
 private fun schedules(termId:String?=null):Unit=work({val t=termId?:service.activeTerm()?.id;t to (t?.let{service.schedules(it)}?:emptyList())}){(t,items)->
  screen("الجداول الأسبوعية")
  if(t==null){note("أنشئ فصلًا نشطًا أولًا");return@work}
  button("إنشاء جدول الأسبوع القادم"){work({service.newSchedule(t,Rules.nextWeek(LocalDate.now()),false)}){schedules(t)}}
  button("نسخ الأسبوع السابق كمسودة"){work({service.newSchedule(t,Rules.nextWeek(LocalDate.now()),true)}){schedules(t)}}
  button("إنشاء جدول الأسبوع الحالي"){work({service.newSchedule(t,Rules.week(LocalDate.now()),false)}){schedules(t)}}
  listRows(items.map{it.weekStart+" • v"+it.revision+" • "+it.status}){i->scheduleDetail(items[i])}
 }
 private fun scheduleDetail(s:WeeklySchedule):Unit=work({service.lectures(s.id) to service.subjects(s.termId)}){(ls,ss)->
  screen("جدول "+s.weekStart);note(if(s.status=="DRAFT")"مسودة غير معتمدة" else s.status)
  if(s.status=="DRAFT"){button("إضافة محاضرة"){editLecture(s,null,ss)};button("اعتماد الجدول"){confirm("اعتماد بعد فحص التعارض؟"){work({service.approve(s.id)}){schedules(s.termId)}}}}
  listRows(ls.map{l->(ss.find{it.id==l.subjectId}?.name?:"مادة")+" • "+lectureText(l)}){i->if(s.status=="DRAFT")editLecture(s,ls[i],ss)}
 }
 private fun time(m:Int)=String.format(java.util.Locale.ROOT,"%02d:%02d",m/60,m%60)
 private fun lectureText(l:Lecture)=l.date+" "+time(l.startMinute)+"–"+time(l.endMinute)+" "+l.room+" "+l.status
 private fun editLecture(s:WeeklySchedule,l:Lecture?,ss:List<Subject>){
  val active=ss.filter{it.active};choose("المادة",active.map{it.name}){i->
   val sub=active[i];form("المحاضرة",listOf("التاريخ YYYY-MM-DD" to (l?.date?:s.weekStart),"البداية HH:mm" to (l?.let{time(it.startMinute)}?:"08:00"),"النهاية HH:mm" to (l?.let{time(it.endMinute)}?:"09:00"),"القاعة" to (l?.room?:""))){v->
    choose("الحالة",listOf("عادية","تعويضية","ملغاة")){a->work({service.putLecture(s.id,l?.id,sub.id,LocalDate.parse(v[0]),Rules.minute(v[1]),Rules.minute(v[2]),v[3],listOf("SCHEDULED","MAKEUP","CANCELLED")[a])}){scheduleDetail(s)}}
   }
  }
 }
 private fun viewSchedule(today:Boolean):Unit=work({
  val t=service.activeTerm()?.id
  val now=LocalDate.now();val week=Rules.week(now).toString()
  val all=t?.let{service.schedules(it)}.orEmpty().filter{it.status=="APPROVED"&&it.weekStart<=week}
  val s=all.firstOrNull();val ls=s?.let{service.lectures(it.id)}.orEmpty()
  Triple(s,if(today)ls.filter{it.date==now.toString()}else ls,t?.let{service.subjects(it)}.orEmpty())
 }){(s,ls,ss)->
  screen(if(today)"محاضرات اليوم" else "الجدول الأسبوعي")
  if(s==null)note("لا يوجد جدول معتمد")else if(s.weekStart!=Rules.week(LocalDate.now()).toString())note("تنبيه: جدول سابق للمرجع فقط، ليس جدول الأسبوع الحالي")
  ls.forEach{l->note((ss.find{it.id==l.subjectId}?.name?:"مادة")+" • "+lectureText(l))}
  if(ls.isEmpty())note("لا توجد محاضرات متاحة")
 }
 private fun audit():Unit=work({service.auditLogs()}){items->screen("سجل العمليات");items.forEach{note(it.operation+" • "+it.actorId+"\n"+java.util.Date(it.createdAt)+" • "+it.targetId)}}
}
