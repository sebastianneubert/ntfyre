package click.netzport.ntfyre

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay

/** Right to acknowledge, left to close. */
@Composable
internal fun SwipeableAlert(alert: Alert, topic: Topic?, onFix: (() -> Unit)?, focused: Boolean = false) {
    val context = LocalContext.current
    val ack = ackLabel(alert, topic)
    val mine = canRelease(alert, topic)
    Swipeable(
        right = when {
            ack != null -> SwipeAction(ack, R.drawable.sym_front_hand, InProgress) { Alerts.work(context, alert.key) }
            mine -> SwipeAction(stringResource(R.string.release), R.drawable.sym_undo, Color(0xFF475569)) { Alerts.release(context, alert.key) }
            else -> null
        },
        left = SwipeAction(stringResource(R.string.close), R.drawable.sym_check, Color(0xFF059669)) { Alerts.done(context, alert.key) },
    ) {
        val compact = alert.status == Status.WORKING || alert.status == Status.MUTED
        var open by rememberSaveable(alert.key) { mutableStateOf(false) }
        // Asked for by a notification: the compact ones open up.
        LaunchedEffect(focused) { if (focused) open = true }
        if (compact && !open) CompactRow(alert, topic) { open = true }
        else AlertCard(alert, topic, onCollapse = if (compact) ({ open = false }) else null, onFix = onFix, focused = focused)
    }
}

@Composable
private fun CompactRow(alert: Alert, topic: Topic?, onExpand: () -> Unit) {
    val working = alert.status == Status.WORKING
    val state by Store.state.collectAsStateWithLifecycle()
    val time = if (working) now() else ticking()
    val color = Color(palette.pick(topic?.color ?: 0))
    val shape = RoundedCornerShape(24.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(Panel)
            .background(Brush.horizontalGradient(listOf(color.copy(alpha = if (working) 0.3f else 0.1f), Color.Transparent)))
            .border(1.dp, if (working) InProgress.copy(alpha = 0.8f) else Line, shape)
            .clickable(onClick = onExpand)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val faded = Modifier.alpha(if (working) 1f else 0.5f)
        Icon(painterResource(alert.icon(topic)), null, faded.size(20.dp), tint = color)
        Text(alert.title, faded.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (working) Chip(if (state.unsent(alert)) R.drawable.sym_warning else R.drawable.sym_build, listOfNotNull(
            alert.ackBy.takeIf { it.isNotEmpty() }?.let { if (it.length > 12) it.take(11) + "…" else it },
            if (alert.ackAt > 0) span(time - alert.ackAt) else null,
        ).joinToString(" · "), InProgress.copy(alpha = 0.45f))
        else Chip(R.drawable.sym_schedule, countdown(alert.mutedUntil - time), Color.White.copy(alpha = 0.08f))
    }
}

/** A small rounded label with an icon. */
@Composable
private fun Chip(icon: Int, label: String, color: Color) {
    Row(
        Modifier.clip(CircleShape).background(color).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(painterResource(icon), null, Modifier.size(14.dp), tint = Color.White)
        Text(label, color = Color.White, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

/** Whether this alert is being worked on by the user, who can hand it back. */
@Composable
private fun canRelease(alert: Alert, topic: Topic?): Boolean {
    val state by Store.state.collectAsStateWithLifecycle()
    if (alert.topicId == OWN_TOPIC) return alert.status == Status.WORKING
    return alert.status == Status.WORKING && topic != null && topic.ackTopic.isNotEmpty() &&
        (alert.mine || alert.ackBy == state.userName(topic))
}

/** "Ack", "Take over" from someone else, or null where there is nothing to acknowledge. */
@Composable
private fun ackLabel(alert: Alert, topic: Topic?): String? {
    val state by Store.state.collectAsStateWithLifecycle()
    return when {
        alert.topicId == OWN_TOPIC -> if (alert.status == Status.WORKING) null else stringResource(R.string.ack)
        topic == null || topic.ackTopic.isEmpty() -> null
        alert.status != Status.WORKING -> stringResource(R.string.ack)
        !alert.mine && alert.ackBy != state.userName(topic) -> stringResource(R.string.take_over)
        else -> null
    }
}

/** A newer release exists. Tap for the page, swipe or close to hide this version. */
@Composable
internal fun UpdateCard(version: String) {
    val context = LocalContext.current
    val browser = LocalUriHandler.current
    val hide = { Store.update(context) { it.copy(updateDismissed = version) } }
    val dismiss = SwipeAction(stringResource(R.string.dismiss), R.drawable.sym_check, Color(0xFF475569), hide)
    Swipeable(right = dismiss, left = dismiss) {
        val shape = RoundedCornerShape(24.dp)
        Box(Modifier.clip(shape).background(Ink)) {
            Panel(Modifier.fillMaxWidth().clickable { quietly { browser.openUri(Updates.PAGE) } }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(painterResource(R.drawable.sym_security), null, tint = Color(0xFF34D399))
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.version_available, version), fontWeight = FontWeight.SemiBold)
                        Text(stringResource(R.string.version_available_help), style = MaterialTheme.typography.labelMedium, color = Muted)
                    }
                    // A swipe is nothing a screen reader can do.
                    IconButton(onClick = hide) { Icon(painterResource(R.drawable.sym_close), stringResource(R.string.dismiss), tint = Muted) }
                }
            }
        }
    }
}

