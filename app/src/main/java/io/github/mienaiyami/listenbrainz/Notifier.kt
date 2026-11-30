package io.github.mienaiyami.listenbrainz

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import io.github.mienaiyami.listenbrainz.listen.Playback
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
            rateCurrent = false,
        ).build()
    }

    /** Notification for [snapshot] using the live rules. */
    fun build(snapshot: LiveSnapshot, settings: RuleSettings): Notification {
        val elapsed = SystemClock.elapsedRealtime()
        val title = StatusText.title(context, snapshot.session, snapshot.playback)
        val body = StatusText.body(
            context,
            snapshot.session,
            snapshot.playback,
            settings,
            elapsed,
            snapshot.tokenMissing,
        )
        val http = StatusText.serverResult(context, snapshot.lastHttp)
        val labeledHttp = if (http.isBlank()) "" else context.getString(R.string.http_last, http)
        val elsewhere = if (snapshot.elsewhereInNotification) {
            StatusText.elsewhereNotification(context, snapshot.elsewhere)
        } else {
            ""
        }
        val text = listOf(body, elsewhere, labeledHttp).filter { it.isNotBlank() }.joinToString("\n")
        return builder(title, text, canRateCurrent(snapshot)).build()
    }

    /** Love and hate apply to the track in this notification, which is the phone's current play. */
    private fun canRateCurrent(snapshot: LiveSnapshot): Boolean {
        val playing = snapshot.playback == Playback.Playing || snapshot.playback == Playback.Paused
        val recordingId = snapshot.session?.facts?.tags?.recordingMbid.orEmpty()
        return playing && recordingId.isNotBlank() && !snapshot.tokenMissing
    }

    private fun builder(title: String, text: String, rateCurrent: Boolean): NotificationCompat.Builder {
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.baseline_book)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent())
        if (rateCurrent) {
            notification.addAction(
                R.drawable.ic_love,
                context.getString(R.string.feedback_love),
                feedbackIntent(1, REQUEST_LOVE),
            )
            notification.addAction(
                R.drawable.ic_hate,
                context.getString(R.string.feedback_hate),
                feedbackIntent(-1, REQUEST_HATE),
            )
        }
        notification.addAction(0, context.getString(R.string.action_skip), serviceIntent(ScrobbleService.ACTION_SKIP, REQUEST_SKIP))
        if (!rateCurrent) {
            notification.addAction(0, context.getString(R.string.action_quit), serviceIntent(ScrobbleService.ACTION_QUIT, REQUEST_QUIT))
        }
        return notification
    }

    private fun openIntent(): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
        return PendingIntent.getActivity(context, REQUEST_OPEN, intent, FLAGS)
    }

    private fun serviceIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, ScrobbleService::class.java).setAction(action)
        return PendingIntent.getService(context, requestCode, intent, FLAGS)
    }

    private fun feedbackIntent(score: Int, requestCode: Int): PendingIntent {
        val intent = Intent(context, ScrobbleService::class.java)
            .setAction(ScrobbleService.ACTION_FEEDBACK)
            .putExtra(ScrobbleService.EXTRA_SCORE, score)
            .putExtra(ScrobbleService.EXTRA_TARGET, ScrobbleService.TARGET_CURRENT)
        return PendingIntent.getService(context, requestCode, intent, FLAGS)
    }

    companion object {
        const val CHANNEL_ID = "scrobble"
        private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        private const val REQUEST_OPEN = 1
        private const val REQUEST_SKIP = 2
        private const val REQUEST_QUIT = 3
        private const val REQUEST_LOVE = 4
        private const val REQUEST_HATE = 5
    }
}
