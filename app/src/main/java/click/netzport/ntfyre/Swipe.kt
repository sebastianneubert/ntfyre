package click.netzport.ntfyre

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val FLICK = 800f // pixels per second

class SwipeAction(val label: String, val icon: Int, val color: Color, val run: () -> Unit)

/** A card that can be swiped right or left to act on it. */
@Composable
fun Swipeable(right: SwipeAction?, left: SwipeAction?, content: @Composable () -> Unit) {
    val offset = remember { Animatable(0f) }
    var width by remember { mutableIntStateOf(1) }
    val scope = rememberCoroutineScope()
    val drag = rememberDraggableState { delta ->
        scope.launch {
            val min = if (left == null) 0f else -width.toFloat()
            val max = if (right == null) 0f else width.toFloat()
            offset.snapTo((offset.value + delta).coerceIn(min, max))
        }
    }
    Box(
        Modifier.onSizeChanged { width = it.width }.draggable(drag, Orientation.Horizontal, onDragStopped = { velocity ->
            // A quarter of the card, or a flick, so that scrolling does not act by accident.
            val x = offset.value
            val action = when {
                x > width / 4f || (x > width / 12f && velocity > FLICK) -> right
                x < -width / 4f || (x < -width / 12f && velocity < -FLICK) -> left
                else -> null
            }
            action?.run?.invoke()
            scope.launch { offset.animateTo(0f) }
        }),
    ) {
        val action = if (offset.value > 0) right else if (offset.value < 0) left else null
        if (action != null) Row(
            Modifier.matchParentSize().clip(RoundedCornerShape(24.dp)).background(action.color).padding(horizontal = 24.dp),
            horizontalArrangement = if (offset.value > 0) Arrangement.Start else Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(action.icon), null, tint = Color.White)
            Text(action.label, Modifier.padding(start = 8.dp), color = Color.White, fontWeight = FontWeight.Bold)
        }
        Box(Modifier.offset { IntOffset(offset.value.roundToInt(), 0) }) { content() }
    }
}
