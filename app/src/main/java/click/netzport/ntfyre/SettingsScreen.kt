package click.netzport.ntfyre

import android.app.NotificationManager
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.PredictiveBackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Screen(@param:StringRes val title: Int) {
    MENU(R.string.screen_menu),
    TOPICS(R.string.screen_topics),
    GENERAL(R.string.screen_general),
    MAINTENANCE(R.string.screen_maintenance),
    ABOUT(R.string.screen_about),
    TOPIC(0),
    LOOK(R.string.screen_look),
    TONE(R.string.screen_tone),
    BACK_CHANNEL(R.string.screen_back_channel),
    WIFI(R.string.screen_wifi),
    TEST(R.string.setup_test_title),
    HEARTBEAT(R.string.screen_heartbeat),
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
    onSetup: () -> Unit,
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
        label = stringResource(R.string.settings),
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
                    onSetup = onSetup,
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
    onSetup: () -> Unit,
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
                title = { Text(if (page.screen == Screen.TOPIC) topic?.shownName.orEmpty() else stringResource(page.screen.title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(painterResource(R.drawable.sym_arrow_back), stringResource(R.string.back)) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Ink, scrolledContainerColor = Panel),
                scrollBehavior = bar,
            )
        },
        floatingActionButton = {
            if (page.screen == Screen.TOPICS) ExtendedFloatingActionButton(
                onClick = { adding = true },
                icon = { Icon(painterResource(R.drawable.sym_add), null) },
                text = { Text(stringResource(R.string.add_topic)) },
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
                Screen.MENU -> Menu(state, onOpen, onSetup)
                Screen.TOPICS -> TopicList(
                    state, connected,
                    onOpen = { onOpen(Page(Screen.TOPIC, it.id)) },
                    onSwitch = { switched, on -> Alerts.switch(context, switched.id, on) },
                    onSignIn = onSignIn,
                )
                Screen.GENERAL -> General(state)
                Screen.MAINTENANCE -> Maintenance(state)
                Screen.ABOUT -> About()
                Screen.TOPIC -> if (topic != null) TopicOverview(
                    topic, state, connected,
                    onOpen = { onOpen(Page(it, topic.id)) },
                    onChange = ::save,
                    onMove = { server, name ->
                        Alerts.move(context, topic.id, server, name)
                        onMoved(topic.id, topicId(server, name))
                    },
                    onSignIn = onSignIn,
                    onRemove = {
                        onBack()
                        Alerts.remove(context, topic.id)
                    },
                )
                Screen.LOOK -> if (topic != null) Look(topic, ::save)
                Screen.TONE -> if (topic != null) Tone(topic, ::save)
                Screen.BACK_CHANNEL -> if (topic != null) Inset { BackChannelSetting(topic, ::save) }
                Screen.WIFI -> if (topic != null) Inset { HomeWifiSetting(topic.server) }
                Screen.TEST -> if (topic != null) Inset { TopicTest(topic) }
                Screen.HEARTBEAT -> if (topic != null) {
                    Inset { HeartbeatSetting(topic, ::save) }
                    // A topic that is switched off expects nothing.
                    if (topic.enabled && topic.beatEvery > 0) Inset { HeartbeatTable(topic) }
                }
            }
        }
    }
    if (adding) AddTopic(state, onDismiss = { adding = false }) { server, name ->
        change { it + Topic(server, name, DEFAULT_COLOR, DEFAULT_ICON, Clock.now() / 1000, tone = DEFAULT_TONE) }
        adding = false
    }
}

