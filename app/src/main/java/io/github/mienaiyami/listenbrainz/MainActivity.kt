package io.github.mienaiyami.listenbrainz

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.util.TypedValue
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import com.google.android.material.R as MaterialR
import io.github.mienaiyami.listenbrainz.listen.Decision
import io.github.mienaiyami.listenbrainz.listen.Playback
import io.github.mienaiyami.listenbrainz.listen.decision

/**
 * Debug screen for the token, filters, and the current listen decision.
 * Opening it clears the quit latch and starts the service.
 */
class MainActivity : AppCompatActivity() {
    private val prefs by lazy { ScrobblePrefs(this) }
    private val main = Handler(Looper.getMainLooper())
    private var populating = false
    private var manualElsewhere = false
    private var recentExpanded = false

    private val requestPermissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { }

    private val openTree = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) {
            return@registerForActivityResult
        }
        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        renderFolders()
        startService(Intent(this, ScrobbleService::class.java).setAction(ScrobbleService.ACTION_REREAD_TAGS))
    }

    private val tick = object : Runnable {
        override fun run() {
            render(ScrobbleLive.snapshot)
            main.postDelayed(this, 1000)
        }
    }

    private val liveListener: (LiveSnapshot) -> Unit = { snapshot ->
        render(snapshot)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(if (ScrobblePrefs(this).amoled()) R.style.Theme_Amoled else R.style.Theme_Paper)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        populate()
        wire()
        requestNeededPermissions()
        requestBatteryExemption()
        prefs.setStoppedByUser(false)
        ContextCompat.startForegroundService(this, Intent(this, ScrobbleService::class.java))
    }

    override fun onStart() {
        super.onStart()
        ScrobbleLive.add(liveListener)
        main.post(tick)
        startService(Intent(this, ScrobbleService::class.java).setAction(ScrobbleService.ACTION_UI_VISIBLE))
    }

    override fun onStop() {
        manualElsewhere = false
        main.removeCallbacks(tick)
        ScrobbleLive.remove(liveListener)
        startService(Intent(this, ScrobbleService::class.java).setAction(ScrobbleService.ACTION_UI_HIDDEN))
        super.onStop()
    }

    override fun onPause() {
        save()
        super.onPause()
    }

    private fun populate() {
        populating = true
        findViewById<EditText>(R.id.token).setText(prefs.token())
        findViewById<EditText>(R.id.api_root).setText(prefs.apiRoot())
        findViewById<SwitchCompat>(R.id.enabled).isChecked = prefs.enabled()
        findViewById<SwitchCompat>(R.id.client_details).isChecked = prefs.clientDetails()
        findViewById<SwitchCompat>(R.id.show_elsewhere).isChecked = prefs.showElsewhereUi()
        findViewById<SwitchCompat>(R.id.show_elsewhere_notification).isChecked = prefs.showElsewhereNotification()
        findViewById<SwitchCompat>(R.id.amoled).isChecked = prefs.amoled()
        findViewById<EditText>(R.id.skip_artists).setText(prefs.skipArtists())
        findViewById<EditText>(R.id.skip_titles).setText(prefs.skipTitles())
        findViewById<EditText>(R.id.skip_genres).setText(prefs.skipGenres())
        findViewById<EditText>(R.id.elsewhere_poll).setText(prefs.elsewherePollRaw())
        populating = false
        renderFolders()
        applySections(ScrobbleLive.snapshot)
    }

    private fun wire() {
        val watch: (android.text.Editable?) -> Unit = { save() }
        listOf(
            R.id.token,
            R.id.api_root,
            R.id.elsewhere_poll,
            R.id.skip_artists,
            R.id.skip_titles,
            R.id.skip_genres,
        ).forEach { id ->
            findViewById<EditText>(id).addTextChangedListener(SimpleTextWatcher(watch))
        }
        findViewById<SwitchCompat>(R.id.enabled).setOnCheckedChangeListener { _, _ -> save() }
        findViewById<SwitchCompat>(R.id.client_details).setOnCheckedChangeListener { _, _ -> save() }
        findViewById<SwitchCompat>(R.id.show_elsewhere).setOnCheckedChangeListener { _, _ -> save() }
        findViewById<SwitchCompat>(R.id.show_elsewhere_notification).setOnCheckedChangeListener { _, _ -> save() }
        findViewById<SwitchCompat>(R.id.amoled).setOnCheckedChangeListener { _, checked ->
            if (populating || checked == prefs.amoled()) {
                return@setOnCheckedChangeListener
            }
            prefs.setAmoled(checked)
            recreate()
        }
        findViewById<Button>(R.id.love_current).setOnClickListener {
            feedback(1, ScrobbleService.TARGET_CURRENT)
        }
        findViewById<Button>(R.id.hate_current).setOnClickListener {
            feedback(-1, ScrobbleService.TARGET_CURRENT)
        }
        findViewById<Button>(R.id.love_elsewhere).setOnClickListener {
            feedback(1, ScrobbleService.TARGET_ELSEWHERE)
        }
        findViewById<Button>(R.id.hate_elsewhere).setOnClickListener {
            feedback(-1, ScrobbleService.TARGET_ELSEWHERE)
        }
        findViewById<Button>(R.id.open_profile).setOnClickListener {
            startService(Intent(this, ScrobbleService::class.java).setAction(ScrobbleService.ACTION_OPEN_PROFILE))
        }
        findViewById<Button>(R.id.open_github).setOnClickListener {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(getString(R.string.github_repo_url))))
        }
        findViewById<Button>(R.id.refresh_elsewhere).setOnClickListener {
            manualElsewhere = true
            startService(Intent(this, ScrobbleService::class.java).setAction(ScrobbleService.ACTION_REFRESH_ELSEWHERE))
        }
        findViewById<Button>(R.id.grant_folder).setOnClickListener { openTree.launch(null) }
        findViewById<Button>(R.id.copy_debug).setOnClickListener { copyDebug() }
        findViewById<TextView>(R.id.recent_toggle).setOnClickListener {
            recentExpanded = !recentExpanded
            applySections(ScrobbleLive.snapshot)
        }
        findViewById<Button>(R.id.refresh_listens).setOnClickListener {
            startService(Intent(this, ScrobbleService::class.java).setAction(ScrobbleService.ACTION_REFRESH))
        }
        findViewById<Button>(R.id.quit).setOnClickListener {
            save()
            startService(Intent(this, ScrobbleService::class.java).setAction(ScrobbleService.ACTION_QUIT))
        }
    }

    private fun save() {
        if (populating) {
            return
        }
        prefs.saveForm(
            token = findViewById<EditText>(R.id.token).text.toString(),
            apiRoot = findViewById<EditText>(R.id.api_root).text.toString(),
            enabled = findViewById<SwitchCompat>(R.id.enabled).isChecked,
            clientDetails = findViewById<SwitchCompat>(R.id.client_details).isChecked,
            showElsewhereUi = findViewById<SwitchCompat>(R.id.show_elsewhere).isChecked,
            showElsewhereNotification = findViewById<SwitchCompat>(R.id.show_elsewhere_notification).isChecked,
            elsewherePoll = findViewById<EditText>(R.id.elsewhere_poll).text.toString(),
            skipArtists = findViewById<EditText>(R.id.skip_artists).text.toString(),
            skipTitles = findViewById<EditText>(R.id.skip_titles).text.toString(),
            skipGenres = findViewById<EditText>(R.id.skip_genres).text.toString(),
        )
        applySections(ScrobbleLive.snapshot)
    }

    private fun render(snapshot: LiveSnapshot) {
        val rules = prefs.rules()
        val elapsed = android.os.SystemClock.elapsedRealtime()
        val decisionView = findViewById<TextView>(R.id.decision)
        findViewById<TextView>(R.id.now_playing).text = StatusText.title(this, snapshot.session, snapshot.playback)
        decisionView.text = StatusText.body(
            this,
            snapshot.session,
            snapshot.playback,
            rules,
            elapsed,
            tokenMissing = false,
        )
        val choice = decision(snapshot.session, elapsed, rules)
        val decisionWarns = choice is Decision.Skipped ||
            decisionView.text.contains(getString(R.string.status_genre_unavailable))
        decisionView.setTextColor(
            themeColor(if (decisionWarns) MaterialR.attr.colorTertiary else MaterialR.attr.colorOnSurface),
        )
        findViewById<TextView>(R.id.elsewhere).text = StatusText.elsewhere(
            this,
            snapshot.elsewhere,
            prefs.showElsewhereUi() || manualElsewhere,
        )
        val result = StatusText.serverResult(this, snapshot.lastHttp)
        val statusLines = mutableListOf<String>()
        if (snapshot.cachedCount > 0) {
            statusLines.add(getString(R.string.cached_line, snapshot.cachedCount))
        }
        if (result.isNotBlank()) {
            statusLines.add(getString(R.string.http_last, result))
        }
        val httpView = findViewById<TextView>(R.id.http_status)
        httpView.text = statusLines.joinToString("\n")
        httpView.visibility = if (statusLines.isEmpty()) View.GONE else View.VISIBLE
        httpView.setTextColor(
            themeColor(if (looksLikeProblem(snapshot.lastHttp)) MaterialR.attr.colorError else MaterialR.attr.colorOnSurface),
        )
        val startError = findViewById<TextView>(R.id.start_error)
        startError.text = snapshot.startError
        startError.visibility = if (snapshot.startError.isBlank()) View.GONE else View.VISIBLE
        findViewById<TextView>(R.id.recent).text = snapshot.recentText.ifBlank { getString(R.string.recent_empty) }
        applySections(snapshot)
    }

    /**
     * Shows a section's extra controls only when that section's switch is on and a token is saved.
     * Child rows stay out of the list instead of sitting there disabled.
     */
    private fun applySections(snapshot: LiveSnapshot) {
        val tokenOk = prefs.token().isNotBlank()
        show(R.id.token_warning, !tokenOk)
        show(R.id.api_root, tokenOk)
        show(R.id.open_profile, tokenOk)
        show(R.id.recent_toggle, tokenOk)
        show(R.id.recent_body, tokenOk && recentExpanded)
        findViewById<TextView>(R.id.recent_toggle).text = getString(
            if (recentExpanded) R.string.recent_hide else R.string.section_recent,
        )
        show(R.id.section_submit, tokenOk)
        show(R.id.section_elsewhere, tokenOk)
        val submitting = tokenOk && findViewById<SwitchCompat>(R.id.enabled).isChecked
        show(R.id.submit_details, submitting)
        val elsewhereOn = tokenOk && findViewById<SwitchCompat>(R.id.show_elsewhere).isChecked
        show(R.id.elsewhere_details, elsewhereOn)
        val play = snapshot.elsewhere
        val hasRecordingId = play != null && (play.recordingMbid.isNotBlank() || play.recordingMsid.isNotBlank())
        show(R.id.feedback_warning, elsewhereOn && play != null && !hasRecordingId)
        findViewById<Button>(R.id.love_elsewhere).isEnabled = elsewhereOn && hasRecordingId
        findViewById<Button>(R.id.hate_elsewhere).isEnabled = elsewhereOn && hasRecordingId
        val active = snapshot.playback == Playback.Playing || snapshot.playback == Playback.Paused
        val currentTags = snapshot.session?.facts?.tags
        val currentId = currentTags?.recordingMbid?.isNotBlank() == true
        val tagsReady = currentTags?.attempted == true
        show(R.id.current_feedback, tokenOk && active)
        val currentWarning = findViewById<TextView>(R.id.current_feedback_warning)
        val tagFailure = currentTags?.failure.orEmpty()
        if (tagFailure.isNotBlank()) {
            currentWarning.text = tagFailure
        } else {
            currentWarning.setText(
                if (currentTags?.opened == true) R.string.feedback_missing_id else R.string.feedback_file_unreadable,
            )
        }
        show(R.id.current_feedback_warning, tokenOk && active && tagsReady && !currentId)
        findViewById<Button>(R.id.love_current).isEnabled = tokenOk && active && currentId
        findViewById<Button>(R.id.hate_current).isEnabled = tokenOk && active && currentId
    }

    private fun show(id: Int, visible: Boolean) {
        findViewById<View>(id).visibility = if (visible) View.VISIBLE else View.GONE
    }

    /** True when a ListenBrainz status line is a failure rather than a normal acknowledgement. */
    private fun looksLikeProblem(status: String): Boolean {
        val text = status.trim().lowercase()
        return text.startsWith("cached") || text.startsWith("error") || text.startsWith("4") || text.startsWith("5")
    }

    private fun themeColor(attr: Int): Int {
        val typed = TypedValue()
        theme.resolveAttribute(attr, typed, true)
        return typed.data
    }

    /**
     * Love is a positive ListenBrainz score. Hate is a negative one.
     * [target] is the current play or the other-device now-playing. Poweramp is not changed.
     */
    private fun feedback(score: Int, target: String) {
        startService(
            Intent(this, ScrobbleService::class.java)
                .setAction(ScrobbleService.ACTION_FEEDBACK)
                .putExtra(ScrobbleService.EXTRA_SCORE, score)
                .putExtra(ScrobbleService.EXTRA_TARGET, target),
        )
    }

    private fun renderFolders() {
        val count = contentResolver.persistedUriPermissions.count { it.isReadPermission }
        findViewById<TextView>(R.id.folder_count).text = getString(R.string.folder_count, count)
    }

    private fun copyDebug() {
        val text = StatusText.debug(this, ScrobbleLive.snapshot, prefs.rules())
        val clipboard = getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText("scrobble", text))
        Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
    }

    private fun requestNeededPermissions() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 33) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
            needed.add(Manifest.permission.READ_MEDIA_AUDIO)
        } else {
            needed.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        requestPermissions.launch(needed.toTypedArray())
    }

    private fun requestBatteryExemption() {
        val power = getSystemService(PowerManager::class.java)
        if (power.isIgnoringBatteryOptimizations(packageName)) {
            return
        }
        val intent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$packageName"),
        )
        try {
            startActivity(intent)
        } catch (error: Exception) {
            Log.w(TAG, "Battery exemption screen was not available", error)
        }
    }

    private companion object {
        const val TAG = "MainActivity"
    }
}

/** Forwards text edits without holding the activity's other listener shape. */
private class SimpleTextWatcher(
    private val onChange: (android.text.Editable?) -> Unit,
) : android.text.TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit

    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

    override fun afterTextChanged(s: android.text.Editable?) {
        onChange(s)
    }
}
