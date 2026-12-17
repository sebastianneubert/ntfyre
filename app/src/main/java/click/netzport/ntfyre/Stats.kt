package click.netzport.ntfyre

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay

private const val MAX_TOPICS_SHOWN = 5
private const val HOUR = 3_600_000L
private const val DAY = 24 * HOUR

/** The current time, refreshed so that "quiet for ..." keeps counting. */
@Composable
fun now(): Long {
    val time by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(15_000)
            value = System.currentTimeMillis()
        }
    }
    return maxOf(time, System.currentTimeMillis())
}

@Composable
private fun duration(millis: Long): String {
    val resources = androidx.compose.ui.platform.LocalContext.current.resources
    return when {
        millis < 60_000 -> resources.getString(R.string.dur_lt_min)
        millis < HOUR -> resources.getString(R.string.time_min, (millis / 60_000).toInt())
        millis < 2 * DAY -> resources.getString(R.string.dur_h, (millis / HOUR).toInt())
        else -> resources.getString(R.string.dur_days, (millis / DAY).toInt())
    }
}

@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier.clip(shape).background(Panel.copy(alpha = 0.9f)).border(1.dp, Line, shape).padding(16.dp),
        content = content,
    )
}

/** A calm home screen: nothing to do, and for how long. */
@Composable
fun Quiet(history: List<Event>, clear: Boolean) {
    val last = history.maxOfOrNull { it.time }
    Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(painterResource(R.drawable.sym_check_circle), null, Modifier.size(72.dp), tint = Color(0xFF34D399).copy(alpha = 0.45f))
        Text(
            stringResource(if (clear) R.string.all_quiet else R.string.no_open_alerts),
            Modifier.padding(top = 12.dp),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            if (last == null) stringResource(R.string.no_alerts_yet) else stringResource(R.string.no_new_alert_for, duration(now() - last)),
            color = Muted,
        )
    }
}

/** The most important numbers in one or two pale lines; tap for all statistics. */
@Composable
fun StatsLine(history: List<Event>, alerts: List<Alert>, onClick: () -> Unit) {
    val time = now()
    val day = history.count { time - it.time < DAY }
    val week = history.count { time - it.time < 7 * DAY }
    val urgent = history.count { time - it.time < 7 * DAY && it.priority >= 4 }
    val muted = alerts.count { it.status == Status.MUTED }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).alpha(0.6f).padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.notification_stats), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = Muted)
        Text(stringResource(R.string.line_counts, day, week) + if (urgent > 0) stringResource(R.string.line_urgent, urgent) else "", style = MaterialTheme.typography.labelLarge, color = Muted)
        if (muted > 0) Text(stringResource(R.string.line_muted, muted), style = MaterialTheme.typography.labelMedium, color = Muted)
    }
}

@Composable
fun Statistics(history: List<Event>, topics: List<Topic>, alerts: List<Alert>) {
    val time = now()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Muted(alerts.filter { it.status == Status.MUTED }, topics)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile(stringResource(R.string.last_24_h), history.count { time - it.time < DAY }, Modifier.weight(1f))
            Tile(stringResource(R.string.last_7_days), history.count { time - it.time < 7 * DAY }, Modifier.weight(1f))
            Tile(stringResource(R.string.urgent_7_days), history.count { time - it.time < 7 * DAY && it.priority >= 4 }, Modifier.weight(1f))
        }
        ResponseTimes(alerts.filter { !it.uncounted && time - it.openedAt < 7 * DAY && it.topicId != OWN_TOPIC }, canAck = topics.any { it.ackTopic.isNotEmpty() })
        Activity(history, topics, time)
        // Per topic, how many alerts of each priority in the last 7 days.
        val perTopic = topics.map { topic ->
            val levels = IntArray(5)
            history.filter { it.topicId == topic.id && time - it.time < 7 * DAY }.forEach { levels[it.priority.coerceIn(1, 5) - 1]++ }
            Triple(topic, levels, levels.sum())
        }.filter { it.third > 0 }.sortedByDescending { it.third }
        if (perTopic.isNotEmpty()) Panel(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.topics_7_days), fontWeight = FontWeight.SemiBold)
            // The shades of a topic's color, from urgent to min.
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (level in 4 downTo 0) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(Color.White.copy(alpha = priorityShades[level])))
                    Text(stringResource(priorityNames[level]), style = MaterialTheme.typography.labelSmall, color = Muted)
                }
            }
            perTopic.forEach { (topic, levels, count) ->
                Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(topic.shownName, Modifier.width(96.dp), maxLines = 1, color = Muted)
                    Box(Modifier.weight(1f)) {
                        Row(
                            Modifier.fillMaxWidth(count.toFloat() / perTopic.first().third).height(10.dp)
                                .clip(RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp)),
                        ) {
                            // Stacked by priority, in shades of the topic color as on the cards: the most urgent first.
                            for (level in 4 downTo 0) {
                                if (levels[level] > 0) Box(
                                    Modifier.fillMaxHeight().weight(levels[level].toFloat())
                                        .background(Color(palette.pick(topic.color)).copy(alpha = priorityShades[level])),
                                )
                            }
                        }
                    }
                    Text("$count", Modifier.padding(start = 12.dp))
                }
            }
        }
    }
}

