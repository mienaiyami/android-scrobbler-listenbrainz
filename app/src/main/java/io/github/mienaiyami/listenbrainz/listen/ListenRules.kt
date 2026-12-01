package io.github.mienaiyami.listenbrainz.listen

/**
 * Played time that must accumulate before a now-playing submission.
 * Consumed by [ListenEngine.nextDelayMs].
 */
const val PLAYING_NOW_AFTER_MS = 2_000L

/**
 * Played time that counts as a full listen when the player reports no length or the source is a stream.
 * Also the cap for a known-length listen.
 */
const val UNKNOWN_LENGTH_TARGET_MS = 4 * 60 * 1000L

/** Shortest known length that can still become a listen. */
const val MINIMUM_DURATION_MS = 5_000L

/**
 * Position at or below this, on a fresh track-change after a listen was already submitted,
 * starts a new play for the same Poweramp track id.
 */
const val RESTART_POSITION_MS = 3_000L

/** How many folksonomy tags one listen may carry. ListenBrainz drops the rest. */
const val MAX_TAGS = 50

/** Longest folksonomy tag ListenBrainz accepts. */
const val MAX_TAG_LENGTH = 64

/** API root used when the saved root is blank. The client appends endpoint paths. */
const val DEFAULT_API_ROOT = "https://api.listenbrainz.org"

/** Delay before the next other-device check when the saved interval is blank or not a positive number of seconds. */
const val DEFAULT_ELSEWHERE_POLL_MS = 30_000L

/** Player name sent with a listen when client details are enabled. */
const val MEDIA_PLAYER = "Poweramp"

/** Submission client name sent with a listen when client details are enabled. */
const val SUBMISSION_CLIENT = "mienaiyami listenbrainz"

/**
 * A now-playing report returned by ListenBrainz, which may have been submitted by any client.
 */
data class RemotePlay(
    val artist: String,
    val title: String,
    val submissionClient: String,
    val mediaPlayer: String,
    val recordingMbid: String = "",
    val recordingMsid: String = "",
)

/**
 * Returns [remote] when it should be shown as another device.
 * This app's own now-playing is dropped. A report with no client name is also dropped when it matches the local track.
 */
fun otherDevicePlay(remote: RemotePlay?, localArtist: String, localTitle: String): RemotePlay? {
    if (remote == null) {
        return null
    }
    if (remote.artist.isBlank() && remote.title.isBlank()) {
        return null
    }
    if (remote.submissionClient.equals(SUBMISSION_CLIENT, ignoreCase = true)) {
        return null
    }
    val sameTrack = localTitle.isNotBlank() &&
        remote.title.equals(localTitle, ignoreCase = true) &&
        remote.artist.equals(localArtist, ignoreCase = true)
    if (remote.submissionClient.isBlank() && sameTrack) {
        return null
    }
    return remote
}

private val FAT_VOLUME = Regex("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}")

private val UUID_PATTERN = Regex(
    "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}",
)

/** Why a play will not be submitted. Membership is the engine's, not a settings screen. */
enum class SkipReason {
    SubmissionOff,
    SubmissionOffAtSend,
    MissingArtist,
    MissingTitle,
    TooShort,
    FailedToLoad,
    ArtistFilter,
    TitleFilter,
    GenreFilter,
    UserSkipped,
}

enum class Playback {
    Unknown,
    Stopped,
    Playing,
    Paused,
}

enum class Effect {
    PlayingNow,
    Listen,
}

/**
 * Tags read from a file. [attempted] is set after a read finishes, including a failed one.
 * [opened] means the file was readable, so an empty genre list is real rather than unknown.
 * [failure] is why the file was not opened. It is empty when the file opened or has not been read yet.
 */