/** What flood protection kept quiet. Tap for the titles, swipe to dismiss. */
@Composable
internal fun FloodCard(silenced: List<Event>, topics: List<Topic>) {
    val context = LocalContext.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    val dismiss = SwipeAction(stringResource(R.string.dismiss), R.drawable.sym_check, Color(0xFF475569)) {
        Store.update(context) { it.copy(floodDismissedAt = Clock.now()) }
    }
    Swipeable(right = dismiss, left = dismiss) {
        val shape = RoundedCornerShape(24.dp)
        // Opaque, so that the swipe background does not show through.
        Box(Modifier.clip(shape).background(Ink)) {
            Panel(Modifier.fillMaxWidth().clickable { expanded = !expanded }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(painterResource(R.drawable.sym_security), null, tint = Color(0xFFFFB020))
                    Column {
                        Text(stringResource(R.string.flood_protection_active), fontWeight = FontWeight.SemiBold)
                        Text(
                            pluralStringResource(R.plurals.messages_silenced, silenced.size, silenced.size),
                            style = MaterialTheme.typography.labelMedium,
                            color = Muted,
                        )
                    }
                }
                if (expanded) silenced.sortedByDescending { it.time }.forEach { event ->
                    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(event.title.ifEmpty { stringResource(R.string.title_not_recorded) }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                topics.find { it.id == event.topicId }?.shownName.orEmpty(),
                                style = MaterialTheme.typography.labelSmall,
                                color = Muted,
                            )
                        }
                        Text(clock(event.time), style = MaterialTheme.typography.labelMedium, color = Muted)
                    }
                }
            }
        }
    }
}

