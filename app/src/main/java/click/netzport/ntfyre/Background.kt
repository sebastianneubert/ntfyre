package click.netzport.ntfyre

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Where short work off the main thread runs: one scope for the app, in which a failure stays with its own job. */
object Background {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
}