@Composable
private fun Menu(state: State, onOpen: (Page) -> Unit, onSetup: () -> Unit) {
    Group {
        Entry(stringResource(R.string.general), stringResource(R.string.your_name_default_server_date_format), R.drawable.sym_tune, Color(0xFF8B5CF6)) { onOpen(Page(Screen.GENERAL)) }
        val count = state.topics.size
        Entry(
            stringResource(R.string.topics),
            if (count == 0) stringResource(R.string.topics_none) else pluralStringResource(R.plurals.topics_subscribed, count, count),
            R.drawable.sym_notifications_active, Color(0xFF3B82F6),
        ) { onOpen(Page(Screen.TOPICS)) }
        Entry(stringResource(R.string.maintenance), stringResource(R.string.statistics_closed_messages_test), R.drawable.sym_build, Color(0xFF14B8A6)) {
            onOpen(Page(Screen.MAINTENANCE))
        }
        Entry(stringResource(R.string.setup_entry), stringResource(R.string.setup_entry_help), R.drawable.sym_bolt, Color(0xFFF59E0B), onClick = onSetup)
    }
    Group {
        Entry(stringResource(R.string.about_ntfyre), stringResource(R.string.version_privacy_license), R.drawable.ic_bell, Color(0xFF475569)) { onOpen(Page(Screen.ABOUT)) }
    }
}

@Composable
private fun General(state: State) {
    val context = LocalContext.current
    // Looked up again whenever the user comes back from the Android settings.
    var checked by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { checked++; onPauseOrDispose {} }
    val shown = remember(checked) {
        context.getSystemService(NotificationManager::class.java).getNotificationChannel(Notifier.SERVICE_CHANNEL)
            ?.importance != NotificationManager.IMPORTANCE_NONE
    }
    val server = serverUrl(state.defaultServer)
    FillInDefaultServer()
    Inset {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            OutlinedTextField(
                value = state.name,
                onValueChange = { name -> Store.update(context) { it.copy(name = name.take(40)) } },
                label = { Text(stringResource(R.string.your_name_in_all_topics)) },
                placeholder = { Text(state.copy(name = "").userName()) },
                supportingText = { Text(stringResource(R.string.shown_to_others_when_you_acknowledge_a)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.defaultServer,
                onValueChange = { typed -> Store.update(context) { it.copy(defaultServer = typed.trim()) } },
                label = { Text(stringResource(R.string.default_server)) },
                placeholder = { Text(hostOf(PUBLIC_SERVER)) },
                supportingText = {
                    Text(stringResource(if (server == null) R.string.not_a_server else R.string.default_server_help))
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
            DateFormatChoice(state.dateFormat) { chosen -> Store.update(context) { it.copy(dateFormat = chosen) } }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.update_check))
                    Text(
                        stringResource(R.string.update_check_help),
                        style = MaterialTheme.typography.bodySmall,
                        color = Muted,
                    )
                }
                Switch(checked = state.checkUpdates, onCheckedChange = { on ->
                    Store.update(context) { it.copy(checkUpdates = on, updateCheckedAt = 0, newVersion = if (on) it.newVersion else "") }
                    Updates.check(context)
                })
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.show_connection_notification))
                    Text(
                        stringResource(R.string.connection_notification_help),
                        style = MaterialTheme.typography.bodySmall,
                        color = Muted,
                    )
                }
                // An app cannot switch its own channel; the switch shows what Android has and opens its settings.
                Switch(checked = shown, onCheckedChange = {
                    context.startActivity(
                        Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            .putExtra(Settings.EXTRA_CHANNEL_ID, Notifier.SERVICE_CHANNEL),
                    )
                })
            }
        }
    }
}

