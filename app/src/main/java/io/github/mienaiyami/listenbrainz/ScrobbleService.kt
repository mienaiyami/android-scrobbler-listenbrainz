package io.github.mienaiyami.listenbrainz

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import androidx.core.content.ContextCompat
import io.github.mienaiyami.listenbrainz.listen.Effect
import io.github.mienaiyami.listenbrainz.listen.ListenEngine
import io.github.mienaiyami.listenbrainz.listen.PlaySession
import io.github.mienaiyami.listenbrainz.listen.Playback
import io.github.mienaiyami.listenbrainz.listen.RemotePlay
import io.github.mienaiyami.listenbrainz.listen.artistName
import io.github.mienaiyami.listenbrainz.listen.listenFields
import io.github.mienaiyami.listenbrainz.listen.mergeTags
import io.github.mienaiyami.listenbrainz.listen.nextDelayMs
import io.github.mienaiyami.listenbrainz.listen.trackName
import java.util.concurrent.Executors

/**
 * Foreground listener for Poweramp.
 * Owns the play clock, tag reads, and ListenBrainz calls.
 */
class ScrobbleService : Service() {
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

    private val tick = Runnable { publish() }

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

    private val playerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: android.content.Context, intent: Intent) {
            handle(intent)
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
        val filter = IntentFilter().apply {
            addAction(PowerampEvents.ACTION_TRACK)
            addAction(PowerampEvents.ACTION_STATUS)
        }
        ContextCompat.registerReceiver(this, playerReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
        readSticky(PowerampEvents.ACTION_TRACK)
        readSticky(PowerampEvents.ACTION_STATUS)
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
        try {
            unregisterReceiver(playerReceiver)
        } catch (ignored: IllegalArgumentException) {
            // receiver was not registered when Quit stopped the service during onCreate
        }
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
        }
        val incoming = PowerampEvents.incoming(intent) ?: return
        val playback = incoming.playback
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
        for (effect in step.effects) {
            if (current != null) {
                dispatch(effect, current)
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
                    main.postDelayed(elsewherePoll, ELSEWHERE_POLL_MS)
                }
            }
        }
    }

    private val elsewherePoll = Runnable { fetchElsewhere() }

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

    private fun readSticky(action: String) {
        val sticky = ContextCompat.registerReceiver(
            this,
            null,
            IntentFilter(action),
            ContextCompat.RECEIVER_EXPORTED,
        )
        if (sticky != null) {
            handle(sticky)
        }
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

        private const val NOTIFICATION_ID = 1
        private const val TICK_MS = 1_000L

        /** How often another device's now-playing is refreshed while that switch is on. */
        private const val ELSEWHERE_POLL_MS = 30_000L
    }
}
