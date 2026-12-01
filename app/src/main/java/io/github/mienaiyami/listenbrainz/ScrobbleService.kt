package io.github.mienaiyami.listenbrainz

import android.app.Service
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import io.github.mienaiyami.listenbrainz.listen.Effect
import io.github.mienaiyami.listenbrainz.listen.ListenEngine
import io.github.mienaiyami.listenbrainz.listen.PlaySession
import io.github.mienaiyami.listenbrainz.listen.Playback
import io.github.mienaiyami.listenbrainz.listen.ReadTags
import io.github.mienaiyami.listenbrainz.listen.RemotePlay
import io.github.mienaiyami.listenbrainz.listen.artistName
import io.github.mienaiyami.listenbrainz.listen.listenFields
import io.github.mienaiyami.listenbrainz.listen.mergeTags
import io.github.mienaiyami.listenbrainz.listen.nextDelayMs
import io.github.mienaiyami.listenbrainz.listen.trackName
import io.github.mienaiyami.listenbrainz.player.PlayerPresence
import io.github.mienaiyami.listenbrainz.player.PlayerSource
import io.github.mienaiyami.listenbrainz.player.PowerampSource
import java.util.concurrent.Executors

/**
 * Foreground listener for registered [PlayerSource]s.
 * Poweramp is the only source today. Add another implementation to this list to support a new player.
 */
class ScrobbleService : Service() {
    private val players: List<PlayerSource> = listOf(PowerampSource())
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val prefs by lazy { ScrobblePrefs(this) }
    private val cache by lazy { ListenCache(filesDir.resolve("listens")) }
    private val tags by lazy { TagReader(this) }
    private val client by lazy { ListenBrainzClient(prefs, cache, BuildConfig.VERSION_NAME) }
    private val notifier by lazy { Notifier(this) }

    private var session: PlaySession? = null
    private var lastPlayback = Playback.Unknown
    private var lastHttp = ""
    private var tagsInFlightFor: Long? = null
    private var foreground = false
    private var elsewherePlay: RemotePlay? = null
    private var elsewhereGeneration = 0
    private var uiOpen = false

    private val due = Runnable {
        val current = session ?: return@Runnable
        apply(ListenEngine.onDue(current, elapsed(), prefs.rules()))
    }

