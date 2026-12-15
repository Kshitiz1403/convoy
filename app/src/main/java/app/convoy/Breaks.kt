package app.convoy

import kotlin.math.roundToInt

/** Reminders to take a break: how often, and how to say how long it's been. [RideRecorder] keeps the time, [AlertEngine] decides. */
object BreakText {
    /** Minutes to choose from in Settings. */
    val CHOICES = listOf(60, 90, 120, 180)
    const val DEFAULT_MIN = 120

    /** "2 h", "1½ h": to the nearest half hour. */
    fun hours(ms: Long): String {
        val halves = halves(ms)
        return when {
            halves == 1 -> "½ h"
            halves % 2 == 0 -> "${halves / 2} h"
            else -> "${halves / 2}½ h"
        }
    }

    /** "2 hours", "one and a half hours" */
    fun spoken(ms: Long): String {
        val halves = halves(ms)
        return when {
            halves == 1 -> "half an hour"
            halves == 2 -> "an hour"
            halves % 2 == 0 -> "${halves / 2} hours"
            halves == 3 -> "one and a half hours"
            else -> "${halves / 2} and a half hours"
        }
    }

    private fun halves(ms: Long) = (ms / (30 * 60_000.0)).roundToInt().coerceAtLeast(1)
}
