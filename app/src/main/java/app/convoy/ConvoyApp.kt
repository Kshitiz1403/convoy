package app.convoy

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.google.android.gms.maps.MapsInitializer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.maplibre.android.MapLibre

class ConvoyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Notifs.createChannels(this)
        AppVisibility.init()
        MapLibre.getInstance(this)
        Ride.init(this)
        MapChoice.init(Ride.prefs)
        ThemeChoice.init(Ride.prefs)
        if (MapChoice.googleAvailable) {
            // The latest Google Maps renderer is needed for the dark map; falls back to legacy if unavailable.
            MapsInitializer.initialize(this, MapsInitializer.Renderer.LATEST) { Diag.log("maps renderer: $it") }
            GoogleSearch.init(this, BuildConfig.MAPS_API_KEY)
        }
    }
}

/** Whether any Convoy screen is visible; the floating HALT bubble only shows when it isn't. */
object AppVisibility {
    private val _foreground = MutableStateFlow(false)
    val foreground: StateFlow<Boolean> = _foreground.asStateFlow()

    fun init() {
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) { _foreground.value = true }
            override fun onStop(owner: LifecycleOwner) { _foreground.value = false }
        })
    }
}

object Notifs {
    const val CH_RIDE = "ride"
    const val CH_ALERTS = "alerts"
    const val RIDE_ID = 1

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_RIDE, "Ride in progress", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while Convoy is sharing your location"
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_ALERTS, "Halts & group alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Halt calls, riders stopping or falling behind, new destinations"
                // Convoy plays its own alarm tone and speech, so the notification itself stays quiet.
                setSound(null, null)
                enableVibration(false)
            }
        )
    }
}
