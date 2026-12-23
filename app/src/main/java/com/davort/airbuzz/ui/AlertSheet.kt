package com.davort.airbuzz.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.davort.airbuzz.Engine
import com.davort.airbuzz.data.Entry
import com.davort.airbuzz.data.Kind
import com.davort.airbuzz.data.Result
import com.davort.airbuzz.rules.Caller
import com.davort.airbuzz.rules.CallMode
import com.davort.airbuzz.rules.Chat
import com.davort.airbuzz.rules.Person
import com.davort.airbuzz.rules.Rules
import com.davort.airbuzz.rules.Settings
import java.util.Date

/*
 * Activity's alert sheet (design thread, 23 Dec, "fix B", issue #31). Activity lists every alert on its own, newest
 * first; only this sheet groups: the day's ignored alerts with the picked one's source and reason, and the one change
 * that would let such an alert through next time. Nothing here replays an alert or rewrites the log.
 */

/**
 * What makes two ignored alerts the same for the sheet: their source and reason, or null when the source can't be told
 * apart, so the picked alert shows alone. Google Clock and the phone's own Clock differ by package, a chat by its ID
 * within its app, a caller by number (or by name within one app when there is no number), and a missed call never
 * groups with an ordinary one.
 */
internal fun reasonKey(e: Entry): List<Any?>? {
    if (e.fate != Fate.IGNORED) return null
    val why = e.reason ?: if (e.result == Result.MERGED) "merged" else return null
    return when (e.kind) {
        Kind.TIMER -> listOf(e.kind, e.pkg, why)
        Kind.CALL -> {
            val digits = e.number?.filter(Char::isDigit)?.takeIf { it.length >= 3 }
            val name = e.who?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            when {
                digits != null -> listOf(e.kind, digits, e.missed, why)
                name != null -> listOf(e.kind, e.pkg, name, e.missed, why)
                else -> null
            }
        }
        Kind.MESSAGE -> if (why == "chat not chosen") e.chatId?.let { listOf(e.kind, e.pkg, why, it) } else listOf(e.kind, e.pkg, why)
        Kind.TEST -> null
    }
}

/** The day's ignored alerts that match [picked], newest first; [picked] alone when its source is unclear. */
fun sameReason(day: List<Entry>, picked: Entry): List<Entry> {
    val key = reasonKey(picked) ?: return listOf(picked)
    return day.filter { reasonKey(it) == key }.sortedByDescending { it.time }
}

/** What the sheet offers for an ignored alert. */
sealed interface AlertFix {
    /** A one-tap change with Undo: [allows] says whether the current settings already let such an alert through. */
    data class OneTap(
        val offer: String, val done: String, val before: String, val after: String,
        val allows: (Settings) -> Boolean, val apply: (Settings) -> Settings, val undo: (Settings) -> Settings,
    ) : AlertFix
    /** A shared rule, changed only in its own sheet: [chatsOf] opens that app's chat picker instead of [kind]. */
    data class Open(val text: String, val kind: SheetKind?, val chatsOf: String? = null, val link: String) : AlertFix
    /** Nothing to change: the recorded reason, in words. */
    data class Explain(val text: String) : AlertFix
}

