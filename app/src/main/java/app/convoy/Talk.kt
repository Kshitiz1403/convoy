package app.convoy

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.os.Build
import android.os.SystemClock
import android.util.Base64
import androidx.core.content.ContextCompat
import com.google.firebase.database.ChildEventListener
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.Query
import com.google.firebase.database.ServerValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume

/*
 * Hold to talk: hold the button, say something, let go, and it plays in your friends' helmets, however far away they
 * are. Unlike a phone call nobody has to answer, and it gets through after a patch without signal.
 */

/** Something a friend said. The sound itself is a file on this phone, for as long as the ride lasts. */
data class Said(
    val id: String,
    val uid: String,
    val name: String,
    /** When they let go of the button (server clock). */
    val sentAt: Long,
    /** How long it is. */
    val ms: Long,
)

/** What to do with what a friend said. Pure logic, unit-tested. */
object TalkRules {
    /** Longer would be a phone call. */
    const val MAX_MS = 20_000L
    /** Shorter was a tap, not a hold. */
    const val MIN_MS = 700L
    /** From a patch without signal it can come late. Later than this nobody is waiting for it any more. */
    const val FRESH_MS = 10 * 60_000L
    /** On the map, to play again: wind and traffic get in the way. */
    const val VISIBLE_MS = 3 * 60_000L
    /** About 24 kbit/s for [MAX_MS], as text. The database refuses more. */
    const val MAX_CHARS = 200_000

    /** Whether to play it now. Not my own, and not what was said before I was riding. */
    fun plays(s: Said, myId: String?, ridingSince: Long, now: Long): Boolean =
        s.uid != myId && now - s.sentAt < FRESH_MS && s.sentAt >= ridingSince - AlertEngine.GRACE_MS

    /** "Ravi:", so it's clear who is talking; or when, if it took a while to get here. */
    fun intro(s: Said, now: Long): String {
        val min = (now - s.sentAt) / 60_000
        return if (min < 1) "${s.name}:" else "${s.name}, ${if (min == 1L) "a minute" else "$min minutes"} ago:"
    }

    /** Who hears what I say now, and who's riding but doesn't: they've turned it off, or have an older Convoy. By name. */
    fun hearing(riders: Collection<Rider>, myId: String?): Pair<List<String>, List<String>> {
        val (yes, no) = riders.filter { it.uid != myId && it.riding }.sortedBy { it.name }.partition { it.talk }
        return yes.map { it.name } to no.map { it.name }
    }

    /** "0:07" */
    fun clock(ms: Long): String = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)

    /** The ones of mine on the server that can go: nobody will play them any more. By id, with when they were sent. */
    fun old(mine: Map<String, Long>, now: Long): Set<String> = mine.filterValues { now - it > FRESH_MS }.keys
}

sealed interface TalkState {
    data object Idle : TalkState
    /** The helmet's microphone takes a moment: talk after the beep. */
    data object GettingReady : TalkState
    /** [since]: by [SystemClock.elapsedRealtime]. */
    data class Talking(val since: Long) : TalkState
}

/** What's being said and heard during a ride. Everything runs on the main thread. Nothing that's said is ever logged. */
object Talk {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow<TalkState>(TalkState.Idle)
    val state: StateFlow<TalkState> = _state.asStateFlow()
    /** What friends said lately, newest first. */
    private val _heard = MutableStateFlow<List<Said>>(emptyList())
    val heard: StateFlow<List<Said>> = _heard.asStateFlow()

    /** To play, one after the other: the ride service does. */
    class Voice(val intro: String?, val file: File)
    var voices = Channel<Voice>(Channel.UNLIMITED)
        private set

    /** Mine is on its way (true) or waiting for signal (false). Set by the ride service, to say so. */
    var onSent: ((online: Boolean) -> Unit)? = null

    private var recorder: TalkRecorder? = null
    private var holding: Job? = null
    private var listening: Pair<Query, ChildEventListener>? = null
    private var dir: File? = null

