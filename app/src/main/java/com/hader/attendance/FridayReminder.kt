package com.hader.attendance
import android.app.*
import android.content.*
import android.os.Build
import java.time.*
class FridayReminder:BroadcastReceiver(){
 override fun onReceive(context:Context,intent:Intent){
  if(!context.getSharedPreferences("enrollment",Context.MODE_PRIVATE).getBoolean("owner",false))return
  if(intent.action=="com.hader.attendance.FRIDAY"){
   val nm=context.getSystemService(NotificationManager::class.java)
   nm.createNotificationChannel(NotificationChannel("schedule","الجدول الدراسي",NotificationManager.IMPORTANCE_DEFAULT))
   if(Build.VERSION.SDK_INT<33||context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)==android.content.pm.PackageManager.PERMISSION_GRANTED){
    val open=PendingIntent.getActivity(context,1,Intent(context,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    nm.notify(21,Notification.Builder(context,"schedule").setSmallIcon(R.drawable.ic_hader).setContentTitle("تجديد الجدول الأسبوعي").setContentText("راجع جدول الأسبوع القادم واعتمده").setContentIntent(open).setAutoCancel(true).build())
   }
  }
  schedule(context)
 }
 companion object{
  fun schedule(c:Context){
   val time=Rules.nextFriday(ZonedDateTime.now())
   val pi=PendingIntent.getBroadcast(c,22,Intent(c,FridayReminder::class.java).setAction("com.hader.attendance.FRIDAY"),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
   c.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,time.toInstant().toEpochMilli(),pi)
  }
 }
}
