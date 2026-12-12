package app.convoy

import android.app.Application
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioManager.STREAM_ALARM
import android.media.AudioManager.STREAM_MUSIC
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowTextToSpeech
import java.util.concurrent.TimeUnit

/** A halt is heard whatever the volume is set to, and the rider's volumes come back afterwards. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class LoudnessTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val audio = context.getSystemService(AudioManager::class.java)
    private val loudness = Loudness(audio)

    private val media get() = audio.getStreamVolume(STREAM_MUSIC)
    private val alarm get() = audio.getStreamVolume(STREAM_ALARM)

    private fun set(media: Int, alarm: Int) {
        audio.setStreamVolume(STREAM_MUSIC, media, 0)
        audio.setStreamVolume(STREAM_ALARM, alarm, 0)
    }

    private fun connect(type: Int) =
        shadowOf(audio).setOutputDevices(listOf(AudioDeviceInfoBuilder.newBuilder().setType(type).build()))

    @Before fun noHeadset() {
        connect(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
    }

    @Test fun `from the phone's speaker - all the way up, then back`() {
        set(media = 0, alarm = 1)
        loudness.raise()
        assertEquals(15 to 7, media to alarm)
        loudness.restore()
        assertEquals(0 to 1, media to alarm)
    }

    @Test fun `in a helmet headset - loud enough, not full blast`() {
        connect(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        set(media = 2, alarm = 1)
        loudness.raise()
        assertEquals(9 to 5, media to alarm)
        loudness.restore()
        assertEquals(2 to 1, media to alarm)
    }

    @Test fun `never turns down`() {
        connect(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        set(media = 13, alarm = 7)
        loudness.raise()
        assertEquals(13 to 7, media to alarm)
        loudness.restore()
        assertEquals(13 to 7, media to alarm)
    }

    @Test fun `a volume the rider changes meanwhile stays`() {
        set(media = 3, alarm = 4)
        loudness.raise()
        audio.setStreamVolume(STREAM_MUSIC, 11, 0)
        loudness.restore()
        assertEquals(11 to 4, media to alarm)
    }

    @Test fun `a second alarm during the first still goes back to the rider's own volume`() {
        set(media = 3, alarm = 4)
        loudness.raise()
        loudness.raise()
        loudness.restore()
        assertEquals(3 to 4, media to alarm)
    }

    // --- in Alerts ---

    private fun pass(ms: Long) = ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)

    private fun alerts(turnUp: () -> Boolean = { true }) = Alerts(context, turnUp).also {
        shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).onInitListener.onInit(0)
        pass(10)
    }

    @Test fun `a halt is loud from the tone to the end of the sentence, then not`() {
        set(media = 0, alarm = 1)
        val alerts = alerts()
        alerts.alarm("Halt! Ravi needs fuel.", urgent = false)
        pass(500)
        assertEquals("tone", 15 to 7, media to alarm)
        pass(1_400)
        assertEquals("still loud just before speaking", 15 to 7, media to alarm)
        pass(5_000)
        assertEquals("Halt! Ravi needs fuel.", shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).lastSpokenText)
        assertEquals("afterwards", 0 to 1, media to alarm)
        alerts.shutdown()
    }

    @Test fun `ending the ride mid-alarm puts the volume back`() {
        set(media = 2, alarm = 3)
        val alerts = alerts()
        alerts.alarm("Halt!", urgent = true)
        pass(1_000)
        assertEquals(15 to 7, media to alarm)
        alerts.shutdown()
        assertEquals(2 to 3, media to alarm)
    }

    @Test fun `switched off in Settings - a halt still speaks, at the rider's own volume`() {
        set(media = 2, alarm = 3)
        val alerts = alerts(turnUp = { false })
        alerts.alarm("Halt! Ravi needs fuel.", urgent = false)
        repeat(40) {
            pass(100)
            assertEquals(2 to 3, media to alarm)
        }
        assertEquals("Halt! Ravi needs fuel.", shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).lastSpokenText)
        alerts.shutdown()
    }

    @Test fun `switched off in the middle of an alarm - the volume still comes back`() {
        set(media = 2, alarm = 3)
        var on = true
        val alerts = alerts(turnUp = { on })
        alerts.alarm("Halt!", urgent = false)
        pass(1_000)
        on = false
        pass(6_000)
        assertEquals(2 to 3, media to alarm)
        alerts.shutdown()
    }

    @Test fun `ordinary messages keep the rider's volume`() {
        set(media = 2, alarm = 3)
        val alerts = alerts()
        alerts.chime("Ravi: police. 800 meters ahead of you.")
        alerts.say("Ravi got it.")
        repeat(20) {
            pass(100)
            assertEquals(2 to 3, media to alarm)
        }
        alerts.shutdown()
    }

    @Test fun `the halt countdown is loud until it's over`() {
        set(media = 1, alarm = 3)
        val alerts = alerts()
        alerts.countdown("Calling a halt in 5 seconds. Press play to cancel.")
        pass(4_000)
        assertTrue("still counting, though the sentence is over", media == 15)
        alerts.countdownOver()
        pass(1_000)
        assertEquals(1 to 3, media to alarm)
        alerts.shutdown()
    }
}