@Composable
private fun AlertCard(alert: Alert, topic: Topic?, onCollapse: (() -> Unit)? = null, onFix: (() -> Unit)? = null, focused: Boolean = false) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(onCollapse != null) }
    LaunchedEffect(focused) { if (focused) expanded = true }
    val ring = rememberRing(focused)
    val ringing = alert.key in Alarm.current.ringing.collectAsStateWithLifecycle().value
    var menu by remember { mutableStateOf(false) }
    val color = Color(palette.pick(topic?.color ?: 0))
    val shape = RoundedCornerShape(24.dp)
    val quiet = alert.status == Status.DONE || alert.status == Status.MUTED
    val snoozed = alert.status == Status.MUTED && alert.mutedUntil != FOREVER
    val working = alert.status == Status.WORKING
    val ack = ackLabel(alert, topic)
    val state by Store.state.collectAsStateWithLifecycle()
    val time = if (snoozed) ticking() else now()
    // The higher the priority, the stronger the tint and the brighter the accent edge; 5 also glows.
    val level = alert.priority.coerceIn(1, 5) - 1
    val urgent = !quiet && !working && level == 4
    val ranked = !quiet && !working
    val strength = if (snoozed) 0.08f else if (quiet) 0.22f else if (working) 0.35f else listOf(0.05f, 0.15f, 0.3f, 0.4f, 0.5f)[level]
    // The color of the topic floods the whole card: nearly none at 1, bright at 5.
    val flood = if (ranked) listOf(0f, 0.07f, 0.2f, 0.4f, 0.7f)[level] else 0f
    val edge = if (ranked) color.copy(alpha = listOf(0.1f, 0.25f, 0.5f, 0.8f, 1f)[level]) else Line
    // Dark shades of the topic's own color, so that a red topic does not turn blue.
    val deep = if (ranked) listOf(lerp(color, Color.Black, 0.65f), lerp(color, Color.Black, 0.75f)) else listOf(Color(0xFF1C2A55), Color(0xFF123A40))
    val faded = Modifier.alpha(if (snoozed) 0.5f else if (ranked) listOf(0.7f, 0.85f, 1f, 1f, 1f)[level] else 1f)
    Column(
        Modifier.fillMaxWidth()
            .then(if (urgent) Modifier.shadow(14.dp, shape, ambientColor = color, spotColor = color) else Modifier)
            .clip(shape)
            .background(Panel)
            .background(Brush.linearGradient(listOf(color.copy(alpha = strength), deep[0].copy(alpha = strength + 0.25f), deep[1].copy(alpha = strength + 0.2f))))
            .background(color.copy(alpha = flood))
            .border(
                if (ranked) listOf(1, 1, 1, 2, 3)[level].dp else 1.dp,
                if (working) InProgress.copy(alpha = 0.8f) else edge,
                shape,
            )
            .then(if (ring > 0f) Modifier.border(3.dp, Color.White.copy(alpha = ring), shape) else Modifier)
            // While the siren rings for this alert, a tap on the card stops it, without muting the alert.
            .clickable { if (ringing) Alerts.silence(context, alert.key) else if (onCollapse != null) onCollapse() else expanded = !expanded }
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(faded.size(if (snoozed) 40.dp else 52.dp).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
                Icon(painterResource(alert.icon(topic)), null, Modifier.size(28.dp), tint = lerp(color, Color.Black, 0.25f))
            }
            Column(faded.weight(1f)) {
                PriorityAge(alert.priority, ago(alert.time))
                Text(alert.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    listOfNotNull(
                        topic?.shownName,
                        "${alert.count}×".takeIf { alert.count > 1 },
                        stringResource(R.string.tag_reopened).takeIf { alert.reopened && alert.status != Status.DONE },
                        stringResource(R.string.tag_muted_forever).takeIf { alert.status == Status.MUTED && !snoozed },
                        stringResource(R.string.tag_muted).takeIf { snoozed },
                        stringResource(R.string.tag_released_by, alert.releasedBy).takeIf { alert.releasedBy.isNotEmpty() && alert.status == Status.OPEN },
                        stringResource(R.string.tag_taken_over_from, alert.takenFrom).takeIf { alert.takenFrom.isNotEmpty() },
                    ).joinToString(" • "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.72f),
                )
                if (working) Box(Modifier.padding(top = 6.dp)) {
                    Chip(R.drawable.sym_build, listOfNotNull(
                        stringResource(R.string.alert_in_progress),
                        alert.ackBy.takeIf { it.isNotEmpty() },
                        if (alert.ackAt > 0) span(time - alert.ackAt) else null,
                    ).joinToString(" · "), InProgress.copy(alpha = 0.45f))
                }
            }
            if (snoozed) Row(
                Modifier.clip(CircleShape).border(1.dp, Line, CircleShape).padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(painterResource(R.drawable.sym_schedule), stringResource(R.string.rings_again_in), Modifier.size(16.dp), tint = Color.White.copy(alpha = 0.8f))
                Text(countdown(alert.mutedUntil - time), fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.8f))
            }
            // Up here: the row of actions below has no room for one more.
            if (onFix != null) Box(Modifier.align(Alignment.Top)) { Pill(stringResource(R.string.fix), icon = R.drawable.sym_build, onClick = onFix) }
        }
        if (state.unsent(alert)) Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(painterResource(R.drawable.sym_warning), null, Modifier.size(18.dp), tint = Color(0xFFFFB020))
            val refusals by BackChannel.refusals.collectAsStateWithLifecycle()
            val refusal = topic?.let { refusals[it.ackHost to it.ackTopic] }
            Text(
                if (refusal == null) stringResource(R.string.the_others_do_not_know_yet_still_tryin)
                else stringResource(R.string.the_others_do_not_know_refused, refusal.code),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (alert.message.isNotEmpty() && (!snoozed || expanded)) Text(
            remember(alert.message, alert.markdown) { if (alert.markdown) markdown(alert.message) else AnnotatedString(alert.message) },
            maxLines = if (expanded) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis,
            color = Color.White.copy(alpha = 0.9f),
        )
        if (expanded) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Detail(stringResource(R.string.alerted), moment(alert.openedAt))
            Detail(stringResource(R.string.open_for), span(time - alert.openedAt))
            if (working && alert.ackAt > 0) {
                Detail(stringResource(R.string.time_to_ack), span(alert.firstAckAt - alert.openedAt))
                Detail(stringResource(R.string.worked_on), span(time - alert.ackAt))
            }
        }
        Row(
            Modifier.alpha(if (snoozed) 0.6f else 1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (ack != null) Pill(ack, primary = !snoozed && !working, icon = R.drawable.sym_front_hand) {
                Alerts.work(context, alert.key)
            }
            if (canRelease(alert, topic)) Pill(stringResource(R.string.release), icon = R.drawable.sym_undo) { Alerts.release(context, alert.key) }
            if (alert.status == Status.OPEN || alert.status == Status.MUTED) Box {
                Pill(stringResource(R.string.mute), icon = R.drawable.sym_notifications_off) { menu = true }
                MuteMenu(menu, onDismiss = { menu = false }) { Alerts.mute(context, alert.key, it) }
            }
            Spacer(Modifier.weight(1f))
            if (alert.tab != Status.DONE) Pill(stringResource(R.string.close), primary = alert.status == Status.WORKING, icon = R.drawable.sym_check) {
                Alerts.done(context, alert.key)
            }
        }
    }
}