data class ReadTags(
    val attempted: Boolean = false,
    val opened: Boolean = false,
    val artist: String = "",
    val title: String = "",
    val album: String = "",
    val albumArtist: String = "",
    val genres: List<String> = emptyList(),
    val durationMs: Long = -1,
    val date: String = "",
    val trackNumber: String = "",
    val totalTracks: String = "",
    val discNumber: String = "",
    val totalDiscs: String = "",
    val isrc: String = "",
    val releaseMbid: String = "",
    val releaseGroupMbid: String = "",
    val recordingMbid: String = "",
    val trackMbid: String = "",
    val artistMbids: List<String> = emptyList(),
    val workMbids: List<String> = emptyList(),
    val failure: String = "",
)

/**
 * One Poweramp track plus any file tags merged in later.
 * [positionMs] is negative when this event did not carry a position.
 * [playerDurationMs] is negative when Poweramp did not report a length.
 */
data class TrackFacts(
    val trackId: Long,
    val title: String,
    val artist: String,
    val album: String,
    val playerDurationMs: Long,
    val positionMs: Long,
    val stream: Boolean,
    val failed: Boolean,
    val path: String,
    val tags: ReadTags = ReadTags(),
)

/** Skip lists are already split and trimmed. */
data class RuleSettings(
    val submissionEnabled: Boolean,
    val artistSkips: List<String>,
    val titleSkips: List<String>,
    val genreSkips: List<String>,
)

/**
 * Clock for a single play. [armed] records that submission was enabled when the play started.
 * [latched] is a final skip chosen when the target was reached.
 */
data class PlaySession(
    val facts: TrackFacts,
    val listenedAtEpochSec: Long,
    val playedMs: Long,
    val anchorElapsedMs: Long,
    val running: Boolean,
    val armed: Boolean,
    val playingNowSent: Boolean,
    val submitted: Boolean,
    val userSkipped: Boolean,
    val latched: SkipReason? = null,
)

data class Step(
    val session: PlaySession?,
    val effects: List<Effect>,
)

sealed class Decision {
    object Idle : Decision()

    data class Counting(
        val playedMs: Long,
        val targetMs: Long,
        val fixedTarget: Boolean,
    ) : Decision()

    object Submitted : Decision()

    data class Skipped(val reason: SkipReason) : Decision()
}

/** Optional fields attached to a listen. Blank values are omitted by the HTTP layer. */
data class AdditionalInfo(
    val durationMs: Long?,
    val mediaPlayer: String?,
    val submissionClient: String?,
    val submissionClientVersion: String?,
    val albumArtist: String?,
    val date: String?,
    val trackNumber: String?,
    val totalTracks: String?,
    val discNumber: String?,
    val totalDiscs: String?,
    val isrc: String?,
    val releaseMbid: String?,
    val releaseGroupMbid: String?,
    val recordingMbid: String?,
    val trackMbid: String?,
    val artistMbids: List<String>,
    val workMbids: List<String>,
    val tags: List<String>,
)

data class ListenFields(
    val listenedAtEpochSec: Long?,
    val artist: String,
    val title: String,
    val release: String,
    val additional: AdditionalInfo,
)

/**
 * Splits a comma-separated skip preference into needles.
 * Blank pieces are dropped so a trailing comma does not match every track.
 */
fun parseSkipList(raw: String): List<String> {
    return raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
}

/**
 * Normalizes a pasted token so the client can always send a single scheme prefix.
 */
fun normalizeToken(raw: String): String {
    return raw.trim().removePrefix("Token ").trim()
}

/**
 * Normalizes an API root so later calls can append paths.
 * A root that already ends in the submit path is trimmed, because the other calls use the same host.
 */
/**
 * Website address for the account that owns [userName].
 * An API host that starts with `api.` is shown on the site host. Returns null when the name or root cannot form a URL.
 */
