package io.github.mienaiyami.listenbrainz.player

import android.content.Context
import android.content.Intent

/** Result of asking whether a player process is currently alive. */
enum class PlayerPresence {
    Running,
    NotRunning,
    Unknown,
}

/**
 * One media player the scrobbler can listen to.
 * Register an implementation and add it to the service's source list. Nothing here is loaded dynamically.
 */
interface PlayerSource {
    /** Stable id for logs and for telling sources apart when more than one is registered. */
    val id: String

    /**
     * Starts listening for this player's live events.
     * [onEvent] is called on the main thread with the raw broadcast.
     */
    fun register(context: Context, onEvent: (Intent) -> Unit)

    /** Stops the listener started by [register]. */
    fun unregister(context: Context)

    /**
     * Whether this player's process is running.
     * Sticky broadcasts survive after the player exits, so [PlayerPresence.NotRunning] must not be shown as playback.
     * [PlayerPresence.Unknown] means the check itself failed and a live session should be left alone.
     */
    fun presence(context: Context): PlayerPresence

    /**
     * Last sticky track and status intents, in the order the service should apply them.
     * Empty when the player does not publish sticky state.
     */
    fun stickyIntents(context: Context): List<Intent>
}
