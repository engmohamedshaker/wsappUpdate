package com.wasched

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getStringExtra("id") ?: return
        val s = Store.get(ctx, id) ?: return
        if (!s.enabled) return

        s.lastRun = System.currentTimeMillis()
        Runner.enqueue(ctx, s)

        if (s.repeat) {
            // يجدول الميعاد التالي تلقائياً حتى تاريخ النهاية (أو لحين الإيقاف يدوياً)
            Scheduler.apply(ctx, s)
        } else {
            s.enabled = false
            s.nextTrigger = 0
            Store.upsert(ctx, s)
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Scheduler.rescheduleAll(ctx)
    }
}
