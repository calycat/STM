package com.soundsthatmatter.stm

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class Settings(
    val enabled: Boolean = true,
    /** Also play STM's sound when the ringer is on and Do Not Disturb is off. */
    val alsoWhenRingerOn: Boolean = false,
    val textSoundUri: String? = null,
    val ringSoundUri: String? = null,
    val ignorePhrases: List<String> = Rules.DEFAULT_IGNORE_PHRASES,
    val apps: Set<String> = KnownApps.all.keys,
    val saltyTitle: Boolean = false,
    /** Keep beeping after a missed call from someone on the list until it is checked. */
    val missedNag: Boolean = true,
    val missedEveryMinutes: Int = 5,
    val missedSoundUri: String? = null,
    /** Play STM's sounds at its own volume instead of the phone's current alarm volume. */
    /** Make no sound at all while Do Not Disturb (or any mode that silences the phone) is on. */
    val quietInDnd: Boolean = true,
    /** At most one text tone per person in this many seconds; 0 = no limit. */
    val textGapSeconds: Int = 10,
    val ownVolume: Boolean = true,
    val volumePercent: Int = 80,
)

data class LogEntry(
    val time: Long,
    val pkg: String,
    val isCall: Boolean,
    val sender: String,
    val text: String,
    val verdict: String,
    val sounded: Boolean,
)

object KnownApps {
    const val SIGNAL = "org.thoughtcrime.securesms"
    const val MESSAGES = "com.google.android.apps.messaging"
    const val MESSENGER = "com.facebook.orca"
    val all = linkedMapOf(SIGNAL to "Signal", MESSAGES to "Messages (SMS)", MESSENGER to "Messenger")
    fun label(pkg: String): String = all[pkg] ?: when (pkg) {
        "com.google.android.dialer", "com.android.dialer", "com.android.server.telecom" -> "Phone"
        else -> pkg.substringAfterLast('.')
    }
}