    fun allowed(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    // --- talking ---

    /** The button is held down. */
    fun press(context: Context) {
        if (_state.value != TalkState.Idle || !Ride.rideActive.value || !allowed(context)) return
        val folder = dir ?: return
        val r = TalkRecorder(context.applicationContext, File(folder, "mine.m4a"))
        recorder = r
        _state.value = TalkState.GettingReady
        holding = scope.launch {
            if (!r.start()) {
                release(send = false)
                return@launch
            }
            _state.value = TalkState.Talking(SystemClock.elapsedRealtime())
            delay(TalkRules.MAX_MS)
            release(send = true) // long enough: it goes, also with the button still held
        }
    }

    /** The button is let go. [send] false: never mind. */
    fun release(send: Boolean) {
        val r = recorder ?: return
        recorder = null
        val since = (_state.value as? TalkState.Talking)?.since
        holding?.cancel()
        holding = null
        val file = r.stop()
        _state.value = TalkState.Idle
        val ms = since?.let { SystemClock.elapsedRealtime() - it } ?: 0
        if (!send || file == null || ms < TalkRules.MIN_MS) return
        send(file, ms.coerceAtMost(TalkRules.MAX_MS))
    }

    private fun send(file: File, ms: Long) {
        val me = Ride.uid.value ?: return
        val code = Ride.groupCode.value ?: return
        val audio = runCatching { Base64.encodeToString(file.readBytes(), Base64.NO_WRAP) }.getOrNull()
        file.delete()
        if (audio.isNullOrEmpty() || audio.length > TalkRules.MAX_CHARS) return
        val now = Ride.now()
        val ref = talk(code).push()
        ref.setValue(
            mapOf("uid" to me, "name" to Ride.prefs.name.take(40), "ts" to ServerValue.TIMESTAMP, "sentAt" to now, "ms" to ms, "audio" to audio)
        ).addOnFailureListener { Diag.error("a voice message was refused", it) }
        Ride.prefs.talkSent += ref.key.orEmpty() to now
        Usage.count(Use.TALK)
        Diag.log("said something: ${ms / 1000} s, ${audio.length / 1024} kB")
        onSent?.invoke(Ride.connected.value)
    }

    /** They're only needed until everyone has heard them: mine go off the server after that. */
    fun tidy() {
        val old = TalkRules.old(Ride.prefs.talkSent, Ride.now()).ifEmpty { return }
        val code = Ride.groupCode.value ?: return
        for (id in old) talk(code).child(id).removeValue()
        Ride.prefs.talkSent -= old
    }

    // --- listening ---

    /** For as long as a ride runs. */
    fun listen(context: Context) {
        stop()
        val code = Ride.groupCode.value ?: return
        val folder = File(context.cacheDir, "talk").apply { deleteRecursively(); mkdirs() }
        dir = folder
        voices = Channel(Channel.UNLIMITED)
        val since = Ride.now()
        val q = talk(code).orderByChild("ts").startAt((since - TalkRules.FRESH_MS).toDouble())
        val l = object : ChildEventListener {
            override fun onChildAdded(s: DataSnapshot, previous: String?) = heard(s, folder, since)
            override fun onChildChanged(s: DataSnapshot, previous: String?) {}
            override fun onChildRemoved(s: DataSnapshot) {}
            override fun onChildMoved(s: DataSnapshot, previous: String?) {}
            override fun onCancelled(e: DatabaseError) = Diag.log("not listening: ${e.message}")
        }
        q.addChildEventListener(l)
        listening = q to l
        tidy()
    }

    fun stop() {
        release(send = false)
        listening?.let { (q, l) -> q.removeEventListener(l) }
        listening = null
        _heard.value = emptyList()
        dir?.deleteRecursively()
        dir = null
    }

    private fun heard(s: DataSnapshot, folder: File, ridingSince: Long) {
        val said = Said(
            id = s.key ?: return, uid = s.child("uid").value as? String ?: return, name = s.child("name").value as? String ?: "A friend",
            sentAt = (s.child("sentAt").value as? Number)?.toLong() ?: return, ms = (s.child("ms").value as? Number)?.toLong() ?: 0,
        )
        val now = Ride.now()
        if (!TalkRules.plays(said, Ride.uid.value, ridingSince, now) || _heard.value.any { it.id == said.id }) return
        val sound = runCatching { Base64.decode(s.child("audio").value as? String ?: return, Base64.DEFAULT) }.getOrNull() ?: return
        val file = file(folder, said.id)
        if (runCatching { file.writeBytes(sound) }.isFailure) return
        Diag.log("heard a friend: ${said.ms / 1000} s")
        _heard.value = (listOf(said) + _heard.value).take(KEPT)
        voices.trySend(Voice(TalkRules.intro(said, now), file))
    }

    /** Once more. */
    fun replay(id: String) {
        dir?.let { file(it, id) }?.takeIf { it.exists() }?.let { voices.trySend(Voice(null, it)) }
    }

    /** The key comes from the server: only its letters go into a file name. */
    private fun file(folder: File, id: String) = File(folder, id.filter { it.isLetterOrDigit() || it == '-' || it == '_' } + ".m4a")

    private fun talk(code: String) = FirebaseDatabase.getInstance().getReference("groups/$code/talk")

    private const val KEPT = 10
}

/**
 * Records what's said while the button is held, through the helmet's microphone if there is one: on a handlebar the
 * phone mostly hears wind. The helmet's takes a second or two to switch on, and music can't play through it meanwhile.
 */
class TalkRecorder(private val ctx: Context, private val file: File) {
    private companion object {
        /** The helmet's microphone gets this long; then it's the phone's. */
        const val HEADSET_WAIT_MS = 2_500L
        const val BEEP_MS = 120
    }

    private val audio = ctx.getSystemService(AudioManager::class.java)
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        ).build()
    private var recorder: MediaRecorder? = null
    private var headset = false
    private var stopped = false

