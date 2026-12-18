package com.noop.alarm

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.noop.R
import com.noop.data.SkinStore
import com.noop.ui.appLaunchIntent
import java.time.LocalDate

/**
 * The daily skin selfie reminder (Boop): a gentle notification at the wearer's chosen time, skipped
 * when today already has a selfie. Inexact like the weigh-in reminder, re-armed after a reboot by
 * [SmartAlarmBootReceiver]. Off by default; switched on from the Skin screen.
 */
object SkinReminder {
    private const val PREFS = "noop_skin_prefs"
    private const val KEY_ENABLED = "reminder_enabled"
    private const val KEY_MINUTE = "reminder_minute"
    const val DEFAULT_MINUTE = 8 * 60

    private const val REQUEST_CODE = 7431
    const val ACTION_REMIND = "com.noop.alarm.action.SKIN_SELFIE"
    const val CHANNEL_ID = "noop_skin_selfie"
    private const val NOTIF_ID = 4431

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_ENABLED, false)
    fun minuteOfDay(ctx: Context): Int = prefs(ctx).getInt(KEY_MINUTE, DEFAULT_MINUTE).coerceIn(0, 24 * 60 - 1)

    fun set(ctx: Context, enabled: Boolean, minute: Int = minuteOfDay(ctx)) {
        prefs(ctx).edit().putBoolean(KEY_ENABLED, enabled).putInt(KEY_MINUTE, minute.coerceIn(0, 24 * 60 - 1)).apply()
        if (enabled) schedule(ctx) else cancel(ctx)
    }

    fun schedule(ctx: Context) {
        cancel(ctx)
        if (!enabled(ctx)) return
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.setInexactRepeating(
            AlarmManager.RTC_WAKEUP,
            WeighInReminder.nextOccurrence(minuteOfDay(ctx)).timeInMillis,
            AlarmManager.INTERVAL_DAY,
            pendingIntent(ctx),
        )
    }

    fun cancel(ctx: Context) {
        (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(pendingIntent(ctx))
    }

    fun fire(ctx: Context) {
        if (SkinStore.hasPhoto(ctx, LocalDate.now().toString())) return
        ensureChannel(ctx)
        runCatching {
            val open = PendingIntent.getActivity(
                ctx, REQUEST_CODE, appLaunchIntent(ctx),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val n = NotificationCompat.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_heart)
                .setContentTitle("Skin selfie")
                .setContentText("Same spot, same light: take today's selfie to track your skin.")
                .setContentIntent(open)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .build()
            (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIF_ID, n)
        }
    }

    private fun pendingIntent(ctx: Context): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, REQUEST_CODE, Intent(ctx, SkinReminderReceiver::class.java).setAction(ACTION_REMIND),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        runCatching {
            val mgr = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (mgr.getNotificationChannel(CHANNEL_ID) != null) return
            mgr.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Skin selfie reminder", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "An optional daily reminder to take your skin selfie."
                    setShowBadge(false)
                },
            )
        }
    }
}

/** Receives the daily skin selfie alarm. Not exported. */
class SkinReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != SkinReminder.ACTION_REMIND) return
        SkinReminder.fire(context)
    }
}
