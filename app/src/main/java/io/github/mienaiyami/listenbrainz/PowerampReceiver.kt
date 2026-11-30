package io.github.mienaiyami.listenbrainz

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * Receives Poweramp's explicit track and status broadcasts.
 * Those actions are delivered to a manifest receiver, which is what starts the service from the background.
 */
class PowerampReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        ScrobbleStarter.start(context, intent)
    }
}

/**
 * Starts the service after boot when the user has not quit.
 * A blocked background start is stored for the screen instead of crashing the receiver.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        ScrobbleStarter.start(context, Intent(context, ScrobbleService::class.java))
    }
}

/**
 * Shared start path for broadcasts.
 * Respects the quit latch so a track change cannot revive the process after Quit.
 */
object ScrobbleStarter {
    fun start(context: Context, source: Intent) {
        val prefs = ScrobblePrefs(context)
        if (prefs.stoppedByUser()) {
            return
        }
        val start = Intent(context, ScrobbleService::class.java)
        start.action = source.action
        source.extras?.let { extras -> start.putExtras(extras) }
        try {
            ContextCompat.startForegroundService(context, start)
        } catch (error: Exception) {
            Log.w(TAG, "Foreground start was not allowed", error)
            prefs.setLastStartError(error.message ?: error.javaClass.simpleName)
        }
    }

    private const val TAG = "ScrobbleStarter"
}
