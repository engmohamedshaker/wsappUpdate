package com.wasched

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import java.util.Calendar
import kotlin.random.Random

object Scheduler {
    const val ACTION_FIRE = "com.wasched.FIRE"

    /** أقرب ميعاد أساسي (بدون العشوائية) بعد now ، أو -1 لو مفيش ميعاد قادم */
    fun computeNext(s: Schedule, now: Long): Long {
        if (!s.repeat) {
            val base = if (s.startDate > 0) s.startDate else now
            val c = Calendar.getInstance()
            c.timeInMillis = base
            c.set(Calendar.HOUR_OF_DAY, s.hour)
            c.set(Calendar.MINUTE, s.minute)
            c.set(Calendar.SECOND, 0)
            c.set(Calendar.MILLISECOND, 0)
            return if (c.timeInMillis > now) c.timeInMillis else -1L
        }
        val first = Calendar.getInstance()
        first.timeInMillis = maxOf(now, s.startDate)
        for (i in 0..400) {
            val c = first.clone() as Calendar
            c.add(Calendar.DAY_OF_YEAR, i)
            c.set(Calendar.HOUR_OF_DAY, s.hour)
            c.set(Calendar.MINUTE, s.minute)
            c.set(Calendar.SECOND, 0)
            c.set(Calendar.MILLISECOND, 0)
            val t = c.timeInMillis
            if (t <= now) continue
            if (s.startDate > 0 && t < s.startDate) continue
            if (s.endDate > 0 && t > s.endDate) return -1L
            val dow = c.get(Calendar.DAY_OF_WEEK) - 1
            if (((s.daysMask shr dow) and 1) == 1) return t
        }
        return -1L
    }

    private fun pendingIntent(ctx: Context, id: String): PendingIntent {
        val i = Intent(ctx, AlarmReceiver::class.java)
        i.action = ACTION_FIRE
        i.putExtra("id", id)
        return PendingIntent.getBroadcast(
            ctx, id.hashCode(), i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun cancel(ctx: Context, id: String) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(pendingIntent(ctx, id))
    }

    /**
     * يحسب الميعاد القادم ويضبط المنبّه ويحفظ الجدولة.
     * يرجع false لو الجدولة منتهية (فتتحول إلى متوقفة).
     */
    fun apply(ctx: Context, s: Schedule): Boolean {
        cancel(ctx, s.id)
        if (!s.enabled) {
            s.nextTrigger = 0
            Store.upsert(ctx, s)
            return true
        }
        val base = computeNext(s, System.currentTimeMillis())
        if (base < 0) {
            s.enabled = false
            s.nextTrigger = 0
            Store.upsert(ctx, s)
            Store.log(ctx, "انتهت أو توقفت الجدولة '${s.title}' (لا يوجد ميعاد قادم)")
            return false
        }
        var trig = base
        if (s.repeat && s.jitterMin > 0) {
            trig += Random.nextInt(0, s.jitterMin + 1) * 60_000L + Random.nextInt(0, 60) * 1000L
        }
        setAlarm(ctx, s.id, trig)
        s.nextTrigger = trig
        Store.upsert(ctx, s)
        return true
    }

    private fun setAlarm(ctx: Context, id: String, at: Long) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = pendingIntent(ctx, id)
        val canExact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        try {
            if (canExact) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            }
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    fun rescheduleAll(ctx: Context) {
        Store.all(ctx).filter { it.enabled }.forEach { apply(ctx, it) }
    }
}
