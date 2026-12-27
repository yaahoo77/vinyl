package pl.winyl

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import pl.winyl.playback.PlaybackSnapshot
import pl.winyl.playback.PlaybackState
import pl.winyl.playback.toPlayerUi
import pl.winyl.ui.problemText

/**
 * Utrzymuje proces, odczyty stanu Spotify i mikrofon przy zgaszonym ekranie. Jedna usługa na wszystko, bo po
 * rozpoznaniu płyty z tła nie dałoby się już uruchomić drugiej.
 */
class SessionService : Service() {
    private val scope = MainScope()
    private lateinit var wakeLock: PowerManager.WakeLock
    private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    // Blokadę zwalnia onDestroy, a czas życia usługi ograniczają Playback.isBusy i limity nasłuchu.
    @SuppressLint("WakelockTimeout")
    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(CHANNEL, "Słuchanie płyty", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        // Spotify może grać na innym urządzeniu i wtedy nic innego nie trzyma procesora.
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "winyl:sesja")
        wakeLock.acquire()

        scope.launch {
            combine(graph.playback.state, graph.listener.learning, graph.listener.isMicOn) { _, _, _ -> text() }
                .distinctUntilChanged().collect {
                    getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(it))
                }
        }
        scope.launch {
            // Po wyłączeniu mikrofonu usługa musi przestać się nim tłumaczyć.
            graph.listener.isMicOn.drop(1).filter { !it }.collect {
                try {
                    goForeground()
                } catch (_: IllegalStateException) {
                    // Zmiana jest tylko porządkowa, a przy zgaszonym ekranie system może jej odmówić.
                }
            }
        }
        scope.launch {
            combine(graph.playback.isBusy, graph.listener.isMicOn) { isPlaying, isMicOn -> isPlaying || isMicOn }
                .collectLatest { isBusy ->
                    if (!isBusy) {
                        delay(STOP_DELAY_MS)
                        // False oznacza, że w kolejce czeka już następne uruchomienie.
                        if (stopSelfResult(lastStartId)) isRunning = false
                    }
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        isRunning = true
        lastStartId = startId
        goForeground()
        if (intent?.action == ACTION_STOP) {
            graph.listener.stop()
            graph.playback.end()
        }
        return START_NOT_STICKY
    }

    private fun goForeground() {
        val type = when {
            graph.listener.isMicOn.value && Build.VERSION.SDK_INT >= 30 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            Build.VERSION.SDK_INT >= 34 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            else -> 0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(text()), type)
    }

    override fun onDestroy() {
        isRunning = false
        scope.cancel()
        wakeLock.release()
        super.onDestroy()
    }

    private data class Text(val title: String, val details: String)

    private fun text(): Text {
        val learning = graph.listener.learning.value
        return when {
            !graph.listener.isMicOn.value -> graph.playback.state.value.notificationText()
            learning != null -> Text("Uczę się płyty", "${learning.album.title}, strona ${learning.side.letter}")
            else -> Text("Słucham płyty", "Mikrofon jest włączony")
        }
    }

    private fun PlaybackState.notificationText(): Text {
        val ui = PlaybackSnapshot(this, nowMs = 0).toPlayerUi() ?: return Text("Winyl", "Kończę")
        return Text(ui.albumTitle, ui.problem?.let(::problemText) ?: "Strona ${ui.side}, ${ui.artist}")
    }

    private fun notification(text: Text): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this,
            0,
            Intent(this, SessionService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.notification)
            .setContentTitle(text.title)
            .setContentText(text.details)
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .setOngoing(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        private const val CHANNEL = "session"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_STOP = "pl.winyl.STOP"

        /** Między rozpoznaniem płyty a startem grania stan zajętości może na chwilę zniknąć. */
        private const val STOP_DELAY_MS = 2_000L

        private var isRunning = false

        /** Po rozpoznaniu płyty przy zgaszonym ekranie system tego zabrania, ale usługa już wtedy działa. */
        fun startForPlayback(context: Context) {
            try {
                start(context)
            } catch (e: IllegalStateException) {
                if (!isRunning) throw e
            }
        }

        /** Z widocznego ekranu. Dla działającej usługi też jest potrzebne, żeby dostała prawo do mikrofonu. */
        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, SessionService::class.java))
        }
    }
}