fun profileUrl(apiRoot: String, userName: String): String? {
    val name = userName.trim()
    if (name.isEmpty()) {
        return null
    }
    return try {
        val parsed = java.net.URI(normalizeApiRoot(apiRoot))
        val host = parsed.host ?: return null
        val siteHost = if (host.startsWith("api.")) host.removePrefix("api.") else host
        val site = java.net.URI(parsed.scheme, parsed.userInfo, siteHost, parsed.port, null, null, null)
            .toString()
            .trimEnd('/')
        val encoded = java.net.URLEncoder.encode(name, Charsets.UTF_8.name())
        "$site/user/$encoded"
    } catch (error: Exception) {
        null
    }
}

/**
 * Other-device check interval from a seconds field.
 * Blank text and any value that is not a positive number use [DEFAULT_ELSEWHERE_POLL_MS].
 */
fun elsewherePollMs(raw: String): Long {
    val seconds = raw.trim().toLongOrNull()
    if (seconds == null || seconds <= 0L) {
        return DEFAULT_ELSEWHERE_POLL_MS
    }
    return seconds * 1000L
}

fun normalizeApiRoot(raw: String): String {
    var root = raw.trim().trimEnd('/')
    if (root.isEmpty()) {
        return DEFAULT_API_ROOT
    }
    val submitSuffix = "/1/submit-listens"
    if (root.endsWith(submitSuffix)) {
        root = root.removeSuffix(submitSuffix).trimEnd('/')
    }
    if (root.isEmpty()) {
        return DEFAULT_API_ROOT
    }
    return root
}

/**
 * Maps a shared-storage path to a Storage Access Framework document id.
 * Returns null when the path is not under `/storage`.
 */
fun storagePathToDocumentId(path: String): String? {
    val emulatedPrefix = "/storage/emulated/0/"
    if (path.startsWith(emulatedPrefix)) {
        val relative = path.removePrefix(emulatedPrefix)
        if (relative.isEmpty()) {
            return null
        }
        return "primary:$relative"
    }
    val storagePrefix = "/storage/"
    if (!path.startsWith(storagePrefix)) {
        return null
    }
    val rest = path.removePrefix(storagePrefix)
    val slash = rest.indexOf('/')
    if (slash <= 0 || slash >= rest.length - 1) {
        return null
    }
    val volume = rest.substring(0, slash)
    val relative = rest.substring(slash + 1)
    return "$volume:$relative"
}

/**
 * True when [documentId] is the tree itself or a descendant.
 * A plain prefix check would treat `primary:Music` as covering `primary:MusicVideo`.
 */
fun documentIsUnderTree(documentId: String, treeId: String): Boolean {
    if (documentId == treeId) {
        return true
    }
    // a volume root id ends with the separator, so descendants follow it with no extra slash
    val boundary = if (treeId.endsWith(":")) treeId else "$treeId/"
    return documentId.startsWith(boundary)
}

/**
 * Document ids to try for [path] inside one granted folder.
 * An absolute `/storage` path is used as-is when it sits in the folder.
 * A path that starts with a volume id uses that id as the document root, because Poweramp writes the volume and the slash where a document id uses a colon.
 * Any other relative path is appended to the folder. A second id drops a repeated folder name.
 */
fun documentIdsForGrantedTree(path: String, treeId: String): List<String> {
    if (treeId.isBlank()) {
        return emptyList()
    }
    val ids = mutableListOf<String>()
    for (candidate in listOfNotNull(storagePathToDocumentId(path), volumeSlashToDocumentId(path))) {
        val aligned = alignVolumeCase(candidate, treeId)
        if (documentIsUnderTree(aligned, treeId) && aligned !in ids) {
            ids.add(aligned)
        }
    }
    if (ids.isNotEmpty()) {
        return ids
    }
    val relative = relativeTrackPath(path) ?: return ids
    addJoined(ids, treeId, relative)
    val folder = treeId.substringAfterLast(':').substringAfterLast('/').trim('/')
    if (folder.isNotEmpty() && relative.startsWith("$folder/")) {
        addJoined(ids, treeId, relative.removePrefix("$folder/"))
    }
    return ids
}