    private val tick = Runnable {
        // a sticky "playing" can outlive Poweramp; drop it once the player process is gone
        if (session != null && players.any { it.presence(this) == PlayerPresence.NotRunning }) {
            clearPlay()
        } else {
            publish()
        }
    }

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        main.post {
            schedule()
            publish()
            // token edits must not start a request on every character
            if (prefs.isElsewherePref(key)) {
                syncElsewherePoll()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        notifier.createChannel()
        // startForeground has to run even when Quit already latched, or a background start crashes
        enterForeground(notifier.waiting())
        if (prefs.stoppedByUser()) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        if (prefs.lastStartError().isNotEmpty()) {
            prefs.setLastStartError("")
        }
        prefs.register(prefListener)
        players.forEach { source ->
            source.register(this) { intent -> handle(intent) }
            if (source.presence(this) == PlayerPresence.Running) {
                source.stickyIntents(this).forEach { sticky -> handle(sticky) }
            }
        }
        worker.execute {
            val summary = client.flushCache()
            if (summary.isNotBlank()) {
                main.post { publish(http = summary) }
            }
        }
        syncElsewherePoll()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!foreground) {
            enterForeground(notifier.waiting())
        }
        if (prefs.stoppedByUser()) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent != null) {
            handle(intent)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        main.removeCallbacks(due)
        main.removeCallbacks(tick)
        main.removeCallbacks(elsewherePoll)
        prefs.unregister(prefListener)
        players.forEach { source -> source.unregister(this) }
        worker.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun handle(intent: Intent) {
        when (intent.action) {
            ACTION_SKIP -> {
                apply(ListenEngine.skipCurrent(session, elapsed()))
                return
            }
            ACTION_QUIT -> {
                quit()
                return
            }
            ACTION_REFRESH -> {
                worker.execute {
                    val text = client.recent()
                    main.post { publish(recent = text) }
                }
                return
            }
            ACTION_UI_VISIBLE -> {
                uiOpen = true
                syncElsewherePoll()
                return
            }
            ACTION_UI_HIDDEN -> {
                uiOpen = false
                syncElsewherePoll()
                return
            }
            ACTION_REFRESH_ELSEWHERE -> {
                fetchElsewhere()
                return
            }
            ACTION_OPEN_PROFILE -> {
                openProfile()
                return
            }
            ACTION_FEEDBACK -> {
                sendFeedback(
                    intent.getIntExtra(EXTRA_SCORE, 0),
                    intent.getStringExtra(EXTRA_TARGET) ?: TARGET_ELSEWHERE,
                )
                return
            }
            ACTION_REREAD_TAGS -> {
                rereadTags()
                return
            }
        }
        val incoming = PowerampEvents.incoming(intent) ?: return
        val playback = incoming.playback
        if (playback == Playback.Stopped) {
            clearPlay()
            return
        }
        if (playback != null && playback != Playback.Unknown) {
            lastPlayback = playback
        }
        if (incoming.facts != null) {
            val playing = when (playback) {
                Playback.Playing -> true
                Playback.Paused, Playback.Stopped -> false
                else -> lastPlayback == Playback.Playing
            }
            val step = ListenEngine.onTrack(
                previous = session,
                facts = incoming.facts,
                fromTrackChange = incoming.fromTrackChange,
                currentlyPlaying = playing,
                elapsedMs = elapsed(),
                epochSec = epoch(),
                settings = prefs.rules(),
            )
            apply(step)
            step.session?.let { current -> maybeReadTags(current) }
        }
        if (playback != null) {
            apply(ListenEngine.onPlayback(session, playback, elapsed()))
        }
    }

    /**
     * Reads the current file again after a folder grant.
     * The in-flight check is cleared, and the previous failed read is not treated as finished.
     */
    private fun rereadTags() {
        val live = session ?: return
        tagsInFlightFor = null
        maybeReadTags(live.copy(facts = live.facts.copy(tags = ReadTags())))
    }

    private fun maybeReadTags(current: PlaySession) {
        if (current.facts.tags.attempted || tagsInFlightFor == current.facts.trackId) {
            return
        }
        val trackId = current.facts.trackId
        val path = current.facts.path
        tagsInFlightFor = trackId
        worker.execute {
            val read = tags.read(path)
            main.post {
                if (tagsInFlightFor == trackId) {
                    tagsInFlightFor = null
                }
                val live = session
                if (live == null || live.facts.trackId != trackId) {
                    return@post
                }
                apply(io.github.mienaiyami.listenbrainz.listen.Step(live.copy(facts = mergeTags(live.facts, read)), emptyList()))
            }
        }
    }

    private fun apply(step: io.github.mienaiyami.listenbrainz.listen.Step) {
        session = step.session
        val current = step.session
        if (prefs.token().isNotBlank()) {
            for (effect in step.effects) {
                if (current != null) {
                    dispatch(effect, current)
                }
            }
        }
        publish()
        schedule()
    }

    private fun dispatch(effect: Effect, current: PlaySession) {
        val fields = listenFields(
            current,
            includeListenedAt = effect == Effect.Listen,
            includeClient = prefs.clientDetails(),
            clientVersion = BuildConfig.VERSION_NAME,
        )
        worker.execute {
            val summary = when (effect) {
                Effect.PlayingNow -> client.submitPlayingNow(fields)
                Effect.Listen -> client.submitListen(fields)
            }
            val cached = cache.count()
            main.post { publish(http = summary, cached = cached) }
        }
    }

    private fun schedule() {
        main.removeCallbacks(due)
        if (prefs.token().isBlank()) {
            return
        }
        val current = session ?: return
        val delay = nextDelayMs(current, elapsed(), prefs.rules()) ?: return
        if (delay <= 0L) {
            apply(ListenEngine.onDue(current, elapsed(), prefs.rules()))
            return
        }
        main.postDelayed(due, delay)
    }

    private fun publish(http: String? = null, cached: Int? = null, recent: String? = null) {
        if (http != null) {
            lastHttp = http
        }
        val next = LiveSnapshot(
            session = session,
            playback = lastPlayback,
            lastHttp = lastHttp,
            cachedCount = cached ?: cache.count(),
            recentText = recent ?: ScrobbleLive.snapshot.recentText,
            startError = prefs.lastStartError(),
            elsewhere = elsewherePlay,
            elsewhereInNotification = prefs.showElsewhereNotification(),
            tokenMissing = prefs.token().isBlank(),
        )
        ScrobbleLive.update(next)
        enterForeground(notifier.build(next, prefs.rules()))
        armTick()
    }

    private fun armTick() {
        main.removeCallbacks(tick)
        val current = session
        if (current != null && current.running && !current.submitted && current.latched == null) {
            main.postDelayed(tick, TICK_MS)
        }
    }

    /**
     * Starts or stops the repeating other-device check.
     * Repeats only while the screen is open with its switch on, or while the notification switch is on.
     */
    private fun syncElsewherePoll() {
        if (shouldRepeatElsewhere()) {
            fetchElsewhere()
        } else {
            main.removeCallbacks(elsewherePoll)
            elsewhereGeneration += 1
            publish()
        }
    }

    /** True when a repeating now-playing check should stay scheduled. */
    private fun shouldRepeatElsewhere(): Boolean {
        if (prefs.token().isBlank()) {
            return false
        }
        if (prefs.showElsewhereNotification()) {
            return true
        }
        return uiOpen && prefs.showElsewhereUi()
    }

    /**
     * Fetches another client's now-playing once.
     * A repeat is scheduled only when [shouldRepeatElsewhere] is still true after the result arrives.
     */
    private fun fetchElsewhere() {
        main.removeCallbacks(elsewherePoll)
        val generation = ++elsewhereGeneration
        if (prefs.token().isBlank()) {
            elsewherePlay = null
            publish()
            return
        }
        val localArtist = session?.let { artistName(it.facts) }.orEmpty()
        val localTitle = session?.let { trackName(it.facts) }.orEmpty()
        worker.execute {
            val found = client.otherDevice(localArtist, localTitle)
            main.post {
                if (generation != elsewhereGeneration) {
                    return@post
                }
                elsewherePlay = found
                publish()
                if (shouldRepeatElsewhere()) {
                    main.postDelayed(elsewherePoll, prefs.elsewherePollMs())
                }
            }
        }
    }

    private val elsewherePoll = Runnable { fetchElsewhere() }

    /** Opens the ListenBrainz profile for the saved token. A failed lookup is shown on the screen. */
    private fun openProfile() {
        worker.execute {
            val target = client.accountProfileUrl()
            main.post {
                if (!target.startsWith("http")) {
                    prefs.setLastStartError(target)
                    publish()
                    return@post
                }
                val view = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(target))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(view)
            }
        }
    }

