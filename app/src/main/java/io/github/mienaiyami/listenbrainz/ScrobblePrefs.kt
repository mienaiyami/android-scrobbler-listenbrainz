package io.github.mienaiyami.listenbrainz

import android.content.Context
import android.content.SharedPreferences
import io.github.mienaiyami.listenbrainz.listen.RuleSettings
import io.github.mienaiyami.listenbrainz.listen.normalizeApiRoot
import io.github.mienaiyami.listenbrainz.listen.normalizeToken
import io.github.mienaiyami.listenbrainz.listen.elsewherePollMs
import io.github.mienaiyami.listenbrainz.listen.parseSkipList

/**
 * Preferences for submission, filters, and the quit latch.
 * The file name is excluded from Android backup so the token stays on this device.
 */
class ScrobblePrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Saved token with a pasted scheme prefix removed. */
    fun token(): String = normalizeToken(prefs.getString(KEY_TOKEN, "") ?: "")

    /** API root with the submit path removed when a full submit URL was pasted. */
    fun apiRoot(): String = normalizeApiRoot(prefs.getString(KEY_API, "") ?: "")

    fun enabled(): Boolean = prefs.getBoolean(KEY_ENABLED, true)

    fun clientDetails(): Boolean = prefs.getBoolean(KEY_CLIENT, true)

    /** When true, the open screen shows a now-playing submitted by another client. */
    fun showElsewhereUi(): Boolean = prefs.getBoolean(KEY_ELSEWHERE_UI, false)

    /** When true, that same now-playing is added to the ongoing notification. */
    fun showElsewhereNotification(): Boolean = prefs.getBoolean(KEY_ELSEWHERE_NOTI, false)

    /** True when the screen should use the black variant instead of the white one. */
    fun amoled(): Boolean = prefs.getBoolean(KEY_AMOLED, true)

    fun setAmoled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AMOLED, enabled).apply()
    }

    /** Saved other-device interval text. Blank means the default interval. */
    fun elsewherePollRaw(): String = prefs.getString(KEY_ELSEWHERE_POLL, "") ?: ""

    /** Other-device check interval. Blank or invalid text uses the default. */
    fun elsewherePollMs(): Long = elsewherePollMs(elsewherePollRaw())

    /** True when [key] changes whether or how often another device is checked. */
    fun isElsewherePref(key: String?): Boolean {
        return key == KEY_ELSEWHERE_UI || key == KEY_ELSEWHERE_NOTI || key == KEY_ELSEWHERE_POLL
    }

    fun skipArtists(): String = prefs.getString(KEY_SKIP_ARTIST, "") ?: ""

    fun skipTitles(): String = prefs.getString(KEY_SKIP_TITLE, "") ?: ""

    fun skipGenres(): String = prefs.getString(KEY_SKIP_GENRE, "") ?: ""

    /** True after Quit until the activity is opened again. */
    fun stoppedByUser(): Boolean = prefs.getBoolean(KEY_STOPPED, false)

    fun lastStartError(): String = prefs.getString(KEY_START_ERROR, "") ?: ""

    /** Rules the engine reads. The enable flag is the live switch, not the per-play arm. */
    fun rules(): RuleSettings {
        return RuleSettings(
            submissionEnabled = enabled(),
            artistSkips = parseSkipList(skipArtists()),
            titleSkips = parseSkipList(skipTitles()),
            genreSkips = parseSkipList(skipGenres()),
        )
    }

    /** Writes the debug screen fields. Does not change the quit latch. */
    fun saveForm(
        token: String,
        apiRoot: String,
        enabled: Boolean,
        clientDetails: Boolean,
        showElsewhereUi: Boolean,
        showElsewhereNotification: Boolean,
        elsewherePoll: String,
        skipArtists: String,
        skipTitles: String,
        skipGenres: String,
    ) {
        prefs.edit()
            .putString(KEY_TOKEN, token.trim())
            .putString(KEY_API, apiRoot.trim())
            .putBoolean(KEY_ENABLED, enabled)
            .putBoolean(KEY_CLIENT, clientDetails)
            .putBoolean(KEY_ELSEWHERE_UI, showElsewhereUi)
            .putBoolean(KEY_ELSEWHERE_NOTI, showElsewhereNotification)
            .putString(KEY_ELSEWHERE_POLL, elsewherePoll.trim())
            .putString(KEY_SKIP_ARTIST, skipArtists)
            .putString(KEY_SKIP_TITLE, skipTitles)
            .putString(KEY_SKIP_GENRE, skipGenres)
            .apply()
    }

    /**
     * Persists the quit latch before the process is killed.
     * Uses commit so a restart cannot miss the flag.
     */
    fun setStoppedByUser(stopped: Boolean) {
        prefs.edit().putBoolean(KEY_STOPPED, stopped).commit()
    }

    fun setLastStartError(message: String) {
        prefs.edit().putString(KEY_START_ERROR, message).apply()
    }

    fun register(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregister(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    companion object {
        /** Shared preferences file. Backup rules exclude this name. */
        const val FILE = "scrobbler"

        private const val KEY_TOKEN = "token"
        private const val KEY_API = "api_root"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_CLIENT = "client_details"
        private const val KEY_ELSEWHERE_UI = "show_elsewhere_ui"
        private const val KEY_ELSEWHERE_NOTI = "show_elsewhere_notification"
        private const val KEY_ELSEWHERE_POLL = "elsewhere_poll_seconds"
        private const val KEY_AMOLED = "amoled"
        private const val KEY_SKIP_ARTIST = "skip_artists"
        private const val KEY_SKIP_TITLE = "skip_titles"
        private const val KEY_SKIP_GENRE = "skip_genres"
        private const val KEY_STOPPED = "stopped_by_user"
        private const val KEY_START_ERROR = "last_start_error"
    }
}
