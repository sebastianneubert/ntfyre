package click.netzport.ntfyre

import android.util.Base64
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The list an alert is shown in. */
internal val Alert.tab
    get() = when {
        status == Status.DONE || (status == Status.MUTED && mutedUntil == FOREVER) -> Status.DONE
        else -> Status.OPEN
    }

internal class Tab(@StringRes val label: Int, val status: Status, val icon: Int)

internal val tabs = listOf(
    Tab(R.string.tab_open, Status.OPEN, R.drawable.sym_notifications_active),
    Tab(R.string.tab_closed, Status.DONE, R.drawable.sym_check_circle),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App() {
    val context = LocalContext.current
    MaterialTheme(Scheme) {
        val all by Store.state.collectAsStateWithLifecycle()
        // The alerts, counts and signals know nothing of switched-off topics; the settings do.
        val state = all.active()
        val connected by ListenService.connected.collectAsStateWithLifecycle()
        var tab by remember { mutableIntStateOf(0) }
        // The pages of the settings, the last one on top; empty shows the alerts.
        var settings by rememberSaveable { mutableStateOf(listOf<Page>()) }
        var showStats by remember { mutableStateOf(false) }
        var signIn by remember { mutableStateOf<String?>(null) }
        val errors by ListenService.errors.collectAsStateWithLifecycle()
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

        val health by Watch.health.collectAsStateWithLifecycle()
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
        val focus by MainActivity.focus.collectAsStateWithLifecycle()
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
