package com.pulseline.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

/** The cards on the Today screen, which can be put in any order. */
object TodayCards {
    const val BAND = "band"
    const val BP_ESTIMATE = "bp_estimate"
    const val BP_HISTORY = "bp_history"
    const val ACTIVITY = "activity"
    const val SLEEP = "sleep"
    const val PULSE = "pulse"
    const val HEART_RATE = "heart_rate"
    const val MEDICATIONS = "medications"

    val DEFAULT = listOf(BAND, BP_ESTIMATE, BP_HISTORY, ACTIVITY, SLEEP, PULSE, HEART_RATE, MEDICATIONS)

    fun title(key: String): String = when (key) {
        BAND -> "Band"
        BP_ESTIMATE -> "Blood pressure estimate"
        BP_HISTORY -> "Blood pressure history"
        ACTIVITY -> "Activity today"
        SLEEP -> "Sleep"
        PULSE -> "Latest pulse"
        HEART_RATE -> "Heart rate, last 24 hours"
        MEDICATIONS -> "Medications"
        else -> key
    }

    /**
     * The saved order made complete: unknown or repeated keys are dropped, and a card that isn't in
     * it (one added in a later version) goes after the card it follows by default.
     */
    fun resolve(saved: List<String>): List<String> {
        val out = saved.filter { it in DEFAULT }.distinct().toMutableList()
        if (out.isEmpty()) return DEFAULT
        DEFAULT.forEachIndexed { i, card ->
            if (card in out) return@forEachIndexed
            val before = DEFAULT.take(i).lastOrNull { it in out }
            out.add(if (before == null) 0 else out.indexOf(before) + 1, card)
        }
        return out
    }

    fun move(order: List<String>, from: Int, to: Int): List<String> {
        if (from !in order.indices || to !in order.indices || from == to) return order
        return order.toMutableList().apply { add(to, removeAt(from)) }
    }
}

/**
 * Calls [action] when the finger stays down and still for a long press. It only watches, so taps,
 * buttons and scrolling inside keep working.
 */
fun Modifier.onLongPress(action: () -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed || (change.position - down.position).getDistance() > viewConfiguration.touchSlop) break
            }
        }
        if (ended == null) action()
    }
}

private val ROW = 64.dp
private val GAP = 8.dp

/** Lists the Today cards by name so they can be dragged into a new order. */
@Composable
fun ArrangeCards(order: List<String>, onChange: (List<String>) -> Unit, onDone: () -> Unit) {
    var items by remember { mutableStateOf(order) }
    var dragging by remember { mutableStateOf<String?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val step = with(LocalDensity.current) { (ROW + GAP).toPx() }
    fun moveTo(list: List<String>) { items = list; onChange(list) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text("Arrange cards", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(4.dp))
        Text(
            "Drag a card by its handle, or use the arrows. The Today screen shows them in this order.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        items.forEachIndexed { i, card ->
            key(card) {
                val lifted = dragging == card
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (lifted) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                    shadowElevation = if (lifted) 6.dp else cardShadow(),
                    border = cardBorder(),
                    modifier = Modifier.fillMaxWidth().height(ROW).zIndex(if (lifted) 1f else 0f)
                        .graphicsLayer { translationY = if (lifted) offset else 0f },
                ) {
                    Row(Modifier.padding(start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.DragHandle, contentDescription = "Drag to move",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp).size(24.dp).pointerInput(Unit) {
                                fun done() { dragging = null; offset = 0f; onChange(items) }
                                detectDragGestures(
                                    onDragStart = { dragging = card; offset = 0f },
                                    onDragEnd = { done() },
                                    onDragCancel = { done() },
                                ) { change, amount ->
                                    change.consume()
                                    offset += amount.y
                                    val at = items.indexOf(card)
                                    if (offset > step / 2 && at < items.lastIndex) {
                                        items = TodayCards.move(items, at, at + 1); offset -= step
                                    } else if (offset < -step / 2 && at > 0) {
                                        items = TodayCards.move(items, at, at - 1); offset += step
                                    }
                                }
                            },
                        )
                        Text(TodayCards.title(card), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        IconButton(onClick = { moveTo(TodayCards.move(items, i, i - 1)) }, enabled = i > 0) {
                            Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Move ${TodayCards.title(card)} up")
                        }
                        IconButton(onClick = { moveTo(TodayCards.move(items, i, i + 1)) }, enabled = i < items.lastIndex) {
                            Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Move ${TodayCards.title(card)} down")
                        }
                    }
                }
                Spacer(Modifier.height(GAP))
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { moveTo(TodayCards.DEFAULT) }) { Text("Reset to default") }
            Spacer(Modifier.width(8.dp))
            Button(onClick = onDone) { Text("Done") }
        }
        Spacer(Modifier.height(8.dp))
    }
}
