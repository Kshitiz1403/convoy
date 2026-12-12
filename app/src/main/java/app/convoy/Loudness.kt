package app.convoy

import android.annotation.SuppressLint
import android.media.AudioDeviceInfo
import android.media.AudioManager
import kotlin.math.ceil

/**
 * Makes sure a halt is heard whatever the phone's volume is set to: turns it up for the alarm, and puts it
 * back afterwards. Both volumes matter: the alarm tone follows the alarm volume and speech the media
 * volume (which, for many Bluetooth headsets, is also the headset's own volume).
 *
 * It only ever turns up, and leaves alone anything the rider changes meanwhile.
 */
class Loudness(private val audio: AudioManager) {
    companion object {
        /**
         * In the rider's ears: loud enough over the wind, but no more. Android also refuses to go above about
         * two thirds for headphones without asking, and would show that question instead of turning up.
         */
        const val HEADSET = 0.6
        /** From the phone itself, on a handlebar: everything it has. */
        const val SPEAKER = 1.0

        fun target(now: Int, max: Int, headset: Boolean): Int =
            maxOf(now, ceil(max * (if (headset) HEADSET else SPEAKER)).toInt())

        @SuppressLint("InlinedApi") // plain numbers: an older phone just never reports the newer kinds
        private val HEADSETS = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_HEARING_AID,
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET,
        )
    }

    private class Raised(val stream: Int, val before: Int, val to: Int)

    private var raised = emptyList<Raised>()

    fun raise() {
        if (raised.isNotEmpty() || audio.isVolumeFixed) return
        val headset = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in HEADSETS }
        raised = listOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_ALARM).mapNotNull { stream ->
            val before = audio.getStreamVolume(stream)
            val to = target(before, audio.getStreamMaxVolume(stream), headset)
            if (to == before) return@mapNotNull null
            set(stream, to)
            Raised(stream, before, audio.getStreamVolume(stream))
        }
        for (r in raised) Diag.log("volume ${if (r.stream == AudioManager.STREAM_MUSIC) "media" else "alarm"}: ${r.before} to ${r.to} for an alarm")
    }

    fun restore() {
        for (r in raised) if (audio.getStreamVolume(r.stream) == r.to) set(r.stream, r.before)
        raised = emptyList()
    }

    private fun set(stream: Int, volume: Int) = try {
        audio.setStreamVolume(stream, volume, 0)
    } catch (_: SecurityException) {
        // Do Not Disturb doesn't allow it: the rider has silenced everything.
    }
}
