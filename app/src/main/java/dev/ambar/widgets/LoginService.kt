package dev.ambar.widgets

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout

/**
 * Keep the local OAuth callback reachable when battery saver suspends cached apps.
 * Started only by a user tap. No sticky restart, no wake lock, no periodic work.
 */
class LoginService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val deadline = Runnable { finish() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val gate = starting
        if (intent?.action != START || gate == null) {
            finish()
            return START_NOT_STICKY
        }
        try {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(
                CHANNEL, "Vinculación de Casa", NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Solo mientras autorizas la conexión con Home Assistant."
                setShowBadge(false)
            })
            val back = PendingIntent.getActivity(this, 100,
                packageManager.getLaunchIntentForPackage(packageName) ?: Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val note = Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_login)
                .setContentTitle("Vinculando Home Assistant")
                .setContentText("Completa el acceso en el navegador o vuelve a Ámbar para cancelar.")
                .setContentIntent(back)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setVisibility(Notification.VISIBILITY_SECRET)
                .build()
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(112, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE)
            } else {
                startForeground(112, note)
            }
            handler.removeCallbacks(deadline)
            handler.postDelayed(deadline, 166_000)
            gate.complete(Unit)
        } catch (e: RuntimeException) {
            gate.completeExceptionally(e)
            finish()
        }
        return START_NOT_STICKY
    }

    private fun finish() {
        handler.removeCallbacks(deadline)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
    override fun onTimeout(startId: Int) = finish()
    override fun onTimeout(startId: Int, fgsType: Int) = finish()
    override fun onDestroy() {
        handler.removeCallbacks(deadline)
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "home_link"
        private const val START = "dev.ambar.widgets.LINK"
        @Volatile private var starting: CompletableDeferred<Unit>? = null

        /** Wait for startForeground before giving the browser focus. */
        suspend fun <T> during(context: Context, action: suspend () -> T): T {
            check(starting == null)
            val intent = Intent(context, LoginService::class.java).setAction(START)
            val gate = CompletableDeferred<Unit>()
            starting = gate
            try {
                context.startForegroundService(intent)
                withTimeout(4500) { gate.await() }
                return action()
            } finally {
                starting = null
                context.stopService(intent)
            }
        }
    }
}
