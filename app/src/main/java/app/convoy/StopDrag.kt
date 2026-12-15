package app.convoy

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Dragging one row of a list to another place among the others. The row follows the finger; once it's half over a
 * neighbour, the two change places ([move]) and the neighbour slides out of the way. Near the top or bottom the
 * list scrolls along.
 */
@Stable
internal class RowDrag(private val list: LazyListState, private val scope: CoroutineScope) {
    /** The row that's up, also while it settles into its new place. */
    var id by mutableStateOf<String?>(null)
        private set

    /** False once it has been let go. */
    var held by mutableStateOf(false)
        private set

    /** Where its top edge is, in the list's own coordinates. */
    private var top by mutableFloatStateOf(0f)
    private var settling: Job? = null

    private fun row(id: String): LazyListItemInfo? = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id }

    fun lift(id: String) {
        val row = row(id) ?: return
        settling?.cancel()
        this.id = id
        top = row.offset.toFloat()
        held = true
    }

    fun by(dy: Float) {
        if (held) top += dy
    }

    /** How far to draw this row from where the list has it. */
    fun shift(id: String): Float = if (id == this.id) row(id)?.let { top - it.offset } ?: 0f else 0f

    /** Let go: it slides the rest of the way. */
    fun drop() {
        if (!held) return
        held = false
        val id = id ?: return
        settling = scope.launch {
            val rest = Animatable(shift(id))
            rest.animateTo(0f, tween(SETTLE_MS)) { row(id)?.let { top = it.offset + value } }
            this@RowDrag.id = null
        }
    }

    /** The row is gone, or it isn't ours to move any more. */
    fun cancel() {
        settling?.cancel()
        held = false
        id = null
    }

    /**
     * Runs while a row is held, frame by frame: makes it change places with the row it's over, and scrolls at the edges.
     *
     * @param neighbour the row before (-1) or after (1) this one, if the two may change places
     */
    suspend fun follow(edge: Float, neighbour: (String, Int) -> String?, move: (String, Int) -> Unit) {
        while (held) {
            withFrameNanos {}
            val id = id ?: return
            val me = row(id) ?: continue
            val view = list.layoutInfo
            top = top.coerceIn(view.viewportStartOffset.toFloat(), maxOf(view.viewportEndOffset - me.size, view.viewportStartOffset).toFloat())
            val before = neighbour(id, -1)?.let(::row)
            val after = neighbour(id, 1)?.let(::row)
            val by = when {
                before != null && top < before.offset + before.size / 2f -> -1
                after != null && top + me.size > after.offset + after.size / 2f -> 1
                else -> 0
            }
            if (by != 0) {
                // The list keeps its first row in place, and would scroll along if that's one of the two.
                list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
                move(id, by)
            }
            val over = when {
                top < view.viewportStartOffset + edge -> top - view.viewportStartOffset - edge
                top + me.size > view.viewportEndOffset - edge -> top + me.size - view.viewportEndOffset + edge
                else -> 0f
            }
            if (over != 0f) list.scrollBy(over * SCROLL_SHARE)
        }
    }

    private companion object {
        const val SETTLE_MS = 180
        /** Of how far it's into the edge, per frame. */
        const val SCROLL_SHARE = 0.12f
    }
}

@Composable
internal fun rememberRowDrag(list: LazyListState, neighbour: (String, Int) -> String?, move: (String, Int) -> Unit): RowDrag {
    val scope = rememberCoroutineScope()
    val drag = remember(list) { RowDrag(list, scope) }
    val edge = with(LocalDensity.current) { 48.dp.toPx() }
    val neighbourNow by rememberUpdatedState(neighbour)
    val moveNow by rememberUpdatedState(move)
    LaunchedEffect(drag.held) { if (drag.held) drag.follow(edge, { id, by -> neighbourNow(id, by) }, { id, by -> moveNow(id, by) }) }
    return drag
}
