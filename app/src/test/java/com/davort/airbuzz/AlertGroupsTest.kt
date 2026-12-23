package com.davort.airbuzz

import com.davort.airbuzz.data.Entry
import com.davort.airbuzz.data.Kind
import com.davort.airbuzz.data.Result
import com.davort.airbuzz.rules.CallMode
import com.davort.airbuzz.rules.Chat
import com.davort.airbuzz.rules.Person
import com.davort.airbuzz.rules.Settings
import com.davort.airbuzz.ui.AlertFix
import com.davort.airbuzz.ui.SheetKind
import com.davort.airbuzz.ui.fixFor
import com.davort.airbuzz.ui.sameReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertGroupsTest {
    private val clock = "com.google.android.deskclock"
    private fun msg(t: Long, pkg: String, label: String, who: String?, reason: String, chatId: String? = null) =
        Entry(t, Kind.MESSAGE, pkg, label, who, null, Result.SKIPPED, reason, chatId = chatId)
    private fun timer(t: Long, reason: String = "not chosen") = Entry(t, Kind.TIMER, clock, "Google Clock", null, null, Result.SKIPPED, reason)
    private fun call(t: Long, who: String?, number: String?, missed: Boolean = false, reason: String = "not chosen") =
        Entry(t, Kind.CALL, "com.truecaller", "Truecaller", who, number, Result.SKIPPED, reason, missed = missed)

    @Test fun eachSheetGroupsOnlyTheSameSourceAndReason() {
        val fastmail = (1..11L).map { msg(it, "com.fastmail.app", "Fastmail", "Sender $it", "not chosen") }
        val day = fastmail + listOf(
            timer(20), timer(30),
            timer(25, "stopped ringing before the Fitbit Air was reached"),
            // The phone's own Clock app is an app, not Google Clock.
            msg(26, "com.coloros.alarmclock", "Clock", "Alarm", "not chosen"),
            Entry(27, Kind.TIMER, clock, "Google Clock", null, null, Result.BUZZED, rangMs = 9000),
        )
        assertEquals(listOf(30L, 20L), sameReason(day, day[11]).map { it.time })
        assertEquals(listOf(30L, 20L), sameReason(day, day[12]).map { it.time })
        assertEquals((11L downTo 1L).toList(), sameReason(day, fastmail[0]).map { it.time })
        assertEquals(listOf(25L), sameReason(day, day[13]).map { it.time })
        assertEquals(listOf(26L), sameReason(day, day[14]).map { it.time })
    }

    @Test fun chatsCallersAndUnclearSourcesStayApart() {
        val day = listOf(
            msg(1, "com.whatsapp", "WhatsApp", "Design", "chat not chosen", "wa-1"),
            msg(2, "com.slack", "Slack", "Design", "chat not chosen", "sl-1"),
            msg(3, "com.whatsapp", "WhatsApp", "Design", "chat not chosen", "wa-1"),
            msg(4, "com.whatsapp", "WhatsApp", "Design", "chat not chosen", null),
            call(5, "Ana", "+46 70 123 45 67"), call(6, "Ana", "+46701234567"), call(7, "Ana", "+46701234567", missed = true),
            call(8, null, null), call(9, null, null),
        )
        assertEquals(listOf(3L, 1L), sameReason(day, day[0]).map { it.time })
        assertEquals(listOf(2L), sameReason(day, day[1]).map { it.time })
        assertEquals(listOf(4L), sameReason(day, day[3]).map { it.time })
        assertEquals(listOf(6L, 5L), sameReason(day, day[4]).map { it.time })
        assertEquals(listOf(7L), sameReason(day, day[6]).map { it.time })
        assertEquals(listOf(8L), sameReason(day, day[7]).map { it.time })
    }

    @Test fun oneTapChangesTouchOnlyTheirOwnSetting() {
        val chats = mapOf("com.slack" to listOf(Chat("x", "Ops", true)))
        val s = Settings(apps = setOf("org.telegram"), chats = chats)
        val app = fixFor(msg(1, "com.slack", "Slack", "Tom", "not chosen"), s, "SE") as AlertFix.OneTap
        assertFalse(app.allows(s))
        val on = app.apply(s)
        assertEquals(setOf("org.telegram", "com.slack"), on.apps)
        assertEquals(chats, on.chats)
        assertEquals(s, app.undo(on))

        val withSlack = Settings(apps = setOf("com.slack"), chats = chats)
        val chat = fixFor(msg(2, "com.slack", "Slack", "Design", "chat not chosen", "d"), withSlack, "SE", group = true) as AlertFix.OneTap
        val added = chat.apply(withSlack)
        assertEquals(listOf(Chat("x", "Ops", true), Chat("d", "Design", true)), added.chats["com.slack"])
        assertTrue(chat.allows(added))
        assertEquals(withSlack, chat.undo(added))

        val chosen = Settings(callMode = CallMode.CHOSEN, people = listOf(Person("Mum", "+46700000000")))
        val ana = fixFor(call(3, "Ana", "070-123 45 67"), chosen, "SE") as AlertFix.OneTap
        val rings = ana.apply(chosen)
        assertEquals(listOf(Person("Mum", "+46700000000"), Person("Ana", "+46701234567")), rings.people)
        assertFalse(rings.ringAnyway)
        assertEquals(chosen, ana.undo(rings))

        val timers = fixFor(Entry(4, Kind.TIMER, clock, "Google Clock", null, null, Result.SKIPPED, "not chosen"), Settings(), "SE") as AlertFix.OneTap
        assertTrue(timers.allows(timers.apply(Settings())))
    }

    @Test fun sharedRulesAndUnclearCallersOpenTheirSheets() {
        val contacts = Settings(callMode = CallMode.CONTACTS)
        assertEquals(SheetKind.PEOPLE, (fixFor(call(1, null, "0701234567"), contacts, "SE") as AlertFix.Open).kind)
        assertEquals(SheetKind.PEOPLE, (fixFor(call(2, null, null), Settings(callMode = CallMode.CHOSEN), "SE") as AlertFix.Open).kind)
        assertEquals(SheetKind.QUIET, (fixFor(msg(3, "a", "A", null, "phone in use"), Settings(), "SE") as AlertFix.Open).kind)
        assertEquals(SheetKind.PAUSE, (fixFor(msg(4, "a", "A", null, "paused"), Settings(), "SE") as AlertFix.Open).kind)
        assertEquals("com.whatsapp", (fixFor(msg(5, "com.whatsapp", "WhatsApp", "Design", "chat not chosen", null),
            Settings(apps = setOf("com.whatsapp"), chats = mapOf("com.whatsapp" to emptyList())), "SE") as AlertFix.Open).chatsOf)
        assertTrue(fixFor(timer(6, "stopped ringing before the Fitbit Air was reached"), Settings(), "SE") is AlertFix.Explain)
    }
}
