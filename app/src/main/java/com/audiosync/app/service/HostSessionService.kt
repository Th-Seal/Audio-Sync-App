package com.audiosync.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.audiosync.app.MainActivity
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface MediaControlEvent {
    data object Play : MediaControlEvent
    data object Pause : MediaControlEvent
    data object StopSession : MediaControlEvent
}

class HostSessionService : Service() {

    inner class LocalBinder : Binder() {
        fun getService(): HostSessionService = this@HostSessionService
    }

    private val binder = LocalBinder()
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var mediaSession: MediaSessionCompat? = null

    private var roomName: String = "Sala AudioSync"
    private var peerCount: Int = 0
    private var isPlaying: Boolean = false
    private var mediaProjectionEnabled: Boolean = false

    val isForegroundActive: Boolean
        get() = _activeState.value

    val isWakeLockHeld: Boolean
        get() = wakeLock?.isHeld == true

    val isWifiLockHeld: Boolean
        get() = wifiLock?.isHeld == true

    val isMediaSessionActive: Boolean
        get() = mediaSession?.isActive == true

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
        initMediaSession()
        acquireLocks()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopForegroundService()
                return START_NOT_STICKY
            }
            ACTION_STOP_FROM_NOTIFICATION -> {
                _mediaEvents.tryEmit(MediaControlEvent.StopSession)
                stopForegroundService()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_PLAYBACK -> {
                if (isPlaying) {
                    _mediaEvents.tryEmit(MediaControlEvent.Pause)
                } else {
                    _mediaEvents.tryEmit(MediaControlEvent.Play)
                }
            }
            ACTION_ENABLE_MEDIA_PROJECTION -> {
                mediaProjectionEnabled = true
                startAsForeground()
            }
            ACTION_DISABLE_MEDIA_PROJECTION -> {
                mediaProjectionEnabled = false
                startAsForeground()
            }
            else -> {
                intent?.getStringExtra(EXTRA_ROOM_NAME)?.takeIf { it.isNotBlank() }?.let {
                    roomName = it
                }
                peerCount = intent?.getIntExtra(EXTRA_PEER_COUNT, peerCount) ?: peerCount
                startAsForeground()
            }
        }
        return START_STICKY
    }

    fun updateSessionStatus(roomName: String, peerCount: Int, playing: Boolean) {
        this.roomName = roomName
        this.peerCount = peerCount
        this.isPlaying = playing
        updateMediaPlaybackState(playing)
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.notify(NOTIFICATION_ID, buildNotification())
    }

    fun stopForegroundService() {
        mediaProjectionEnabled = false
        _activeState.value = false
        releaseLocks()
        mediaSession?.isActive = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        mediaProjectionEnabled = false
        _activeState.value = false
        releaseLocks()
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }

    private fun startAsForeground() {
        val notification = buildNotification()
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (mediaProjectionEnabled) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            }
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
        _activeState.value = true
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Sesión de Audio Sincronizado",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Mantiene activa la sala local y la sincronización de audio"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun initMediaSession() {
        val session = MediaSessionCompat(this, "AudioSyncHostSession")
        session.setCallback(object : MediaSessionCompat.Callback() {
            override fun onPlay() {
                _mediaEvents.tryEmit(MediaControlEvent.Play)
            }

            override fun onPause() {
                _mediaEvents.tryEmit(MediaControlEvent.Pause)
            }

            override fun onStop() {
                _mediaEvents.tryEmit(MediaControlEvent.StopSession)
            }
        })
        session.isActive = true
        mediaSession = session
        updateMediaPlaybackState(false)
    }

    private fun updateMediaPlaybackState(playing: Boolean) {
        val state = if (playing) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED
        val playbackState = PlaybackStateCompat.Builder()
            .setActions(
                PlaybackStateCompat.ACTION_PLAY or
                    PlaybackStateCompat.ACTION_PAUSE or
                    PlaybackStateCompat.ACTION_STOP
            )
            .setState(state, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, 1.0f)
            .build()
        mediaSession?.setPlaybackState(playbackState)
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, HostSessionService::class.java).apply {
            action = ACTION_STOP_FROM_NOTIFICATION
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val statusText = if (isPlaying) {
            "Reproduciendo • $peerCount dispositivo(s) conectado(s)"
        } else {
            "Sala activa • $peerCount dispositivo(s) conectado(s)"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(roomName)
            .setContentText(statusText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cerrar sala", stopPending)
            .build()
    }

    private fun acquireLocks() {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (wakeLock == null && pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "audiosync:host_wake").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        if (wm != null) {
            if (wifiLock == null) {
                @Suppress("DEPRECATION")
                val lockMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm.createWifiLock(lockMode, "audiosync:host_wifi").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
            if (multicastLock == null) {
                multicastLock = wm.createMulticastLock("audiosync:host_nsd").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        }
    }

    private fun releaseLocks() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
        runCatching { if (multicastLock?.isHeld == true) multicastLock?.release() }
        wakeLock = null
        wifiLock = null
        multicastLock = null
    }

    companion object {
        const val CHANNEL_ID = "audiosync_host_channel"
        const val NOTIFICATION_ID = 1001
        const val ACTION_START = "com.audiosync.app.action.START_HOST"
        const val ACTION_STOP = "com.audiosync.app.action.STOP_HOST"
        const val ACTION_STOP_FROM_NOTIFICATION = "com.audiosync.app.action.STOP_HOST_FROM_NOTIFICATION"
        const val ACTION_TOGGLE_PLAYBACK = "com.audiosync.app.action.TOGGLE_PLAYBACK"
        const val ACTION_ENABLE_MEDIA_PROJECTION = "com.audiosync.app.action.ENABLE_MEDIA_PROJECTION"
        const val ACTION_DISABLE_MEDIA_PROJECTION = "com.audiosync.app.action.DISABLE_MEDIA_PROJECTION"
        const val EXTRA_ROOM_NAME = "extra_room_name"
        const val EXTRA_PEER_COUNT = "extra_peer_count"

        private val _activeState = MutableStateFlow(false)
        val activeState: StateFlow<Boolean> = _activeState.asStateFlow()

        private val _mediaEvents = MutableSharedFlow<MediaControlEvent>(extraBufferCapacity = 16)
        val mediaEvents: SharedFlow<MediaControlEvent> = _mediaEvents.asSharedFlow()

        fun startIntent(context: Context, roomName: String, peerCount: Int = 0): Intent {
            return Intent(context, HostSessionService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_ROOM_NAME, roomName)
                putExtra(EXTRA_PEER_COUNT, peerCount)
            }
        }

        fun enableMediaProjectionIntent(context: Context): Intent {
            return Intent(context, HostSessionService::class.java).apply {
                action = ACTION_ENABLE_MEDIA_PROJECTION
            }
        }

        fun disableMediaProjectionIntent(context: Context): Intent {
            return Intent(context, HostSessionService::class.java).apply {
                action = ACTION_DISABLE_MEDIA_PROJECTION
            }
        }

        fun stopIntent(context: Context): Intent {
            return Intent(context, HostSessionService::class.java).apply {
                action = ACTION_STOP
            }
        }
    }
}
