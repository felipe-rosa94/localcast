package com.localcast.mobile

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log

class CastService : Service() {

    private val main = Handler(Looper.getMainLooper())
    private var session: CastSession? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_START) begin(intent) else finish()
        return START_NOT_STICKY
    }

    private fun begin(intent: Intent) {
        session?.stop()
        session = null
        val request = CastRequest(
            host = intent.getStringExtra(EXTRA_HOST)!!,
            port = intent.getIntExtra(EXTRA_PORT, 8765),
            tvName = intent.getStringExtra(EXTRA_TV)!!,
            pin = intent.getStringExtra(EXTRA_PIN)!!,
            quality = intent.getIntExtra(EXTRA_QUALITY, 1080)
        )
        try {
            startForeground(NOTIFICATION_ID, notification(request.tvName), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            @Suppress("DEPRECATION")
            val data = intent.getParcelableExtra<Intent>(EXTRA_DATA)!!
            var created: CastSession? = null
            created = CastSession(
                this,
                request,
                { getSystemService(MediaProjectionManager::class.java).getMediaProjection(Activity.RESULT_OK, data)!! },
                { main.post { if (session === created) finish() } }
            )
            session = created
        } catch (e: Exception) {
            Log.e("CastService", "start failed", e)
            CastState.state.value = SessionState.Idle("Não foi possível iniciar a captura de tela.")
            finish()
        }
    }

    private fun finish() {
        session?.stop()
        session = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        session?.stop()
        session = null
        super.onDestroy()
    }

    private fun notification(tvName: String): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Espelhamento", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(this, 1, stopIntent(this), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Espelhando a tela e o áudio")
            .setContentText(tvName)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_stat), "Parar", stop).build())
            .apply {
                if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            }
            .build()
    }

    companion object {
        private const val CHANNEL = "mirroring"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_START = "com.localcast.mobile.START"
        private const val ACTION_STOP = "com.localcast.mobile.STOP"
        private const val EXTRA_HOST = "host"
        private const val EXTRA_PORT = "port"
        private const val EXTRA_TV = "tv"
        private const val EXTRA_PIN = "pin"
        private const val EXTRA_QUALITY = "quality"
        private const val EXTRA_DATA = "data"

        fun start(context: Context, request: CastRequest, data: Intent) {
            CastState.state.value = SessionState.Connecting(request.tvName)
            context.startForegroundService(
                Intent(context, CastService::class.java)
                    .setAction(ACTION_START)
                    .putExtra(EXTRA_HOST, request.host)
                    .putExtra(EXTRA_PORT, request.port)
                    .putExtra(EXTRA_TV, request.tvName)
                    .putExtra(EXTRA_PIN, request.pin)
                    .putExtra(EXTRA_QUALITY, request.quality)
                    .putExtra(EXTRA_DATA, data)
            )
        }

        fun stopIntent(context: Context): Intent = Intent(context, CastService::class.java).setAction(ACTION_STOP)
    }
}