/** How many alerts are muted and when the next one rings again. Tap for each of them. */
@Composable
private fun Muted(muted: List<Alert>, topics: List<Topic>) {
    if (muted.isEmpty()) return
    val context = LocalContext.current
    var open by rememberSaveable { mutableStateOf(false) }
    val next = muted.filter { it.mutedUntil != FOREVER }.minByOrNull { it.mutedUntil }
    // Counts down by the second, unlike the rest of the statistics.
    val time = ticking()
    val forever = muted.count { it.mutedUntil == FOREVER }
    Panel(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).clickable { open = !open }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.line_muted, muted.size), fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Text(
                    if (forever == 0) stringResource(R.string.muted_all_come_back) else stringResource(R.string.muted_forever_n, forever),
                    style = MaterialTheme.typography.labelMedium,
                    color = Muted,
                )
            }
            if (next != null) Column(horizontalAlignment = Alignment.End) {
                Text(countdown(next.mutedUntil - time), fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.until_it_rings_again), style = MaterialTheme.typography.labelMedium, color = Muted)
            }
        }
        if (!open) Text(
            next?.let { stringResource(R.string.muted_title_tap, it.title) } ?: stringResource(R.string.muted_tap),
            Modifier.padding(top = 8.dp),
            maxLines = 1,
            color = Muted,
        )
        // Soonest first; the ones muted forever end up last.
        else muted.sortedBy { it.mutedUntil }.forEach { alert ->
            Box(Modifier.padding(vertical = 8.dp).fillMaxWidth().height(1.dp).background(Line))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(alert.title, maxLines = 1, fontWeight = FontWeight.SemiBold)
                    Text(
                        listOfNotNull(
                            topics.find { it.id == alert.look }?.shownName,
                            if (alert.mutedUntil == FOREVER) stringResource(R.string.muted_forever_word) else stringResource(R.string.muted_rings_in, countdown(alert.mutedUntil - time)),
                        ).joinToString(" • "),
                        style = MaterialTheme.typography.labelMedium,
                        color = Muted,
                    )
                }
                Box {
                    var menu by remember { mutableStateOf(false) }
                    TextButton(onClick = { menu = true }) { Text(stringResource(R.string.mute)) }
                    MuteMenu(menu, onDismiss = { menu = false }) { Alerts.mute(context, alert.key, it) }
                }
                TextButton(onClick = { Alerts.done(context, alert.key) }) { Text(stringResource(R.string.close)) }
            }
        }
    }
}

/** The current time, refreshed every second. */
@Composable
fun ticking(): Long {
    val time by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1_000)
        }
    }
    return time
}

/** "4:32", or "2:05:00" from an hour on. */
fun countdown(millis: Long): String {
    val seconds = (millis.coerceAtLeast(0) + 999) / 1000
    val rest = "%02d".format(seconds % 60)
    return if (seconds < 3600) "${seconds / 60}:$rest"
    else "${seconds / 3600}:${"%02d".format(seconds / 60 % 60)}:$rest"
}

/** How long alerts of the last 7 days waited and stayed open. */
@Composable
private fun ResponseTimes(alerts: List<Alert>, canAck: Boolean) {
    val acked = alerts.filter { canAck && it.firstAckAt > 0 }.map { it.firstAckAt - it.openedAt }
    val closed = alerts.filter { it.status == Status.DONE && it.closedAt > 0 }.map { it.closedAt - it.openedAt }
    if (acked.isEmpty() && closed.isEmpty()) return
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        listOfNotNull((stringResource(R.string.avg_ack) to acked).takeIf { canAck }, stringResource(R.string.avg_close) to closed).forEach { (label, times) ->
            Panel(Modifier.weight(1f)) {
                Text(if (times.isEmpty()) "—" else duration(times.average().toLong()), fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Text(label, style = MaterialTheme.typography.labelMedium, color = Muted, maxLines = 1)
            }
        }
    }
}

