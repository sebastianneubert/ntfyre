package click.netzport.ntfyre

import android.Manifest
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Screen(val title: String) {
    MENU("Settings"),
    TOPICS("Topics"),
    GENERAL("General"),
    MAINTENANCE("Maintenance"),
    ABOUT("About"),
    TOPIC(""),
    LOOK("Color and icon"),
    TONE("Alarm tone"),
    BACK_CHANNEL("Back channel"),
    WIFI("Home Wi-Fi"),
    HEARTBEAT("Sign of life"),
}

/** One page of the settings; [topic] is the id of the topic it is about. */
data class Page(val screen: Screen, val topic: String = "") : java.io.Serializable

/** Full screen over the alerts: a menu, the areas behind it and, below the topics, one topic. */
@Composable
fun SettingsScreen(
    pages: List<Page>,
    state: State,
    connected: Set<String>,
    onNavigate: (List<Page>) -> Unit,
    onSignIn: (String) -> Unit,
) {
    // Keeps the scroll position of a page while another one lies on top of it.
    val saved = rememberSaveableStateHolder()
    // How far a back gesture has come; the page gives way under the finger.
    var backing by remember { mutableFloatStateOf(0f) }
    PredictiveBackHandler(enabled = pages.isNotEmpty()) { gesture ->
        try {
            gesture.collect { backing = it.progress }
            onNavigate(pages.dropLast(1))
        } catch (e: CancellationException) {
            throw e
        } finally {
            backing = 0f
        }
    }
    AnimatedContent(
        targetState = pages,
        contentKey = { it.lastOrNull() },
        transitionSpec = {
            // Same depth: only the topic's id has changed, so nothing should slide.
            if (targetState.size == initialState.size) fadeIn() togetherWith fadeOut()
            else if (targetState.size > initialState.size) slideInHorizontally { it / 4 } + fadeIn() togetherWith fadeOut()
            else fadeIn() togetherWith slideOutHorizontally { it / 4 } + fadeOut()
        },
        label = "settings",
    ) { shown ->
        val page = shown.lastOrNull()
        if (page == null) Box(Modifier.fillMaxSize())
        else saved.SaveableStateProvider("${page.screen} ${page.topic}") {
            Box(
                Modifier.graphicsLayer {
                    val scale = 1f - 0.08f * backing
                    scaleX = scale
                    scaleY = scale
                },
            ) {
                SettingsPage(
                    page, state, connected,
                    onBack = { onNavigate(shown.dropLast(1)) },
                    onOpen = { onNavigate(shown + it) },
                    // The pages know their topic by its id, which changes with a move.
                    onMoved = { old, new -> onNavigate(shown.map { if (it.topic == old) it.copy(topic = new) else it }) },
                    onSignIn = onSignIn,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsPage(
    page: Page,
    state: State,
    connected: Set<String>,
    onBack: () -> Unit,
    onOpen: (Page) -> Unit,
    onMoved: (String, String) -> Unit,
    onSignIn: (String) -> Unit,
) {
    val context = LocalContext.current
    val topic = state.topics.find { it.id == page.topic }
    val bar = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    var adding by rememberSaveable { mutableStateOf(false) }
    fun change(change: (List<Topic>) -> List<Topic>) {
        Store.update(context) { it.copy(topics = change(it.topics)) }
        ListenService.sync(context)
    }
    fun save(next: Topic) = change { list -> list.map { if (it.id == next.id) next else it } }

    Scaffold(
        modifier = Modifier.nestedScroll(bar.nestedScrollConnection),
        containerColor = Ink,
        topBar = {
            LargeTopAppBar(
                title = { Text(if (page.screen == Screen.TOPIC) topic?.shownName.orEmpty() else page.screen.title) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(painterResource(R.drawable.sym_arrow_back), "Back") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Ink, scrolledContainerColor = Panel),
                scrollBehavior = bar,
            )
        },
        floatingActionButton = {
            if (page.screen == Screen.TOPICS) ExtendedFloatingActionButton(
                onClick = { adding = true },
                icon = { Icon(painterResource(R.drawable.sym_add), null) },
                text = { Text("Add topic") },
                containerColor = Accent,
                contentColor = Color.White,
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            when (page.screen) {
                Screen.MENU -> Menu(state, onOpen)
                Screen.TOPICS -> TopicList(state, connected, { onOpen(Page(Screen.TOPIC, it.id)) }, onSignIn)
                Screen.GENERAL -> General(state)
                Screen.MAINTENANCE -> Maintenance(state)
                Screen.ABOUT -> About()
                Screen.TOPIC -> if (topic != null) TopicOverview(
                    topic, state, connected,
                    onOpen = { onOpen(Page(it, topic.id)) },
                    onChange = ::save,
                    onMove = { server, name ->
                        Alerts.move(context, topic.id, server, name)
                        onMoved(topic.id, "$server/$name")
                    },
                    onSignIn = onSignIn,
                    onRemove = {
                        onBack()
                        change { list -> list.filterNot { it.id == topic.id } }
                    },
                )
                Screen.LOOK -> if (topic != null) Look(topic, ::save)
                Screen.TONE -> if (topic != null) Tone(topic, ::save)
                Screen.BACK_CHANNEL -> if (topic != null) Inset { BackChannelSetting(topic, ::save) }
                Screen.WIFI -> if (topic != null) Inset { HomeWifiSetting(topic.server) }
                Screen.HEARTBEAT -> if (topic != null) Inset { HeartbeatSetting(topic, ::save) }
            }
        }
    }
    if (adding) AddTopic(state.topics, state.defaultServer, onDismiss = { adding = false }) { server, name ->
        val seed = name.hashCode().mod(1000)
        change { it + Topic(server, name, seed.mod(palette.size), DEFAULT_ICON, System.currentTimeMillis() / 1000) }
        adding = false
    }
}

/** Rows that belong together: one rounded block with hairline gaps. */
@Composable
private fun Group(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title != null) Text(title, Modifier.padding(start = 16.dp), style = MaterialTheme.typography.titleSmall, color = Accent)
        Column(Modifier.clip(RoundedCornerShape(24.dp)), verticalArrangement = Arrangement.spacedBy(2.dp), content = content)
    }
}

@Composable
private fun Entry(
    title: String,
    supporting: String? = null,
    icon: Int? = null,
    color: Color = Scheme.primaryContainer,
    titleColor: Color = Scheme.onSurface,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    ListItem(
        headlineContent = { Text(title, color = titleColor) },
        supportingContent = supporting?.let { { Text(it) } },
        leadingContent = leading ?: icon?.let {
            {
                Box(Modifier.size(44.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
                    Icon(painterResource(it), null, tint = Color.White)
                }
            }
        },
        trailingContent = trailing,
        colors = ListItemDefaults.colors(containerColor = Panel, supportingColor = Muted),
        modifier = modifier.clip(RoundedCornerShape(4.dp))
            .then(if (onClick == null) Modifier else Modifier.clickable(onClick = onClick))
            .heightIn(min = 72.dp),
    )
}

@Composable
private fun Menu(state: State, onOpen: (Page) -> Unit) {
    Group {
        Entry("General", "Your name and default server", R.drawable.sym_tune, Color(0xFF8B5CF6)) { onOpen(Page(Screen.GENERAL)) }
        val count = state.topics.size
        Entry(
            "Topics", if (count == 0) "None yet" else "$count subscribed",
            R.drawable.sym_notifications_active, Color(0xFF3B82F6),
        ) { onOpen(Page(Screen.TOPICS)) }
        Entry("Maintenance", "Statistics and closed messages", R.drawable.sym_build, Color(0xFF14B8A6)) {
            onOpen(Page(Screen.MAINTENANCE))
        }
    }
    Group {
        Entry("About Ntfyre", "Version, privacy, license", R.drawable.ic_bell, Color(0xFF475569)) { onOpen(Page(Screen.ABOUT)) }
    }
}

private fun host(url: String) = url.substringAfter("://")

@Composable
private fun connection(topic: Topic, connected: Set<String>): String {
    val errors by ListenService.errors.collectAsState()
    return when {
        topic.id in connected -> "connected"
        errors[topic.id] in listOf(401, 403) -> "login required"
        errors[topic.id] != null -> "server error ${errors[topic.id]}"
        else -> "connecting …"
    }
}

@Composable
private fun TopicList(state: State, connected: Set<String>, onOpen: (Topic) -> Unit, onSignIn: (String) -> Unit) {
    if (state.topics.isEmpty()) {
        Text("No topics yet.", Modifier.fillMaxWidth().padding(16.dp), color = Muted)
        return
    }
    val errors by ListenService.errors.collectAsState()
    Group {
        state.topics.forEach { topic ->
            Entry(
                topic.shownName,
                listOfNotNull(
                    "${host(topic.server)}/${topic.name}".takeIf { topic.label.isNotEmpty() } ?: host(topic.server),
                    connection(topic, connected),
                ).joinToString(" · "),
                leading = { Badge(topic) },
                trailing = if (errors[topic.id] in listOf(401, 403)) {
                    { Button(onClick = { onSignIn(topic.server) }) { Text("Sign in") } }
                } else null,
            ) { onOpen(topic) }
        }
    }
}

/** Everything about one topic at a glance; each row leads to its own page. */
@Composable
private fun TopicOverview(
    topic: Topic,
    state: State,
    connected: Set<String>,
    onOpen: (Screen) -> Unit,
    onChange: (Topic) -> Unit,
    onMove: (String, String) -> Unit,
    onSignIn: (String) -> Unit,
    onRemove: () -> Unit,
) {
    val errors by ListenService.errors.collectAsState()
    var naming by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    var moving by rememberSaveable { mutableStateOf(false) }
    Group("Channel") {
        Entry(
            "Display name", topic.label.ifEmpty { "Same as the topic" }, leading = { Badge(topic) },
        ) { renaming = true }
        Entry(
            "Server and topic", "${host(topic.server)}/${topic.name} · ${connection(topic, connected)}",
            R.drawable.sym_dns,
            trailing = if (errors[topic.id] in listOf(401, 403)) {
                { Button(onClick = { onSignIn(topic.server) }) { Text("Sign in") } }
            } else null,
        ) { moving = true }
    }
    if (renaming) Rename(topic, onDismiss = { renaming = false }) { onChange(topic.copy(label = it)) }
    if (moving) Move(topic, state.topics, onDismiss = { moving = false }, onMove = onMove)
    Group("Look and sound") {
        Entry("Color and icon", icon = icons.pick(topic.symbol), color = Color(palette.pick(topic.color))) { onOpen(Screen.LOOK) }
        Entry("Alarm tone", "${tones.pick(topic.tone).first} · priority 5", R.drawable.sym_notifications_active) { onOpen(Screen.TONE) }
    }
    Group("Delivery") {
        Entry(
            "Back channel",
            if (topic.ackTopic.isEmpty()) "Off" else "On ${host(topic.ackHost)}",
            R.drawable.sym_undo,
        ) { onOpen(Screen.BACK_CHANNEL) }
        Entry(
            "Sign of life",
            when (val minutes = topic.beatEvery) {
                0 -> "Off"
                60 -> "Every hour"
                1440 -> "Every 24 hours"
                else -> "Every $minutes minutes"
            },
            R.drawable.sym_monitor_heart,
        ) { onOpen(Screen.HEARTBEAT) }
        val possible = homeWifiPossible(topic.server)
        Entry(
            "Home Wi-Fi",
            if (!possible) "Only for your own server"
            else state.homeWifi[topic.server]?.let { "Only reachable on ${it.ifEmpty { "(no name)" }}" } ?: "Off",
            R.drawable.sym_wifi,
            modifier = Modifier.alpha(if (possible) 1f else 0.5f),
            onClick = if (possible) ({ onOpen(Screen.WIFI) }) else null,
        )
    }
    Group("Identity") {
        Entry("Your name in this topic", state.userName(topic), R.drawable.sym_front_hand) { naming = true }
    }
    Group {
        Entry("Remove topic", titleColor = MaterialTheme.colorScheme.error) { removing = true }
    }
    if (naming) {
        var name by rememberSaveable { mutableStateOf(topic.myName) }
        AlertDialog(
            onDismissRequest = { naming = false },
            title = { Text("Your name in this topic") },
            text = {
                OutlinedTextField(
                    name, { name = it.take(40) }, singleLine = true,
                    placeholder = { Text(state.userName(topic.copy(myName = ""))) },
                    supportingText = { Text("Empty uses your general name.") },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    naming = false
                    onChange(topic.copy(myName = name))
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { naming = false }) { Text("Cancel") } },
        )
    }
    if (removing) Confirm(
        "Remove ${topic.shownName}?",
        "Its alerts no longer arrive on this phone.",
        action = "Remove",
        onDismiss = { removing = false },
        onConfirm = onRemove,
    )
}

@Composable
private fun Rename(topic: Topic, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var label by rememberSaveable { mutableStateOf(topic.label) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Display name") },
        text = {
            OutlinedTextField(
                label, { label = it.take(40) }, singleLine = true,
                placeholder = { Text(topic.name) },
                supportingText = { Text("Only on this phone. Empty shows the topic.") },
            )
        },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onSave(label.trim())
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun Move(topic: Topic, topics: List<Topic>, onDismiss: () -> Unit, onMove: (String, String) -> Unit) {
    var server by rememberSaveable { mutableStateOf(host(topic.server)) }
    var name by rememberSaveable { mutableStateOf(topic.name) }
    val url = serverUrl(server)
    val valid = url != null && name.matches(Regex("[-_A-Za-z0-9]{1,64}"))
    val changed = valid && "$url/$name" != topic.id
    val known = changed && topics.any { it.id == "$url/$name" }
    val plain = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Server and topic") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    server, { server = it.trim() }, singleLine = true, label = { Text("Server") },
                    placeholder = { Text("ntfy.sh") }, isError = url == null,
                    keyboardOptions = plain.copy(keyboardType = KeyboardType.Uri),
                )
                OutlinedTextField(
                    name, { name = it.trim() }, singleLine = true, label = { Text("Topic") },
                    keyboardOptions = plain,
                )
                Text(
                    when {
                        !valid -> "Not a valid server or topic."
                        known -> "Already subscribed."
                        topic.losesBackChannel(url!!) -> "Alerts stay. The back channel is on the old server and is switched off."
                        else -> "Alerts stay. New ones come from here."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (!valid || known) MaterialTheme.colorScheme.error else Muted,
                )
            }
        },
        confirmButton = {
            TextButton(enabled = changed && !known, onClick = {
                onDismiss()
                onMove(url!!, name)
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Look(topic: Topic, onChange: (Topic) -> Unit) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(Modifier.size(96.dp).clip(CircleShape).background(Color(palette.pick(topic.color))), contentAlignment = Alignment.Center) {
            Icon(painterResource(icons.pick(topic.symbol)), null, Modifier.size(48.dp), tint = Color.White)
        }
    }
    Group("Color") {
        FlowRow(
            Modifier.fillMaxWidth().background(Panel).padding(horizontal = 16.dp, vertical = 8.dp),
            maxItemsInEachRow = 5,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            rainbow.forEach { index ->
                val selected = index == topic.color.mod(palette.size)
                // The circle is small, the area to tap is not.
                Box(
                    Modifier.size(48.dp).clip(CircleShape)
                        .selectable(selected, role = Role.RadioButton) { onChange(topic.copy(color = index)) },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).background(Color(palette[index]))
                            .border(if (selected) 3.dp else 0.dp, if (selected) Scheme.onSurface else Color.Transparent, CircleShape),
                    )
                }
            }
        }
    }
    Group("Icon") {
        FlowRow(Modifier.fillMaxWidth().background(Panel).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            iconOrder.forEach { index ->
                val icon = icons[index]
                val selected = index == topic.symbol.mod(icons.size)
                FilledIconToggleButton(checked = selected, onCheckedChange = { onChange(topic.copy(symbol = index)) }) {
                    Icon(painterResource(icon), null)
                }
            }
        }
    }
}

@Composable
private fun Tone(topic: Topic, onChange: (Topic) -> Unit) {
    val context = LocalContext.current
    DisposableEffect(Unit) { onDispose { Siren.stopPreview() } }
    Text("Rings for priority 5, also in Do Not Disturb.", Modifier.padding(horizontal = 16.dp), color = Muted)
    Group {
        tones.forEachIndexed { index, (name, _) ->
            val selected = index == topic.tone.mod(tones.size)
            Entry(
                name,
                leading = { RadioButton(selected = selected, onClick = null) },
                modifier = Modifier.selectable(selected, role = Role.RadioButton) {
                    onChange(topic.copy(tone = index))
                    Siren.preview(context, index)
                },
            )
        }
    }
}

/** Puts free-form content on the same surface as the rows. */
@Composable
private fun Inset(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Panel).padding(16.dp)) { content() }
}

@Composable
private fun General(state: State) {
    val context = LocalContext.current
    val server = serverUrl(state.defaultServer)
    Inset {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            OutlinedTextField(
                value = state.name,
                onValueChange = { name -> Store.update(context) { it.copy(name = name.take(40)) } },
                label = { Text("Your name in all topics") },
                placeholder = { Text(state.copy(name = "").userName()) },
                supportingText = { Text("Shown to others when you acknowledge an alert.") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.defaultServer,
                onValueChange = { typed -> Store.update(context) { it.copy(defaultServer = typed.trim()) } },
                label = { Text("Default server") },
                placeholder = { Text("ntfy.sh") },
                supportingText = {
                    Text(if (server == null) "Not a server address." else "For new topics given by name alone. Existing ones stay.")
                },
                isError = server == null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Uri,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** Clearing out what has piled up. Both ask first. */
@Composable
private fun Maintenance(state: State) {
    val context = LocalContext.current
    var reset by rememberSaveable { mutableStateOf(false) }
    var clean by rememberSaveable { mutableStateOf(false) }
    val closed = state.alerts.count { it.status == Status.DONE }
    Group {
        Entry("Reset stats", "History and response times start again", R.drawable.sym_bar_chart) { reset = true }
        Entry(
            "Clean closed messages",
            if (closed == 0) "Nothing to clean" else "$closed closed",
            R.drawable.sym_check_circle,
            modifier = Modifier.alpha(if (closed == 0) 0.5f else 1f),
            onClick = if (closed == 0) null else ({ clean = true }),
        )
    }
    if (reset) Confirm(
        "Reset stats?",
        "History and response times start again. Alerts and topics stay.",
        action = "Reset",
        onDismiss = { reset = false },
        onConfirm = { Alerts.resetStats(context) },
    )
    if (clean) Confirm(
        "Clean $closed closed ${if (closed == 1) "message" else "messages"}?",
        "They are deleted and no longer count in the response times. Alerts muted forever stay.",
        action = "Clean",
        onDismiss = { clean = false },
        onConfirm = { Alerts.cleanClosed(context) },
    )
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

@Composable
private fun AddTopic(topics: List<Topic>, defaultServer: String, onDismiss: () -> Unit, onAdd: (String, String) -> Unit) {
    var input by rememberSaveable { mutableStateOf("") }
    val parsed = parseTopic(input, defaultServer)
    val known = parsed != null && topics.any { it.id == "${parsed.first}/${parsed.second}" }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add topic") },
        text = {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                label = { Text("Topic or https://server/topic") },
                // Say where it goes: a name alone does not show the server.
                supportingText = {
                    Text(
                        when {
                            known -> "Already subscribed."
                            parsed != null -> "On ${host(parsed.first)}"
                            serverUrl(defaultServer) == null -> "The default server is not a valid address."
                            else -> "A name alone goes to ${host(serverUrl(defaultServer)!!)}"
                        },
                    )
                },
                isError = known,
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Uri,
                ),
            )
        },
        confirmButton = {
            TextButton(enabled = parsed != null && !known, onClick = { onAdd(parsed!!.first, parsed.second) }) { Text("Subscribe") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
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
        mutableStateOf(if (public) publicBackChannel(topic.name) else "${topic.name.take(60)}-ack")
    }
    var problem by remember(topic.id, public) { mutableStateOf<Int?>(null) }
    var failed by remember(topic.id, public) { mutableStateOf(false) }
    var checking by remember(topic.id) { mutableStateOf(false) }
    fun host(url: String) = url.substringAfter("://")

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
            "Away from your Wi-Fi, no connection to ${server.substringAfter("://")} is fine and raises no alarm. " +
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
        Text("Raise an alarm when the sender stays away.", style = MaterialTheme.typography.bodyMedium, color = Muted)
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
