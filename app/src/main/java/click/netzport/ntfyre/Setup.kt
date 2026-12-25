package click.netzport.ntfyre

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The setup assistant opens by itself once: on a start with no topic, until it is closed. */
object Setup {
    private fun prefs(context: Context) = context.getSharedPreferences("setup", Context.MODE_PRIVATE)
    fun pending(context: Context) = !prefs(context).getBoolean("done", false) && Store.state.value.topics.isEmpty()
    fun done(context: Context) = prefs(context).edit { putBoolean("done", true) }
}

private enum class Step(@param:StringRes val title: Int, @param:StringRes val intro: Int) {
    SERVER(R.string.setup_server_title, R.string.setup_server_intro),
    TOPICS(R.string.setup_topics_title, R.string.setup_topics_intro),
    LOOK(R.string.screen_look, R.string.setup_look_intro),
    BACK_CHANNEL(R.string.screen_back_channel, R.string.setup_back_channel_intro),
    HEARTBEAT(R.string.screen_heartbeat, R.string.setup_heartbeat_intro),
    PHONE(R.string.setup_phone_title, R.string.setup_phone_intro),
    TEST(R.string.setup_test_title, R.string.setup_test_intro),
}

/** A topic the server did not let us read, and the [login] it was asked with. */
private class Unread(val server: String, val name: String, val code: Int?, val login: String?)

/** What the topics step knows. It outlives the step: "Next" takes the topic from here, and the step after it shows it. */
private class TopicDraft(input: String, adding: Boolean, looking: String) {
    /** Starts with a name nobody guesses, which is taken as it is unless the user types another. */
    var input by mutableStateOf(input)
        private set
    /** Another topic is wanted. Without any, the field is there anyway. */
    var adding by mutableStateOf(adding)
        private set
    /** Which topic has its name, color and icon open. */
    var looking by mutableStateOf(looking)
    var checking by mutableStateOf(false)
    var failed by mutableStateOf<Unread?>(null)

    fun type(text: String) {
        input = text
        failed = null
    }

    /** A new suggestion, for another topic or for when it comes to that. */
    fun startOver(adding: Boolean) {
        this.adding = adding
        type(suggestedTopicName())
    }

    companion object {
        val Saver = listSaver<TopicDraft, Any>(
            { listOf(it.input, it.adding, it.looking) },
            { TopicDraft(it[0] as String, it[1] as Boolean, it[2] as String) },
        )
    }
}

private val plain = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri)

private fun save(context: Context, next: Topic) {
    Store.update(context) { it.copy(topics = it.topics.map { t -> if (t.id == next.id) next else t }) }
    ListenService.sync(context)
}

/** Step by step to a topic that is known to work; every step can be passed over. */
@Composable
fun SetupAssistant(state: State, onSignIn: (String) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    var index by rememberSaveable { mutableIntStateOf(0) }
    val step = Step.entries[index]
    val scope = rememberCoroutineScope()
    val draft = rememberSaveable(saver = TopicDraft.Saver) {
        TopicDraft(suggestedTopicName(), adding = false, looking = state.topics.firstOrNull()?.id.orEmpty())
    }
    fun next() {
        if (index < Step.entries.lastIndex) index++ else onClose()
    }
    /** Adds the topic and goes on to its look, unless the user went back while the server was asked. */
    fun add(server: String, name: String) {
        val id = topicId(server, name)
        Store.update(context) {
            if (it.topics.any { topic -> topic.id == id }) it
            else it.copy(topics = it.topics + Topic(server, name, DEFAULT_COLOR, DEFAULT_ICON, Clock.now() / 1000, tone = DEFAULT_TONE))
        }
        ListenService.sync(context)
        draft.looking = id
        draft.startOver(adding = false)
        if (index == Step.TOPICS.ordinal) next()
    }
    fun subscribe(server: String, name: String) {
        if (draft.checking) return
        val typed = draft.input
        draft.checking = true
        draft.failed = null
        scope.launch {
            val login = Store.state.value.logins[server]
            val code = withContext(Dispatchers.IO) { topicStatus(server, name, login) }
            draft.checking = false
            if (code == 200) add(server, name)
            else if (draft.input == typed) draft.failed = Unread(server, name, code, login)
        }
    }
    // Without a field, or with an empty one, there is nothing to add and "Next" just goes on.
    val asking = step == Step.TOPICS && (draft.adding || state.topics.isEmpty())
    val typed = if (asking) state.addable(draft.input) else null
    BackHandler { if (index > 0) index-- else onClose() }
    Surface(color = Ink, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.setup_step, index + 1, Step.entries.size), Modifier.weight(1f), color = Muted)
                TextButton(onClick = onClose) { Text(stringResource(R.string.setup_skip_all)) }
            }
            LinearProgressIndicator(progress = { (index + 1f) / Step.entries.size }, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp))
            key(step) {
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(stringResource(step.title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(stringResource(step.intro), color = Muted)
                    when (step) {
                        Step.SERVER -> ServerStep(state, onSignIn)
                        Step.TOPICS -> TopicsStep(state, draft, asking, onSignIn, onAnyway = ::add, onAgain = ::subscribe) {
                            draft.looking = it
                            next()
                        }
                        Step.LOOK -> LookStep(state, draft) {
                            draft.startOver(adding = true)
                            index = Step.TOPICS.ordinal
                        }
                        Step.BACK_CHANNEL -> {
                            YourName(state)
                            EachTopic(state) { BackChannelSetting(it) { next -> save(context, next) } }
                        }
                        Step.HEARTBEAT -> EachTopic(state) { HeartbeatSetting(it) { next -> save(context, next) } }
                        Step.PHONE -> PhoneStep(state)
                        Step.TEST -> EachTopic(state) { TopicTest(it) }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(enabled = index > 0, onClick = { index-- }) { Text(stringResource(R.string.back)) }
                Button(
                    enabled = !asking || (!draft.checking && (typed != null || draft.input.isBlank())),
                    onClick = { if (typed == null) next() else subscribe(typed.first, typed.second) },
                ) {
                    Text(
                        stringResource(
                            when {
                                asking && draft.checking -> R.string.checking
                                index < Step.entries.lastIndex -> R.string.setup_next
                                else -> R.string.setup_finish
                            },
                        ),
                    )
                }
            }
        }
    }
}