@Composable
private fun Tile(label: String, value: Int, modifier: Modifier) {
    Panel(modifier) {
        Text("$value", fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.labelMedium, color = Muted, maxLines = 1)
    }
}

/** Alerts over time: one series, so one color and no legend. Tap a bar for its value. */
@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun Activity(history: List<Event>, topics: List<Topic>, time: Long) {
    var week by remember { mutableStateOf(false) }
    var picked by remember(week) { mutableStateOf<Int?>(null) }
    val slots = if (week) 7 else 24
    val width = if (week) DAY else HOUR
    // Per slot, how many alerts of each topic; the last column collects the others.
    val columns = topics.size + 1
    val perTopic = Array(slots) { IntArray(columns) }
    history.forEach {
        val age = (time - it.time).coerceAtLeast(0) / width
        if (age < slots) perTopic[slots - 1 - age.toInt()][topics.indexOfFirst { t -> t.id == it.topicId }.let { i -> if (i < 0) topics.size else i }]++
    }
    // With many topics only the busiest get a color; the rest, and topics that are gone, are "Others".
    val busiest = (0 until topics.size).sortedByDescending { column -> perTopic.sumOf { it[column] } }
        .filter { column -> perTopic.sumOf { it[column] } > 0 }.take(MAX_TOPICS_SHOWN)
    perTopic.forEach { slot ->
        for (column in 0 until topics.size) if (column !in busiest) { slot[topics.size] += slot[column]; slot[column] = 0 }
    }
    fun tint(column: Int) = if (column < topics.size) Color(palette.pick(topics[column].color)) else Accent
    val others = stringResource(R.string.others)
    val resources = androidx.compose.ui.platform.LocalContext.current.resources
    fun label(column: Int) = if (column < topics.size) topics[column].shownName else others
    val counts = IntArray(slots) { perTopic[it].sum() }
    val max = counts.max().coerceAtLeast(1)
    val style = Store.state.collectAsStateWithLifecycle().value.dateFormat
    fun start(index: Int) = (time - (slots - index) * width).let { if (week) weekday(it, style) else timeOfDay(it, style) }

    Panel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.activity), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            FilterChip(selected = !week, onClick = { week = false }, label = { Text(stringResource(R.string.n_24_h)) })
            FilterChip(selected = week, onClick = { week = true }, label = { Text(stringResource(R.string.n_7_days)) })
        }
        Text(
            picked?.let { index ->
                stringResource(R.string.activity_picked, counts[index], start(index)) +
                    (0 until columns).filter { perTopic[index][it] > 0 }.joinToString("") { resources.getString(R.string.activity_part, perTopic[index][it], label(it)) }
            } ?: stringResource(if (week) R.string.activity_peak_day else R.string.activity_peak_hour, counts.max()),
            style = MaterialTheme.typography.labelMedium,
            color = Muted,
        )
        Row(Modifier.fillMaxWidth().height(96.dp).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            counts.forEachIndexed { index, count ->
                Box(
                    // A second tap on the same bar lets go of it.
                    Modifier.weight(1f).fillMaxHeight().clickable { picked = if (picked == index) null else index },
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    // The bar is stacked by topic, in the colors of the topics.
                    if (count > 0) Column(
                        Modifier.fillMaxWidth().fillMaxHeight(count.toFloat() / max)
                            .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                            .alpha(if (picked == null || picked == index) 1f else 0.35f),
                    ) {
                        for (column in 0 until columns) {
                            if (perTopic[index][column] > 0) Box(Modifier.fillMaxWidth().weight(perTopic[index][column].toFloat()).background(tint(column)))
                        }
                    }
                }
            }
        }
        // Who is in the chart.
        FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            (0 until columns).filter { column -> perTopic.any { it[column] > 0 } }.forEach { column ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(tint(column)))
                    Text(label(column), style = MaterialTheme.typography.labelSmall, color = Muted, maxLines = 1)
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Text(start(0), Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = Muted)
            Text(stringResource(R.string.now), style = MaterialTheme.typography.labelSmall, color = Muted)
        }
    }
}
