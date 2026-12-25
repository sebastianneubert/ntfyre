package click.netzport.ntfyre

import android.content.Context
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/** Where the user is told about a new release: asked once a day, and only if the user switched it on. */
object Updates {
    private const val LATEST = "https://api.github.com/repos/sebastianneubert/ntfyre/releases/latest"

    /** Where the versions can be had; the page says how, F-Droid or the APK. */
    const val PAGE = "https://sebastianneubert.github.io/ntfyre/"

    const val EVERY_MILLIS = 24 * 3_600_000L

    /** After a failure the next try comes sooner than tomorrow. */
    const val RETRY_MILLIS = 3_600_000L

    private val running = AtomicBoolean(false)

    /** Also if the clock was set back since: the last check would lie in the future for as long. */
    fun due(state: State, now: Long) =
        state.checkUpdates && (now < state.updateCheckedAt || now - state.updateCheckedAt >= EVERY_MILLIS)

    fun versionOf(context: Context) = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

    /** Asks for the latest release, off the main thread, at most one at a time. Does nothing if the check is off. */
    fun check(context: Context) {
        val app = context.applicationContext
        if (!Store.state.value.checkUpdates || !running.compareAndSet(false, true)) return
        Background.scope.launch {
            try {
                val tag = latestTag()
                val now = Clock.now()
                Store.update(app) {
                    if (!it.checkUpdates) it
                    else if (tag == null) it.copy(updateCheckedAt = now - EVERY_MILLIS + RETRY_MILLIS)
                    else it.copy(newVersion = newerVersion(tag, versionOf(app)).orEmpty(), updateCheckedAt = now)
                }
            } finally {
                running.set(false)
            }
        }
    }

    /** The tag of the latest release, or null if it cannot be read. Nothing is sent but the request itself. */
    private fun latestTag(): String? = runCatching {
        val connection = Http.open(URL(LATEST), setup = {
            it.connectTimeout = 15_000
            it.readTimeout = 15_000
            it.setRequestProperty("Accept", "application/vnd.github+json")
            it.setRequestProperty("User-Agent", "Ntfyre")
        })
        try {
            if (connection.responseCode != 200) null
            else JSONObject(connection.inputStream.bufferedReader().use { it.readText() }).optString("tag_name").takeIf { it.isNotEmpty() }
        } finally {
            connection.disconnect()
        }
    }.getOrNull()
}

private val versionNumbers = Regex("""^v?(\d{1,9})\.(\d{1,9})\.(\d{1,9})""")

private fun numbers(version: String) = versionNumbers.find(version)?.destructured?.toList()?.map { it.toLong() }

/**
 * The version to tell the user about, or null. Compared with the [installed] one again, which may have caught
 * up since the last check: right after an update the notice must be gone.
 */
fun State.newsOver(installed: String): String? =
    newerVersion(newVersion, installed)?.takeIf { checkUpdates && it != updateDismissed }

/** [tag] without its "v", if it names a version later than [current]; a development build counts by its numbers. */
fun newerVersion(tag: String, current: String): String? {
    val latest = numbers(tag) ?: return null
    val now = numbers(current) ?: return null
    val later = latest.zip(now).firstOrNull { (a, b) -> a != b }?.let { (a, b) -> a > b } ?: false
    return tag.removePrefix("v").takeIf { later }
}