/**
 * Filename suffix the tag library uses to choose a reader.
 * A copied file must keep this suffix. Empty when the name has none.
 */
fun audioExtension(path: String): String {
    val name = path.trim().substringAfterLast('/').substringAfterLast('\\')
    val dot = name.lastIndexOf('.')
    if (dot <= 0 || dot >= name.length - 1) {
        return ""
    }
    val suffix = name.substring(dot).lowercase()
    if (!suffix.matches(Regex("\\.[a-z0-9]{1,8}"))) {
        return ""
    }
    return suffix
}

/**
 * Turns a volume-prefixed path into a document id by replacing the first slash with a colon.
 * Returns null when the first segment is not a volume id.
 */
internal fun volumeSlashToDocumentId(path: String): String? {
    val trimmed = path.trim().trimStart('/').replace('\\', '/')
    val slash = trimmed.indexOf('/')
    if (slash <= 0 || slash >= trimmed.length - 1) {
        return null
    }
    val volume = trimmed.substring(0, slash)
    if (volume != "primary" && !FAT_VOLUME.matches(volume)) {
        return null
    }
    val rest = trimmed.substring(slash + 1)
    if (rest.isEmpty() || rest.split('/').any { it == ".." }) {
        return null
    }
    return "$volume:$rest"
}

/** Uses the granted tree's volume spelling so a lowercase path still matches the folder id. */
private fun alignVolumeCase(documentId: String, treeId: String): String {
    val documentVolume = documentId.substringBefore(':')
    val treeVolume = treeId.substringBefore(':')
    if (documentVolume == treeVolume || !documentVolume.equals(treeVolume, ignoreCase = true)) {
        return documentId
    }
    return treeVolume + documentId.substring(documentVolume.length)
}

/** A path that is not a URI and not an absolute filesystem path. `..` is rejected. */
private fun relativeTrackPath(path: String): String? {
    val trimmed = path.trim().replace('\\', '/')
    if (trimmed.isEmpty() || trimmed.startsWith("/") || trimmed.startsWith("content:")) {
        return null
    }
    if (trimmed.split('/').any { it == ".." }) {
        return null
    }
    return trimmed.trim('/')
}

private fun addJoined(ids: MutableList<String>, treeId: String, relative: String) {
    if (relative.isEmpty()) {
        return
    }
    val joined = if (treeId.endsWith(":")) treeId + relative else "$treeId/$relative"
    if (documentIsUnderTree(joined, treeId) && joined !in ids) {
        ids.add(joined)
    }
}

/** Artist shown and submitted. File tags fill in only when Poweramp sent a blank name. */
fun artistName(facts: TrackFacts): String {
    return facts.artist.ifBlank { facts.tags.artist }
}

/** Title shown and submitted. File tags fill in only when Poweramp sent a blank name. */
fun trackName(facts: TrackFacts): String {
    return facts.title.ifBlank { facts.tags.title }
}

/** Release shown and submitted. File tags fill in only when Poweramp sent a blank name. */
fun releaseName(facts: TrackFacts): String {
    return facts.album.ifBlank { facts.tags.album }
}

/**
 * Length used for the listen threshold.
 * Streams stay unknown so they use the fixed target. A file length is used only when Poweramp omitted one.
 */
fun durationMs(facts: TrackFacts): Long {
    if (facts.stream) {
        return -1
    }
    if (facts.playerDurationMs > 0) {
        return facts.playerDurationMs
    }
    if (facts.tags.opened && facts.tags.durationMs > 0) {
        return facts.tags.durationMs
    }
    return -1
}

/** True when the target is the fixed unknown-length wait rather than half the track. */
fun usesFixedTarget(facts: TrackFacts): Boolean {
    return facts.stream || durationMs(facts) <= 0
}

/**
 * Played time required before a listen, or null when the track can never qualify.
 */
