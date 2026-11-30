package io.github.mienaiyami.listenbrainz

import android.content.Intent
import android.os.Bundle
import io.github.mienaiyami.listenbrainz.listen.Playback
import io.github.mienaiyami.listenbrainz.listen.TrackFacts

/**
 * A Poweramp broadcast reduced to the fields the engine understands.
 * [fromTrackChange] is false for status broadcasts so a seek cannot start a new play.
 */
data class Incoming(
    val fromTrackChange: Boolean,
    val facts: TrackFacts?,
    val playback: Playback?,
)

/**
 * Reads Poweramp track and status broadcasts.
 * Field names match PowerampAPI.Track as of the powerampapi master tree checked for this app.
 */
object PowerampEvents {
    const val ACTION_TRACK = "com.maxmpz.audioplayer.TRACK_CHANGED"
    const val ACTION_TRACK_EXPLICIT = "com.maxmpz.audioplayer.TRACK_CHANGED_EXPLICIT"
    const val ACTION_STATUS = "com.maxmpz.audioplayer.STATUS_CHANGED"
    const val ACTION_STATUS_EXPLICIT = "com.maxmpz.audioplayer.STATUS_CHANGED_EXPLICIT"

    /** Poweramp file type for a stream. */
    const val FILE_TYPE_STREAM = 23

    /** Set when Poweramp could not load the track. */
    const val FLAG_FAILED = 0x80

    /** True for either the sticky track action or the explicit background one. */
    fun isTrackAction(action: String?): Boolean {
        return action == ACTION_TRACK || action == ACTION_TRACK_EXPLICIT
    }

    /**
     * Builds an [Incoming] from a broadcast.
     * Returns null when the intent has neither track fields nor a playback state.
     */
    fun incoming(intent: Intent): Incoming? {
        val bundle = intent.getBundleExtra("track")
        val fromTrackChange = isTrackAction(intent.action)
        val playback = playbackOf(intOrNull(bundle, intent, "state"))
        val facts = factsOf(bundle, intent, fromTrackChange)
        if (facts == null && playback == null) {
            return null
        }
        return Incoming(fromTrackChange, facts, playback)
    }

    private fun factsOf(bundle: Bundle?, intent: Intent, fromTrackChange: Boolean): TrackFacts? {
        val hasTrack = bundle != null || intent.hasExtra("title") || intent.hasExtra("id") || intent.hasExtra("path")
        if (!hasTrack) {
            return null
        }
        val duration = durationMs(bundle, intent)
        val position = if (fromTrackChange) positionMs(intent) else -1L
        val fileType = intOrNull(bundle, intent, "fileType")
        val flags = intOrNull(bundle, intent, "flags") ?: 0
        return TrackFacts(
            trackId = longValue(bundle, intent, "id"),
            title = text(bundle, intent, "title"),
            artist = text(bundle, intent, "artist"),
            album = text(bundle, intent, "album"),
            playerDurationMs = duration,
            positionMs = position,
            stream = fileType == FILE_TYPE_STREAM,
            failed = flags and FLAG_FAILED != 0,
            path = text(bundle, intent, "path"),
        )
    }

    private fun durationMs(bundle: Bundle?, intent: Intent): Long {
        val millis = intOrNull(bundle, intent, "durMs")
        if (millis != null && millis > 0) {
            return millis.toLong()
        }
        val seconds = intOrNull(bundle, intent, "dur")
        if (seconds != null && seconds > 0) {
            return seconds * 1000L
        }
        return -1
    }

    /** Position is a top-level extra, in seconds. Missing means the event cannot be treated as a restart. */
    private fun positionMs(intent: Intent): Long {
        if (!intent.hasExtra("pos")) {
            return -1
        }
        return intent.getIntExtra("pos", 0).coerceAtLeast(0) * 1000L
    }

    private fun playbackOf(state: Int?): Playback? {
        return when (state) {
            null -> null
            -1 -> Playback.Unknown
            0 -> Playback.Stopped
            1 -> Playback.Playing
            2 -> Playback.Paused
            else -> null
        }
    }

    private fun text(bundle: Bundle?, intent: Intent, key: String): String {
        val fromBundle = bundle?.getString(key)
        if (!fromBundle.isNullOrBlank()) {
            return fromBundle
        }
        return intent.getStringExtra(key) ?: ""
    }

    private fun intOrNull(bundle: Bundle?, intent: Intent, key: String): Int? {
        val raw = bundle?.get(key) ?: intent.extras?.get(key) ?: return null
        return when (raw) {
            is Int -> raw
            is Long -> raw.toInt()
            is String -> raw.toIntOrNull()
            else -> null
        }
    }

    private fun longValue(bundle: Bundle?, intent: Intent, key: String): Long {
        val raw = bundle?.get(key) ?: intent.extras?.get(key) ?: return 0
        return when (raw) {
            is Long -> raw
            is Int -> raw.toLong()
            is String -> raw.toLongOrNull() ?: 0
            else -> 0
        }
    }
}
