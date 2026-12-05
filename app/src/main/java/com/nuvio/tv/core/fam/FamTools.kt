package com.nuvio.tv.core.fam

import android.app.Activity
import android.app.AlarmManager
import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Window
import com.nuvio.tv.BuildConfig
import java.util.Calendar

/**
 * Nuvio Fam extras:
 *  - "Restart" in the left menu: closes Nuvio Fam completely and opens it again.
 *  - Nightly tidy-up: around 3 am, if Nuvio Fam isn't being used (nothing playing, no remote
 *    press for 30 min, or not on screen), it closes itself completely.
 */
object FamTools {
    const val RESTART_ROUTE = "fam_restart"
    private const val TAG = "NuvioFam"
    private const val IDLE_MS = 30 * 60 * 1000L

    @Volatile private var lastInteraction = SystemClock.elapsedRealtime()
    @Volatile private var resumedCount = 0
    @Volatile private var started = false

    fun init(activity: Activity) {
        if (!BuildConfig.FAM_LOCKED) return
        watchWindow(activity)
        if (started) return
        started = true
        val app = activity.application
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(a: Activity, b: Bundle?) = watchWindow(a)
            override fun onActivityResumed(a: Activity) { resumedCount++; lastInteraction = SystemClock.elapsedRealtime() }
            override fun onActivityPaused(a: Activity) { resumedCount = (resumedCount - 1).coerceAtLeast(0) }
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
        scheduleNightly(app)
    }

    /** Restart button: open Nuvio Fam again in a moment, then end this process. */
    fun restart(context: Context) {
        val app = context.applicationContext
        val launch = app.packageManager.getLeanbackLaunchIntentForPackage(app.packageName)
            ?: app.packageManager.getLaunchIntentForPackage(app.packageName)
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            val pi = PendingIntent.getActivity(
                app, 4201, launch,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT
            )
            val am = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.set(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + 800, pi)
        }
        (context as? Activity)?.finishAffinity()
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    private fun watchWindow(a: Activity) {
        val w: Window = a.window ?: return
        val inner = w.callback ?: return
        if (inner is TouchTracker) return
        w.callback = TouchTracker(inner)
    }

    private class TouchTracker(private val inner: Window.Callback) : Window.Callback by inner {
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            lastInteraction = SystemClock.elapsedRealtime()
            return inner.dispatchKeyEvent(event)
        }
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            lastInteraction = SystemClock.elapsedRealtime()
            return inner.dispatchTouchEvent(event)
        }
    }

    // ---- nightly close ----

    fun scheduleNightly(context: Context) {
        val app = context.applicationContext
        val next = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 3); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
        }
        val pi = PendingIntent.getBroadcast(
            app, 4202, Intent(app, NightlyReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val am = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        // Inexact is fine ("around 3 am"); allowed while the box is idle.
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.timeInMillis, pi)
    }

    internal fun nightlyCheck(context: Context) {
        val app = context.applicationContext
        val audio = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val playing = audio.isMusicActive
        val idle = SystemClock.elapsedRealtime() - lastInteraction > IDLE_MS
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        if (hour !in 2..5) { scheduleNightly(app); return }
        if (playing || (resumedCount > 0 && !idle)) {
            // Someone's watching: try again in an hour (still overnight)
            Log.d(TAG, "nightly: in use, checking again in 1 h")
            val pi = PendingIntent.getBroadcast(
                app, 4202, Intent(app, NightlyReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            (app.getSystemService(Context.ALARM_SERVICE) as AlarmManager)
                .setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 60 * 60 * 1000L, pi)
            return
        }
        Log.d(TAG, "nightly: closing Nuvio Fam")
        scheduleNightly(app)   // tomorrow (the alarm survives the process ending)
        android.os.Process.killProcess(android.os.Process.myPid())
    }
}

class NightlyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            FamTools.scheduleNightly(context)
            return
        }
        FamTools.nightlyCheck(context)
    }
}