/** The name others see with an acknowledgement; the same field as under "General". */
@Composable
private fun YourName(state: State) {
    val context = LocalContext.current
    OutlinedTextField(
        value = state.name,
        onValueChange = { name -> Store.update(context) { it.copy(name = name.take(40)) } },
        label = { Text(stringResource(R.string.your_name_in_all_topics)) },
        placeholder = { Text(state.copy(name = "").userName()) },
        supportingText = { Text(stringResource(R.string.shown_to_others_when_you_acknowledge_a)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun EachTopic(state: State, content: @Composable (Topic) -> Unit) {
    val topics = state.topics.filter { it.enabled }
    if (topics.isEmpty()) Text(stringResource(R.string.setup_needs_topic))
    topics.forEach { topic ->
        key(topic.id) {
            Inset {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(topic.shownName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    content(topic)
                }
            }
        }
    }
}

/** What a failed look at a server says, and the login if that is what is missing. */
@Composable
private fun Outcome(code: Int?, server: String, onSignIn: (String) -> Unit) {
    Text(
        when {
            code == null -> stringResource(R.string.server_unreachable)
            needsLogin(code) -> stringResource(R.string.setup_login_needed, code)
            else -> stringResource(R.string.server_answered, code)
        },
        color = MaterialTheme.colorScheme.error,
    )
    if (needsLogin(code)) OutlinedButton(onClick = { onSignIn(server) }) { Text(stringResource(R.string.sign_in)) }
}

/** Shows what an empty default server means. Only when the page opens: the user may be clearing the field to type another. */
@Composable
internal fun FillInDefaultServer() {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        Store.update(context) { if (it.defaultServer.isEmpty()) it.copy(defaultServer = hostOf(PUBLIC_SERVER)) else it }
    }
}

@Composable
private fun ServerStep(state: State, onSignIn: (String) -> Unit) {
    val context = LocalContext.current
    FillInDefaultServer()
    val scope = rememberCoroutineScope()
    val server = serverUrl(state.defaultServer)
    var checking by remember { mutableStateOf(false) }
    // The address and login that were checked, and what the server said.
    var checked by remember { mutableStateOf<Pair<Pair<String, String?>, Int?>?>(null) }
    val asked = server?.let { it to state.logins[it] }
    OutlinedTextField(
        value = state.defaultServer,
        onValueChange = { typed -> Store.update(context) { it.copy(defaultServer = typed.trim()) } },
        label = { Text(stringResource(R.string.default_server)) },
        placeholder = { Text(hostOf(PUBLIC_SERVER)) },
        supportingText = { if (server == null) Text(stringResource(R.string.not_a_server)) },
        isError = server == null,
        singleLine = true,
        keyboardOptions = plain,
        modifier = Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(enabled = server != null && !checking, onClick = {
            val (address, login) = asked ?: return@Button
            checking = true
            scope.launch {
                val code = withContext(Dispatchers.IO) { serverStatus(address, login) }
                checked = (address to login) to code
                checking = false
            }
        }) { Text(stringResource(if (checking) R.string.checking else R.string.setup_check_server)) }
        if (server != null && !isPublic(server)) OutlinedButton(onClick = { onSignIn(server) }) { Text(stringResource(R.string.sign_in)) }
    }
    checked?.takeIf { it.first == asked }?.let { (_, code) ->
        if (code == 200) Text(stringResource(R.string.setup_server_ok)) else Outcome(code, server.orEmpty(), onSignIn)
    }
}

/** Which topic to listen to; "Next" adds it. With [asking] there is a field for its name. */
@Composable
private fun TopicsStep(
    state: State, draft: TopicDraft, asking: Boolean, onSignIn: (String) -> Unit,
    onAnyway: (String, String) -> Unit, onAgain: (String, String) -> Unit, onLook: (String) -> Unit,
) {
    // Refused for want of a login, and there is another one now: that is what the user signed in for.
    val again = draft.failed?.takeIf { needsLogin(it.code) && state.logins[it.server] != it.login }
    LaunchedEffect(again) { if (again != null) onAgain(again.server, again.name) }
    if (state.topics.isNotEmpty()) Group {
        state.topics.forEach { topic ->
            key(topic.id) {
                Entry(topic.shownName, "${hostOf(topic.server)}/${topic.name}", leading = { Badge(topic) }) { onLook(topic.id) }
            }
        }
    }
    if (!asking) {
        OutlinedButton(onClick = { draft.startOver(adding = true) }) { Text(stringResource(R.string.setup_add_another)) }
        return
    }
    val parsed = parseTopic(draft.input, state.defaultServer)
    val taken = parsed != null && state.isTaken(parsed.first, parsed.second)
    val blank = draft.input.isBlank()
    OutlinedTextField(
        value = draft.input,
        onValueChange = draft::type,
        label = { Text(stringResource(R.string.topic_or_https_server_topic)) },
        supportingText = {
            Text(
                when {
                    blank -> stringResource(R.string.setup_topic_blank)
                    taken -> stringResource(R.string.already_subscribed)
                    parsed != null -> stringResource(R.string.add_on, hostOf(parsed.first))
                    else -> stringResource(R.string.setup_topic_invalid)
                },
            )
        },
        isError = !blank && (taken || parsed == null),
        singleLine = true,
        keyboardOptions = plain,
        // What is being checked is what gets added.
        enabled = !draft.checking,
        modifier = Modifier.fillMaxWidth(),
    )
    if (parsed != null && isPublic(parsed.first)) Text(stringResource(R.string.setup_public_warning), style = MaterialTheme.typography.bodySmall, color = Muted)
    draft.failed?.let {
        Outcome(it.code, it.server, onSignIn)
        // Somebody setting up away from the server must not be stuck.
        TextButton(onClick = { onAnyway(it.server, it.name) }) { Text(stringResource(R.string.setup_add_anyway)) }
    }
    if (draft.adding && state.topics.isNotEmpty() && !draft.checking) {
        TextButton(onClick = { draft.startOver(adding = false) }) { Text(stringResource(R.string.cancel)) }
    }
}

@Composable
private fun LookStep(state: State, draft: TopicDraft, onAnother: () -> Unit) {
    val context = LocalContext.current
    if (state.topics.isEmpty()) {
        Text(stringResource(R.string.setup_needs_topic))
        return
    }
    state.topics.forEach { topic ->
        key(topic.id) {
            val open = draft.looking == topic.id
            // A single topic needs no list to pick it from.
            if (state.topics.size > 1) Group {
                Entry(topic.shownName, "${hostOf(topic.server)}/${topic.name}", leading = { Badge(topic) }) {
                    draft.looking = if (open) "" else topic.id
                }
            }
            if (open || state.topics.size == 1) Look(topic) { save(context, it) }
        }
    }
    OutlinedButton(onClick = onAnother) { Text(stringResource(R.string.setup_add_another)) }
}

@SuppressLint("BatteryLife", "InlinedApi") // InlinedApi: POST_NOTIFICATIONS, see below.
@Composable
private fun PhoneStep(state: State) {
    val context = LocalContext.current
    // Read again whenever the user comes back from a dialog or the Android settings.
    var looked by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { looked++; onPauseOrDispose {} }
    // Android 12 has no such permission and refuses at once, which leads to the settings below: what is needed there.
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // Android stops asking after two refusals; then only its settings can allow it.
        val asksAgain = (context as? Activity)?.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) == true
        if (!granted && !asksAgain) context.startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
        )
        looked++
    }
    val notifications = remember(looked) { context.getSystemService(NotificationManager::class.java).areNotificationsEnabled() }
    val battery = remember(looked) { context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName) }
    Allowance(R.string.setup_notifications, R.string.setup_notifications_why, notifications) {
        ask.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    Allowance(R.string.setup_battery, R.string.why_battery, battery) {
        context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${context.packageName}".toUri()))
    }
    // Only a server of one's own can be at home; location is asked for nothing else.
    state.topics.map { it.server }.distinct().filter(::homeWifiPossible).forEach { server ->
        key(server) { Inset { HomeWifiSetting(server) } }
    }
}

