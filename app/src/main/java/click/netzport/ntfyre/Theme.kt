package click.netzport.ntfyre

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color

val Ink = Color(0xFF0F1117)
val Panel = Color(0xFF1B1E28)
val Line = Color(0x1FFFFFFF)
val Muted = Color(0xFF9AA1B5)
val Accent = Color(0xFF5B8CFF)

/** How strong the color of a topic is for each priority, from min (1) to urgent (5). */
val priorityShades = listOf(0.25f, 0.4f, 0.6f, 0.8f, 1f)
val priorityNames = listOf(R.string.priority_min, R.string.priority_low, R.string.priority_normal, R.string.priority_high, R.string.priority_urgent)

/** Someone is taking care of it. */
val InProgress = Color(0xFF7C3AED)

val Scheme = darkColorScheme(
    primary = Accent,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF233457),
    onPrimaryContainer = Color.White,
    secondaryContainer = Color(0xFF233457),
    background = Ink,
    onBackground = Color(0xFFEEF0F6),
    surface = Panel,
    onSurface = Color(0xFFEEF0F6),
    onSurfaceVariant = Muted,
    surfaceContainerLow = Panel,
    surfaceContainer = Panel,
    surfaceContainerHigh = Color(0xFF232734),
    surfaceContainerHighest = Color(0xFF2B3040),
)

/** The soft circles behind every screen. */
@Composable
fun Backdrop() {
    Canvas(Modifier.fillMaxSize()) {
        val circles = listOf(
            Triple(0.95f, 0.14f, 0.34f), Triple(0.05f, 0.40f, 0.20f),
            Triple(0.22f, 0.76f, 0.19f), Triple(0.92f, 0.84f, 0.42f),
        )
        circles.forEach { (x, y, r) ->
            drawCircle(Color.White.copy(alpha = 0.025f), size.width * r, Offset(size.width * x, size.height * y))
        }
    }
}