/** [group] is whether a chat seen before was a group, for a chat added here. */
fun fixFor(e: Entry, s: Settings, region: String, group: Boolean = false): AlertFix {
    val app = e.appLabel
    return when (e.reason) {
        "not chosen" -> when (e.kind) {
            Kind.TIMER -> AlertFix.OneTap("Let timers ring", "Timers can ring now",
                "Google Clock timers don’t ring your Fitbit Air.",
                "From now on, timers ring your Fitbit Air, even during quiet times and pauses.",
                { it.timerRing }, { it.copy(timerRing = true) }, { it.copy(timerRing = false) })
            Kind.CALL -> callFix(e, s, region)
            // Only the app is added; any chats picked for it before stay as they were.
            else -> AlertFix.OneTap("Let $app buzz", "$app can buzz now", "$app isn’t one of your apps that buzz.",
                if (s.chats[e.pkg] != null) "From now on, messages from the $app chats you picked buzz your Fitbit Air."
                else "From now on, $app messages buzz your Fitbit Air.",
                { e.pkg in it.apps }, { it.copy(apps = it.apps + e.pkg) }, { it.copy(apps = it.apps - e.pkg) })
        }
        "chat not chosen" -> {
            val id = e.chatId
            val name = e.who
            if (id != null && name != null && e.pkg in s.apps && s.chats[e.pkg] != null) {
                val chat = Chat(id, name, group)
                AlertFix.OneTap("Let $name buzz", "$name can buzz now", "$name isn’t one of the $app chats you picked.",
                    "From now on, messages in $name buzz your Fitbit Air.",
                    { st -> e.pkg in st.apps && st.chats[e.pkg].let { it == null || it.any { c -> c.id == id } } },
                    { st -> st.copy(chats = st.chats + (e.pkg to (st.chats[e.pkg].orEmpty().filter { it.id != id } + chat))) },
                    { st -> st.chats[e.pkg]?.let { st.copy(chats = st.chats + (e.pkg to it.filter { c -> c.id != id })) } ?: st })
            } else AlertFix.Open("Only the $app chats you picked buzz your Fitbit Air.", null, e.pkg, "Change in $app chats")
        }
        "quiet hours" -> AlertFix.Open("It came at night, when AirBuzz stays quiet.", SheetKind.QUIET, link = "Change in Stay quiet")
        "phone in use" -> AlertFix.Open("It came while you were using your phone, when AirBuzz stays quiet.", SheetKind.QUIET, link = "Change in Stay quiet")
        "Do Not Disturb" -> AlertFix.Open("It came during Do Not Disturb, when AirBuzz stays quiet.", SheetKind.QUIET, link = "Change in Stay quiet")
        "paused" -> AlertFix.Open("It came while AirBuzz was paused.", SheetKind.PAUSE, link = "Change in Pause")
        "silent on the phone" -> AlertFix.Explain("Your phone showed it without sound or vibration, so your Fitbit Air stayed quiet too.")
        "gone from the phone before the Fitbit Air was reached" ->
            AlertFix.Explain("$app took the notification back before your Fitbit Air buzzed, usually because you read it somewhere else.")
        "stopped ringing before the Fitbit Air was reached" ->
            AlertFix.Explain(if (e.kind == Kind.TIMER) "The timer was stopped before your Fitbit Air rang." else "The call ended before your Fitbit Air rang.")
        "AirBuzz is off" -> AlertFix.Explain("AirBuzz was off.")
        null -> AlertFix.Explain(if (e.result == Result.MERGED) "It came within 15 seconds of the last $app buzz, so it shared that buzz." else "AirBuzz didn’t buzz for it.")
        else -> AlertFix.Explain("${reasonLabel(e)}.")
    }
}

/**
 * A caller who wasn't chosen. In Chosen mode, a caller AirBuzz can name is added to the people who ring; ring anyway is
 * never touched. Otherwise the choice would mean changing the mode, so People who ring opens instead.
 */
private fun callFix(e: Entry, s: Settings, region: String): AlertFix {
    val caller = Caller(e.who, e.number)
    val number = e.number?.let { Rules.normalize(it, region) }
    val name = e.who?.takeIf { it.isNotBlank() } ?: number?.let { Rules.display(it) }
    val open = AlertFix.Open(if (s.callMode == CallMode.CONTACTS) "Only your contacts ring your Fitbit Air." else "This caller isn’t one of the people who ring.",
        SheetKind.PEOPLE, link = "Change in People who ring")
    if (s.callMode != CallMode.CHOSEN || name == null || (number == null && caller.isContact.not())) return open
    val p = Person(name, number)
    return AlertFix.OneTap("Let $name ring", "$name can ring now", "$name isn’t one of the people who ring.",
        "From now on, calls from $name ring your Fitbit Air.",
        { st -> st.callMode == CallMode.ANYONE || (st.callMode == CallMode.CONTACTS && caller.isContact) ||
            st.people.any { Rules.matches(it, caller, region) } },
        { st -> if (st.people.any { Rules.matches(it, caller, region) }) st else st.copy(people = st.people + p) },
        { st -> st.copy(people = st.people - p) })
}

/** The sheet's title: the app, the app and chat for a chat rule, or the caller. */
private fun sourceName(e: Entry): String = when {
    e.kind == Kind.CALL -> e.who ?: e.number?.let { Rules.display(it) } ?: "Unknown caller"
    e.reason == "chat not chosen" && e.who != null -> "${e.appLabel} · ${e.who}"
    else -> e.appLabel
}

/** One time in the sheet's list, without any message text: the sender or chat AirBuzz kept, or "New message". */
private fun rowLabel(e: Entry, chatTitle: Boolean): String = when (e.kind) {
    Kind.TIMER -> "Timer ended"
    Kind.CALL -> "${if (e.missed) "Missed call" else "Call"} · ${e.appLabel}"
    else -> e.who?.takeIf { !chatTitle } ?: "New message"
}

