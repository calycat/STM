package com.soundsthatmatter.stm

import android.app.Notification
import android.app.NotificationManager
import android.app.Person as AndroidPerson
import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.telephony.TelephonyManager
import androidx.core.app.NotificationCompat

/** Watches incoming notifications and sounds for the people who matter. */
class StmListener : NotificationListenerService() {

    /** Notification key -> signature of the last message handled, to skip re-posts. */
    private val seen = object : LinkedHashMap<String, String>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 200
    }
    /** Person id -> when their text tone last played, for the burst limit. */
    private val lastTextTone = HashMap<String, Long>()
    private var ringKey: String? = null
    private var ringPkg: String? = null
    private val handler = Handler(Looper.getMainLooper())

    private var sawPhoneRinging = false

    /**
     * While ringing, watch for the call ending or being answered. With phone-state
     * permission the phone's own call state decides; otherwise fall back to the audio
     * mode switching into a call.
     */
    private val answeredPoll = object : Runnable {
        override fun run() {
            if (ringKey == null) return
            val state = phoneCallState()
            if (state == TelephonyManager.CALL_STATE_RINGING) {
                sawPhoneRinging = true
            } else if (state != null && sawPhoneRinging) {
                diag("ring stop: phone state $state (no longer ringing)")
                stopRing()
                return
            } else {
                val mode = (getSystemService(Context.AUDIO_SERVICE) as AudioManager).mode
                if (mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION) {
                    diag("ring stop: audio mode $mode, phone state $state")
                    stopRing()
                    return
                }
            }
            handler.postDelayed(this, 300)
        }
    }

    /** The phone's call state, or null without the phone-state permission. */
    private fun phoneCallState(): Int? {
        if (checkSelfPermission(android.Manifest.permission.READ_PHONE_STATE) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return null
        val tm = getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return null
        @Suppress("DEPRECATION")
        return runCatching { tm.callState }.getOrNull()
    }

    private fun diag(line: String) {
        Log.d(TAG, line)
        Store.get(this).addDiag(line)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val n = sbn.notification ?: return

        if (n.category == Notification.CATEGORY_CALL) logCall("posted", sbn)
        if (isIncomingCall(n)) {
            handleCall(sbn, n)
            return
        }
        // The phone app re-posts the call notification in other forms while it is still
        // ringing (e.g. when the full-screen call screen opens), so only an unmistakably
        // answered call stops the ring here.
        if (ringKey != null && sbn.packageName == ringPkg && looksAnswered(n)) {
            diag("ring stop: call notification shows an active call")
            stopRing()
        }

        if (handleMissedCall(sbn, n)) return

        handleMessage(sbn, n)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.notification?.category == Notification.CATEGORY_CALL) logCall("removed", sbn)
        // The ringing notification can be swapped for another one mid-ring; only stop
        // if no incoming-call notification from that app is left a moment later.
        if (sbn.key == ringKey) handler.postDelayed({ stopUnlessStillIncoming() }, 700)
        seen.remove(sbn.key)
        Nagger.remove(this, sbn.key) // the missed call was checked or dismissed
    }

    override fun onListenerConnected() {
        instance = this
        reconcileNags()
        // Alarms do not survive a reboot or an app update; pick the reminder back up.
        if (Store.get(this).nags.value.isNotEmpty()) Nagger.schedule(this)
    }

    override fun onListenerDisconnected() {
        instance = null
        stopRing()
    }

    /** Drops reminders whose missed-call notification is no longer showing. */
    fun reconcileNags() {
        val active = runCatching { activeNotifications.map { it.key }.toSet() }.getOrNull() ?: return
        Store.get(this).nags.value.keys.filterNot { it in active }.forEach { Nagger.remove(this, it) }
    }

    // ---- missed calls ----

    /** Returns true if this was a missed-call notification (handled here either way). */
    private fun handleMissedCall(sbn: StatusBarNotification, n: Notification): Boolean {
        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val lastMessage = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
            ?.messages?.lastOrNull()?.text?.toString()
        if (!Rules.isMissedCall(n.category, title, text) &&
            !Rules.isMissedCall(null, null, lastMessage)
        ) return false
        if (sbn.packageName == ringPkg) {
            diag("ring stop: missed-call notification")
            stopRing()
        }
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return true

        val store = Store.get(this)
        val s = store.settings.value
        if (sbn.key in store.nags.value) return true // already reminding about this one

        val big = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        val person = Rules.findMentioned(store.people.value, listOf(title, text, big))

        // The phone app re-posts this notification as it fills in details (a voicemail
        // transcript, say); handle it once unless a listed caller newly appears in it.
        val signature = "missed|${person?.id}"
        if (seen[sbn.key] == signature) return true
        seen[sbn.key] = signature
        val verdict: String
        var sounded = false
        if (!s.enabled) {
            verdict = "STM is off"
        } else if (person == null) {
            verdict = "Not on your list"
        } else if (!s.missedNag) {
            verdict = "Missed-call reminders are off"
        } else if (dndSilences(s)) {
            // Stay quiet now, but keep the reminder so it starts once Do Not Disturb ends.
            Nagger.add(this, sbn.key, person.name)
            verdict = "Quiet: Do Not Disturb is on (will remind after)"
        } else {
            Sounder.playText(this, person.missedSoundUri ?: s.missedSoundUri)
            Nagger.add(this, sbn.key, person.name)
            sounded = true
            verdict = "Reminding every ${s.missedEveryMinutes} min until checked"
        }
        val shown = person?.name
            ?: listOf(text, title).firstOrNull { !it.isNullOrBlank() && !Rules.isMissedCall(null, it, null) }
            ?: "(unknown)"
        store.addLog(
            LogEntry(
                time = System.currentTimeMillis(), pkg = sbn.packageName, isCall = true,
                sender = shown, text = "Missed call", verdict = verdict, sounded = sounded,
            )
        )
        return true
    }

    // ---- messages ----

    private fun handleMessage(sbn: StatusBarNotification, n: Notification) {
        val store = Store.get(this)
        val s = store.settings.value
        if (sbn.packageName !in s.apps && !isTestPost(sbn)) return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (sbn.isOngoing || n.category == Notification.CATEGORY_CALL) return

        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        var sender: String? = null
        var conversation: String? = null
        var text: String
        var stamp = sbn.postTime

        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
        val last = style?.messages?.lastOrNull()
        if (last != null) {
            // A message with no person is the user's own reply.
            sender = last.person?.name?.toString() ?: return
            if (sender == style.user.name?.toString()) return
            conversation = style.conversationTitle?.toString()
            text = last.text?.toString().orEmpty()
            stamp = last.timestamp
            if (System.currentTimeMillis() - stamp > STALE_MS) return
        } else {
            sender = title
            text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
            // Not a message at all, e.g. Signal's "Checking for messages…" status notice.
            if (text.isBlank()) return
        }

        val signature = "$stamp|$sender|${text.hashCode()}"
        if (seen[sbn.key] == signature) return
        seen[sbn.key] = signature

        val person = Rules.matchPerson(store.people.value, listOf(sender, conversation, title), forCalls = false)
        val verdict: String
        var sounded = false
        if (!s.enabled) {
            verdict = "STM is off"
        } else if (person == null) {
            verdict = "Not on your list"
        } else when (Rules.classify(text, s.ignorePhrases)) {
            Verdict.LINK_ONLY -> verdict = "Ignored: link only"
            Verdict.MEDIA_ONLY -> verdict = "Ignored: media, no text"
            Verdict.EMPTY -> verdict = "Ignored: no text visible"
            Verdict.SOUND ->
                if (dndSilences(s)) {
                    verdict = "Quiet: Do Not Disturb is on"
                } else if (phoneWillSoundAnyway(s)) {
                    verdict = "Left to the phone (ringer is on)"
                } else if (SystemClock.elapsedRealtime() - (lastTextTone[person.id] ?: -1_000_000L) <
                    s.textGapSeconds * 1000L
                ) {
                    verdict = "Quiet: already pinged in the last ${s.textGapSeconds} s"
                } else {
                    lastTextTone[person.id] = SystemClock.elapsedRealtime()
                    Sounder.playText(this, person.textSoundUri ?: s.textSoundUri)
                    sounded = true
                    verdict = "Sounded"
                }
        }
        store.addLog(
            LogEntry(
                time = System.currentTimeMillis(), pkg = sbn.packageName, isCall = false,
                sender = sender ?: conversation ?: "(unknown)", text = text.take(120),
                verdict = verdict, sounded = sounded,
            )
        )
    }

    // ---- calls ----

    private fun isIncomingCall(n: Notification): Boolean {
        if (n.category != Notification.CATEGORY_CALL) return false
        // Android 12+ call notifications say what they are: 1 = incoming.
        val callType = n.extras.getInt(EXTRA_CALL_TYPE, 0)
        return callType == CALL_TYPE_INCOMING || (callType == 0 && n.fullScreenIntent != null)
    }

    private fun handleCall(sbn: StatusBarNotification, n: Notification) {
        if (sbn.key == ringKey) return // already ringing for this call
        if (ringKey != null && sbn.packageName == ringPkg) {
            ringKey = sbn.key // same call, re-posted under a new key
            return
        }
        val store = Store.get(this)
        val s = store.settings.value
        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val callPerson = if (Build.VERSION.SDK_INT >= 28) {
            @Suppress("DEPRECATION")
            (extras.getParcelable(EXTRA_CALL_PERSON) as? AndroidPerson)?.name?.toString()
        } else null

        val signature = "call|${sbn.postTime / 60_000}"
        if (seen[sbn.key] == signature) return
        seen[sbn.key] = signature

        // Loose match, like missed calls: the phone app can show a fuller name than the list has.
        val person = Rules.findMentioned(store.people.value, listOf(callPerson, title))
        val verdict: String
        var sounded = false
        if (!s.enabled) {
            verdict = "STM is off"
        } else if (person == null) {
            verdict = "Not on your list"
        } else if (dndSilences(s)) {
            verdict = "Quiet: Do Not Disturb is on"
        } else if (phoneWillSoundAnyway(s)) {
            verdict = "Left to the phone (ringer is on)"
        } else {
            Sounder.startRing(this, person.ringSoundUri ?: s.ringSoundUri)
            ringKey = sbn.key
            ringPkg = sbn.packageName
            sawPhoneRinging = false
            val mode = (getSystemService(Context.AUDIO_SERVICE) as AudioManager).mode
            diag("ring start: phone state ${phoneCallState()}, audio mode $mode")
            handler.postDelayed(answeredPoll, 300)
            sounded = true
            verdict = "Rang"
        }
        store.addLog(
            LogEntry(
                time = System.currentTimeMillis(), pkg = sbn.packageName, isCall = true,
                sender = callPerson ?: title ?: "(unknown)", text = "Incoming call",
                verdict = verdict, sounded = sounded,
            )
        )
    }

    /** Debug builds also accept `adb shell cmd notification post`, for testing without real texts. */
    private fun isTestPost(sbn: StatusBarNotification): Boolean =
        sbn.packageName == "com.android.shell" &&
            applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0

    private fun looksAnswered(n: Notification): Boolean =
        n.category == Notification.CATEGORY_CALL &&
            (n.extras.getInt(EXTRA_CALL_TYPE, 0) == CALL_TYPE_ONGOING ||
                n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false))

    private fun stopUnlessStillIncoming() {
        val pkg = ringPkg ?: return
        if (phoneCallState() == TelephonyManager.CALL_STATE_RINGING) {
            diag("call notification gone but phone still ringing: keep ringing")
            return
        }
        val still = runCatching {
            activeNotifications.firstOrNull { it.packageName == pkg && isIncomingCall(it.notification) }
        }.getOrNull()
        if (still != null) {
            ringKey = still.key
        } else {
            diag("ring stop: call notification gone")
            stopRing()
        }
    }

    /** Shape of a call notification, without names, to diagnose ringing problems. */
    private fun logCall(event: String, sbn: StatusBarNotification) {
        val n = sbn.notification
        diag(
            "call $event pkg=${sbn.packageName} id=${sbn.id} tag=${sbn.tag} " +
                "callType=${n.extras.getInt(EXTRA_CALL_TYPE, 0)} fullScreen=${n.fullScreenIntent != null} " +
                "ongoing=${sbn.isOngoing} chrono=${n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)} " +
                "ringing=${ringKey != null}"
        )
    }

    private fun stopRing() {
        handler.removeCallbacks(answeredPoll)
        ringKey = null
        ringPkg = null
        Sounder.stopRing()
    }

    /** Ringer on and Do Not Disturb off: the app's own sound will play. */
    private fun phoneWillSoundAnyway(s: Settings): Boolean {
        if (s.alsoWhenRingerOn) return false
        val audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        return audio.ringerMode == AudioManager.RINGER_MODE_NORMAL &&
            nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL
    }

    companion object {
        /** The connected listener, if any, so the reminder alarm can check what is still showing. */
        @Volatile var instance: StmListener? = null
            private set

        private const val STALE_MS = 2 * 60_000L
        private const val EXTRA_CALL_TYPE = "android.callType"
        private const val EXTRA_CALL_PERSON = "android.callPerson"
        private const val CALL_TYPE_INCOMING = 1
        private const val CALL_TYPE_ONGOING = 2
        private const val TAG = "STM"
    }
}
