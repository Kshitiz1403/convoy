package app.convoy

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.TextView
import androidx.core.content.ContextCompat
import kotlin.math.abs

/**
 * A round red HALT button floating over other apps (i.e. over Google Maps navigation).
 * Press and hold to call a halt; tap to open Convoy; drag to move it.
 */
class HaltBubble(
    private val ctx: Context,
    private val onHalt: () -> Unit,
    private val onOpen: () -> Unit,
) {
    private companion object {
        const val HOLD_MS = 700L
        const val IDLE = "HALT"
    }

    private val wm = ctx.getSystemService(WindowManager::class.java)
    private val density = ctx.resources.displayMetrics.density
    private val size = (78 * density).toInt()
    private var view: TextView? = null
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
            text = IDLE
            setTextColor(Color.WHITE)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            letterSpacing = 0.1f
            // Raised hand above the label, same icon as the in-app HALT button.
            val hand = ContextCompat.getDrawable(ctx, Ic.halt)?.mutate()?.apply {
                setTint(Color.WHITE)
                val px = (30 * density).toInt()
                setBounds(0, 0, px, px)
            }
            setCompoundDrawables(null, hand, null, null)
            compoundDrawablePadding = (1 * density).toInt()
            setPadding(0, (10 * density).toInt(), 0, (8 * density).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#D32F2F"))
                setStroke((3 * density).toInt(), Color.WHITE)
            }
            elevation = 8 * density
        }
        attachTouch(v)
        try {
            wm.addView(v, params)
            view = v
        } catch (e: Exception) {
            Log.w("Convoy", "couldn't show halt bubble", e)
        }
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
        val longPress = Runnable {
            fired = true
            v.text = "SENT"
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            onHalt()
            v.postDelayed({ v.text = IDLE }, 3000)
        }
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    startX = params.x; startY = params.y
                    dragging = false; fired = false
                    v.text = "HOLD"
                    v.postDelayed(longPress, HOLD_MS)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) {
                        dragging = true
                        v.removeCallbacks(longPress)
                        if (!fired) v.text = IDLE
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
                        v.text = IDLE
                        if (!dragging && e.actionMasked == MotionEvent.ACTION_UP) onOpen()
                    }
                }
            }
            true
        }
    }
}
