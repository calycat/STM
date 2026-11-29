package com.soundsthatmatter.stm

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log

/** True while Do Not Disturb, or any mode that filters interruptions, is on and STM should respect it. */
fun Context.dndSilences(s: Settings): Boolean {
    if (!s.quietInDnd) return false
    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
    return nm.currentInterruptionFilter != android.app.NotificationManager.INTERRUPTION_FILTER_ALL
}

/**
 * Plays STM's sounds on the alarm channel, which is heard on vibrate and silent
 * (and through Do Not Disturb unless alarms are blocked there).
 */
object Sounder {
    private const val TAG = "STM"
    private val handler = Handler(Looper.getMainLooper())
    private var ring: MediaPlayer? = null
    private var ringHeld = false
    private val stopRingRunnable = Runnable { stopRing() }

    // STM's own volume: the alarm volume is raised (or lowered) to the chosen level
    // while a sound plays, then put back. All calls happen on the main thread.
    private var appContext: Context? = null
    private var volumeHolds = 0
    private var savedVolume: Int? = null

    private fun holdVolume(ctx: Context) {
        val s = Store.get(ctx).settings.value
        if (!s.ownVolume) return
        val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        appContext = ctx.applicationContext
        if (volumeHolds == 0) savedVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        volumeHolds++
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        val target = Math.round(max * s.volumePercent / 100f).coerceIn(1, max)
        runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, target, 0) }
    }

    private fun releaseVolume() {
        if (volumeHolds == 0) return
        volumeHolds--
        if (volumeHolds > 0) return
        val ctx = appContext ?: return
        val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        savedVolume?.let { v -> runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, v, 0) } }
        savedVolume = null
    }

    private val alarmAttrs: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    fun playText(ctx: Context, uriString: String?) {
        val uri = uriString?.let(Uri::parse)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            ?: return
        var held = false
        try {
            MediaPlayer().apply {
                setAudioAttributes(alarmAttrs)
                setDataSource(ctx.applicationContext, uri)
                setOnCompletionListener { it.release(); releaseVolume() }
                setOnErrorListener { mp, _, _ -> mp.release(); releaseVolume(); true }
                prepare()
                holdVolume(ctx)
                held = true
                start()
            }
        } catch (e: Exception) {
            Log.w(TAG, "text sound failed", e)
            if (held) releaseVolume()
        }
    }

    fun startRing(ctx: Context, uriString: String?, maxMillis: Long = 60_000) {
        stopRing()
        val uri = uriString?.let(Uri::parse)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ?: return
        try {
            ring = MediaPlayer().apply {
                setAudioAttributes(alarmAttrs)
                setDataSource(ctx.applicationContext, uri)
                isLooping = true
                prepare()
            }
            holdVolume(ctx)
            ringHeld = true
            ring?.start()
            handler.postDelayed(stopRingRunnable, maxMillis)
        } catch (e: Exception) {
            Log.w(TAG, "ring failed", e)
            stopRing()
        }
    }

    fun stopRing() {
        handler.removeCallbacks(stopRingRunnable)
        ring?.let { mp ->
            runCatching { mp.stop() }
            mp.release()
        }
        ring = null
        if (ringHeld) {
            ringHeld = false
            releaseVolume()
        }
    }
}
