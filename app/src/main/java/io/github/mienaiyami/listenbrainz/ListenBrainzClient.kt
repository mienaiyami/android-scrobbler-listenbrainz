package io.github.mienaiyami.listenbrainz

import android.os.SystemClock
import android.util.Log
import io.github.mienaiyami.listenbrainz.listen.AdditionalInfo
import io.github.mienaiyami.listenbrainz.listen.ListenFields
import io.github.mienaiyami.listenbrainz.listen.RemotePlay
import io.github.mienaiyami.listenbrainz.listen.otherDevicePlay
import io.github.mienaiyami.listenbrainz.listen.profileUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.concurrent.TimeUnit

/**
 * Talks to a ListenBrainz-compatible API.
 * Calls are serialized and spaced so a personal client stays under the published request rate.
 */
class ListenBrainzClient(
    private val prefs: ScrobblePrefs,
    private val cache: ListenCache,
    private val versionName: String,
) {
    private val http = OkHttpClient.Builder()
        .callTimeout(30, TimeUnit.SECONDS)
        .build()
    private val rateLock = RateLock()
    private var lastCallElapsed = 0L

    /** Submits a now-playing update. Failures are reported and not cached. */
    fun submitPlayingNow(fields: ListenFields): String {
        val result = post("/1/submit-listens", payload(fields, "playing_now"))
        return result.summary
    }

    /**
     * Submits one listen.
     * A transport or HTTP failure stores the payload for a later import.
     */
    fun submitListen(fields: ListenFields): String {
        val body = payload(fields, "single")
        val result = post("/1/submit-listens", body)
        if (!result.ok) {
            cache.save(payloadObject(fields).toString(), fields.listenedAtEpochSec ?: 0L)
            return "cached: ${result.summary}"
        }
        val flushed = flushCache()
        return if (flushed.isBlank()) result.summary else "${result.summary}; $flushed"
    }

    /**
     * Sends cached listens. Successful files are deleted.
     * Called after a successful submit and when the service starts.
     */
    fun flushCache(): String {
        val pending = cache.files()
        if (pending.isEmpty()) {
            return ""
        }
        val parsed = mutableListOf<Pair<java.io.File, JSONObject>>()
        var unreadable = 0
        for (file in pending) {
            val text = try {
                file.readText()
            } catch (error: IOException) {
                unreadable += 1
                continue
            }
            val json = try {
                JSONObject(text)
            } catch (error: Exception) {
                unreadable += 1
                continue
            }
            parsed.add(file to json)
        }
        if (parsed.isEmpty()) {
            return if (unreadable == 0) "" else "cached files unreadable: $unreadable"
        }
        var sent = 0
        for (batch in parsed.chunked(IMPORT_BATCH)) {
            val type = if (batch.size == 1) "single" else "import"
            val body = JSONObject()
                .put("listen_type", type)
                .put("payload", JSONArray().apply { batch.forEach { put(it.second) } })
            val result = post("/1/submit-listens", body)
            if (!result.ok) {
                return "cache still held: ${result.summary}"
            }
            cache.delete(batch.map { it.first })
            sent += batch.size
        }
        val unread = if (unreadable == 0) "" else ", unreadable $unreadable"
        return "sent $sent cached$unread"
    }

    /**
     * Now-playing on the account that was not submitted by this app.
     * [localArtist] and [localTitle] hide a report that has no client name but matches this phone.
     */
    fun otherDevice(localArtist: String, localTitle: String): RemotePlay? {
        val user = validateUser()
        if (user.startsWith("error:") || user.isBlank()) {
            return null
        }
        val encoded = URLEncoder.encode(user, Charsets.UTF_8.name())
        val result = get("/1/user/$encoded/playing-now")
        if (!result.ok) {
            return null
        }
        return otherDevicePlay(parsePlayingNow(result.body), localArtist, localTitle)
    }

    /**
     * Sends love or hate for one recording.
     * [score] follows ListenBrainz feedback: positive loves, negative hates.
     * Returns null when the server accepts it, or a short failure description.
     */
    fun submitFeedback(recordingMbid: String, recordingMsid: String, score: Int): String? {
        if (recordingMbid.isBlank() && recordingMsid.isBlank()) {
            return "no recording id"
        }
        val body = JSONObject().put("score", score)
        if (recordingMbid.isNotBlank()) {
            body.put("recording_mbid", recordingMbid)
        } else {
            body.put("recording_msid", recordingMsid)
        }
        val result = post("/1/feedback/recording-feedback", body)
        return if (result.ok) null else result.summary
    }

    /**
     * Browser address for the account that owns the saved token.
     * An error string starts with `error:` when the token cannot be resolved.
     */
    fun accountProfileUrl(): String {
        val user = validateUser()
        if (user.startsWith("error:") || user.isBlank()) {
            return if (user.isBlank()) "error: no user" else user
        }
        return profileUrl(prefs.apiRoot(), user) ?: "error: profile url"
    }

    /**
     * Recent listens for the token's user.
     * Validates the token first because the history call needs the account name.
     */
    fun recent(): String {
        val user = validateUser()
        if (user.startsWith("error:")) {
            return user
        }
        val encoded = URLEncoder.encode(user, Charsets.UTF_8.name())
        val result = get("/1/user/$encoded/listens?count=$RECENT_COUNT")
        if (!result.ok) {
            return result.summary
        }
        return formatListens(result.body)
    }

    private fun validateUser(): String {
        val result = get("/1/validate-token")
        if (!result.ok) {
            return "error: ${result.summary}"
        }
        return try {
            val json = JSONObject(result.body)
            if (!json.optBoolean("valid")) {
                "error: token was not accepted"
            } else {
                json.optString("user_name")
            }
        } catch (error: Exception) {
            "error: token response was not readable"
        }
    }

    private fun parsePlayingNow(body: String): RemotePlay? {
        return try {
            val listens = JSONObject(body).optJSONObject("payload")?.optJSONArray("listens") ?: return null
            if (listens.length() == 0) {
                return null
            }
            val metadata = listens.optJSONObject(0)?.optJSONObject("track_metadata") ?: return null
            val info = metadata.optJSONObject("additional_info")
            RemotePlay(
                artist = metadata.optString("artist_name"),
                title = metadata.optString("track_name"),
                submissionClient = info?.optString("submission_client").orEmpty(),
                mediaPlayer = info?.optString("media_player").orEmpty(),
                recordingMbid = info?.optString("recording_mbid").orEmpty(),
                recordingMsid = info?.optString("recording_msid").orEmpty(),
            )
        } catch (error: Exception) {
            Log.w(TAG, "Playing-now response was not readable", error)
            null
        }
    }

    private fun formatListens(body: String): String {
        return try {
            val listens = JSONObject(body).optJSONObject("payload")?.optJSONArray("listens")
                ?: return ""
            val lines = mutableListOf<String>()
            for (index in 0 until listens.length()) {
                val listen = listens.optJSONObject(index) ?: continue
                val metadata = listen.optJSONObject("track_metadata") ?: continue
                val artist = metadata.optString("artist_name")
                val title = metadata.optString("track_name")
                val at = formatListenedAt(listen.optLong("listened_at", 0L))
                lines.add(if (at.isBlank()) "$artist - $title" else "$at  $artist - $title")
            }
            lines.joinToString("\n")
        } catch (error: Exception) {
            "error: listens response was not readable"
        }
    }

    /** Short local date and time for a ListenBrainz listened_at. Blank when the listen has no timestamp. */
    private fun formatListenedAt(epochSec: Long): String {
        if (epochSec <= 0L) {
            return ""
        }
        return Instant.ofEpochSecond(epochSec)
            .atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT))
    }

    private fun post(path: String, body: JSONObject): HttpResult {
        val request = base(path)
            .post(body.toString().toRequestBody(JSON_MEDIA))
            .build()
        return execute(request)
    }

    private fun get(path: String): HttpResult {
        return execute(base(path).get().build())
    }

    private fun base(path: String): Request.Builder {
        val token = prefs.token()
        return Request.Builder()
            .url(prefs.apiRoot().trimEnd('/') + path)
            .header("Authorization", "Token $token")
            .header("User-Agent", userAgent())
    }

    /** User-Agent ListenBrainz asks clients to send, including a contact URL. */
    private fun userAgent(): String {
        return "mienaiyami-listenbrainz/$versionName ( https://github.com/mienaiyami/android-scrobbler-listenbrainz )"
    }

    private fun execute(request: Request): HttpResult {
        awaitTurn()
        return try {
            http.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    HttpResult(ok = true, summary = response.code.toString(), body = text)
                } else {
                    HttpResult(ok = false, summary = "${response.code} ${text.take(BODY_SNIPPET)}", body = text)
                }
            }
        } catch (error: IOException) {
            Log.w(TAG, "ListenBrainz request failed", error)
            HttpResult(ok = false, summary = error.message ?: error.javaClass.simpleName, body = "")
        }
    }

    /** Spaces calls on this client. Must run off the main thread because it can sleep. */
    private fun awaitTurn() {
        synchronized(rateLock) {
            val now = SystemClock.elapsedRealtime()
            val wait = MIN_GAP_MS - (now - lastCallElapsed)
            if (wait > 0) {
                Thread.sleep(wait)
            }
            lastCallElapsed = SystemClock.elapsedRealtime()
        }
    }

    private fun payload(fields: ListenFields, listenType: String): JSONObject {
        return JSONObject()
            .put("listen_type", listenType)
            .put("payload", JSONArray().put(payloadObject(fields)))
    }

    private fun payloadObject(fields: ListenFields): JSONObject {
        val metadata = JSONObject()
            .put("artist_name", fields.artist)
            .put("track_name", fields.title)
        if (fields.release.isNotBlank()) {
            metadata.put("release_name", fields.release)
        }
        metadata.put("additional_info", additionalJson(fields.additional))
        val listen = JSONObject().put("track_metadata", metadata)
        val listenedAt = fields.listenedAtEpochSec
        if (listenedAt != null) {
            listen.put("listened_at", listenedAt)
        }
        return listen
    }

    private fun additionalJson(info: AdditionalInfo): JSONObject {
        val json = JSONObject()
        putText(json, "media_player", info.mediaPlayer)
        putText(json, "submission_client", info.submissionClient)
        putText(json, "submission_client_version", info.submissionClientVersion)
        putText(json, "albumartist", info.albumArtist)
        putText(json, "release_date", info.date)
        putText(json, "tracknumber", info.trackNumber)
        putText(json, "totaltracks", info.totalTracks)
        putText(json, "discnumber", info.discNumber)
        putText(json, "totaldiscs", info.totalDiscs)
        putText(json, "isrc", info.isrc)
        putText(json, "release_mbid", info.releaseMbid)
        putText(json, "release_group_mbid", info.releaseGroupMbid)
        putText(json, "recording_mbid", info.recordingMbid)
        putText(json, "track_mbid", info.trackMbid)
        val duration = info.durationMs
        if (duration != null && duration > 0) {
            json.put("duration_ms", duration)
        }
        putList(json, "artist_mbids", info.artistMbids)
        putList(json, "work_mbids", info.workMbids)
        putList(json, "tags", info.tags)
        return json
    }

    private fun putText(json: JSONObject, key: String, value: String?) {
        if (!value.isNullOrBlank()) {
            json.put(key, value)
        }
    }

    private fun putList(json: JSONObject, key: String, values: List<String>) {
        if (values.isNotEmpty()) {
            json.put(key, JSONArray(values))
        }
    }

    private data class HttpResult(val ok: Boolean, val summary: String, val body: String)

    /** Private lock so request spacing does not share a lock with anything else. */
    private class RateLock

    private companion object {
        const val TAG = "ListenBrainzClient"
        const val MIN_GAP_MS = 1_000L
        const val IMPORT_BATCH = 100
        const val RECENT_COUNT = 10
        const val BODY_SNIPPET = 300
        val JSON_MEDIA = "application/json".toMediaType()
    }
}