@Composable
private fun Allowance(@StringRes title: Int, @StringRes why: Int, granted: Boolean, onAllow: () -> Unit) {
    Inset {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(title), fontWeight = FontWeight.Bold)
                Text(stringResource(why), style = MaterialTheme.typography.bodySmall, color = Muted)
            }
            if (granted) Text(stringResource(R.string.setup_allowed)) else Button(onClick = onAllow) { Text(stringResource(R.string.setup_allow)) }
        }
    }
}

/** Sends a test alert the way any sender would, and shows how far it got. Also on the page of a topic. */
@Composable
fun TopicTest(topic: Topic) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val copy = rememberCopy()
    val state by Store.state.collectAsStateWithLifecycle()
    val pings by Pinger.pings.collectAsStateWithLifecycle()
    val listening by ListenService.backConnected.collectAsStateWithLifecycle()
    var nonce by rememberSaveable(topic.id) { mutableStateOf("") }
    var testedAt by rememberSaveable(topic.id) { mutableLongStateOf(0L) }
    var sending by remember { mutableStateOf(false) }
    // The status of publishing, 0 if the server was not reached, null while nothing has been answered.
    var code by rememberSaveable(topic.id) { mutableStateOf<Int?>(null) }
    var beatCode by rememberSaveable(topic.id) { mutableStateOf<Int?>(null) }
    fun publish(text: String, headers: Map<String, String>, done: (Int) -> Unit) {
        sending = true
        scope.launch {
            done(withContext(Dispatchers.IO) { BackChannel.post(topic.server, topic.name, text, headers) } ?: 0)
            sending = false
        }
    }
    // Nothing is listened to on a topic that is switched off, so nothing could arrive.
    if (!topic.enabled) {
        Text(stringResource(R.string.setup_test_switched_off))
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.everyone_subscribed_to_the_topic_gets), style = MaterialTheme.typography.bodySmall, color = Muted)
        Button(enabled = !sending, onClick = {
            nonce = java.util.UUID.randomUUID().toString().take(8)
            testedAt = SystemClock.elapsedRealtime()
            code = null
            publish(setupTestText(nonce), mapOf("Title" to "Test from Ntfyre", "Priority" to "3")) { code = it }
            if (topic.ackTopic.isNotEmpty() && topic.id in listening) Pinger.test(context, topic)
        }) { Text(stringResource(if (sending) R.string.sending else R.string.setup_send_test)) }
        val arrived = nonce.isNotEmpty() && state.testArrived(topic.id, nonce)
        if (nonce.isNotEmpty()) {
            Check(stringResource(R.string.setup_check_sent), code == 200)
            code?.takeIf { it != 200 }?.let { Refusal(it) }
            Check(stringResource(R.string.setup_check_arrived), arrived)
            if (code == 200 && !arrived) Text(stringResource(R.string.setup_waiting), style = MaterialTheme.typography.bodySmall, color = Muted)
            if (topic.ackTopic.isNotEmpty()) {
                val ping = pings[Pinger.key(topic)]
                Check(stringResource(R.string.setup_check_response), ping?.answeredSince(testedAt) == true)
                if (ping?.lost == true) Text(stringResource(R.string.ping_lost), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
        if (topic.beatEvery > 0) {
            Check(stringResource(R.string.setup_check_heartbeat), topic.lastBeat > 0)
            OutlinedButton(enabled = !sending, onClick = {
                beatCode = null
                publish("alive", mapOf("Tags" to "heartbeat", "Priority" to "1")) { beatCode = it }
            }) { Text(stringResource(R.string.setup_send_heartbeat)) }
            beatCode?.let { if (it == 200) Text(stringResource(R.string.setup_heartbeat_sent), style = MaterialTheme.typography.bodySmall, color = Muted) else Refusal(it) }
        }
        val command = alertCommand(topic.server, topic.name, state.logins[topic.server] != null)
        Text(stringResource(R.string.setup_from_your_tools), style = MaterialTheme.typography.bodySmall, color = Muted)
        SelectionContainer { Text(command, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
        TextButton(onClick = { copy(command) }) { Text(stringResource(R.string.copy_command)) }
    }
}

/** Why publishing did not work; 0 stands for a server that was not reached. */
@Composable
private fun Refusal(code: Int) {
    Text(
        when {
            code == 0 -> stringResource(R.string.server_unreachable)
            needsLogin(code) -> stringResource(R.string.no_write_access_code, code)
            else -> stringResource(R.string.server_answered, code)
        },
        color = MaterialTheme.colorScheme.error,
    )
}

@Composable
private fun Check(label: String, done: Boolean) {
    Text((if (done) "✓  " else "○  ") + label, color = if (done) Scheme.onSurface else Muted)
}
