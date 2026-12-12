package click.netzport.ntfyre

import androidx.compose.material3.Switch
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import android.Manifest
import java.util.Locale
import java.util.UUID
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.text.selection.SelectionContainer
import android.util.Base64
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The list an alert is shown in. */
private val Alert.tab
    get() = when {
        status == Status.DONE || (status == Status.MUTED && mutedUntil == FOREVER) -> Status.DONE
        else -> Status.OPEN
    }

private class Tab(val label: String, val status: Status, val icon: Int)

private val tabs = listOf(
    Tab("Open", Status.OPEN, R.drawable.sym_notifications_active),
    Tab("Closed", Status.DONE, R.drawable.sym_check_circle),
)

private const val PUBLIC_SERVER = "https://ntfy.sh"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App() {
    val context = LocalContext.current
    MaterialTheme(Scheme) {
        val state by Store.state.collectAsState()
        val connected by ListenService.connected.collectAsState()
        var tab by remember { mutableIntStateOf(0) }
        var showTopics by remember { mutableStateOf(false) }
        var showStats by remember { mutableStateOf(false) }
        var showAbout by rememberSaveable { mutableStateOf(false) }
        var signIn by remember { mutableStateOf<String?>(null) }
        // Topic id -> the page of its settings last looked at.
        var pages by rememberSaveable { mutableStateOf(mapOf<String, Int>()) }
        val errors by ListenService.errors.collectAsState()
        val refused = state.topics.filter { errors[it.id] in listOf(401, 403) }.map { it.server }.distinct()
        // Ask for the login as soon as a server refuses, without the user having to look for it.
        LaunchedEffect(refused) { if (refused.isNotEmpty()) signIn = refused.first() }
        val wanted = tabs[tab].status
        val time = now()
        val shown = state.alerts.filter { it.tab == wanted }.sortedWith(
            // Open: waiting first, then being worked on, then muted in the order they come back.
            compareBy<Alert> {
                if (wanted == Status.DONE) 0 else when (it.status) { Status.WORKING -> 1; Status.MUTED -> 2; else -> 0 }
            }
                .thenBy { if (wanted == Status.OPEN && it.status == Status.MUTED) it.mutedUntil else 0L }
                .thenByDescending { if (wanted == Status.OPEN) it.priority else 0 }
                .thenByDescending { if (wanted == Status.DONE && it.closedAt > 0) it.closedAt else it.time },
        )

        val health by Watch.health.collectAsState()
        // A refused login already has its own card with the button to sign in.
        val problems = health.reasons.filter { it.cause != Cause.REFUSED }

        val listState = rememberLazyListState()
        // Items above the first alert: health card, flood card, login prompts, headline.
        val above = (if (Flood.silenced(state.history, time, after = state.floodDismissedAt).isNotEmpty()) 1 else 0) +
            refused.size + (if (problems.isEmpty()) 0 else 1) + 1

        Box(Modifier.fillMaxSize().background(Ink)) {
            Backdrop()
            CompositionLocalProvider(LocalContentColor provides Scheme.onBackground) {
                Column(Modifier.fillMaxSize().statusBarsPadding()) {
                    Header(state.topics.size, connected.size, health, onStats = { showStats = true }, onTopics = { showTopics = true })
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 130.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (problems.isNotEmpty()) item(key = "health") { HealthCard(problems) { showTopics = true } }
                        val silenced = Flood.silenced(state.history, time, after = state.floodDismissedAt)
                        if (silenced.isNotEmpty()) item(key = "flood") { FloodCard(silenced, state.topics) }
                        items(refused) { server ->
                            Panel(Modifier.fillMaxWidth()) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("${server.removePrefix("https://")} needs a login.", Modifier.weight(1f))
                                    Button(onClick = { signIn = server }) { Text("Sign in") }
                                }
                            }
                        }
                        if (state.topics.isEmpty()) item {
                            Box(Modifier.fillMaxWidth().padding(top = 80.dp), contentAlignment = Alignment.Center) {
                                Button(onClick = { showTopics = true }) { Text("Subscribe to a topic") }
                            }
                        } else if (shown.isEmpty()) item {
                            if (tab == 0) Quiet(state.history, health.clear)
                            else Text(
                                "Nothing closed yet.",
                                Modifier.fillMaxWidth().padding(top = 80.dp),
                                color = Muted,
                                textAlign = TextAlign.Center,
                            )
                        } else item {
                            ListHeader("${shown.size} ${if (wanted == Status.DONE) "closed" else if (shown.size == 1) "alert" else "alerts"}", shown, wanted)
                        }
                        items(shown, key = { it.key }) {
                            val topic = state.topics.find { t -> t.id == it.topicId }
                            if (wanted == Status.DONE) ClosedRow(it, topic) else SwipeableAlert(it, topic)
                        }
                        if (tab == 0 && shown.isEmpty() && state.topics.isNotEmpty()) item { Statistics(state.history, state.topics, state.alerts, state.statsSince) }
                    }
                }
                Column(Modifier.align(Alignment.BottomCenter), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (wanted == Status.OPEN) JumpBar(shown, listState, above)
                    Dock(tab, state.alerts, Modifier) { tab = it }
                }
            }
        }
        if (showTopics) Sheet("Topics", onClose = { showTopics = false }) {
            Topics(
                state.topics, connected, pages,
                onPage = { id, page -> pages = pages + (id to page) },
                onAbout = { showTopics = false; showAbout = true },
            ) { signIn = it }
        }
        if (showAbout) Sheet("About", onClose = { showAbout = false }) { About() }
        if (showStats) Sheet("Statistics", onClose = { showStats = false }) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp)) {
                Statistics(state.history, state.topics, state.alerts, state.statsSince)
            }
        }
        signIn?.let { server ->
            SignIn(server, onDismiss = { signIn = null }) { header ->
                Store.update(context) { it.copy(logins = it.logins + (server to header)) }
                ListenService.sync(context)
                signIn = null
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(title: String, onClose: () -> Unit, content: @Composable () -> Unit) {
    val sheet = rememberModalBottomSheetState()
    val scope = rememberCoroutineScope()
    ModalBottomSheet(onDismissRequest = onClose, sheetState = sheet) {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            FilledTonalIconButton(onClick = { scope.launch { sheet.hide() }.invokeOnCompletion { onClose() } }) {
                Icon(painterResource(R.drawable.sym_close), "Close")
            }
        }
        content()
    }
}

/**
 * Marks to jump to the sections of the open list, with their sizes. Shown only when there
 * are acknowledged alerts and they do not all fit on the screen.
 */
@Composable
private fun JumpBar(shown: List<Alert>, list: LazyListState, above: Int) {
    // The list is sorted by section, so the first index of each is where it starts.
    val sections = listOf("open" to Status.OPEN, "ack" to Status.WORKING, "muted" to Status.MUTED).mapNotNull { (label, status) ->
        val count = shown.count { it.status == status }
        if (count == 0) null else Triple("$count $label", above + shown.indexOfFirst { it.status == status }, status)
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
private fun Header(topics: Int, connected: Int, health: Health, onStats: () -> Unit, onTopics: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                "Ntfyre",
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
                    if (topics == 0) "No topics yet"
                    else "$connected of $topics connected" + if (health.away.isEmpty()) "" else " · away from home",
                    style = MaterialTheme.typography.labelMedium,
                    color = Muted,
                )
            }
        }
        FilledTonalIconButton(onClick = onStats, modifier = Modifier.padding(end = 8.dp).size(52.dp)) {
            Icon(painterResource(R.drawable.sym_bar_chart), "Statistics")
        }
        FilledTonalIconButton(onClick = onTopics, modifier = Modifier.size(52.dp)) {
            Icon(painterResource(R.drawable.sym_tune), "Topics")
        }
    }
}