    /** Drops the current play so a stopped player is not shown as the track in progress. */
    private fun clearPlay() {
        session = null
        lastPlayback = Playback.Stopped
        main.removeCallbacks(due)
        publish()
    }

    /**
     * Sends love or hate to ListenBrainz.
     * [target] selects the phone's current track or the other-device now-playing. Poweramp is not changed.
     */
    private fun sendFeedback(score: Int, target: String) {
        val recordingMbid: String
        val recordingMsid: String
        if (target == TARGET_CURRENT) {
            recordingMbid = session?.facts?.tags?.recordingMbid.orEmpty()
            recordingMsid = ""
        } else {
            recordingMbid = elsewherePlay?.recordingMbid.orEmpty()
            recordingMsid = elsewherePlay?.recordingMsid.orEmpty()
        }
        if (recordingMbid.isBlank() && recordingMsid.isBlank()) {
            publish(http = getString(R.string.feedback_missing_id))
            return
        }
        worker.execute {
            val failure = client.submitFeedback(recordingMbid, recordingMsid, score)
            val summary = failure ?: getString(
                if (score > 0) R.string.feedback_loved else R.string.feedback_hated,
            )
            main.post { publish(http = summary) }
        }
    }

    private fun quit() {
        prefs.unregister(prefListener)
        prefs.setStoppedByUser(true)
        main.removeCallbacks(due)
        main.removeCallbacks(tick)
        main.removeCallbacks(elsewherePoll)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        // kill after the latch is committed so a sticky restart sees it and does not keep running
        Process.killProcess(Process.myPid())
    }

    private fun enterForeground(notification: android.app.Notification) {
        // the manifest type is not enough on this target; the start call has to repeat it
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        foreground = true
    }

    private fun elapsed(): Long = SystemClock.elapsedRealtime()

    /** Unix seconds without a timezone offset, which is what ListenBrainz stores. */
    private fun epoch(): Long = System.currentTimeMillis() / 1000

    companion object {
        /** Skip the current play without stopping Poweramp. */
        const val ACTION_SKIP = "io.github.mienaiyami.listenbrainz.SKIP"

        /** Stop the process until the activity is opened. */
        const val ACTION_QUIT = "io.github.mienaiyami.listenbrainz.QUIT"

        /** Ask the service to load recent listens onto the screen. */
        const val ACTION_REFRESH = "io.github.mienaiyami.listenbrainz.REFRESH"

        /** The screen is visible, so an on-screen other-device check may run. */
        const val ACTION_UI_VISIBLE = "io.github.mienaiyami.listenbrainz.UI_VISIBLE"

        /** The screen is no longer visible. */
        const val ACTION_UI_HIDDEN = "io.github.mienaiyami.listenbrainz.UI_HIDDEN"

        /** One other-device fetch for the screen, without starting a repeat. */
        const val ACTION_REFRESH_ELSEWHERE = "io.github.mienaiyami.listenbrainz.REFRESH_ELSEWHERE"

        /** Open the ListenBrainz profile for the saved token. */
        const val ACTION_OPEN_PROFILE = "io.github.mienaiyami.listenbrainz.OPEN_PROFILE"

        /** Love or hate a track already known to this app. [EXTRA_SCORE] is the ListenBrainz feedback score. */
        const val ACTION_FEEDBACK = "io.github.mienaiyami.listenbrainz.FEEDBACK"

        /** Read tags again for the current play. Used after a music folder is granted. */
        const val ACTION_REREAD_TAGS = "io.github.mienaiyami.listenbrainz.REREAD_TAGS"

        /** ListenBrainz feedback score carried by [ACTION_FEEDBACK]. */
        const val EXTRA_SCORE = "score"

        /** Which track [ACTION_FEEDBACK] applies to: [TARGET_CURRENT] or [TARGET_ELSEWHERE]. */
        const val EXTRA_TARGET = "feedback_target"

        /** The phone's current play. */
        const val TARGET_CURRENT = "current"

        /** The other-device now-playing. */
        const val TARGET_ELSEWHERE = "elsewhere"

        private const val NOTIFICATION_ID = 1
        private const val TICK_MS = 1_000L

    }
}
