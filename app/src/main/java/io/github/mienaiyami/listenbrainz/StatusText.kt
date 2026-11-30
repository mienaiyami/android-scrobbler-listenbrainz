package io.github.mienaiyami.listenbrainz

import android.content.Context
import android.os.SystemClock
import io.github.mienaiyami.listenbrainz.listen.Decision
import io.github.mienaiyami.listenbrainz.listen.PlaySession
import io.github.mienaiyami.listenbrainz.listen.Playback
import io.github.mienaiyami.listenbrainz.listen.ReadTags
import io.github.mienaiyami.listenbrainz.listen.RemotePlay
import io.github.mienaiyami.listenbrainz.listen.RuleSettings
import io.github.mienaiyami.listenbrainz.listen.SkipReason
import io.github.mienaiyami.listenbrainz.listen.artistName
import io.github.mienaiyami.listenbrainz.listen.decision
import io.github.mienaiyami.listenbrainz.listen.genreFilterUnapplied
import io.github.mienaiyami.listenbrainz.listen.playedMs
import io.github.mienaiyami.listenbrainz.listen.releaseName
import io.github.mienaiyami.listenbrainz.listen.trackName

/** Latest values the screen and the notification render. */
data class LiveSnapshot(
    val session: PlaySession? = null,
    val playback: Playback = Playback.Unknown,
    val lastHttp: String = "",
    val cachedCount: Int = 0,
    val recentText: String = "",
    val startError: String = "",
    val elsewhere: RemotePlay? = null,
    val elsewhereInNotification: Boolean = false,
    val tokenMissing: Boolean = false,
)

/**
 * Turns engine state into the strings the screen and the notification show.
 * The token is never included.
 */
object StatusText {
    /**
     * Notification title.
     * A track is shown only while [playback] is playing. A stopped or missing player must not keep the last title.
     */
    fun title(context: Context, session: PlaySession?, playback: Playback): String {
        if (session == null || playback != Playback.Playing) {
            return context.getString(R.string.app_name)
        }
        val artist = artistName(session.facts)
        val track = trackName(session.facts)
        if (artist.isBlank() && track.isBlank()) {
            return context.getString(R.string.app_name)
        }
        return context.getString(R.string.track_line, artist, track)
    }

    /** Notification and screen body for the current decision. */
    fun body(
        context: Context,
        session: PlaySession?,
        playback: Playback,
        settings: RuleSettings,
        elapsedMs: Long,
        tokenMissing: Boolean,
    ): String {
        if (tokenMissing) {
            return context.getString(R.string.token_required)
        }
        if (playback == Playback.Paused && session != null) {
            return context.getString(
                R.string.status_paused,
                artistName(session.facts),
                trackName(session.facts),
            )
        }
        if (session == null || playback == Playback.Stopped || playback == Playback.Unknown) {
            return context.getString(R.string.status_waiting)
        }
        val choice = decision(session, elapsedMs, settings)
        val main = when (choice) {
            Decision.Idle -> context.getString(R.string.status_waiting)
            Decision.Submitted -> context.getString(R.string.status_submitted)
            is Decision.Skipped -> skip(context, choice.reason)
            is Decision.Counting -> if (choice.fixedTarget) {
                context.getString(
                    R.string.status_played_fixed,
                    clock(choice.playedMs),
                    clock(choice.targetMs),
                )
            } else {
                context.getString(R.string.status_played, clock(choice.playedMs), clock(choice.targetMs))
            }
        }
        if (session != null && genreFilterUnapplied(session, settings)) {
            return main + "\n" + context.getString(R.string.status_genre_unavailable)
        }
        return main
    }

    /**
     * Line for a now-playing that came from another client.
     * Empty when [enabled] is off. A blank result while enabled means ListenBrainz has nothing else playing.
     */
    fun elsewhere(context: Context, play: RemotePlay?, enabled: Boolean): String {
        if (!enabled) {
            return ""
        }
        if (play == null) {
            return context.getString(R.string.elsewhere_none)
        }
        return elsewhereTrack(context, play)
    }

    /**
     * Plain-language result for a ListenBrainz response stored as a status code or a short failure.
     * Phrases that are already written for the screen are returned unchanged.
     */
    fun serverResult(context: Context, raw: String): String {
        val text = raw.trim()
        if (text.isEmpty()) {
            return ""
        }
        if (text == "200" || text.startsWith("200")) {
            return context.getString(R.string.http_accepted)
        }
        if (text.startsWith("cached:", ignoreCase = true)) {
            return context.getString(R.string.http_cached)
        }
        if (text.startsWith("401")) {
            return context.getString(R.string.http_unauthorized)
        }
        if (text.startsWith("429")) {
            return context.getString(R.string.http_rate)
        }
        if (text.startsWith("5")) {
            return context.getString(R.string.http_unavailable)
        }
        if (text.startsWith("4")) {
            return context.getString(R.string.http_rejected)
        }
        return text
    }

