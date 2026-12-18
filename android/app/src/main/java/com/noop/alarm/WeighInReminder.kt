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
import com.noop.data.WeightStore
import com.noop.ui.appLaunchIntent
import java.time.LocalDate
import java.util.Calendar

/**
 * The daily weigh-in reminder: a gentle morning notification at the wearer's chosen time, skipped on a
 * day that already has a weigh-in. Like the wind-down nudge it is inexact (a few minutes late costs
 * nothing, and it needs no exact-alarm permission) and re-armed after a reboot by
 * [SmartAlarmBootReceiver]. Off by default; switched on from the Weight screen.
 */
object WeighInReminder {
    private const val PREFS = "noop_weight_prefs"
    private const val KEY_ENABLED = "reminder_enabled"
    private const val KEY_MINUTE = "reminder_minute"
    const val DEFAULT_MINUTE = 7 * 60 + 30

    private const val REQUEST_CODE = 7411
    const val ACTION_REMIND = "com.noop.alarm.action.WEIGH_IN"
    const val CHANNEL_ID = "noop_weigh_in"
    private const val NOTIF_ID = 4411

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_ENABLED, false)

    /** Minute of the day the reminder fires (default 07:30). */
    fun minuteOfDay(ctx: Context): Int = prefs(ctx).getInt(KEY_MINUTE, DEFAULT_MINUTE).coerceIn(0, 24 * 60 - 1)

    /** Turn the reminder on or off at [minute], and (re)schedule or cancel it. */
    fun set(ctx: Context, enabled: Boolean, minute: Int = minuteOfDay(ctx)) {
        prefs(ctx).edit().putBoolean(KEY_ENABLED, enabled).putInt(KEY_MINUTE, minute.coerceIn(0, 24 * 60 - 1)).apply()
        if (enabled) schedule(ctx) else cancel(ctx)
    }

    /** Arm the daily alarm from the saved settings; cancels when the reminder is off. */
    fun schedule(ctx: Context) {
        cancel(ctx)
        if (!enabled(ctx)) return
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.setInexactRepeating(
            AlarmManager.RTC_WAKEUP,
            nextOccurrence(minuteOfDay(ctx)).timeInMillis,
            AlarmManager.INTERVAL_DAY,
            pendingIntent(ctx),
        )
    }

    fun cancel(ctx: Context) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(pendingIntent(ctx))
    }

    /** Raise the reminder, unless today already has a weigh-in. */
    fun fire(ctx: Context) {
        val today = LocalDate.now().toString()
        val loggedToday = runCatching { WeightStore.get(ctx).latest()?.day == today }.getOrDefault(false)
        if (loggedToday) return
        ensureChannel(ctx)
        runCatching {
            val open = PendingIntent.getActivity(
                ctx, REQUEST_CODE, appLaunchIntent(ctx),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val n = NotificationCompat.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_heart)
                .setContentTitle("Morning weigh-in")
                .setContentText("Step on the scale before breakfast to keep your trend accurate.")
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
            ctx, REQUEST_CODE, Intent(ctx, WeighInReceiver::class.java).setAction(ACTION_REMIND),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        runCatching {
            val mgr = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (mgr.getNotificationChannel(CHANNEL_ID) != null) return
            mgr.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Weigh-in reminder", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "An optional morning reminder to log your weight."
                    setShowBadge(false)
                },
            )
        }
    }

    /** The next time [minuteOfDay] comes round: today if still ahead, else tomorrow. */
    internal fun nextOccurrence(minuteOfDay: Int, now: Calendar = Calendar.getInstance()): Calendar =
        (now.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, minuteOfDay / 60)
            set(Calendar.MINUTE, minuteOfDay % 60)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= now.timeInMillis) add(Calendar.DAY_OF_YEAR, 1)
        }
}

/** Receives the daily weigh-in alarm. Not exported. */
class WeighInReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != WeighInReminder.ACTION_REMIND) return
        WeighInReminder.fire(context)
    }
}
