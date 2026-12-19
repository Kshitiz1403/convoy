package app.convoy

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import kotlin.math.abs

/**
 * A round red HALT button floating over other apps (i.e. over Google Maps navigation).
 * Press and hold to call a halt; tap to open Convoy; drag to move it. While a halt called from the
 * intercom counts down, it shows the seconds and a tap cancels.
 */
class HaltBubble(
    private val ctx: Context,
    private val onHalt: () -> Unit,
    private val onOpen: () -> Unit,
    private val onCancelCountdown: () -> Unit,
) {
    private companion object {
        const val HOLD_MS = 700L
        const val IDLE = "Halt"
    }

    private val wm = ctx.getSystemService(WindowManager::class.java)
    private val density = ctx.resources.displayMetrics.density
    private val size = (78 * density).toInt()
    private var view: TextView? = null
    private var secondsLeft: Int? = null
    private val params = WindowManager.LayoutParams(
        size, size,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = ctx.resources.displayMetrics.widthPixels - size - (12 * density).toInt()
        y = (200 * density).toInt()
    }

    fun show() {
        if (view != null || !Settings.canDrawOverlays(ctx)) return
        val v = TextView(ctx).apply {
            setTextColor(Color.WHITE)
            textSize = 20f
            typeface = runCatching { ResourcesCompat.getFont(ctx, R.font.geist) }.getOrNull()?.let { Typeface.create(it, Typeface.BOLD) } ?: Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            letterSpacing = -0.02f
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#E0291F"))
                setStroke((3 * density).toInt(), Color.WHITE)
            }
            elevation = 8 * density
        }
        render(v)
        attachTouch(v)
        try {
            wm.addView(v, params)
            view = v
        } catch (e: Exception) {
            Log.w("Convoy", "couldn't show halt bubble", e)
        }
    }

    /** Seconds left of a halt countdown, or null when there's none. */
    fun countdown(left: Int?) {
        if (left == secondsLeft) return
        secondsLeft = left
        view?.let(::render)
    }

    /** "Halt", or the seconds left over "Cancel". */
    private fun render(v: TextView) {
        val left = secondsLeft
        v.setPadding(0, 0, 0, if (left != null) (4 * density).toInt() else 0)
        v.text = if (left == null) IDLE else SpannableStringBuilder()
            .append("$left\n", RelativeSizeSpan(1.5f), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            .append("Cancel", RelativeSizeSpan(0.75f), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    fun hide() {
        view?.let { bestEffort { wm.removeView(it) } }
        view = null
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachTouch(v: TextView) {
        // Generous drag threshold: gloves and a vibrating handlebar make for shaky fingers.
        val slop = ViewConfiguration.get(ctx).scaledTouchSlop * 3
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        var fired = false
        var cancelling = false
        val longPress = Runnable {
            fired = true
            v.text = "SENT"
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            onHalt()
            v.postDelayed({ render(v) }, 3000)
        }
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    startX = params.x; startY = params.y
                    dragging = false; fired = false
                    cancelling = secondsLeft != null
                    if (!cancelling) {
                        v.text = "HOLD"
                        v.postDelayed(longPress, HOLD_MS)
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) {
                        dragging = true
                        v.removeCallbacks(longPress)
                        if (!fired) render(v)
                    }
                    if (dragging) {
                        params.x = startX + dx.toInt()
                        params.y = startY + dy.toInt()
                        bestEffort { wm.updateViewLayout(v, params) }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.removeCallbacks(longPress)
                    if (!fired) {
                        render(v)
                        if (!dragging && e.actionMasked == MotionEvent.ACTION_UP) {
                            if (cancelling) onCancelCountdown() else onOpen()
                        }
                    }
                }
            }
            true
        }
    }
}
