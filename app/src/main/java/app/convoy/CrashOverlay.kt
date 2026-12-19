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
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.toColorInt

/**
 * The crash countdown drawn over other apps (Google Maps in front), with an I'm OK button big enough
 * for gloves. Uses the same "display over other apps" permission as the floating HALT button; without
 * it, the notification and the alarm are still there.
 */
@SuppressLint("SetTextI18n") // English-only app, like its other screens
class CrashOverlay(private val ctx: Context, private val onOk: () -> Unit, private val onSosNow: () -> Unit) {
    private val wm = ctx.getSystemService(WindowManager::class.java)
    private val density = ctx.resources.displayMetrics.density
    private var root: LinearLayout? = null
    private var countdown: TextView? = null

    private val geist = runCatching { ResourcesCompat.getFont(ctx, R.font.geist) }.getOrNull()?.let { Typeface.create(it, Typeface.BOLD) } ?: Typeface.DEFAULT_BOLD
    private val red = "#D3221A".toColorInt()

    private fun dp(v: Int) = (v * density).toInt()

    fun show(secondsLeft: Int) {
        if (root == null && !add()) return
        countdown?.text = "$secondsLeft seconds to an SOS to your group"
    }

    fun hide() {
        root?.let { bestEffort { wm.removeView(it) } }
        root = null
        countdown = null
    }

    private fun add(): Boolean {
        if (!Settings.canDrawOverlays(ctx)) return false
        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(24), dp(24), dp(16))
            background = GradientDrawable().apply {
                setColor(red)
                cornerRadius = 28 * density
            }
            elevation = 12 * density
        }
        panel.addView(TextView(ctx).apply {
            text = "Crash detected"
            setTextColor(Color.WHITE)
            textSize = 26f
            typeface = geist
            gravity = Gravity.CENTER
        })
        val left = TextView(ctx).apply {
            setTextColor(Color.WHITE)
            textSize = 17f
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(18))
        }
        panel.addView(left)
        panel.addView(Button(ctx).apply {
            text = "I'm OK"
            isAllCaps = false
            textSize = 26f
            typeface = geist
            setTextColor(red)
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = 22 * density
            }
            setOnClickListener { onOk() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(88)))
        panel.addView(Button(ctx).apply {
            text = "Send SOS now"
            isAllCaps = false
            textSize = 15f
            setTextColor(Color.WHITE)
            background = null
            setOnClickListener { onSosNow() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(52)).apply { topMargin = dp(8) })

        val params = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.CENTER
            horizontalMargin = 0.04f
        }
        return try {
            wm.addView(panel, params)
            root = panel
            countdown = left
            true
        } catch (e: Exception) {
            Log.w("Convoy", "couldn't show the crash countdown", e)
            false
        }
    }
}