fun targetMs(facts: TrackFacts): Long? {
    if (facts.failed) {
        return null
    }
    if (usesFixedTarget(facts)) {
        return UNKNOWN_LENGTH_TARGET_MS
    }
    val duration = durationMs(facts)
    if (duration < MINIMUM_DURATION_MS) {
        return null
    }
    return minOf(duration / 2, UNKNOWN_LENGTH_TARGET_MS)
}

/**
 * Replaces file tags on an in-progress play.
 * Player-supplied names and length are kept so a late tag read cannot overwrite Poweramp.
 */
fun mergeTags(facts: TrackFacts, tags: ReadTags): TrackFacts {
    return facts.copy(tags = tags)
}

/**
 * Played time at [elapsedMs]. While [PlaySession.running] is set, time since the anchor is included.
 */
fun playedMs(session: PlaySession, elapsedMs: Long): Long {
    if (!session.running) {
        return session.playedMs
    }
    val delta = (elapsedMs - session.anchorElapsedMs).coerceAtLeast(0)
    return session.playedMs + delta
}

/**
 * Skip that comes from the track or the filters.
 * The enable switch is handled separately so the clock can still reach the target and latch.
 */
fun metadataSkip(session: PlaySession, settings: RuleSettings): SkipReason? {
    if (session.userSkipped) {
        return SkipReason.UserSkipped
    }
    if (session.latched != null) {
        return session.latched
    }
    val facts = session.facts
    if (facts.failed) {
        return SkipReason.FailedToLoad
    }
    if (artistName(facts).isBlank()) {
        return SkipReason.MissingArtist
    }
    if (trackName(facts).isBlank()) {
        return SkipReason.MissingTitle
    }
    val duration = durationMs(facts)
    if (!facts.stream && duration in 1 until MINIMUM_DURATION_MS) {
        return SkipReason.TooShort
    }
    if (matchesAny(artistName(facts), settings.artistSkips)) {
        return SkipReason.ArtistFilter
    }
    if (matchesAny(trackName(facts), settings.titleSkips)) {
        return SkipReason.TitleFilter
    }
    if (settings.genreSkips.isNotEmpty() && facts.tags.opened) {
        val hit = facts.tags.genres.any { genre -> matchesAny(genre, settings.genreSkips) }
        if (hit) {
            return SkipReason.GenreFilter
        }
    }
    return null
}

/**
 * True when a genre skip list is set but the file could not be opened, so the filter was not applied.
 */
fun genreFilterUnapplied(session: PlaySession, settings: RuleSettings): Boolean {
    return settings.genreSkips.isNotEmpty() && session.facts.tags.attempted && !session.facts.tags.opened
}

/**
 * What the notification should say for [session] at [elapsedMs].
 */
fun decision(session: PlaySession?, elapsedMs: Long, settings: RuleSettings): Decision {
    if (session == null) {
        return Decision.Idle
    }
    val metadata = metadataSkip(session, settings)
    if (metadata != null) {
        return Decision.Skipped(metadata)
    }
    if (!session.armed || !settings.submissionEnabled) {
        if (session.submitted && session.latched != null) {
            return Decision.Skipped(session.latched)
        }
        if (!session.submitted) {
            return Decision.Skipped(SkipReason.SubmissionOff)
        }
    }
    if (session.latched != null) {
        return Decision.Skipped(session.latched)
    }
    if (session.submitted) {
        return Decision.Submitted
    }
    val target = targetMs(session.facts) ?: return Decision.Idle
    return Decision.Counting(
        playedMs = playedMs(session, elapsedMs),
        targetMs = target,
        fixedTarget = usesFixedTarget(session.facts),
    )
}

/**
 * Delay until the next submission, or null when nothing should be scheduled.
 * A zero delay means the caller should run [ListenEngine.onDue] immediately.
 */