/** Each format is offered as the current time written that way. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateFormatChoice(chosen: Int, onChoose: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val now = remember(open) { Clock.now() }
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
        OutlinedTextField(
            value = moment(now, chosen),
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.date_format)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            dateFormats.indices.forEach { index ->
                DropdownMenuItem(text = { Text(moment(now, index)) }, onClick = {
                    open = false
                    onChoose(index)
                })
            }
        }
    }
}

/** Sends [testMessages] to one topic, the way any sender would. */
@Composable
private fun SendTest(topics: List<Topic>, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var chosen by rememberSaveable { mutableStateOf(topics.firstOrNull()?.id.orEmpty()) }
    var sending by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    val topic = topics.find { it.id == chosen }
    val resources = LocalResources.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.send_test_messages)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.everyone_subscribed_to_the_topic_gets), style = MaterialTheme.typography.bodyMedium)
                topics.forEach {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(it.id == chosen, enabled = !sending, role = Role.RadioButton) {
                                chosen = it.id
                                result = null
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        RadioButton(selected = it.id == chosen, onClick = null)
                        Text(it.shownName)
                    }
                }
                result?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Muted) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = topic != null && !sending,
                onClick = {
                    val to = topic ?: return@TextButton
                    sending = true
                    result = null
                    scope.launch {
                        // Stop at the first refusal: the others would fare no better.
                        val failed = withContext(Dispatchers.IO) {
                            testMessages.firstNotNullOfOrNull { message ->
                                val code = BackChannel.post(
                                    to.server, to.name, message.text,
                                    mapOf("Title" to message.title, "Priority" to "${message.priority}"),
                                )
                                if (code == 200) null else code ?: 0
                            }
                        }
                        sending = false
                        result = when {
                            failed == null -> resources.getString(R.string.test_sent)
                            failed == 0 -> resources.getString(R.string.server_unreachable)
                            needsLogin(failed) -> resources.getString(R.string.no_write_access_code, failed)
                            else -> resources.getString(R.string.server_answered, failed)
                        }
                    }
                },
            ) { Text(stringResource(if (sending) R.string.sending else R.string.send)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

/** Clearing out what has piled up. Both ask first. */
@Composable
private fun Maintenance(state: State) {
    val context = LocalContext.current
    var reset by rememberSaveable { mutableStateOf(false) }
    var clean by rememberSaveable { mutableStateOf(false) }
    var testing by rememberSaveable { mutableStateOf(false) }
    var forget by rememberSaveable { mutableStateOf(false) }
    val listening = state.active()
    val closed = listening.alerts.count { it.status == Status.DONE }
    Group {
        Entry(stringResource(R.string.reset_stats), stringResource(R.string.history_and_response_times_start_again), R.drawable.sym_bar_chart) { reset = true }
        Entry(
            stringResource(R.string.clean_closed_messages),
            if (closed == 0) stringResource(R.string.nothing_to_clean) else stringResource(R.string.closed_n, closed),
            R.drawable.sym_check_circle,
            modifier = Modifier.alpha(if (closed == 0) 0.5f else 1f),
            onClick = if (closed == 0) null else ({ clean = true }),
        )
    }
    Group {
        val none = listening.topics.isEmpty()
        Entry(
            stringResource(R.string.send_test_messages),
            stringResource(if (none) R.string.test_needs_topic else R.string.test_three),
            R.drawable.sym_bolt,
            modifier = Modifier.alpha(if (none) 0.5f else 1f),
            onClick = if (none) null else ({ testing = true }),
        )
    }
    Group {
        Entry(stringResource(R.string.share_logs), stringResource(R.string.share_logs_help), R.drawable.sym_terminal) { History.share(context) }
        Entry(stringResource(R.string.report_logs), stringResource(R.string.report_logs_help), R.drawable.sym_bug_report) { History.report(context) }
        Entry(stringResource(R.string.clear_logs), stringResource(R.string.clear_logs_help), R.drawable.sym_close) { forget = true }
    }
    if (forget) Confirm(
        stringResource(R.string.clear_logs_title),
        stringResource(R.string.clear_logs_text),
        action = stringResource(R.string.clear_logs_action),
        onDismiss = { forget = false },
        onConfirm = { History.clear(context) },
    )
    if (testing) SendTest(listening.topics) { testing = false }
    if (reset) Confirm(
        stringResource(R.string.reset_title),
        stringResource(R.string.reset_text),
        action = stringResource(R.string.reset_action),
        onDismiss = { reset = false },
        onConfirm = { Alerts.resetStats(context) },
    )
    if (clean) Confirm(
        pluralStringResource(R.plurals.clean_title, closed, closed),
        stringResource(R.string.clean_text),
        action = stringResource(R.string.clean_action),
        onDismiss = { clean = false },
        onConfirm = { Alerts.cleanClosed(context) },
    )
}
