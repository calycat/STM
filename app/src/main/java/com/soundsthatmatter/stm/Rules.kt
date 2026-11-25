package com.soundsthatmatter.stm

/** Someone whose messages and/or calls should always be heard. */
data class Person(
    val id: String,
    val name: String,
    /** Other names this person shows up as (Signal vs Messenger vs contacts). */
    val aliases: List<String> = emptyList(),
    val texts: Boolean = true,
    val calls: Boolean = true,
    /** This person's own tones; null means use the default from Settings. */
    val textSoundUri: String? = null,
    val ringSoundUri: String? = null,
    val missedSoundUri: String? = null,
) {
    val hasCustomTone: Boolean
        get() = textSoundUri != null || ringSoundUri != null || missedSoundUri != null

    fun allNames(): List<String> = listOf(name) + aliases
}

enum class Verdict { SOUND, LINK_ONLY, MEDIA_ONLY, EMPTY }

/** Pure decision logic — no Android classes, so it is unit-testable on the JVM. */
object Rules {

    val DEFAULT_IGNORE_PHRASES = listOf(
        "photo", "picture", "image", "video", "gif", "sticker", "attachment", "audio", "file",
        "voice message", "view once media",
        "sent a reel", "shared a reel", "sent a post", "shared a post",
        "sent a photo", "sent a video", "sent a gif", "sent a sticker", "sent a link",
        "sent an attachment", "sent a voice message",
        "missed call", "missed voice call", "missed video call",
    )

    private val URL = Regex("""(?i)\b(?:https?://|www\.)\S+""")
    private val BARE_DOMAIN = Regex(
        """(?i)\b[a-z0-9-]+(?:\.[a-z0-9-]+)*\.(?:com|net|org|co|io|me|ly|be|gg|tv|app|us|uk)\b(?:/\S*)?"""
    )
    private val NOT_WORD = Regex("""[^\p{L}\p{N}]+""")
    private val SPACES = Regex("""\s+""")

    /** Splits what was typed in the "other names" box: commas or one per line. */
    fun splitAliases(raw: String): List<String> =
        raw.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }

    fun normalizeName(s: String): String = s.trim().replace(SPACES, " ").lowercase()

    /** Letters and digits only, lowercased, single-spaced. */
    private fun core(s: String): String = s.replace(NOT_WORD, " ").trim().lowercase()

    /**
     * Decides whether a message body is "real text".
     * - Links are stripped first; nothing left means it was only a link.
     * - A single-word ignore phrase must be the whole message ("Photo").
     * - A multi-word ignore phrase must end the message with at most three words
     *   before it ("Alex sent a reel"), so a real sentence that merely mentions
     *   "sent a photo" still sounds.
     */
    fun classify(text: String, ignorePhrases: List<String>): Verdict {
        if (text.isBlank()) return Verdict.EMPTY
        val stripped = text.replace(URL, " ").replace(BARE_DOMAIN, " ").trim()
        if (stripped.isEmpty()) return Verdict.LINK_ONLY
        // Messenger words shares as "Sent a reel to you".
        val c = core(stripped).removeSuffix(" to you")
        if (c.isEmpty()) return Verdict.SOUND // emoji or punctuation only, e.g. "?"
        val words = c.split(' ')
        for (raw in ignorePhrases) {
            val p = core(raw)
            if (p.isEmpty()) continue
            if (c == p) return Verdict.MEDIA_ONLY
            val pWords = p.split(' ').size
            if (pWords > 1 && c.endsWith(" $p") && words.size <= pWords + 3) return Verdict.MEDIA_ONLY
        }
        return Verdict.SOUND
    }

    /** First person on the list matching any of the names a notification carries. */
    fun matchPerson(people: List<Person>, names: List<String?>, forCalls: Boolean): Person? {
        val seen = names.filterNotNull().map(::normalizeName).filter { it.isNotEmpty() }.toSet()
        if (seen.isEmpty()) return null
        return people.firstOrNull { p ->
            (if (forCalls) p.calls else p.texts) &&
                p.allNames().any { normalizeName(it) in seen }
        }
    }

    private val MISSED_TITLE = Regex("""^(\d+ )?missed( voice| video| audio)? calls?$""")

    /**
     * A missed-call notification: the phone app puts "Missed call" in the title and
     * the caller in the text; Signal and Messenger do it the other way round.
     */
    fun isMissedCall(category: String?, title: String?, text: String?): Boolean =
        category == "missed_call" ||
            MISSED_TITLE.matches(core(title.orEmpty())) ||
            MISSED_TITLE.matches(core(text.orEmpty()))

    /**
     * First call-enabled person whose name appears anywhere in the given strings.
     * Looser than [matchPerson] because a missed-call notification can list several
     * callers in one line ("Mom, Sam").
     */
    fun findMentioned(people: List<Person>, haystacks: List<String?>): Person? {
        val hay = haystacks.filterNotNull().map { " " + core(it) + " " }
        return people.firstOrNull { p ->
            p.calls && p.allNames().map(::core).filter { it.isNotEmpty() }
                .any { name -> hay.any { it.contains(" $name ") } }
        }
    }

    /** True if anyone on the list has this name, regardless of their toggles. */
    fun isKnown(people: List<Person>, name: String): Boolean {
        val n = normalizeName(name)
        return people.any { p -> p.allNames().any { normalizeName(it) == n } }
    }
}
