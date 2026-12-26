package click.netzport.ntfyre

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.abs
import kotlinx.coroutines.launch

/**
 * Marks to jump to the sections of the open list, with their sizes. Shown only when there
 * are acknowledged alerts and they do not all fit on the screen.
 */
@Composable
internal fun JumpBar(shown: List<Alert>, list: LazyListState, above: Int) {
    // The list is sorted by section, so the first index of each is where it starts.
    val sections = listOf(R.string.jump_open to Status.OPEN, R.string.jump_ack to Status.WORKING, R.string.jump_muted to Status.MUTED).mapNotNull { (label, status) ->
        val count = shown.count { it.status == status }
        if (count == 0) null else Triple(stringResource(label, count), above + shown.indexOfFirst { it.status == status }, status)
    }
    val lastAck = shown.indexOfLast { it.status == Status.WORKING }.let { if (it < 0) -1 else above + it }
    var needed by remember { mutableStateOf(false) }
    LaunchedEffect(lastAck) {
        snapshotFlow { list.layoutInfo }.collect { info ->
            val item = info.visibleItemsInfo.find { it.index == lastAck }
            val atTop = list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0
            // Judged from the top of the list, so that the marks do not vanish on the way down.
            if (atTop) needed = item == null || item.offset + item.size > info.viewportEndOffset - info.afterContentPadding
            else if (item == null && lastAck > (info.visibleItemsInfo.lastOrNull()?.index ?: 0)) needed = true
        }
    }
    if (lastAck < 0 || !needed) return
    val scope = rememberCoroutineScope()
    val current by remember(sections) {
        derivedStateOf { sections.lastOrNull { it.second <= list.firstVisibleItemIndex }?.third ?: sections.firstOrNull()?.third }
    }
    Row(
        Modifier.clip(CircleShape).background(Panel).border(1.dp, Line, CircleShape).padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        sections.forEach { (label, index, status) ->
            FilterChip(
                selected = status == current,
                // The top of the list also shows the headline and notices above the first alert.
                onClick = { scope.launch { list.animateScrollToItem(if (index == above) 0 else index) } },
                label = { Text(label, fontWeight = FontWeight.SemiBold) },
            )
        }
    }
}

@Composable
internal fun Header(topics: Int, subscribed: Int, connected: Int, health: Health, onStats: () -> Unit, onSettings: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.ntfyre),
                style = MaterialTheme.typography.headlineMedium.copy(
                    brush = Brush.linearGradient(listOf(Color(0xFFFFB020), Color(0xFFFF5C7A))),
                ),
                fontWeight = FontWeight.ExtraBold,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (topics > 0) Box(
                    Modifier.size(8.dp).clip(CircleShape).background(
                        when {
                            health.clear -> Color(0xFF34D399)
                            health.level == Level.OK -> Muted
                            health.level == Level.DEGRADED -> Color(0xFFF59E0B)
                            else -> Color(0xFFEF4444)
                        },
                    ),
                )
                Text(
                    if (topics == 0) stringResource(if (subscribed == 0) R.string.header_no_topics else R.string.header_all_off)
                    else stringResource(R.string.header_connected, connected, topics) + if (health.away.isEmpty()) "" else stringResource(R.string.header_away),
                    style = MaterialTheme.typography.labelMedium,
                    color = Muted,
                )
            }
        }
        FilledTonalIconButton(onClick = onStats, modifier = Modifier.padding(end = 8.dp).size(52.dp)) {
            Icon(painterResource(R.drawable.sym_bar_chart), stringResource(R.string.statistics))
        }
        FilledTonalIconButton(onClick = onSettings, modifier = Modifier.size(52.dp)) {
            Icon(painterResource(R.drawable.sym_tune), stringResource(R.string.settings))
        }
    }
}

/** What keeps alerts from getting through, each with the way to fix it. */
@Composable
internal fun HealthCard(reasons: List<Reason>, onFix: (Reason) -> Unit) {
    val context = LocalContext.current
    Panel(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(Watch.title(context, reasons), fontWeight = FontWeight.Bold)
            reasons.forEach { reason ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(Watch.text(context, reason), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = Muted)
                    TextButton(onClick = {
                        val intent = Watch.fix(context, reason.cause)
                        if (intent == null) onFix(reason) else quietly { context.startActivity(intent) }
                    }) { Text(stringResource(R.string.fix)) }
                }
            }
        }
    }
}

/**
 * Who makes the noise, why, and how to end it. Without the permission for notifications this is the
 * only place that says so: Android then shows neither the notification nor the alarm screen.
 */
