package click.netzport.ntfyre

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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

private fun duration(millis: Long): String = when {
    millis < 60_000 -> "<1 min"
    millis < HOUR -> "${millis / 60_000} min"
    millis < 2 * DAY -> "${millis / HOUR} h"
    else -> "${millis / DAY} days"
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
            if (clear) "All quiet" else "No open alerts",
            Modifier.padding(top = 12.dp),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            if (last == null) "no alerts yet" else "no new alert for ${duration(now() - last)}",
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
        Text("Notification Stats", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = Muted)
        Text("$day in 24 h · $week in 7 days" + if (urgent > 0) " · $urgent urgent" else "", style = MaterialTheme.typography.labelLarge, color = Muted)
        if (muted > 0) Text("$muted muted", style = MaterialTheme.typography.labelMedium, color = Muted)
    }
}

@Composable
fun Statistics(history: List<Event>, topics: List<Topic>, alerts: List<Alert>) {
    val time = now()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Muted(alerts.filter { it.status == Status.MUTED }, topics)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile("Last 24 h", history.count { time - it.time < DAY }, Modifier.weight(1f))
            Tile("Last 7 days", history.count { time - it.time < 7 * DAY }, Modifier.weight(1f))
            Tile("Urgent, 7 days", history.count { time - it.time < 7 * DAY && it.priority >= 4 }, Modifier.weight(1f))
        }
        ResponseTimes(alerts.filter { !it.uncounted && time - it.openedAt < 7 * DAY && it.topicId != OWN_TOPIC }, canAck = topics.any { it.ackTopic.isNotEmpty() })
        Activity(history, time)
        val perTopic = topics.map { topic ->
            topic to history.count { it.topicId == topic.id && time - it.time < 7 * DAY }
        }.filter { it.second > 0 }.sortedByDescending { it.second }
        if (perTopic.isNotEmpty()) Panel(Modifier.fillMaxWidth()) {
            Text("Topics, 7 days", fontWeight = FontWeight.SemiBold)
            perTopic.forEach { (topic, count) ->
                Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(topic.shownName, Modifier.width(96.dp), maxLines = 1, color = Muted)
                    Box(Modifier.weight(1f)) {
                        Box(
                            Modifier.fillMaxWidth(count.toFloat() / perTopic.first().second).height(10.dp)
                                .clip(RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp)).background(Accent),
                        )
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
                Text("${muted.size} muted", fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Text(
                    if (forever == 0) "all come back" else "$forever forever",
                    style = MaterialTheme.typography.labelMedium,
                    color = Muted,
                )
            }
            if (next != null) Column(horizontalAlignment = Alignment.End) {
                Text(countdown(next.mutedUntil - time), fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Text("until it rings again", style = MaterialTheme.typography.labelMedium, color = Muted)
            }
        }
        if (!open) Text(
            (next?.let { "${it.title} • " } ?: "") + "tap to show all",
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
                            if (alert.mutedUntil == FOREVER) "forever" else "rings in " + countdown(alert.mutedUntil - time),
                        ).joinToString(" • "),
                        style = MaterialTheme.typography.labelMedium,
                        color = Muted,
                    )
                }
                Box {
                    var menu by remember { mutableStateOf(false) }
                    TextButton(onClick = { menu = true }) { Text("Mute") }
                    MuteMenu(menu, onDismiss = { menu = false }) { Alerts.mute(context, alert.key, it) }
                }
                TextButton(onClick = { Alerts.done(context, alert.key) }) { Text("Close") }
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
        listOfNotNull(("Avg. time to ack" to acked).takeIf { canAck }, "Avg. time to close" to closed).forEach { (label, times) ->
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
private fun Activity(history: List<Event>, time: Long) {
    var week by remember { mutableStateOf(false) }
    var picked by remember(week) { mutableStateOf<Int?>(null) }
    val slots = if (week) 7 else 24
    val width = if (week) DAY else HOUR
    val counts = IntArray(slots)
    history.forEach {
        val age = (time - it.time).coerceAtLeast(0) / width
        if (age < slots) counts[slots - 1 - age.toInt()]++
    }
    val max = counts.max().coerceAtLeast(1)
    val format = SimpleDateFormat(if (week) "EEE d" else "HH:mm", Locale.US)
    fun start(index: Int) = format.format(Date(time - (slots - index) * width))

    Panel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Activity", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            FilterChip(selected = !week, onClick = { week = false }, label = { Text("24 h") })
            FilterChip(selected = week, onClick = { week = true }, label = { Text("7 days") })
        }
        Text(
            picked?.let { "${counts[it]} alerts from ${start(it)}" } ?: "Peak: ${counts.max()} per ${if (week) "day" else "hour"}",
            style = MaterialTheme.typography.labelMedium,
            color = Muted,
        )
        Row(Modifier.fillMaxWidth().height(96.dp).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            counts.forEachIndexed { index, count ->
                Box(
                    Modifier.weight(1f).fillMaxHeight().clickable { picked = index },
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    if (count > 0) Box(
                        Modifier.fillMaxWidth().fillMaxHeight(count.toFloat() / max)
                            .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                            .background(if (picked == index) Color.White else Accent),
                    )
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Text(start(0), Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = Muted)
            Text("now", style = MaterialTheme.typography.labelSmall, color = Muted)
        }
    }
}