/** App state shared by the UI and the listener service (same process). */
class Store private constructor(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("stm", Context.MODE_PRIVATE)

    val people = MutableStateFlow(loadPeople())
    val settings = MutableStateFlow(loadSettings())
    val log = MutableStateFlow(loadLog())

    /** Missed calls still being reminded about: notification key -> caller name. */
    val nags = MutableStateFlow(loadNags())
    var nagSince: Long
        get() = prefs.getLong("nagSince", 0)
        set(v) = prefs.edit().putLong("nagSince", v).apply()

    @Synchronized
    fun setNags(map: Map<String, String>) {
        nags.value = map
        prefs.edit().putString("nags", JSONObject(map).toString()).apply()
    }

    private fun loadNags(): Map<String, String> = runCatching {
        val o = JSONObject(prefs.getString("nags", "{}")!!)
        o.keys().asSequence().associateWith { o.getString(it) }
    }.getOrDefault(emptyMap())

    fun savePeople(list: List<Person>) {
        people.value = list
        val arr = JSONArray()
        list.forEach { p ->
            arr.put(
                JSONObject().put("id", p.id).put("name", p.name)
                    .put("aliases", JSONArray(p.aliases))
                    .put("texts", p.texts).put("calls", p.calls)
                    .put("textSoundUri", p.textSoundUri ?: JSONObject.NULL)
                    .put("ringSoundUri", p.ringSoundUri ?: JSONObject.NULL)
                    .put("missedSoundUri", p.missedSoundUri ?: JSONObject.NULL)
            )
        }
        prefs.edit().putString("people", arr.toString()).apply()
    }

    fun saveSettings(s: Settings) {
        settings.value = s
        val o = JSONObject()
            .put("enabled", s.enabled)
            .put("alsoWhenRingerOn", s.alsoWhenRingerOn)
            .put("textSoundUri", s.textSoundUri ?: JSONObject.NULL)
            .put("ringSoundUri", s.ringSoundUri ?: JSONObject.NULL)
            .put("ignorePhrases", JSONArray(s.ignorePhrases))
            .put("apps", JSONArray(s.apps))
            .put("saltyTitle", s.saltyTitle)
            .put("missedNag", s.missedNag)
            .put("ownVolume", s.ownVolume)
            .put("quietInDnd", s.quietInDnd)
            .put("textGapSeconds", s.textGapSeconds)
            .put("volumePercent", s.volumePercent)
            .put("missedEveryMinutes", s.missedEveryMinutes)
            .put("missedSoundUri", s.missedSoundUri ?: JSONObject.NULL)
        prefs.edit().putString("settings", o.toString()).apply()
    }

    @Synchronized
    fun addLog(e: LogEntry) {
        val next = (log.value + e).takeLast(MAX_LOG)
        log.value = next
        persistLog(next)
    }

    /** Recent call-handling events (no names), kept across restarts for troubleshooting. */
    @Synchronized
    fun addDiag(line: String) {
        val stamp = java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date())
        val next = (prefs.getString("diag", "").orEmpty().lines().filter { it.isNotEmpty() } + "$stamp $line").takeLast(120)
        prefs.edit().putString("diag", next.joinToString("\n")).apply()
    }

    fun clearLog() {
        log.value = emptyList()
        persistLog(emptyList())
    }

    private fun persistLog(list: List<LogEntry>) {
        val arr = JSONArray()
        list.forEach { e ->
            arr.put(
                JSONObject().put("time", e.time).put("pkg", e.pkg).put("isCall", e.isCall)
                    .put("sender", e.sender).put("text", e.text)
                    .put("verdict", e.verdict).put("sounded", e.sounded)
            )
        }
        prefs.edit().putString("log", arr.toString()).apply()
    }

    private fun loadPeople(): List<Person> = runCatching {
        val arr = JSONArray(prefs.getString("people", "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Person(
                id = o.getString("id"),
                name = o.getString("name"),
                // Re-split: names typed one per line used to be saved as a single alias.
                aliases = o.optJSONArray("aliases").strings().flatMap(Rules::splitAliases),
                texts = o.optBoolean("texts", true),
                calls = o.optBoolean("calls", true),
                textSoundUri = o.optStringOrNull("textSoundUri"),
                ringSoundUri = o.optStringOrNull("ringSoundUri"),
                missedSoundUri = o.optStringOrNull("missedSoundUri"),
            )
        }
    }.getOrDefault(emptyList())

    private fun loadSettings(): Settings = runCatching {
        val raw = prefs.getString("settings", null) ?: return Settings()
        val o = JSONObject(raw)
        Settings(
            enabled = o.optBoolean("enabled", true),
            alsoWhenRingerOn = o.optBoolean("alsoWhenRingerOn", false),
            textSoundUri = if (o.isNull("textSoundUri")) null else o.getString("textSoundUri"),
            ringSoundUri = if (o.isNull("ringSoundUri")) null else o.getString("ringSoundUri"),
            ignorePhrases = o.optJSONArray("ignorePhrases").strings(),
            apps = o.optJSONArray("apps").strings().toSet(),
            saltyTitle = o.optBoolean("saltyTitle", false),
            missedNag = o.optBoolean("missedNag", true),
            ownVolume = o.optBoolean("ownVolume", true),
            quietInDnd = o.optBoolean("quietInDnd", true),
            textGapSeconds = o.optInt("textGapSeconds", 10).coerceAtLeast(0),
            volumePercent = o.optInt("volumePercent", 80).coerceIn(10, 100),
            missedEveryMinutes = o.optInt("missedEveryMinutes", 5).coerceAtLeast(1),
            missedSoundUri = if (o.isNull("missedSoundUri")) null else o.getString("missedSoundUri"),
        )
    }.getOrDefault(Settings())

    private fun loadLog(): List<LogEntry> = runCatching {
        val arr = JSONArray(prefs.getString("log", "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            LogEntry(
                time = o.getLong("time"), pkg = o.getString("pkg"), isCall = o.optBoolean("isCall"),
                sender = o.optString("sender"), text = o.optString("text"),
                verdict = o.optString("verdict"), sounded = o.optBoolean("sounded"),
            )
        }
    }.getOrDefault(emptyList())

    private fun JSONObject.optStringOrNull(key: String): String? =
        if (isNull(key)) null else getString(key)

    private fun JSONArray?.strings(): List<String> =
        if (this == null) emptyList() else (0 until length()).map { getString(it) }

    companion object {
        private const val MAX_LOG = 100

        @Volatile private var instance: Store? = null

        fun get(ctx: Context): Store = instance ?: synchronized(this) {
            instance ?: Store(ctx.applicationContext).also { instance = it }
        }
    }
}