    /** Notification line. Empty when there is no other-device now-playing. */
    fun elsewhereNotification(context: Context, play: RemotePlay?): String {
        if (play == null) {
            return ""
        }
        return elsewhereTrack(context, play)
    }

    private fun elsewhereTrack(context: Context, play: RemotePlay): String {
        val source = play.submissionClient.ifBlank { play.mediaPlayer }
        return if (source.isBlank()) {
            context.getString(R.string.elsewhere_line_no_source, play.artist, play.title)
        } else {
            context.getString(R.string.elsewhere_line, play.artist, play.title, source)
        }
    }

    /**
     * Text placed on the clipboard.
     * Includes the decision and the path, and leaves the token out.
     */
    fun debug(context: Context, snapshot: LiveSnapshot, settings: RuleSettings): String {
        val session = snapshot.session
        val facts = session?.facts
        val elapsed = SystemClock.elapsedRealtime()
        val choice = decision(session, elapsed, settings)
        val target = if (choice is Decision.Counting) choice.targetMs.toString() else "-"
        val played = if (session == null) 0 else playedMs(session, elapsed)
        val yes = context.getString(R.string.yes)
        val no = context.getString(R.string.no)
        return listOf(
            context.getString(R.string.debug_artist, facts?.let { artistName(it) }.orEmpty()),
            context.getString(R.string.debug_title, facts?.let { trackName(it) }.orEmpty()),
            context.getString(R.string.debug_release, facts?.let { releaseName(it) }.orEmpty()),
            context.getString(R.string.debug_path, facts?.path.orEmpty()),
            context.getString(
                R.string.debug_decision,
                body(context, session, snapshot.playback, settings, elapsed, snapshot.tokenMissing),
            ),
            context.getString(R.string.debug_played, played),
            context.getString(R.string.debug_target, target),
            context.getString(R.string.debug_genre, facts?.tags?.genres?.joinToString(", ").orEmpty()),
            context.getString(
                R.string.debug_genre_known,
                if (facts?.tags?.opened == true) yes else no,
            ),
            context.getString(R.string.debug_recording, facts?.tags?.recordingMbid.orEmpty()),
            context.getString(R.string.debug_tag_read, tagReadDetail(facts?.tags)),
            context.getString(R.string.debug_http, snapshot.lastHttp),
            context.getString(R.string.debug_cached, snapshot.cachedCount),
            context.getString(R.string.debug_listened_at, session?.listenedAtEpochSec?.toString() ?: "-"),
            context.getString(R.string.debug_armed, if (session?.armed == true) yes else no),
            context.getString(R.string.debug_stream, if (facts?.stream == true) yes else no),
            context.getString(R.string.debug_failed, if (facts?.failed == true) yes else no),
        ).joinToString("\n")
    }

    /** Why the file tags are missing, or that the file opened. Kept for the clipboard, not the token. */
    private fun tagReadDetail(tags: ReadTags?): String {
        if (tags == null) {
            return "-"
        }
        if (tags.failure.isNotBlank()) {
            return tags.failure
        }
        if (tags.opened) {
            return "opened"
        }
        if (tags.attempted) {
            return "attempted, no detail"
        }
        return "not read yet"
    }

    private fun skip(context: Context, reason: SkipReason): String {
        val id = when (reason) {
            SkipReason.SubmissionOff -> R.string.skip_submission_off
            SkipReason.SubmissionOffAtSend -> R.string.skip_submission_off_at_send
            SkipReason.MissingArtist -> R.string.skip_missing_artist
            SkipReason.MissingTitle -> R.string.skip_missing_title
            SkipReason.TooShort -> R.string.skip_too_short
            SkipReason.FailedToLoad -> R.string.skip_failed
            SkipReason.ArtistFilter -> R.string.skip_artist
            SkipReason.TitleFilter -> R.string.skip_title
            SkipReason.GenreFilter -> R.string.skip_genre
            SkipReason.UserSkipped -> R.string.skip_user
        }
        return context.getString(id)
    }

    /** Minutes and seconds for a duration the notification shows. */
    fun clock(ms: Long): String {
        val totalSeconds = (ms / 1000).coerceAtLeast(0)
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return "%d:%02d".format(minutes, seconds)
    }
}
