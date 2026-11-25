package com.soundsthatmatter.stm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RulesTest {
    private val phrases = Rules.DEFAULT_IGNORE_PHRASES
    private fun v(s: String) = Rules.classify(s, phrases)

    @Test fun plainTextSounds() {
        assertEquals(Verdict.SOUND, v("Can you call me when you're free?"))
        assertEquals(Verdict.SOUND, v("ok"))
        assertEquals(Verdict.SOUND, v("?"))
    }

    @Test fun linkOnlyIsIgnored() {
        assertEquals(Verdict.LINK_ONLY, v("https://www.instagram.com/reel/abc123/?igsh=x"))
        assertEquals(Verdict.LINK_ONLY, v("www.example.com/page"))
        assertEquals(Verdict.LINK_ONLY, v("instagram.com/reel/abc123"))
        assertEquals(Verdict.LINK_ONLY, v("  https://a.co/1  https://youtu.be/2 "))
    }

    @Test fun textWithLinkStillSounds() {
        assertEquals(Verdict.SOUND, v("Need you to sign this today https://docs.example.com/x"))
    }

    @Test fun mediaPlaceholdersAreIgnored() {
        assertEquals(Verdict.MEDIA_ONLY, v("📷 Photo"))
        assertEquals(Verdict.MEDIA_ONLY, v("GIF"))
        assertEquals(Verdict.MEDIA_ONLY, v("🎤 Voice message"))
        assertEquals(Verdict.MEDIA_ONLY, v("Alex sent a reel."))
        assertEquals(Verdict.MEDIA_ONLY, v("Alex Smith sent an attachment."))
        assertEquals(Verdict.MEDIA_ONLY, v("Missed voice call"))
    }

    @Test fun messengerReelWording() {
        assertEquals(Verdict.MEDIA_ONLY, v("📺 Sent a reel to you"))
        assertEquals(Verdict.SOUND, v("I need to talk to you"))
    }

    @Test fun aliasesSplitOnCommasAndLines() {
        assertEquals(listOf("Husband", "Dad Ryan", "R"), Rules.splitAliases("Husband\nDad Ryan, R ,\n"))
    }

    @Test fun sentencesMentioningMediaStillSound() {
        assertEquals(Verdict.SOUND, v("Check this photo"))
        assertEquals(Verdict.SOUND, v("I already told the lawyer that I sent a photo"))
        assertEquals(Verdict.SOUND, v("The video call is at 3"))
    }

    @Test fun blankIsEmpty() {
        assertEquals(Verdict.EMPTY, v("   "))
    }

    @Test fun missedCallDetection() {
        assertEquals(true, Rules.isMissedCall(null, "Missed call", "Mom"))
        assertEquals(true, Rules.isMissedCall(null, "2 missed calls", "Mom, Sam"))
        assertEquals(true, Rules.isMissedCall(null, "Mom", "Missed voice call"))
        assertEquals(true, Rules.isMissedCall("missed_call", "Mom", ""))
        assertEquals(false, Rules.isMissedCall("msg", "Mom", "Sorry I missed your call earlier"))
        assertEquals(false, Rules.isMissedCall(null, null, null))
    }

    @Test fun missedCallCallerLookup() {
        val people = listOf(
            Person("1", "Mom", calls = true),
            Person("2", "Sam Lee", calls = false),
        )
        assertNotNull(Rules.findMentioned(people, listOf("2 missed calls", "Dana, Mom")))
        assertNull(Rules.findMentioned(people, listOf("Missed call", "Sam Lee")))
        assertNull(Rules.findMentioned(people, listOf("Missed call", "Momo")))
    }

    @Test fun matchingUsesAliasesAndToggles() {
        val people = listOf(
            Person("1", "Mom", aliases = listOf("Linda  Q"), texts = true, calls = false),
            Person("2", "Sam", texts = false, calls = true),
        )
        assertNotNull(Rules.matchPerson(people, listOf("mom"), forCalls = false))
        assertNotNull(Rules.matchPerson(people, listOf(null, " linda q "), forCalls = false))
        assertNull(Rules.matchPerson(people, listOf("Mom"), forCalls = true))
        assertNull(Rules.matchPerson(people, listOf("Sam"), forCalls = false))
        assertNotNull(Rules.matchPerson(people, listOf("Sam"), forCalls = true))
        assertNull(Rules.matchPerson(people, listOf("Momentum"), forCalls = false))
        assertNull(Rules.matchPerson(people, listOf(null, ""), forCalls = false))
    }
}