/** The white edge of a card asked for by a notification: it fades in over 1 s, holds for 1 s and fades out over 1 s. */
@Composable
private fun rememberRing(focused: Boolean): Float {
    val ring = remember { Animatable(0f) }
    LaunchedEffect(focused) {
        if (!focused) {
            // Focus moved on before the edge had faded: do not leave it half lit.
            if (ring.value > 0f) ring.animateTo(0f, tween(300))
            return@LaunchedEffect
        }
        ring.animateTo(1f, tween(1_000))
        delay(1_000)
        ring.animateTo(0f, tween(1_000))
    }
    return ring.value
}

/** One small line, right-aligned above the title: the priority as five dots and its name, then the age. */
@Composable
private fun PriorityAge(priority: Int, age: String) {
    val level = priority.coerceIn(1, 5)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
        repeat(5) {
            Box(Modifier.padding(end = 2.dp).size(5.dp).clip(CircleShape).background(Color.White.copy(alpha = if (it < level) 0.95f else 0.22f)))
        }
        Text(
            stringResource(priorityNames[level - 1]) + " · " + age,
            Modifier.padding(start = 4.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (level >= 4) FontWeight.Bold else FontWeight.Normal,
            color = Color.White.copy(alpha = 0.8f),
            maxLines = 1,
        )
    }
}

