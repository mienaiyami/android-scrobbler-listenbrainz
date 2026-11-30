package io.github.mienaiyami.listenbrainz

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import io.github.mienaiyami.listenbrainz.listen.RuleSettings

/**
 * Ongoing notification for the current play.
 * Low importance so it stays visible without making a sound on each update.
 */
class Notifier(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.channel_name),
            NotificationManager.IMPORTANCE_LOW,
        )
        channel.description = context.getString(R.string.channel_description)
        manager.createNotificationChannel(channel)
    }

    /** Notification shown before a track has been seen. */
    fun waiting(): Notification {
        return builder(
            context.getString(R.string.app_name),
            context.getString(R.string.status_waiting),
        ).build()
    }

    /** Notification for [snapshot] using the live rules. */
    fun build(snapshot: LiveSnapshot, settings: RuleSettings): Notification {
        val elapsed = SystemClock.elapsedRealtime()
        val title = StatusText.title(context, snapshot.session)
        val body = StatusText.body(context, snapshot.session, settings, elapsed)
        val http = snapshot.lastHttp
        val elsewhere = if (snapshot.elsewhereInNotification) {
            StatusText.elsewhereNotification(context, snapshot.elsewhere)
        } else {
            ""
        }
        val text = listOf(body, elsewhere, http).filter { it.isNotBlank() }.joinToString("\n")
        return builder(title, text).build()
    }

    private fun builder(title: String, text: String): NotificationCompat.Builder {
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.baseline_book)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent())
            .addAction(0, context.getString(R.string.action_skip), serviceIntent(ScrobbleService.ACTION_SKIP, REQUEST_SKIP))
            .addAction(0, context.getString(R.string.action_quit), serviceIntent(ScrobbleService.ACTION_QUIT, REQUEST_QUIT))
    }

    private fun openIntent(): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
        return PendingIntent.getActivity(context, REQUEST_OPEN, intent, FLAGS)
    }

    private fun serviceIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, ScrobbleService::class.java).setAction(action)
        return PendingIntent.getService(context, requestCode, intent, FLAGS)
    }

    companion object {
        const val CHANNEL_ID = "scrobble"
        private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        private const val REQUEST_OPEN = 1
        private const val REQUEST_SKIP = 2
        private const val REQUEST_QUIT = 3
    }
}
