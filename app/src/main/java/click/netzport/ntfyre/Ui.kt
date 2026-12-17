package click.netzport.ntfyre

import androidx.compose.ui.res.pluralStringResource
import androidx.annotation.StringRes
import androidx.compose.material3.FilterChip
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
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import kotlin.math.abs
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The list an alert is shown in. */
private val Alert.tab
    get() = when {
        status == Status.DONE || (status == Status.MUTED && mutedUntil == FOREVER) -> Status.DONE
        else -> Status.OPEN
    }

private class Tab(@StringRes val label: Int, val status: Status, val icon: Int)

private val tabs = listOf(
    Tab(R.string.tab_open, Status.OPEN, R.drawable.sym_notifications_active),
    Tab(R.string.tab_closed, Status.DONE, R.drawable.sym_check_circle),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App() {
    val context = LocalContext.current
    MaterialTheme(Scheme) {
        val all by Store.state.collectAsState()
        // The alerts, counts and signals know nothing of switched-off topics; the settings do.
        val state = all.active()
        val connected by ListenService.connected.collectAsState()
        var tab by remember { mutableIntStateOf(0) }
        // The pages of the settings, the last one on top; empty shows the alerts.
        var settings by rememberSaveable { mutableStateOf(listOf<Page>()) }
        var showStats by remember { mutableStateOf(false) }
        var signIn by remember { mutableStateOf<String?>(null) }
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

        // A sender with an alert of its own needs no second mention up here.
        val alerted = state.alerts.filter { it.about.isNotEmpty() && it.status != Status.DONE }.map { it.about }
        val unsaid = problems.filterNot { it.cause == Cause.SENDER_QUIET && alerted.containsAll(it.topics) }

        val listState = rememberLazyListState()
        // Items above the first alert: health card, flood card, login prompts, headline. Counted from
        // what is drawn (unsaid), or the list would scroll one alert too far.
        val above = (if (Flood.silenced(state.history, time, after = state.floodDismissedAt).isNotEmpty()) 1 else 0) +
            refused.size + (if (unsaid.isEmpty()) 0 else 1) + 1

        // The alert a tapped notification is about: show the list, scroll to it, highlight it for a while.
        val focus by MainActivity.focus.collectAsState()
        LaunchedEffect(focus) {
            val key = focus ?: return@LaunchedEffect
            settings = listOf()
            showStats = false
            tab = if (all.active().alerts.find { it.key == key }?.tab == Status.DONE) 1 else 0
        }
        // Scrolls once per notification: a new alert coming in meanwhile must not pull the list back.
        var scrolledTo by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(focus, wanted, shown.size) {
            val key = focus ?: return@LaunchedEffect
            if (scrolledTo == key) return@LaunchedEffect
            val index = shown.indexOfFirst { it.key == key }
            if (index < 0) return@LaunchedEffect
            listState.scrollToItem(above + index)
            scrolledTo = key
        }
        // An alert that is gone (closed and cleared) must not stay asked for, or it would pull the list
        // the next time one with the same key shows up.
        LaunchedEffect(focus) {
            val key = focus ?: return@LaunchedEffect
            delay(6_000)
            if (MainActivity.focus.value == key) MainActivity.focus.value = null
            scrolledTo = null
        }
        // Swiping between the tabs: the list follows the finger, and the dock with it. Cards in the
        // open list swipe on their own, so there only an empty list changes the tab.
        val slide = remember { Animatable(0f) }
        var width by remember { mutableIntStateOf(1) }
        var entering by remember { mutableStateOf(false) }
        val swipeTabs = tab == 1 || shown.isEmpty()
        val scope = rememberCoroutineScope()
        val settle: () -> Unit = {
            scope.launch {
                val from = slide.value
                if (abs(from) > width * 0.25f) {
                    val direction = if (from < 0) -1f else 1f
                    slide.animateTo(direction * width, tween(150))
                    entering = true
                    try {
                        tab = if (tab == 0) 1 else 0
                        slide.snapTo(-direction * width)
                        slide.animateTo(0f, tween(220))
                    } finally {
                        // Also when another drag cuts the animation short.
                        entering = false
                    }
                } else slide.animateTo(0f, tween(150))
            }
        }
        val openTopics = { settings = listOf(Page(Screen.MENU), Page(Screen.TOPICS)) }
        // The page of one topic, on top of the list; without one, just the list.
        val openTopic = { id: String? ->
            openTopics()
            if (id != null) settings = settings + Page(Screen.TOPIC, id)
        }

        // Screen readers must not find the alerts behind the settings.
        Box(Modifier.fillMaxSize().background(Ink).then(if (settings.isEmpty()) Modifier else Modifier.clearAndSetSemantics {})) {
            Backdrop()
            CompositionLocalProvider(LocalContentColor provides Scheme.onBackground) {
                Column(Modifier.fillMaxSize().statusBarsPadding()) {
                    Header(state.topics.size, all.topics.size, connected.size, health, onStats = { showStats = true }, onSettings = { settings = listOf(Page(Screen.MENU)) })
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize()
                            .onSizeChanged { width = it.width.coerceAtLeast(1) }
                            .pointerInput(tab, swipeTabs) {
                                if (!swipeTabs) return@pointerInput
                                // Summed here: the position of the Animatable is only set a moment later.
                                var dragged = 0f
                                detectHorizontalDragGestures(
                                    onDragStart = { dragged = slide.value },
                                    onDragEnd = { settle() },
                                    onDragCancel = { settle() },
                                ) { _, amount ->
                                    // Towards the other tab only: left from open, right from closed.
                                    dragged = if (tab == 0) (dragged + amount).coerceIn(-width.toFloat(), 0f)
                                    else (dragged + amount).coerceIn(0f, width.toFloat())
                                    val next = dragged
                                    scope.launch { slide.snapTo(next) }
                                }
                            }
                            .graphicsLayer {
                                translationX = slide.value
                                alpha = 1f - 0.6f * (abs(slide.value) / width).coerceIn(0f, 1f)
                            },
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 130.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (unsaid.isNotEmpty()) item(key = "health") {
                            // A problem of one topic is solved there, not in the list.
                            HealthCard(unsaid) { reason -> openTopic(reason.topics.singleOrNull()) }
                        }
                        val silenced = Flood.silenced(state.history, time, after = state.floodDismissedAt)
                        if (silenced.isNotEmpty()) item(key = "flood") { FloodCard(silenced, state.topics) }
                        items(refused) { server ->
                            Panel(Modifier.fillMaxWidth()) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("${server.removePrefix("https://")} needs a login.", Modifier.weight(1f))
                                    Button(onClick = { signIn = server }) { Text(stringResource(R.string.sign_in)) }
                                }
                            }
                        }
                        if (state.topics.isEmpty()) item {
                            Box(Modifier.fillMaxWidth().padding(top = 80.dp), contentAlignment = Alignment.Center) {
                                Button(onClick = openTopics) { Text(stringResource(if (all.topics.isEmpty()) R.string.subscribe_to_a_topic else R.string.switch_on_a_topic)) }
                            }
                        } else if (shown.isEmpty()) item {
                            if (tab == 0) Column(Modifier.fillParentMaxHeight(0.8f)) {
                                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { Quiet(state.history, health.clear) }
                                if (state.topics.isNotEmpty()) StatsLine(state.history, state.alerts) { showStats = true }
                            }
                            else Text(
                                stringResource(R.string.nothing_closed_yet),
                                Modifier.fillMaxWidth().padding(top = 80.dp),
                                color = Muted,
                                textAlign = TextAlign.Center,
                            )
                        } else item {
                            ListHeader(
                                if (wanted == Status.DONE) stringResource(R.string.closed_count, shown.size)
                                else pluralStringResource(R.plurals.alerts_count, shown.size, shown.size),
                                shown, wanted,
                            )
                        }
                        items(shown, key = { it.key }) {
                            val topic = state.topics.find { t -> t.id == it.look }
                            val fix = if (it.about.isEmpty() || topic == null) null else ({ openTopic(topic.id) })
                            if (wanted == Status.DONE) ClosedRow(it, topic, it.key == focus) else SwipeableAlert(it, topic, fix, it.key == focus)
                        }
                    }
                }
                Column(Modifier.align(Alignment.BottomCenter), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (wanted == Status.OPEN) JumpBar(shown, listState, above)
                    Dock(tab, if (entering) tab.toFloat() else tab - slide.value / width, state.alerts, Modifier) { tab = it }
                }
            }
        }
        SettingsScreen(settings, all, connected, onNavigate = { settings = it }, onSignIn = { signIn = it })
        if (showStats) Sheet(stringResource(R.string.statistics), onClose = { showStats = false }) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp)) {
                Statistics(state.history, state.topics, state.alerts)
            }
        }
        // A login asked for comes first: joining may well need it.
        if (signIn == null) Invitation(state)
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
    // Opens to the full height at once, not halfway.
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    // The sheet is as high as its content, so a short one stayed half empty: ask for the full height.
    ModalBottomSheet(onDismissRequest = onClose, sheetState = sheet, modifier = Modifier.fillMaxHeight()) {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            FilledTonalIconButton(onClick = { scope.launch { sheet.hide() }.invokeOnCompletion { onClose() } }) {
                Icon(painterResource(R.drawable.sym_close), stringResource(R.string.close))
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
private fun Header(topics: Int, subscribed: Int, connected: Int, health: Health, onStats: () -> Unit, onSettings: () -> Unit) {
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
private fun HealthCard(reasons: List<Reason>, onFix: (Reason) -> Unit) {
    val context = LocalContext.current
    Panel(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(Watch.title(context, reasons), fontWeight = FontWeight.Bold)
            reasons.forEach { reason ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(Watch.text(context, reason), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = Muted)
                    TextButton(onClick = {
                        val intent = Watch.fix(context, reason.cause)
                        if (intent == null) onFix(reason) else runCatching { context.startActivity(intent) }
                    }) { Text(stringResource(R.string.fix)) }
                }
            }
        }
    }
}

/** Floating pill navigation. */
@Composable
private fun Dock(selected: Int, position: Float, alerts: List<Alert>, modifier: Modifier, onSelect: (Int) -> Unit) {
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

/** Right to acknowledge, left to close. */
@Composable
private fun SwipeableAlert(alert: Alert, topic: Topic?, onFix: (() -> Unit)?, focused: Boolean = false) {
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
    val state by Store.state.collectAsState()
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
        alert.topicId == OWN_TOPIC -> if (alert.status == Status.WORKING) null else stringResource(R.string.ack)
        topic == null || topic.ackTopic.isEmpty() -> null
        alert.status != Status.WORKING -> stringResource(R.string.ack)
        !alert.mine && alert.ackBy != state.userName(topic) -> stringResource(R.string.take_over)
        else -> null
    }
}

/** What flood protection kept quiet. Tap for the titles, swipe to dismiss. */
@Composable
private fun FloodCard(silenced: List<Event>, topics: List<Topic>) {
    val context = LocalContext.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    val dismiss = SwipeAction(stringResource(R.string.dismiss), R.drawable.sym_check, Color(0xFF475569)) {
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
    val ringing = alert.key in Siren.ringing.collectAsState().value
    var menu by remember { mutableStateOf(false) }
    val color = Color(palette.pick(topic?.color ?: 0))
    val shape = RoundedCornerShape(24.dp)
    val quiet = alert.status == Status.DONE || alert.status == Status.MUTED
    val snoozed = alert.status == Status.MUTED && alert.mutedUntil != FOREVER
    val working = alert.status == Status.WORKING
    val ack = ackLabel(alert, topic)
    val state by Store.state.collectAsState()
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
            .clickable { if (ringing) Siren.stop(alert.key) else if (onCollapse != null) onCollapse() else expanded = !expanded }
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
                        stringResource(R.string.in_progress),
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
            // Up here: the row of actions below has no room for one more.
            if (onFix != null) Box(Modifier.align(Alignment.Top)) { Pill(stringResource(R.string.fix), icon = R.drawable.sym_build, onClick = onFix) }
        }
        if (state.unsent(alert)) Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(painterResource(R.drawable.sym_warning), null, Modifier.size(18.dp), tint = Color(0xFFFFB020))
            Text(stringResource(R.string.the_others_do_not_know_yet_still_tryin), style = MaterialTheme.typography.bodyMedium)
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
private fun ClosedRow(alert: Alert, topic: Topic?, focused: Boolean = false) {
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
            if (forever) Icon(painterResource(R.drawable.sym_notifications_off), "Muted forever", Modifier.size(16.dp), tint = Muted)
            Text(
                ago(if (alert.closedAt > 0) alert.closedAt else alert.time),
                style = MaterialTheme.typography.labelMedium,
                color = Muted.copy(alpha = 0.7f),
                maxLines = 1,
            )
        }
        if (expanded) Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (alert.message.isNotEmpty()) Text(remember(alert.message, alert.markdown) { if (alert.markdown) markdown(alert.message) else AnnotatedString(alert.message) }, color = Muted)
            Detail(stringResource(R.string.topic), topic?.shownName ?: stringResource(R.string.removed))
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
            stringResource(R.string.mute_5_min) to { System.currentTimeMillis() + 5 * 60_000 },
            stringResource(R.string.mute_30_min) to { System.currentTimeMillis() + 30 * 60_000 },
            stringResource(R.string.mute_1_hour) to { System.currentTimeMillis() + 3_600_000 },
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
fun Badge(topic: Topic?, modifier: Modifier = Modifier) {
    val color = Color(palette.pick(topic?.color ?: 0))
    Box(
        modifier.size(44.dp).clip(CircleShape).background(color),
        contentAlignment = Alignment.Center,
    ) { Icon(painterResource(icons.pick(topic?.symbol ?: 0)), null, tint = onColor(color)) }
}

/** Access token, or user name and password. Stored in the app's private storage. */
@Composable
private fun SignIn(server: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var user by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    val plain = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sign_in)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(server.removePrefix("https://"), style = MaterialTheme.typography.labelMedium)
                OutlinedTextField(
                    user, { user = it }, singleLine = true, keyboardOptions = plain,
                    label = { Text(stringResource(R.string.user_empty_for_a_token)) },
                )
                OutlinedTextField(
                    secret, { secret = it }, singleLine = true,
                    keyboardOptions = plain.copy(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation(),
                    label = { Text(stringResource(R.string.password_or_access_token)) },
                )
            }
        },
        confirmButton = {
            TextButton(enabled = secret.isNotBlank(), onClick = {
                onSave(
                    if (user.isBlank()) "Bearer ${secret.trim()}"
                    else "Basic " + Base64.encodeToString("${user.trim()}:$secret".toByteArray(), Base64.NO_WRAP),
                )
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