    /** True once it's recording, after a beep. False if this phone won't. */
    suspend fun start(): Boolean {
        audio.requestAudioFocus(focus)
        headset = useHeadset()
        if (headset) Diag.log("talking through the headset")
        beep()
        delay(BEEP_MS + 80L) // or it would be the first thing friends hear
        if (stopped) return false
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else @Suppress("DEPRECATION") MediaRecorder()
        return try {
            r.setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION) // takes out some of the wind
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(16_000)
            r.setAudioEncodingBitRate(24_000)
            r.setOutputFile(file.path)
            r.prepare()
            r.start()
            recorder = r
            true
        } catch (e: Exception) {
            Diag.error("can't record", e)
            r.release()
            false
        }
    }

    /** What was recorded, if anything. Gives the headset back to the music. */
    fun stop(): File? {
        stopped = true
        val r = recorder
        recorder = null
        val ok = r != null && runCatching { r.stop() }.isSuccess // refuses when there's nothing on it
        r?.release()
        if (headset) leaveHeadset()
        audio.abandonAudioFocusRequest(focus)
        return file.takeIf { ok && it.length() > 0 }
    }

    private fun beep() = bestEffort {
        val t = ToneGenerator(if (headset) AudioManager.STREAM_VOICE_CALL else AudioManager.STREAM_MUSIC, ToneGenerator.MAX_VOLUME)
        t.startTone(ToneGenerator.TONE_PROP_BEEP, BEEP_MS)
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ t.release() }, BEEP_MS + 300L)
    }

    @SuppressLint("InlinedApi") // plain numbers: an older phone just never reports the newer kinds
    private suspend fun useHeadset(): Boolean = try {
        if (Build.VERSION.SDK_INT >= 31) {
            val helmet = audio.availableCommunicationDevices
                .firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }
            if (helmet == null) false else {
                audio.mode = AudioManager.MODE_IN_COMMUNICATION
                (audio.setCommunicationDevice(helmet) && wait { audio.communicationDevice?.id == helmet.id }).also { if (!it) leaveHeadset() }
            }
        } else {
            @Suppress("DEPRECATION") val helmet = audio.isBluetoothScoAvailableOffCall &&
                audio.getDevices(AudioManager.GET_DEVICES_INPUTS).any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
            if (!helmet) false else {
                audio.mode = AudioManager.MODE_IN_COMMUNICATION
                @Suppress("DEPRECATION") audio.startBluetoothSco()
                @Suppress("DEPRECATION") wait { audio.isBluetoothScoOn }.also { if (!it) leaveHeadset() }
            }
        }
    } catch (e: RuntimeException) {
        Diag.error("no headset microphone", e)
        leaveHeadset()
        false
    }

    private suspend fun wait(ready: () -> Boolean): Boolean {
        val end = SystemClock.elapsedRealtime() + HEADSET_WAIT_MS
        while (!stopped && SystemClock.elapsedRealtime() < end) {
            if (ready()) return true
            delay(50)
        }
        return false
    }

    private fun leaveHeadset() = bestEffort {
        if (Build.VERSION.SDK_INT >= 31) audio.clearCommunicationDevice() else @Suppress("DEPRECATION") audio.stopBluetoothSco()
        audio.mode = AudioManager.MODE_NORMAL
    }
}

/**
 * Plays what friends said, one after the other, between Convoy's own sentences and never while I'm talking myself.
 * Through the same channel as Convoy's voice, so in the helmet; music waits.
 */
class VoicePlayer(context: Context, private val alerts: Alerts) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attributes).build()
    private var player: MediaPlayer? = null

    suspend fun run() {
        for (v in Talk.voices) {
            Talk.state.first { it == TalkState.Idle }
            alerts.awaitQuiet()
            audio.requestAudioFocus(focus)
            try {
                v.intro?.let {
                    alerts.say(it)
                    delay(100)
                    alerts.awaitQuiet()
                }
                play(v.file)
            } finally {
                audio.abandonAudioFocusRequest(focus)
            }
        }
    }

    /** A halt or an SOS comes first. What was being said can be played again from the map. */
    fun interrupt() { player?.let { bestEffort { it.stop() }; done?.invoke() } }
    private var done: (() -> Unit)? = null

    private suspend fun play(file: File) = suspendCancellableCoroutine { c ->
        val p = MediaPlayer()
        fun end() {
            if (player !== p) return
            player = null
            done = null
            p.release()
            if (c.isActive) c.resume(Unit)
        }
        player = p
        done = ::end
        c.invokeOnCancellation { player = null; done = null; p.release() }
        try {
            p.setAudioAttributes(attributes)
            p.setDataSource(file.path)
            p.setOnCompletionListener { end() }
            p.setOnErrorListener { _, _, _ -> end(); true }
            p.prepare()
            p.start()
        } catch (e: Exception) {
            Diag.error("can't play what a friend said", e)
            end()
        }
    }
}