fun nextDelayMs(session: PlaySession, elapsedMs: Long, settings: RuleSettings): Long? {
    if (!session.running || session.submitted || session.userSkipped || !session.armed) {
        return null
    }
    if (metadataSkip(session, settings) != null) {
        return null
    }
    val target = targetMs(session.facts) ?: return null
    val played = playedMs(session, elapsedMs)
    // now-playing is due as soon as its wait has elapsed, even if that wait was not armed
    if (settings.submissionEnabled && !session.playingNowSent) {
        return (PLAYING_NOW_AFTER_MS - played).coerceAtLeast(0)
    }
    if (played < target) {
        return target - played
    }
    return 0
}

/**
 * Builds the metadata body for a submission. [includeListenedAt] is false for now-playing.
 */
fun listenFields(
    session: PlaySession,
    includeListenedAt: Boolean,
    includeClient: Boolean,
    clientVersion: String,
): ListenFields {
    val facts = session.facts
    return ListenFields(
        listenedAtEpochSec = if (includeListenedAt) session.listenedAtEpochSec else null,
        artist = artistName(facts),
        title = trackName(facts),
        release = releaseName(facts),
        additional = additionalInfo(facts, includeClient, clientVersion),
    )
}

/**
 * Clock and submit rules for one Poweramp play.
 * Track-change events can start a new play. Status events only pause or resume the clock.
 */
object ListenEngine {
    /**
     * Applies a track event.
     * The same id does not reset the clock. A track-change near the start after a submit does.
     */
    fun onTrack(
        previous: PlaySession?,
        facts: TrackFacts,
        fromTrackChange: Boolean,
        currentlyPlaying: Boolean,
        elapsedMs: Long,
        epochSec: Long,
        settings: RuleSettings,
    ): Step {
        if (previous != null && previous.facts.trackId == facts.trackId && !isRestart(previous, facts, fromTrackChange)) {
            return Step(previous.copy(facts = keepTags(previous.facts, facts)), emptyList())
        }
        val session = PlaySession(
            facts = facts,
            listenedAtEpochSec = epochSec,
            playedMs = 0,
            anchorElapsedMs = elapsedMs,
            running = currentlyPlaying,
            armed = settings.submissionEnabled,
            playingNowSent = false,
            submitted = false,
            userSkipped = false,
            latched = null,
        )
        return Step(session, emptyList())
    }

    /**
     * Pauses or resumes the clock.
     * A repeated playing event keeps the existing anchor so the deadline does not move.
     */
    fun onPlayback(session: PlaySession?, playback: Playback, elapsedMs: Long): Step {
        if (session == null || playback == Playback.Unknown) {
            return Step(session, emptyList())
        }
        val running = playback == Playback.Playing
        if (running && session.running) {
            return Step(session, emptyList())
        }
        val played = playedMs(session, elapsedMs)
        return Step(
            session.copy(playedMs = played, running = running, anchorElapsedMs = elapsedMs),
            emptyList(),
        )
    }

    /**
     * Runs when [nextDelayMs] elapses.
     * May emit now-playing, a listen, both, or a latched skip when submission is off at send time.
     */
    fun onDue(session: PlaySession, elapsedMs: Long, settings: RuleSettings): Step {
        if (!session.running || session.submitted) {
            return Step(session, emptyList())
        }
        val played = playedMs(session, elapsedMs)
        var current = session.copy(playedMs = played, anchorElapsedMs = elapsedMs)
        if (metadataSkip(current, settings) != null || !current.armed) {
            return Step(current, emptyList())
        }
        val effects = mutableListOf<Effect>()
        val target = targetMs(current.facts)
        if (settings.submissionEnabled && !current.playingNowSent && played >= PLAYING_NOW_AFTER_MS) {
            effects.add(Effect.PlayingNow)
            current = current.copy(playingNowSent = true)
        }
        if (target != null && played >= target) {
            current = if (settings.submissionEnabled) {
                effects.add(Effect.Listen)
                current.copy(submitted = true)
            } else {
                current.copy(submitted = true, latched = SkipReason.SubmissionOffAtSend)
            }
        }
        return Step(current, effects)
    }

