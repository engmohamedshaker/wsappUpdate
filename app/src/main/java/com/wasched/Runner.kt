package com.wasched

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat

/** طابور مهام الإرسال: كل مهمة = (جدولة × وجهة واحدة) */
object Runner {
    private val queue = ArrayDeque<SendJob>()
    private var wl: PowerManager.WakeLock? = null

    @Synchronized
    fun poll(): SendJob? = queue.removeFirstOrNull()

    fun enqueue(ctx: Context, s: Schedule) {
        val app = ctx.applicationContext
        val text = Vars.apply(s.message)
        synchronized(this) {
            s.targets.forEach { queue.addLast(SendJob(s.id, it.name, it.pkg, text, s.attachmentPath)) }
        }
        Store.log(app, "بدء تنفيذ '${s.title}' (${s.targets.size} وجهة)")
        kick(app)
    }

    private fun kick(ctx: Context) {
        val svc = WaAccessibilityService.instance
        if (svc == null) {
            synchronized(this) { queue.clear() }
            val m = "خدمة إمكانية الوصول غير مفعّلة — لم يتم الإرسال"
            Store.log(ctx, m)
            Notifier.post(ctx, "فشل الإرسال", m)
            return
        }
        wake(ctx)
        svc.kick()
    }

    /** يوقظ الشاشة ويبقيها مضاءة أثناء التنفيذ */
    @Suppress("DEPRECATION")
    fun wake(ctx: Context) {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        release()
        wl = pm.newWakeLock(
            PowerManager.FULL_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
            "wasched:send"
        ).also { it.acquire(5 * 60 * 1000L) }
    }

    fun release() {
        try {
            wl?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        }
        wl = null
    }

    fun report(ctx: Context, job: SendJob, ok: Boolean, msg: String) {
        Store.log(ctx, msg)
        Store.get(ctx, job.scheduleId)?.let { s ->
            s.lastStatus = (if (ok) "✅ " else "❌ ") + msg
            Store.upsert(ctx, s)
        }
        if (!ok) Notifier.post(ctx, "فشل إرسال", msg)
    }
}

object Notifier {
    private const val CH = "wasched"

    fun post(ctx: Context, title: String, text: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CH, "تنبيهات الجدولة", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val pi = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        nm.notify(System.currentTimeMillis().toInt(), n)
    }
}

object Perms {
    fun accessibility(ctx: Context): Boolean {
        val enabled = android.provider.Settings.Secure.getString(
            ctx.contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val me = android.content.ComponentName(ctx, WaAccessibilityService::class.java)
        return enabled.split(':').any { android.content.ComponentName.unflattenFromString(it) == me }
    }

    fun overlay(ctx: Context): Boolean = android.provider.Settings.canDrawOverlays(ctx)

    fun exact(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < 31) return true
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager
        return am.canScheduleExactAlarms()
    }

    fun battery(ctx: Context): Boolean {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(ctx.packageName)
    }

    fun notif(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** الأذونات التي لا يعمل التطبيق بدونها */
    fun critical(ctx: Context): Boolean = accessibility(ctx) && overlay(ctx) && exact(ctx)
}
