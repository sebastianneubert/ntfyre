package click.netzport.ntfyre

import android.content.Context
import android.content.Intent
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * What the connections and alarms did, to be read after a case that has no obvious reason: the
 * log of Android is gone by then. Never holds passwords, tokens or texts of messages.
 */
object History {
    private const val MAX = 500

    /** One thread, so that the entries keep their order and nobody waits for the disk. */
    private val writer = Executors.newSingleThreadExecutor()

    private fun file(context: Context) = File(context.filesDir, "history.txt")

    fun add(context: Context, entry: String) {
        val file = file(context.applicationContext)
        val now = Clock.now()
        writer.execute {
            val time = SimpleDateFormat("MM-dd HH:mm:ss", Locale.ROOT).format(Date(now))
            quietly { file.writeText(appended(read(file), "$time $entry", MAX).joinToString("\n")) }
        }
    }

    fun clear(context: Context) {
        val file = file(context.applicationContext)
        writer.execute { file.delete() }
    }

    private fun read(file: File) = if (file.exists()) file.readLines() else emptyList()

    /** Opens the share sheet with everything that is kept. */
    fun share(context: Context) {
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
        // Behind what is still waiting to be written.
        val lines = writer.submit<List<String>> { read(file(context)) }.get()
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, (listOf("Ntfyre $version") + lines).joinToString("\n"))
        context.startActivity(Intent.createChooser(send, null))
    }
}

/** [lines] with [line] at the end, without the oldest ones beyond [max]. An entry is one line. */
fun appended(lines: List<String>, line: String, max: Int) = (lines + line.replace('\n', ' ')).takeLast(max)