    /** Marks the current play so it will not be submitted. */
    fun skipCurrent(session: PlaySession?, elapsedMs: Long): Step {
        if (session == null) {
            return Step(null, emptyList())
        }
        val played = playedMs(session, elapsedMs)
        return Step(
            session.copy(
                userSkipped = true,
                playedMs = played,
                anchorElapsedMs = if (session.running) elapsedMs else session.anchorElapsedMs,
            ),
            emptyList(),
        )
    }
}

private fun isRestart(previous: PlaySession, facts: TrackFacts, fromTrackChange: Boolean): Boolean {
    if (!fromTrackChange || !previous.submitted) {
        return false
    }
    if (previous.facts.trackId != facts.trackId) {
        return false
    }
    if (facts.positionMs < 0) {
        return false
    }
    return facts.positionMs <= RESTART_POSITION_MS
}

/**
 * Keeps tags and any length or names the new event left blank.
 * A status repeat should not wipe a tag read that already finished.
 */
private fun keepTags(previous: TrackFacts, incoming: TrackFacts): TrackFacts {
    return incoming.copy(
        tags = previous.tags,
        title = incoming.title.ifBlank { previous.title },
        artist = incoming.artist.ifBlank { previous.artist },
        album = incoming.album.ifBlank { previous.album },
        path = incoming.path.ifBlank { previous.path },
        playerDurationMs = if (incoming.playerDurationMs > 0) incoming.playerDurationMs else previous.playerDurationMs,
    )
}

private fun matchesAny(value: String, needles: List<String>): Boolean {
    if (value.isBlank() || needles.isEmpty()) {
        return false
    }
    val haystack = value.lowercase()
    return needles.any { needle -> haystack.contains(needle.lowercase()) }
}

private fun additionalInfo(facts: TrackFacts, includeClient: Boolean, clientVersion: String): AdditionalInfo {
    val tags = facts.tags
    val duration = durationMs(facts)
    return AdditionalInfo(
        durationMs = if (duration > 0) duration else null,
        mediaPlayer = if (includeClient) MEDIA_PLAYER else null,
        submissionClient = if (includeClient) SUBMISSION_CLIENT else null,
        submissionClientVersion = if (includeClient && clientVersion.isNotBlank()) clientVersion else null,
        albumArtist = tags.albumArtist.blankToNull(),
        date = tags.date.blankToNull(),
        trackNumber = tags.trackNumber.blankToNull(),
        totalTracks = tags.totalTracks.blankToNull(),
        discNumber = tags.discNumber.blankToNull(),
        totalDiscs = tags.totalDiscs.blankToNull(),
        isrc = tags.isrc.blankToNull(),
        releaseMbid = uuidOrNull(tags.releaseMbid),
        releaseGroupMbid = uuidOrNull(tags.releaseGroupMbid),
        recordingMbid = uuidOrNull(tags.recordingMbid),
        trackMbid = uuidOrNull(tags.trackMbid),
        artistMbids = uuids(tags.artistMbids),
        workMbids = uuids(tags.workMbids),
        tags = folksonomyTags(tags.genres),
    )
}

/** First UUID in [raw], or empty when the text has none. Feedback and tag fields need that id alone. */
internal fun firstUuid(raw: String): String {
    return UUID_PATTERN.find(raw)?.value.orEmpty()
}

private fun uuidOrNull(raw: String): String? {
    return firstUuid(raw).ifBlank { null }
}

private fun uuids(raw: List<String>): List<String> {
    return raw.flatMap { value -> UUID_PATTERN.findAll(value).map { it.value } }.distinct()
}

private fun folksonomyTags(genres: List<String>): List<String> {
    return genres
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .map { it.take(MAX_TAG_LENGTH) }
        .distinct()
        .take(MAX_TAGS)
}

private fun String.blankToNull(): String? {
    return if (isBlank()) null else this
}