/** What keeps alerts from getting through, each with the way to fix it. */
@Composable
private fun HealthCard(reasons: List<Reason>, onTopics: () -> Unit) {
    val context = LocalContext.current
    Panel(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(Watch.title(reasons), fontWeight = FontWeight.Bold)
            reasons.forEach { reason ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(Watch.text(reason), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = Muted)
                    TextButton(onClick = {
                        val intent = Watch.fix(context, reason.cause)
                        if (intent == null) onTopics() else runCatching { context.startActivity(intent) }
                    }) { Text("Fix") }
                }
            }
        }
    }
}

/** Floating pill navigation. */
@Composable
private fun Dock(selected: Int, alerts: List<Alert>, modifier: Modifier, onSelect: (Int) -> Unit) {
    Row(
        modifier.navigationBarsPadding().padding(horizontal = 32.dp, vertical = 12.dp).fillMaxWidth()
            .clip(CircleShape).background(Panel).border(1.dp, Line, CircleShape).padding(6.dp),
    ) {
        tabs.forEachIndexed { index, tab ->
            val active = index == selected
            val count = if (tab.status == Status.DONE) 0 else alerts.count { it.tab == tab.status }
            Column(
                Modifier.weight(1f).clip(CircleShape)
                    .background(if (active) Scheme.primaryContainer else Color.Transparent)
                    .border(1.dp, if (active) Accent.copy(alpha = 0.7f) else Color.Transparent, CircleShape)
                    .clickable { onSelect(index) }.padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                BadgedBox(badge = {
                    if (count > 0 && tab.status == Status.OPEN) Badge { Text("$count") }
                    else if (count > 0) Box(Modifier.size(7.dp).clip(CircleShape).background(Accent))
                }) {
                    Icon(painterResource(tab.icon), null)
                }
                Text(tab.label, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/** Right to acknowledge, left to close. */
@Composable
private fun SwipeableAlert(alert: Alert, topic: Topic?) {
    val context = LocalContext.current
    val ack = ackLabel(alert, topic)
    val mine = canRelease(alert, topic)
    Swipeable(
        right = when {
            ack != null -> SwipeAction(ack, R.drawable.sym_front_hand, InProgress) { Alerts.work(context, alert.key) }
            mine -> SwipeAction("Release", R.drawable.sym_undo, Color(0xFF475569)) { Alerts.release(context, alert.key) }
            else -> null
        },
        left = SwipeAction("Close", R.drawable.sym_check, Color(0xFF059669)) { Alerts.done(context, alert.key) },
    ) {
        val compact = alert.status == Status.WORKING || alert.status == Status.MUTED
        var open by rememberSaveable(alert.key) { mutableStateOf(false) }
        if (compact && !open) CompactRow(alert, topic) { open = true }
        else AlertCard(alert, topic, onCollapse = if (compact) ({ open = false }) else null)
    }
}

@Composable
private fun CompactRow(alert: Alert, topic: Topic?, onExpand: () -> Unit) {
    val working = alert.status == Status.WORKING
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
        Icon(painterResource(icons.pick(topic?.symbol ?: 0)), null, faded.size(20.dp), tint = color)
        Text(alert.title, faded.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (working) Chip(R.drawable.sym_build, listOfNotNull(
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
    val state by Store.state.collectAsState()
    if (alert.topicId == OWN_TOPIC) return alert.status == Status.WORKING
    return alert.status == Status.WORKING && topic != null && topic.ackTopic.isNotEmpty() &&
        (alert.mine || alert.ackBy == state.userName(topic))
}

/** "Ack", "Take over" from someone else, or null where there is nothing to acknowledge. */
@Composable
private fun ackLabel(alert: Alert, topic: Topic?): String? {
    val state by Store.state.collectAsState()
    return when {
        alert.topicId == OWN_TOPIC -> if (alert.status == Status.WORKING) null else "Ack"
        topic == null || topic.ackTopic.isEmpty() -> null
        alert.status != Status.WORKING -> "Ack"
        !alert.mine && alert.ackBy != state.userName(topic) -> "Take over"
        else -> null
    }
}

/** What flood protection kept quiet. Tap for the titles, swipe to dismiss. */
@Composable
private fun FloodCard(silenced: List<Event>, topics: List<Topic>) {
    val context = LocalContext.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    val dismiss = SwipeAction("Dismiss", R.drawable.sym_check, Color(0xFF475569)) {
        Store.update(context) { it.copy(floodDismissedAt = System.currentTimeMillis()) }
    }
    Swipeable(right = dismiss, left = dismiss) {
        val shape = RoundedCornerShape(24.dp)
        // Opaque, so that the swipe background does not show through.
        Box(Modifier.clip(shape).background(Ink)) {
            Panel(Modifier.fillMaxWidth().clickable { expanded = !expanded }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(painterResource(R.drawable.sym_security), null, tint = Color(0xFFFFB020))
                    Column {
                        Text("Flood protection active", fontWeight = FontWeight.SemiBold)
                        Text(
                            "${silenced.size} ${if (silenced.size == 1) "message" else "messages"} silenced in the last 5 min",
                            style = MaterialTheme.typography.labelMedium,
                            color = Muted,
                        )
                    }
                }
                if (expanded) silenced.sortedByDescending { it.time }.forEach { event ->
                    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(event.title.ifEmpty { "(title not recorded)" }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                topics.find { it.id == event.topicId }?.name.orEmpty(),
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
private fun AlertCard(alert: Alert, topic: Topic?, onCollapse: (() -> Unit)? = null) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(onCollapse != null) }
    var menu by remember { mutableStateOf(false) }
    val color = Color(palette.pick(topic?.color ?: 0))
    val shape = RoundedCornerShape(24.dp)
    val quiet = alert.status == Status.DONE || alert.status == Status.MUTED
    val snoozed = alert.status == Status.MUTED && alert.mutedUntil != FOREVER
    val working = alert.status == Status.WORKING
    val ack = ackLabel(alert, topic)
    val time = if (snoozed) ticking() else now()
    val strength = if (snoozed) 0.08f else if (quiet) 0.22f else if (working) 0.35f else 0.6f
    val faded = Modifier.alpha(if (snoozed) 0.5f else 1f)
    Column(
        Modifier.fillMaxWidth().clip(shape)
            .background(Panel)
            .background(Brush.linearGradient(listOf(color.copy(alpha = strength), Color(0xFF1C2A55).copy(alpha = strength + 0.25f), Color(0xFF123A40).copy(alpha = strength + 0.2f))))
            .border(1.dp, if (working) InProgress.copy(alpha = 0.8f) else if (alert.priority == 5 && !quiet) color else Line, shape)
            .clickable { if (onCollapse != null) onCollapse() else expanded = !expanded }
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(faded.size(if (snoozed) 40.dp else 52.dp).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
                Icon(painterResource(icons.pick(topic?.symbol ?: 0)), null, Modifier.size(28.dp), tint = lerp(color, Color.Black, 0.25f))
            }
            Column(faded.weight(1f)) {
                Text(alert.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    listOfNotNull(
                        topic?.name, ago(alert.time),
                        "${alert.count}×".takeIf { alert.count > 1 },
                        "reopened".takeIf { alert.reopened && alert.status != Status.DONE },
                        "muted forever".takeIf { alert.status == Status.MUTED && !snoozed },
                    "muted".takeIf { snoozed },
                    "released by ${alert.releasedBy}".takeIf { alert.releasedBy.isNotEmpty() && alert.status == Status.OPEN },
                    "taken over from ${alert.takenFrom}".takeIf { alert.takenFrom.isNotEmpty() },
                    "urgent".takeIf { alert.priority >= 4 },
                    ).joinToString(" • "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.72f),
                )
                if (working) Box(Modifier.padding(top = 6.dp)) {
                    Chip(R.drawable.sym_build, listOfNotNull(
                        "In progress",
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
                Icon(painterResource(R.drawable.sym_schedule), "Rings again in", Modifier.size(16.dp), tint = Color.White.copy(alpha = 0.8f))
                Text(countdown(alert.mutedUntil - time), fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.8f))
            }
        }
        if (alert.message.isNotEmpty() && (!snoozed || expanded)) Text(
            alert.message,
            maxLines = if (expanded) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis,
            color = Color.White.copy(alpha = 0.9f),
        )
        if (expanded) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Detail("Alerted", moment(alert.openedAt))
            Detail("Open for", span(time - alert.openedAt))
            if (working && alert.ackAt > 0) {
                Detail("Time to ack", span(alert.firstAckAt - alert.openedAt))
                Detail("Worked on", span(time - alert.ackAt))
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
            if (canRelease(alert, topic)) Pill("Release", icon = R.drawable.sym_undo) { Alerts.release(context, alert.key) }
            if (alert.status == Status.OPEN || alert.status == Status.MUTED) Box {
                Pill("Mute", icon = R.drawable.sym_notifications_off) { menu = true }
                MuteMenu(menu, onDismiss = { menu = false }) { Alerts.mute(context, alert.key, it) }
            }
            Spacer(Modifier.weight(1f))
            if (alert.tab != Status.DONE) Pill("Close", primary = alert.status == Status.WORKING, icon = R.drawable.sym_check) {
                Alerts.done(context, alert.key)
            }
        }
    }
}

/** A closed alert: just the headline, its history on tap. */
@Composable
private fun ClosedRow(alert: Alert, topic: Topic?) {
    val context = LocalContext.current
    var expanded by rememberSaveable(alert.key) { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val forever = alert.status == Status.MUTED
    val color = Color(palette.pick(topic?.color ?: 0))
    now() // Recompose now and then, so that "5 min ago" stays true.
    Panel(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).clickable { expanded = !expanded }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(painterResource(icons.pick(topic?.symbol ?: 0)), null, Modifier.size(20.dp), tint = color)
            Text(alert.title, Modifier.weight(1f), maxLines = if (expanded) 3 else 1, overflow = TextOverflow.Ellipsis)
            if (forever) Icon(painterResource(R.drawable.sym_notifications_off), "Muted forever", Modifier.size(16.dp), tint = Muted)
            Text(
                ago(if (alert.closedAt > 0) alert.closedAt else alert.time),
                style = MaterialTheme.typography.labelMedium,
                color = Muted.copy(alpha = 0.7f),
                maxLines = 1,
            )
        }
        if (expanded) Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (alert.message.isNotEmpty()) Text(alert.message, color = Muted)
            Detail("Topic", topic?.name ?: "removed")
            Detail("Alerted", moment(alert.openedAt))
            // Alerts closed before this was recorded have no closing time.
            Detail("Open for", if (alert.closedAt > 0) span(alert.closedAt - alert.openedAt) else "not recorded")
            if (alert.ackAt > 0) {
                Detail("Acknowledged", "${moment(alert.ackAt)} by ${alert.ackBy}")
                if (alert.takenFrom.isNotEmpty()) Detail("Taken over", "from ${alert.takenFrom}")
                Detail("Time to ack", span(alert.firstAckAt - alert.openedAt))
                if (alert.closedAt > alert.ackAt) Detail("Worked on", span(alert.closedAt - alert.ackAt))
            }
            Detail(
                if (forever) "Muted forever" else "Closed",
                if (alert.closedAt > 0) "${moment(alert.closedAt)} by ${alert.closedBy}" else "not recorded",
            )
            if (alert.count > 1) Detail("Messages", "${alert.count}")
            Detail("Priority", "${alert.priority}")
            if (forever) Box {
                Pill("Mute", icon = R.drawable.sym_notifications_off) { menu = true }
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
            "5 min" to { System.currentTimeMillis() + 5 * 60_000 },
            "30 min" to { System.currentTimeMillis() + 30 * 60_000 },
            "1 hour" to { System.currentTimeMillis() + 3_600_000 },
            "Until tomorrow 8:00" to { Alerts.tomorrowMorning() },
            "Forever" to { FOREVER },
        ).forEach { (label, until) ->
            DropdownMenuItem(text = { Text(label) }, onClick = {
                onDismiss()
                onMute(until())
            })
        }
    }
}

/**
 * Headline of a list with the actions on all waiting alerts. Acknowledged and muted ones
 * are somebody's decision already and stay as they are.
 */
@Composable
private fun ListHeader(title: String, alerts: List<Alert>, list: Status) {
    val context = LocalContext.current
    val state by Store.state.collectAsState()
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
        if (wide) Pill("Ack all", icon = R.drawable.sym_front_hand) { ackable.forEach { Alerts.work(context, it.key) } }
        Box {
            Pill("Mute all", icon = R.drawable.sym_notifications_off) { menu = true }
            MuteMenu(menu, onDismiss = { menu = false }) { until -> waiting.forEach { Alerts.mute(context, it.key, until) } }
        }
        Pill("Close all", icon = R.drawable.sym_check) { confirm = true }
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
        title = { Text("Close ${waiting.size} open alerts?") },
        text = if (waiting.size < alerts.size) ({ Text("Acknowledged and muted alerts stay.") }) else null,
        confirmButton = {
            TextButton(onClick = {
                confirm = false
                waiting.forEach { Alerts.done(context, it.key) }
            }) { Text("Close all") }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
    )
}

@Composable
private fun Pill(label: String, primary: Boolean = false, icon: Int? = null, onClick: () -> Unit) {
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

@Composable
private fun Badge(topic: Topic?, modifier: Modifier = Modifier) {
    Box(
        modifier.size(44.dp).clip(CircleShape).background(Color(palette.pick(topic?.color ?: 0))),
        contentAlignment = Alignment.Center,
    ) { Icon(painterResource(icons.pick(topic?.symbol ?: 0)), null, tint = Color.White) }
}

/** Optional topic with write access; only with it can alerts be acknowledged. */
@Composable
private fun BackChannelSetting(topic: Topic, onChange: (Topic) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val state by Store.state.collectAsState()
    var public by remember(topic.id) { mutableStateOf(topic.ackHost == PUBLIC_SERVER) }
    val server = if (public) PUBLIC_SERVER else topic.server
    // On the public server everybody who knows a name can use it, so make it one nobody guesses.
    var name by remember(topic.id, public) {
        mutableStateOf(if (public) "ack-${topic.name.take(23)}-${UUID.randomUUID()}" else "${topic.name.take(60)}-ack")
    }
    var problem by remember(topic.id, public) { mutableStateOf<Int?>(null) }
    var failed by remember(topic.id, public) { mutableStateOf(false) }
    var checking by remember(topic.id) { mutableStateOf(false) }
    fun host(url: String) = url.substringAfter("://")

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Back channel (optional)", style = MaterialTheme.typography.labelLarge)
        Text(
            "A second topic you may write to. It adds \"Ack\" and shares it with everyone using the same one.",
            style = MaterialTheme.typography.bodySmall,
            color = Muted,
        )
        if (topic.ackTopic.isNotEmpty()) {
            Text("On ${host(topic.ackHost)}", fontWeight = FontWeight.Bold)
            Text(topic.ackTopic, style = MaterialTheme.typography.bodyMedium)
            val pings by Pinger.pings.collectAsState()
            val listening by ListenService.backConnected.collectAsState()
            val ping = pings[Pinger.key(topic)]
            Text(
                when {
                    topic.id !in listening -> "Not connected, nothing to test."
                    ping?.waiting == true -> "Test message sent, waiting …"
                    ping?.lost == true -> "Test message did not come back."
                    ping?.roundTrip != null -> "Test message came back after %.1f s.".format(Locale.US, ping.roundTrip / 1000.0)
                    else -> "A silent test message goes out every hour."
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (ping?.lost == true) MaterialTheme.colorScheme.error else Muted,
            )
            Row {
                TextButton(
                    enabled = topic.id in listening && ping?.waiting != true,
                    onClick = { Pinger.test(context, topic) },
                ) { Text("Test now") }
                TextButton(onClick = { clipboard.setText(AnnotatedString(topic.ackTopic)) }) { Text("Copy name") }
                TextButton(onClick = { onChange(topic.copy(ackTopic = "", ackServer = "")) }) { Text("Turn off") }
            }
            return@Column
        }
        if (topic.server != PUBLIC_SERVER) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !public, onClick = { public = false }, label = { Text(host(topic.server)) })
            FilterChip(selected = public, onClick = { public = true }, label = { Text(host(PUBLIC_SERVER)) })
        }
        Text(
            "On ${host(server)}. To join others, paste their name here." +
                if (public) " The server sees who acknowledges." else "",
            style = MaterialTheme.typography.bodySmall,
            color = Muted,
        )
        OutlinedTextField(
            name, { name = it.trim(); problem = null; failed = false },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
            label = { Text("Topic for acknowledgements") },
            modifier = Modifier.fillMaxWidth(),
        )
        if (failed) Text(
            when (problem) {
                null -> "Server not reachable."
                401, 403 -> "No write access ($problem)."
                else -> "Server answered $problem."
            },
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
        )
        // Rights can only be given on the server itself, so hand over the command for it.
        if (failed && !public && (problem == 401 || problem == 403)) {
            val command = "ntfy access ${state.account(server) ?: "USER"} $name rw"
            Text("Run this on your server, then check again. With Docker, put \"docker exec CONTAINER\" in front.", style = MaterialTheme.typography.bodySmall)
            SelectionContainer { Text(command, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
            TextButton(onClick = { clipboard.setText(AnnotatedString(command)) }) { Text("Copy command") }
        }
        Button(
            enabled = !checking && !(server == topic.server && name == topic.name) && name.matches(Regex("[-_A-Za-z0-9]{1,64}")),
            onClick = {
                checking = true
                failed = false
                scope.launch {
                    // Writing a test message is the only sure way to know that writing is allowed.
                    val code = withContext(Dispatchers.IO) { BackChannel.post(server, name, "{\"ntfyre\":\"hello\"}") }
                    checking = false
                    problem = code
                    failed = code != 200
                    if (code == 200) onChange(
                        topic.copy(ackTopic = name, ackServer = if (server == topic.server) "" else server, ackSince = System.currentTimeMillis() / 1000),
                    )
                }
            },
        ) { Text(if (checking) "Checking …" else "Check write access and enable") }
    }
}

/** For a server that only exists at home: elsewhere, not reaching it is nothing to warn about. */
@Composable
private fun HomeWifiSetting(server: String) {
    val context = LocalContext.current
    val state by Store.state.collectAsState()
    val home = state.homeWifi[server]
    // Permissions are granted elsewhere; bumping this reads them again.
    var asked by remember { mutableIntStateOf(0) }
    fun save(name: String?) {
        Store.update(context) { it.copy(homeWifi = if (name == null) it.homeWifi - server else it.homeWifi + (server to name)) }
        Watch.evaluate(context)
    }
    val background = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        asked++
        Watch.evaluate(context)
    }
    val location = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        asked++
        if (it[Manifest.permission.ACCESS_FINE_LOCATION] == true) save(Wifi.name(context).orEmpty())
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Only reachable at home", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            Switch(checked = home != null, onCheckedChange = { on ->
                when {
                    !on -> save(null)
                    Wifi.granted(context, Manifest.permission.ACCESS_FINE_LOCATION) -> save(Wifi.name(context).orEmpty())
                    else -> location.launch(
                        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                    )
                }
            })
        }
        Text(
            "Away from this Wi-Fi, no connection to ${server.substringAfter("://")} is fine and raises no alarm. " +
                "Its alerts do not arrive there.",
            style = MaterialTheme.typography.bodySmall,
            color = Muted,
        )
        if (home == null || !Wifi.allowedAlways(context)) Text(
            "Android asks for your location. Choose \"While using the app\", not \"Only this time\", " +
                "then allow it all the time.",
            style = MaterialTheme.typography.bodySmall,
            color = Muted,
        )
        if (home != null) {
            OutlinedTextField(
                home, { save(it) }, singleLine = true, label = { Text("Name of the home Wi-Fi") },
                modifier = Modifier.fillMaxWidth(),
            )
            if (asked >= 0 && !Wifi.allowedAlways(context)) Button(onClick = {
                background.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            }) { Text("Allow location all the time") }
        }
    }
}

/** For senders that sign in regularly: their silence is then worth an alarm. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HeartbeatSetting(topic: Topic, onChange: (Topic) -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Expect a sign of life", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0 to "Off", 5 to "5 min", 15 to "15 min", 60 to "1 h", 1440 to "24 h").forEach { (minutes, label) ->
                FilterChip(
                    selected = topic.beatEvery == minutes,
                    onClick = {
                        onChange(topic.copy(beatEvery = minutes))
                        Watch.evaluate(context)
                    },
                    label = { Text(label) },
                )
            }
        }
        if (topic.beatEvery > 0) {
            val login = if (Store.state.value.logins[topic.server] != null) "-u USER:PASSWORD " else ""
            val command = "curl $login-H \"Tags: heartbeat\" -H \"Priority: 1\" -d alive ${topic.server}/${topic.name}"
            Text(
                (if (topic.lastBeat > 0) "Last one ${ago(topic.lastBeat)}. " else "None received yet. ") +
                    "Missing for twice that long, it counts as a failure. Your monitoring sends it like this:",
                style = MaterialTheme.typography.bodySmall,
                color = Muted,
            )
            SelectionContainer { Text(command, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
            TextButton(onClick = { clipboard.setText(AnnotatedString(command)) }) { Text("Copy command") }
        }
    }
}

private val pageNames = listOf("Look", "Alerts", "Names")

/** Everything about one topic, in three pages. Changes apply immediately. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TopicEditor(topic: Topic, page: Int, onPage: (Int) -> Unit, onChange: (Topic) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    DisposableEffect(Unit) { onDispose { Siren.stopPreview() } }
    Column {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Badge(topic)
                Text(topic.name, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = onClose) { Text("Back") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pageNames.forEachIndexed { index, label ->
                    FilterChip(
                        selected = index == page,
                        onClick = {
                            Siren.stopPreview()
                            onPage(index)
                        },
                        label = { Text(label) },
                    )
                }
            }
        }
        // Each page starts at its own top.
        key(page) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(top = 8.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when (page) {
                    0 -> {
                        Text("Color", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            palette.forEachIndexed { index, color ->
                                val selected = index == topic.color.mod(palette.size)
                                Box(
                                    Modifier.size(40.dp).clip(CircleShape).background(Color(color))
                                        .border(if (selected) 4.dp else 0.dp, if (selected) MaterialTheme.colorScheme.onSurface else Color.Transparent, CircleShape)
                                        .clickable { onChange(topic.copy(color = index)) },
                                )
                            }
                        }
                        Text("Icon", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            icons.forEachIndexed { index, icon ->
                                val selected = index == topic.symbol.mod(icons.size)
                                FilledIconToggleButton(checked = selected, onCheckedChange = { onChange(topic.copy(symbol = index)) }) {
                                    Icon(painterResource(icon), null)
                                }
                            }
                        }
                    }
                    1 -> {
                        Text("Alarm tone (priority 5)", style = MaterialTheme.typography.labelLarge)
                        Column {
                            tones.forEachIndexed { index, (name, _) ->
                                fun choose() {
                                    onChange(topic.copy(tone = index))
                                    Siren.preview(context, index)
                                }
                                Row(Modifier.fillMaxWidth().clickable { choose() }, verticalAlignment = Alignment.CenterVertically) {
                                    RadioButton(selected = index == topic.tone.mod(tones.size), onClick = { choose() })
                                    Text(name)
                                }
                            }
                        }
                        BackChannelSetting(topic, onChange)
                        HomeWifiSetting(topic.server)
                        HeartbeatSetting(topic, onChange)
                    }
                    else -> {
                        val state by Store.state.collectAsState()
                        OutlinedTextField(
                            value = topic.myName,
                            onValueChange = { onChange(topic.copy(myName = it.take(40))) },
                            label = { Text("Your name in this topic") },
                            placeholder = { Text(state.userName(topic.copy(myName = ""))) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Topics(
    topics: List<Topic>,
    connected: Set<String>,
    pages: Map<String, Int>,
    onPage: (String, Int) -> Unit,
    onAbout: () -> Unit,
    onSignIn: (String) -> Unit,
) {
    val context = LocalContext.current
    var input by remember { mutableStateOf("") }
    val errors by ListenService.errors.collectAsState()
    var editing by remember { mutableStateOf<String?>(null) }
    fun change(change: (List<Topic>) -> List<Topic>) {
        Store.update(context) { it.copy(topics = change(it.topics)) }
        ListenService.sync(context)
    }
    topics.find { it.id == editing }?.let { topic ->
        TopicEditor(
            topic,
            page = pages[topic.id] ?: 0,
            onPage = { onPage(topic.id, it) },
            onChange = { next -> change { list -> list.map { if (it.id == next.id) next else it } } },
        ) { editing = null }
        return
    }
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Section("Channels")
        topics.forEach { topic ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Badge(topic, Modifier.clickable { editing = topic.id })
                Column(Modifier.weight(1f).clickable { editing = topic.id }) {
                    Text(topic.name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        when {
                            topic.id in connected -> "connected"
                            errors[topic.id] in listOf(401, 403) -> "login required"
                            errors[topic.id] != null -> "server error ${errors[topic.id]}"
                            else -> "connecting …"
                        },
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                if (errors[topic.id] in listOf(401, 403)) Button(onClick = { onSignIn(topic.server) }) { Text("Sign in") }
                TextButton(onClick = { change { list -> list.filterNot { it.id == topic.id } } }) { Text("Remove") }
            }
        }
        if (topics.isNotEmpty()) Text(
            "Tap a topic to choose color, icon and alarm tone.",
            style = MaterialTheme.typography.labelSmall,
        )
        val parsed = parse(input)
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            label = { Text("Topic or https://server/topic") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Uri,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            enabled = parsed != null && topics.none { it.id == "${parsed.first}/${parsed.second}" },
            onClick = {
                val (server, name) = parsed!!
                val seed = name.hashCode().mod(1000)
                change { it + Topic(server, name, seed, seed, System.currentTimeMillis() / 1000) }
                input = ""
            },
        ) { Text("Subscribe") }
        HorizontalDivider(color = Line)
        Section("Names")
        val state by Store.state.collectAsState()
        OutlinedTextField(
            value = state.name,
            onValueChange = { name -> Store.update(context) { it.copy(name = name.take(40)) } },
            label = { Text("Your name in all topics") },
            placeholder = { Text(state.copy(name = "").userName()) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        HorizontalDivider(color = Line)
        Section("Maintenance")
        Maintenance()
        TextButton(onClick = onAbout, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("About Ntfyre") }
    }
}

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
}

/** Clearing out what has piled up. Both ask first. */
@Composable
private fun Maintenance() {
    val context = LocalContext.current
    val state by Store.state.collectAsState()
    var reset by remember { mutableStateOf(false) }
    var clean by remember { mutableStateOf(false) }
    val closed = state.alerts.count { it.status == Status.DONE }
    Column {
        OutlinedButton(onClick = { reset = true }) { Text("Reset stats") }
        OutlinedButton(onClick = { clean = true }, enabled = closed > 0) { Text("Clean closed messages") }
    }
    if (reset) Confirm(
        "Reset stats?",
        "History and response times start again. Alerts and topics stay.",
        action = "Reset",
        onDismiss = { reset = false },
    ) { Alerts.resetStats(context) }
    if (clean) Confirm(
        "Clean $closed closed ${if (closed == 1) "message" else "messages"}?",
        "They are deleted and no longer count in the response times. Alerts muted forever stay.",
        action = "Clean",
        onDismiss = { clean = false },
    ) { Alerts.cleanClosed(context) }
}

@Composable
private fun Confirm(title: String, text: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onConfirm()
            }) { Text(action) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Access token, or user name and password. Stored in the app's private storage. */
@Composable
private fun SignIn(server: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var user by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    val plain = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sign in") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(server.removePrefix("https://"), style = MaterialTheme.typography.labelMedium)
                OutlinedTextField(
                    user, { user = it }, singleLine = true, keyboardOptions = plain,
                    label = { Text("User (empty for a token)") },
                )
                OutlinedTextField(
                    secret, { secret = it }, singleLine = true,
                    keyboardOptions = plain.copy(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation(),
                    label = { Text("Password or access token") },
                )
            }
        },
        confirmButton = {
            TextButton(enabled = secret.isNotBlank(), onClick = {
                onSave(
                    if (user.isBlank()) "Bearer ${secret.trim()}"
                    else "Basic " + Base64.encodeToString("${user.trim()}:$secret".toByteArray(), Base64.NO_WRAP),
                )
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** "name", "server/name" or "https://server/name" -> server and topic name. */
private fun parse(input: String): Pair<String, String>? {
    val text = input.trim().removeSuffix("/").removePrefix("https://")
    val name = text.substringAfterLast('/')
    val host = text.substringBeforeLast('/', "ntfy.sh")
    if (!name.matches(Regex("[-_A-Za-z0-9]{1,64}")) || host.isEmpty() || ':' == host.last() || "//" in host) return null
    return "https://$host" to name
}