/** A closed alert: just the headline, its history on tap. */
@Composable
internal fun ClosedRow(alert: Alert, topic: Topic?, focused: Boolean = false) {
    val context = LocalContext.current
    var expanded by rememberSaveable(alert.key) { mutableStateOf(false) }
    // Asked for by a notification: open up and stand out.
    LaunchedEffect(focused) { if (focused) expanded = true }
    val ring = rememberRing(focused)
    var menu by remember { mutableStateOf(false) }
    val forever = alert.status == Status.MUTED
    val color = Color(palette.pick(topic?.color ?: 0))
    now() // Recompose now and then, so that "5 min ago" stays true.
    val shape = RoundedCornerShape(24.dp)
    Panel(
        Modifier.fillMaxWidth().then(if (ring > 0f) Modifier.border(3.dp, Color.White.copy(alpha = ring), shape) else Modifier)
            .clip(shape).clickable { expanded = !expanded },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(painterResource(alert.icon(topic)), null, Modifier.size(20.dp), tint = color)
            Text(alert.title, Modifier.weight(1f), maxLines = if (expanded) 3 else 1, overflow = TextOverflow.Ellipsis)
            if (forever) Icon(painterResource(R.drawable.sym_notifications_off), stringResource(R.string.muted_forever), Modifier.size(16.dp), tint = Muted)
            Text(
                ago(if (alert.closedAt > 0) alert.closedAt else alert.time),
                style = MaterialTheme.typography.labelMedium,
                color = Muted.copy(alpha = 0.7f),
                maxLines = 1,
            )
        }
        if (expanded) Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (alert.message.isNotEmpty()) Text(remember(alert.message, alert.markdown) { if (alert.markdown) markdown(alert.message) else AnnotatedString(alert.message) }, color = Muted)
            // The app's own alert belongs to no topic, unless it is about a single one.
            if (topic != null || alert.topicId != OWN_TOPIC) Detail(stringResource(R.string.topic), topic?.shownName ?: stringResource(R.string.removed))
            Detail(stringResource(R.string.alerted), moment(alert.openedAt))
            // Alerts closed before this was recorded have no closing time.
            Detail(stringResource(R.string.open_for), if (alert.closedAt > 0) span(alert.closedAt - alert.openedAt) else stringResource(R.string.not_recorded))
            if (alert.ackAt > 0) {
                Detail(stringResource(R.string.acknowledged), stringResource(R.string.by_name, moment(alert.ackAt), alert.ackBy))
                if (alert.takenFrom.isNotEmpty()) Detail(stringResource(R.string.taken_over), stringResource(R.string.from_name, alert.takenFrom))
                Detail(stringResource(R.string.time_to_ack), span(alert.firstAckAt - alert.openedAt))
                if (alert.closedAt > alert.ackAt) Detail(stringResource(R.string.worked_on), span(alert.closedAt - alert.ackAt))
            }
            Detail(
                stringResource(if (forever) R.string.muted_forever else R.string.tab_closed),
                if (alert.closedAt > 0) stringResource(R.string.by_name, moment(alert.closedAt), alert.closedBy) else stringResource(R.string.not_recorded),
            )
            if (alert.count > 1) Detail(stringResource(R.string.messages), "${alert.count}")
            Detail(stringResource(R.string.priority), "${alert.priority}")
            if (forever) Box {
                Pill(stringResource(R.string.mute), icon = R.drawable.sym_notifications_off) { menu = true }
                MuteMenu(menu, onDismiss = { menu = false }) { Alerts.mute(context, alert.key, it) }
            }
        }
    }
}

@Composable
private fun Detail(label: String, value: String) {
    Row {
        Text(label, Modifier.width(120.dp), color = Muted, style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun MuteMenu(expanded: Boolean, onDismiss: () -> Unit, onMute: (Long) -> Unit) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        listOf(
            stringResource(R.string.mute_5_min) to { Clock.now() + 5 * 60_000 },
            stringResource(R.string.mute_30_min) to { Clock.now() + 30 * 60_000 },
            stringResource(R.string.mute_1_hour) to { Clock.now() + 3_600_000 },
            stringResource(R.string.mute_until_tomorrow) to { Alerts.tomorrowMorning() },
            stringResource(R.string.mute_forever) to { FOREVER },
        ).forEach { (label, until) ->
            DropdownMenuItem(text = { Text(label) }, onClick = {
                onDismiss()
                onMute(until())
            })
        }
    }
}

@Composable
fun Badge(topic: Topic?, modifier: Modifier = Modifier) {
    val color = Color(palette.pick(topic?.color ?: 0))
    Box(
        modifier.size(44.dp).clip(CircleShape).background(color),
        contentAlignment = Alignment.Center,
    ) { Icon(painterResource(icons.pick(topic?.symbol ?: 0)), null, tint = onColor(color)) }
}