private const val SHOWN = 4

@Composable
fun AlertSheet(engine: Engine, s: Settings, at: Long, daysAgo: Int, onClose: () -> Unit, open: (SheetKind) -> Unit, openChats: (String) -> Unit) {
    val a = LocalAirColors.current
    val context = LocalContext.current
    val entries by engine.log.entries.collectAsStateWithLifecycle()
    val picked = entries.lastOrNull { it.time == at }
    if (picked == null) { Sheet("Activity", onClose) { Text("This alert is no longer kept.", style = Type.small, color = a.muted) }; return }
    val start = dayStart(daysAgo)
    val day = entries.filter { it.time in start until start + 86_400_000L }
    val list = sameReason(day, picked)
    val word = when (daysAgo) { 0 -> "today"; 1 -> "yesterday"; else -> "on " + dayFormat.format(Date(start)) }
    // Decided once, from the settings when the sheet opened, so an applied change shows its confirmation, not a new offer.
    val fix = remember(at) {
        val chat = picked.chatId?.let { id -> engine.chatBook.seen.value.firstOrNull { it.pkg == picked.pkg && it.id == id } }
        fixFor(picked, engine.settings, regionOf(context), chat?.group ?: false)
    }
    var madeHere by remember(at) { mutableStateOf(false) }
    val index = list.indexOf(picked)
    // An older alert opens the whole list, scrolled to its time.
    var expanded by remember(at) { mutableStateOf(index >= SHOWN) }
    val chatTitle = picked.reason == "chat not chosen" && picked.who != null
    Sheet(sourceName(picked), onClose) {
        Label("${reasonLabel(picked)} · ${list.size}\u00A0$word", wrap = true)
        val shown = if (expanded || list.size <= SHOWN) list else list.take(SHOWN)
        val time = rememberTimeColumn()
        val state = rememberLazyListState(initialFirstVisibleItemIndex = if (expanded) (index - 1).coerceAtLeast(0) else 0)
        LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 240.dp).edgeFades(state, a.surface), state) {
            itemsIndexed(shown, key = { _, e -> e.time }) { i, e ->
                LineRow(i == 0) {
                    if (time.above) Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Label(timeOf(e.time))
                        Text(rowLabel(e, chatTitle), style = Type.body, color = a.ink)
                    } else {
                        Box(Modifier.width(time.width)) { Label(timeOf(e.time)) }
                        Text(rowLabel(e, chatTitle), style = Type.body, color = a.ink, modifier = Modifier.weight(1f))
                    }
                }
            }
            if (shown.size < list.size) item(key = "more") {
                LineRow(false, onClick = { expanded = true }) {
                    Text("${list.size - shown.size} more earlier ${if (daysAgo == 0) "today" else if (daysAgo == 1) "yesterday" else "that day"}",
                        style = Type.smallMedium, color = a.accent)
                }
            }
        }
        when (fix) {
            is AlertFix.OneTap -> {
                val allowed = fix.allows(s)
                Text(if (allowed || madeHere) fix.after else fix.before, style = Type.small.copy(lineBreak = LineBreak.Paragraph), color = a.muted)
                if (madeHere || allowed) Confirmation(fix.done, if (madeHere) ({ engine.store.update(fix.undo); madeHere = false }) else null)
                else Pill(fix.offer, { engine.store.update(fix.apply); madeHere = true }, Modifier.fillMaxWidth(), filled = false)
            }
            is AlertFix.Open -> {
                Text(fix.text, style = Type.small.copy(lineBreak = LineBreak.Paragraph), color = a.muted)
                Pill(fix.link, { fix.chatsOf?.let(openChats) ?: fix.kind?.let(open) }, Modifier.fillMaxWidth(), filled = false)
            }
            is AlertFix.Explain -> Text(fix.text, style = Type.small.copy(lineBreak = LineBreak.Paragraph), color = a.muted)
        }
    }
}

/** "Timers can ring now", with Undo while the change made in this sheet can still be taken back. */
@Composable
private fun Confirmation(text: String, undo: (() -> Unit)?) {
    val a = LocalAirColors.current
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(Radius.NOTE)).background(if (a.dark) a.tint else a.tintStrong)
        .padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = Type.bodyMedium.copy(lineBreak = LineBreak.Heading), color = a.ink, modifier = Modifier.weight(1f).padding(vertical = 12.dp))
        if (undo != null) Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = undo).padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center) { Text("Undo", style = Type.bodyMedium, color = a.accent) }
    }
}
