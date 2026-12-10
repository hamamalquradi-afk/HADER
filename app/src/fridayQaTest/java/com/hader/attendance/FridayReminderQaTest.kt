package com.hader.attendance

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic receiver regression. Calls the real receiver, not the protected platform broadcast. */
@RunWith(AndroidJUnit4::class)
class FridayReminderQaTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val manager get() = context.getSystemService(NotificationManager::class.java)
    private val friday = "com.hader.attendance.FRIDAY"
    private fun receiverIntent(action: String) = Intent(context, FridayReminder::class.java).setAction(action)
    private fun pending() = PendingIntent.getBroadcast(context, 22, receiverIntent(friday),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE)
    private fun visible() = manager.activeNotifications.filter { it.id == 21 && it.notification.channelId == "schedule" }
    private fun cleanup() {
        manager.cancel(21)
        pending()?.let {
            context.getSystemService(AlarmManager::class.java).cancel(it)
            it.cancel()
        }
    }
    private fun waitForOne(): Boolean {
        repeat(35) {
            if (visible().size == 1) return true
            SystemClock.sleep(100)
        }
        return false
    }

    @Test fun ownerReminderRespectsPermissionAndClockChanges() {
        val expected = requireNotNull(InstrumentationRegistry.getArguments().getString("fridayPermission"))
        require(expected in setOf("granted", "denied"))
        val granted = Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        assertEquals("Harness must configure actual OS permission", expected == "granted", granted)
        val preferences = context.getSharedPreferences("enrollment", Context.MODE_PRIVATE)
        assertFalse("Use a fresh synthetic QA install only", preferences.contains("owner"))
        val receiver = FridayReminder()
        try {
            assertTrue(preferences.edit().putBoolean("owner", false).commit())
            receiver.onReceive(context, receiverIntent(friday))
            assertNull("Non-owner must not arm reminder", pending())
            assertTrue("Non-owner must not see notification", visible().isEmpty())

            assertTrue(preferences.edit().putBoolean("owner", true).commit())
            receiver.onReceive(context, receiverIntent(Intent.ACTION_TIMEZONE_CHANGED))
            assertNotNull("Clock change must create the next reminder token", pending())
            assertTrue("Clock change must not post a Friday reminder immediately", visible().isEmpty())

            receiver.onReceive(context, receiverIntent(friday))
            if (granted) {
                assertTrue("Owner notification must be posted", waitForOne())
                val notice = visible().single().notification
                assertEquals("تجديد الجدول الأسبوعي", notice.extras.getCharSequence("android.title").toString())
                assertEquals("راجع جدول الأسبوع القادم واعتمده", notice.extras.getCharSequence("android.text").toString())
                assertNotNull("Notification provides an app entry point", notice.contentIntent)
            } else {
                SystemClock.sleep(350)
                assertTrue("Denied permission must not post", visible().isEmpty())
            }
            assertNotNull("Permission denial must not erase the next reminder token", pending())
        } finally {
            cleanup()
            assertTrue(preferences.edit().remove("owner").commit())
        }
    }
}
