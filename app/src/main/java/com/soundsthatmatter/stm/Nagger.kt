package com.soundsthatmatter.stm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock

/**
 * Repeats a tone after a missed call from someone on the list, until the
 * missed-call notification is checked or dismissed.
 */
object Nagger {
    /** Safety net: never keep beeping longer than this. */
    private const val MAX_NAG_MS = 12 * 60 * 60_000L

    fun add(ctx: Context, key: String, name: String) {
        val store = Store.get(ctx)
        val wasEmpty = store.nags.value.isEmpty()
        store.setNags(store.nags.value + (key to name))
        if (wasEmpty) {
            store.nagSince = System.currentTimeMillis()
            schedule(ctx)
        }
    }

    fun remove(ctx: Context, key: String) {
        val store = Store.get(ctx)
        if (key !in store.nags.value) return
        store.setNags(store.nags.value - key)
        if (store.nags.value.isEmpty()) cancel(ctx)
    }

    fun clear(ctx: Context) {
        Store.get(ctx).setNags(emptyMap())
        cancel(ctx)
    }

    fun expired(ctx: Context): Boolean =
        System.currentTimeMillis() - Store.get(ctx).nagSince > MAX_NAG_MS

    fun schedule(ctx: Context) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val minutes = Store.get(ctx).settings.value.missedEveryMinutes.coerceAtLeast(1)
        val at = SystemClock.elapsedRealtime() + minutes * 60_000L
        val pi = pending(ctx)
        if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi)
        } else {
            am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi)
        }
    }

    private fun cancel(ctx: Context) {
        (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(pending(ctx))
    }

    private fun pending(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx.applicationContext, 1, Intent(ctx.applicationContext, NagReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

class NagReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent?) {
        val store = Store.get(ctx)
        StmListener.instance?.reconcileNags()
        val s = store.settings.value
        if (store.nags.value.isEmpty()) return
        if (!s.enabled || !s.missedNag || Nagger.expired(ctx)) {
            Nagger.clear(ctx)
            return
        }
        // Skip the beep during Do Not Disturb, but keep the reminder going for afterwards.
        if (!ctx.dndSilences(s)) {
            // Use the tone of whoever called, so the beep says who it was.
            val caller = store.nags.value.values.first()
            val person = store.people.value.firstOrNull { it.name == caller }
            Sounder.playText(ctx, person?.missedSoundUri ?: s.missedSoundUri)
        }
        Nagger.schedule(ctx)
    }
}
