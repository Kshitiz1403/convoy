package app.convoy

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Hold, talk, let go. Sliding the finger well away from it first means never mind. */
@Composable
internal fun TalkButton(
    talking: Boolean, onPress: () -> Unit, onAway: (Boolean) -> Unit, onRelease: (send: Boolean) -> Unit, modifier: Modifier = Modifier,
) {
    val press by rememberUpdatedState(onPress)
    val away by rememberUpdatedState(onAway)
    val release by rememberUpdatedState(onRelease)
    val haptics = LocalHapticFeedback.current
    val signals = LocalSignals.current
    Surface(
        shape = MaterialTheme.shapes.large,
        color = if (talking) signals.halt else MaterialTheme.colorScheme.primary,
        contentColor = if (talking) signals.onHalt else MaterialTheme.colorScheme.onPrimary,
        shadowElevation = 2.dp,
        modifier = modifier.testTag("talk").pointerInput(Unit) {
            val far = 96.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                var gone = false
                var letGo = false
                press()
                try {
                    while (!letGo) {
                        val finger = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        // Lifted, but already dealt with: that's Android taking the touch away (a call coming in), not the rider.
                        if (!finger.pressed && finger.isConsumed) break
                        finger.consume()
                        val isFar = (finger.position - down.position).getDistance() > far
                        if (isFar != gone) {
                            gone = isFar
                            away(gone)
                        }
                        letGo = !finger.pressed
                    }
                } finally {
                    release(letGo && !gone)
                }
            }
        },
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(painterResource(Ic.talk), "Hold to talk", modifier = Modifier.size(32.dp))
            Text("Hold", style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

/** Over the panel while the button is held: who hears it, how long there is, and how to send it or not. */
@Composable
internal fun TalkPanel(
    state: TalkState,
    /** Who will hear it, and who's riding but won't. */
    hearing: List<String>, deaf: List<String>,
    away: Boolean,
    /** Of what it covers. */
    minHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val signals = LocalSignals.current
    val since = (state as? TalkState.Talking)?.since
    val ms by produceState(0L, since) {
        while (since != null) {
            value = SystemClock.elapsedRealtime() - since
            withFrameNanos {}
        }
    }
    val (color, onColor) = when {
        away -> MaterialTheme.colorScheme.surfaceContainerHighest to MaterialTheme.colorScheme.onSurface
        else -> signals.halt to signals.onHalt
    }
    Surface(
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), color = color, contentColor = onColor, shadowElevation = 12.dp,
        modifier = modifier.fillMaxWidth().testTag("talking"),
    ) {
        Column(
            Modifier.heightIn(min = minHeight).navigationBarsPadding().padding(horizontal = 24.dp, vertical = 28.dp),
            // At the top: the finger is on the button, further down.
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                when {
                    away -> "Let go to cancel"
                    since == null -> "Wait for the beep…"
                    else -> TalkRules.clock(ms)
                },
                style = if (since != null && !away) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineSmall,
            )
            LinearProgressIndicator(
                progress = { if (since == null) 0f else (ms.toFloat() / TalkRules.MAX_MS).coerceIn(0f, 1f) },
                color = onColor, trackColor = onColor.copy(alpha = 0.3f), drawStopIndicator = {},
                modifier = Modifier.fillMaxWidth().height(6.dp),
            )
            Text(
                if (hearing.isEmpty()) "No one can hear this yet" else "Talking to ${StopText.names(hearing)}",
                style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (deaf.isNotEmpty()) {
                Text(
                    "Not ${StopText.names(deaf)}: turned off, or an older Convoy", style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                if (away) "Slide back to go on talking" else "Let go to send it. Slide away to cancel.",
                style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
            )
        }
    }
}

/** Something a friend said, for a few minutes after it was played: to hear it again. */
@Composable
internal fun SaidCard(s: Said, color: Color, now: Long, onPlay: () -> Unit, onDismiss: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.large, color = colors.secondaryContainer, contentColor = colors.onSecondaryContainer, shadowElevation = 4.dp,
        modifier = Modifier.fillMaxWidth().testTag("said_card"),
    ) {
        Row(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(contentAlignment = Alignment.BottomEnd) {
                Avatar(s.name, color, 40.dp)
                Box(Modifier.size(18.dp).background(colors.secondary, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(painterResource(Ic.talk), null, tint = colors.onSecondary, modifier = Modifier.size(12.dp))
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(s.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Said ${TalkRules.clock(s.ms.coerceAtLeast(1_000))} · ${Geo.ago(now - s.sentAt)} ago", style = MaterialTheme.typography.bodySmall)
            }
            FilledTonalButton(onClick = onPlay, modifier = Modifier.height(48.dp).testTag("said_play")) {
                Icon(painterResource(Ic.start), null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Text("Again")
            }
            IconButton(onClick = onDismiss, modifier = Modifier.testTag("said_dismiss")) { Icon(painterResource(Ic.close), "Dismiss") }
        }
    }
}