@Composable
internal fun RingingBanner(state: State) {
    val context = LocalContext.current
    val ringing by Alarm.current.ringing.collectAsStateWithLifecycle()
    val alerts = state.alerts.filter { it.key in ringing }
    val alert = alerts.firstOrNull() ?: return
    val from = if (alert.topicId == OWN_TOPIC) stringResource(R.string.ringing_own)
    else stringResource(R.string.ringing_from, state.topics.find { it.id == alert.topicId }?.shownName ?: alert.topicId)
    val shape = RoundedCornerShape(24.dp)
    Row(
        Modifier.statusBarsPadding().padding(8.dp).fillMaxWidth().clip(shape).background(Color(0xFFB91C1C))
            .border(1.dp, Color.White.copy(alpha = 0.5f), shape)
            // Also keeps a tap from reaching what lies behind.
            .clickable { MainActivity.focus.value = alert.key }.padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            Column(Modifier.weight(1f)) {
                Text(from, style = MaterialTheme.typography.labelMedium)
                // Cut short: the sender decides how long it is, and the button has to stay in view.
                Text(alert.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                val message = Notifier.notificationText(alert)
                if (message.isNotEmpty()) Text(message, maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                if (alerts.size > 1) Text(stringResource(R.string.alarm_more_ringing, alerts.size - 1), style = MaterialTheme.typography.bodyMedium)
            }
            Button(
                onClick = { alerts.forEach { Alerts.silence(context, it.key) } },
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Ink),
            ) { Text(stringResource(R.string.stop_siren), fontWeight = FontWeight.Bold) }
        }
    }
}

/** Floating pill navigation. */
@Composable
internal fun Dock(selected: Int, position: Float, alerts: List<Alert>, modifier: Modifier, onSelect: (Int) -> Unit) {
    Row(
        modifier.navigationBarsPadding().padding(horizontal = 32.dp, vertical = 12.dp).fillMaxWidth()
            .clip(CircleShape).background(Panel).border(1.dp, Line, CircleShape).padding(6.dp),
    ) {
        tabs.forEachIndexed { index, tab ->
            // How much of the tab is lit: it moves along with a swipe between the tabs.
            val lit = (1f - abs(position - index)).coerceIn(0f, 1f)
            val count = if (tab.status == Status.DONE) 0 else alerts.count { it.tab == tab.status }
            Column(
                Modifier.weight(1f).clip(CircleShape)
                    .background(Scheme.primaryContainer.copy(alpha = lit))
                    .border(1.dp, Accent.copy(alpha = 0.7f * lit), CircleShape)
                    .clickable { onSelect(index) }.padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                BadgedBox(badge = {
                    if (count > 0 && tab.status == Status.OPEN) Badge { Text("$count") }
                    else if (count > 0) Box(Modifier.size(7.dp).clip(CircleShape).background(Accent))
                }) {
                    Icon(painterResource(tab.icon), null)
                }
                Text(stringResource(tab.label), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/**
 * Headline of a list with the actions on all waiting alerts. Acknowledged and muted ones
 * are somebody's decision already and stay as they are.
 */
@Composable
internal fun ListHeader(title: String, alerts: List<Alert>, list: Status) {
    val context = LocalContext.current
    val state by Store.state.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val waiting = if (list == Status.OPEN) alerts.filter { it.status == Status.OPEN } else emptyList()
    val shared = state.topics.filter { it.ackTopic.isNotEmpty() }.map { it.id }.toSet() + OWN_TOPIC
    val ackable = waiting.filter { it.topicId in shared }
    val bulk = waiting.size > 1
    // Three buttons need a row of their own.
    val wide = bulk && ackable.isNotEmpty()

    @Composable
    fun Buttons() {
        if (wide) Pill(stringResource(R.string.ack_all), icon = R.drawable.sym_front_hand) { ackable.forEach { Alerts.work(context, it.key) } }
        Box {
            Pill(stringResource(R.string.mute_all), icon = R.drawable.sym_notifications_off) { menu = true }
            MuteMenu(menu, onDismiss = { menu = false }) { until -> waiting.forEach { Alerts.mute(context, it.key, until) } }
        }
        Pill(stringResource(R.string.close_all), icon = R.drawable.sym_check) { confirm = true }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                Modifier.weight(1f).padding(start = 4.dp),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            if (bulk && !wide) Buttons()
        }
        if (wide) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Buttons() }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(pluralStringResource(R.plurals.close_open_alerts, waiting.size, waiting.size)) },
        text = if (waiting.size < alerts.size) ({ Text(stringResource(R.string.acknowledged_and_muted_alerts_stay)) }) else null,
        confirmButton = {
            TextButton(onClick = {
                confirm = false
                waiting.forEach { Alerts.done(context, it.key) }
            }) { Text(stringResource(R.string.close_all)) }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
internal fun Pill(label: String, primary: Boolean = false, icon: Int? = null, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (primary) Color.White else Color.White.copy(alpha = 0.08f),
            contentColor = if (primary) Ink else Color.White,
        ),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
    ) {
        Text(label, fontWeight = FontWeight.SemiBold)
        if (icon != null) Icon(painterResource(icon), null, Modifier.padding(start = 6.dp).size(18.dp))
    }
}
