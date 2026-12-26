package pl.winyl.playback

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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import pl.winyl.MainActivity
import pl.winyl.R
import pl.winyl.graph
import pl.winyl.ui.problemText

/**
 * Utrzymuje proces i odczyty stanu Spotify przy zgaszonym ekranie. Bez niej aplikacja nie zauważyłaby końca
 * strony i Spotify grałoby dalej podobne utwory. Sama niczego nie odtwarza.
 */
class PlaybackService : Service() {
    private val scope = MainScope()
    private lateinit var wakeLock: PowerManager.WakeLock
    private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    // Blokadę zwalnia onDestroy, a czas życia usługi ogranicza Playback.isBusy.
    @SuppressLint("WakelockTimeout")
    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(CHANNEL, "Słuchanie płyty", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        // Spotify może grać na innym urządzeniu i wtedy nic innego nie trzyma procesora.
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "winyl:sesja")
        wakeLock.acquire()

        val playback = graph.playback
        scope.launch {
            playback.state.map { it.notificationText() }.distinctUntilChanged().collect {
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(it))
            }
        }
        scope.launch {
            playback.isBusy.collectLatest { isBusy ->
                if (!isBusy) {
                    delay(STOP_DELAY_MS)
                    stopSelfResult(lastStartId)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        val text = graph.playback.state.value.notificationText()
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(text), type)
        if (intent?.action == ACTION_STOP) graph.playback.end()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        wakeLock.release()
        super.onDestroy()
    }

    private data class Text(val title: String, val details: String)

    private fun PlaybackState.notificationText(): Text {
        val ui = PlaybackSnapshot(this, nowMs = 0).toPlayerUi() ?: return Text("Winyl", "Kończę słuchanie")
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
            Intent(this, PlaybackService::class.java).setAction(ACTION_STOP),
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

        /** Między końcem przygotowań a startem sesji stan zajętości może na chwilę zniknąć. */
        private const val STOP_DELAY_MS = 2_000L

        fun start(context: Context) =
            ContextCompat.startForegroundService(context, Intent(context, PlaybackService::class.java))
    }
}
