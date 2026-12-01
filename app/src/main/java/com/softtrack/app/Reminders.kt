package com.softtrack.app

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters

/**
 * Напоминания: по одному будильнику на каждую пару «привычка + день недели».
 * Следующее срабатывание считается в текущем часовом поясе, поэтому смена пояса и перевод часов
 * учитываются при каждом пересчёте (запуск, загрузка, смена времени/пояса, срабатывание).
 */
object Reminders {
    const val CHANNEL = "habit_reminders_v2"
    const val ACTION_REMIND = "com.softtrack.app.REMIND"
    const val ACTION_DONE = "com.softtrack.app.DONE"
    const val ACTION_SNOOZE = "com.softtrack.app.SNOOZE"
    private const val PREFS = "settings"

    fun enabled(ctx: Context): Boolean = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("notify", true)

    fun canNotify(ctx: Context): Boolean = NotificationManagerCompat.from(ctx).areNotificationsEnabled()

    fun canExact(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < 31) return true
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return false
        return am.canScheduleExactAlarms()
    }

    fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CHANNEL, "Напоминания о привычках", NotificationManager.IMPORTANCE_HIGH)
            ch.description = "Напоминания в выбранные дни и время"
            ch.enableVibration(true)
            ch.lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            ctx.getSystemService(NotificationManager::class.java)?.createNotificationChannel(ch)
        }
    }

    private fun code(habitId: Long, dow: Int): Int = (habitId * 8 + dow).toInt()

    private fun alarmIntent(ctx: Context, habitId: Long, dow: Int): PendingIntent {
        val i = Intent(ctx, ReminderReceiver::class.java).setAction(ACTION_REMIND)
            .putExtra("habitId", habitId).putExtra("dow", dow)
        return PendingIntent.getBroadcast(ctx, code(habitId, dow), i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    fun nextTrigger(dow: Int, minutes: Int, now: ZonedDateTime = ZonedDateTime.now()): ZonedDateTime {
        var t = now.with(TemporalAdjusters.nextOrSame(DayOfWeek.of(dow)))
            .withHour(minutes / 60).withMinute(minutes % 60).withSecond(0).withNano(0)
        if (!t.isAfter(now)) t = t.plusWeeks(1)
        return t
    }

    /** Полностью пересобирает будильники по текущему расписанию. */
    fun rescheduleAll(ctx: Context) {
        val app = ctx.applicationContext
        val am = app.getSystemService(AlarmManager::class.java) ?: return
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val wanted = LinkedHashMap<Int, Pair<Long, Int>>() // code -> (habitId, dow)
        val times = HashMap<Int, Int>()
        if (enabled(app)) {
            val snap = HabitDb.get(app).loadSnapshot()
            for (h in snap.habits) {
                if (h.archived || !h.isGood || !h.remindersOn) continue
                for (r in snap.rulesOf(h.id)) {
                    if (r.to != null || r.minutes < 0) continue
                    val c = code(h.id, r.dow)
                    wanted[c] = h.id to r.dow
                    times[c] = r.minutes
                }
            }
        }
        val old = prefs.getStringSet("alarm_codes", emptySet()) ?: emptySet()
        old.forEach { s ->
            val c = s.toIntOrNull() ?: return@forEach
            if (c !in wanted) {
                val i = Intent(app, ReminderReceiver::class.java).setAction(ACTION_REMIND)
                val pi = PendingIntent.getBroadcast(app, c, i, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
                if (pi != null) { am.cancel(pi); pi.cancel() }
            }
        }
        for ((c, hd) in wanted) {
            val at = nextTrigger(hd.second, times[c] ?: 0).toInstant().toEpochMilli()
            setExactAlarm(app, am, at, alarmIntent(app, hd.first, hd.second))
        }
        prefs.edit().putStringSet("alarm_codes", wanted.keys.map { it.toString() }.toSet()).apply()
    }

    /**
     * setAlarmClock срабатывает вовремя даже в Doze и на экономии энергии, не требует отдельного разрешения
     * и не прерывается ограничением «раз в 9 минут» у обычных точных будильников.
     */
    private fun setExactAlarm(ctx: Context, am: AlarmManager, at: Long, pi: PendingIntent) {
        try {
            am.setAlarmClock(AlarmManager.AlarmClockInfo(at, openAppIntent(ctx)), pi)
        } catch (e: SecurityException) {
            try { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) } catch (e2: SecurityException) { }
        }
    }

    /** Отложить напоминание: одноразовый будильник через 30 минут. */
    fun snooze(ctx: Context, habitId: Long, minutes: Int = 30) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val i = Intent(ctx, ReminderReceiver::class.java).setAction(ACTION_REMIND)
            .putExtra("habitId", habitId).putExtra("dow", 0).putExtra("snooze", true)
        val pi = PendingIntent.getBroadcast(ctx, 400000 + habitId.toInt(), i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        setExactAlarm(ctx, am, System.currentTimeMillis() + minutes * 60_000L, pi)
        NotificationManagerCompat.from(ctx).cancel(habitId.toInt())
    }

    private fun openAppIntent(ctx: Context): PendingIntent =
        PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun post(ctx: Context, id: Int, title: String, text: String, habitId: Long?) {
        if (!canNotify(ctx)) return
        ensureChannel(ctx)
        val b = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_star)
            .setContentTitle(title)
            .setContentText(text)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(ctx))
        if (habitId != null) {
            val done = Intent(ctx, ReminderReceiver::class.java).setAction(ACTION_DONE).putExtra("habitId", habitId)
            b.addAction(0, "Выполнено", PendingIntent.getBroadcast(ctx, 100000 + habitId.toInt(), done,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            val snooze = Intent(ctx, ReminderReceiver::class.java).setAction(ACTION_SNOOZE).putExtra("habitId", habitId)
            b.addAction(0, "Через 30 мин", PendingIntent.getBroadcast(ctx, 300000 + habitId.toInt(), snooze,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        }
        try { NotificationManagerCompat.from(ctx).notify(id, b.build()) } catch (e: SecurityException) { }
    }

    fun showReminder(ctx: Context, habitId: Long, dow: Int, snoozed: Boolean = false) {
        if (!enabled(ctx)) return
        val snap = HabitDb.get(ctx).loadSnapshot()
        val h = snap.habits.firstOrNull { it.id == habitId } ?: return
        val today = LocalDate.now()
        if (h.archived || !h.remindersOn || !snap.isScheduled(h, today) || (!snoozed && today.dayOfWeek.value != dow)) return
        if (snap.isDone(h, today)) return
        val m = snap.reminderMinutes(h, today)
        post(ctx, habitId.toInt(), h.title, if (m != null) "Запланировано на сегодня, ${fmtTime(m)}" else "Запланировано на сегодня", habitId)
    }

    fun showTest(ctx: Context) = post(ctx, 1, "SoftTrack", "Уведомления работают", null)
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getLongExtra("habitId", -1L)
        when (intent.action) {
            Reminders.ACTION_REMIND -> {
                if (id >= 0) Reminders.showReminder(ctx, id, intent.getIntExtra("dow", 0), intent.getBooleanExtra("snooze", false))
                Reminders.rescheduleAll(ctx)
            }
            Reminders.ACTION_SNOOZE -> if (id >= 0) Reminders.snooze(ctx, id)
            Reminders.ACTION_DONE -> {
                if (id >= 0) HabitDb.get(ctx).setStatus(id, LocalDate.now().toString(), 1)
                NotificationManagerCompat.from(ctx).cancel(id.toInt())
            }
        }
    }
}

/** Загрузка устройства, обновление приложения, смена времени или часового пояса. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Reminders.rescheduleAll(ctx)
    }
}
