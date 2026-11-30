package io.github.mienaiyami.listenbrainz.player

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import io.github.mienaiyami.listenbrainz.PowerampEvents

/**
 * Poweramp as a [PlayerSource].
 * The manifest still receives the explicit broadcasts and starts the service. This class listens while the service is alive.
 */
class PowerampSource : PlayerSource {
    override val id: String = "poweramp"

    private var receiver: BroadcastReceiver? = null

    override fun register(context: Context, onEvent: (Intent) -> Unit) {
        val listening = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                onEvent(intent)
            }
        }
        receiver = listening
        val filter = IntentFilter().apply {
            addAction(PowerampEvents.ACTION_TRACK)
            addAction(PowerampEvents.ACTION_STATUS)
        }
        ContextCompat.registerReceiver(context, listening, filter, ContextCompat.RECEIVER_EXPORTED)
    }

    override fun unregister(context: Context) {
        val listening = receiver ?: return
        receiver = null
        try {
            context.unregisterReceiver(listening)
        } catch (ignored: IllegalArgumentException) {
            // already unregistered when the service stopped during startup
        }
    }

    override fun presence(context: Context): PlayerPresence {
        return try {
            // peekService is public on device but missing from the SDK stub this project compiles against
            val peek = Context::class.java.getMethod("peekService", Intent::class.java)
            if (peek.invoke(context, playerService()) != null) {
                PlayerPresence.Running
            } else {
                PlayerPresence.NotRunning
            }
        } catch (ignored: Exception) {
            PlayerPresence.Unknown
        }
    }

    override fun stickyIntents(context: Context): List<Intent> {
        // status first so a stopped player does not become a play before its state is known
        return listOfNotNull(
            sticky(context, PowerampEvents.ACTION_STATUS),
            sticky(context, PowerampEvents.ACTION_TRACK),
        )
    }

    private fun sticky(context: Context, action: String): Intent? {
        return ContextCompat.registerReceiver(
            context,
            null,
            IntentFilter(action),
            ContextCompat.RECEIVER_EXPORTED,
        )
    }

    private fun playerService(): Intent {
        return Intent().setComponent(
            ComponentName(PACKAGE, SERVICE),
        )
    }

    private companion object {
        const val PACKAGE = "com.maxmpz.audioplayer"
        /** Poweramp playback process. peekService uses this and does not start it. */
        const val SERVICE = "com.maxmpz.audioplayer.player.PlayerService"
    }
}
