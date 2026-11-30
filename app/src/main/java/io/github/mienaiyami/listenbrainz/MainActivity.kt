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
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat

/**
 * Debug screen for the token, filters, and the current listen decision.
 * Opening it clears the quit latch and starts the service.
 */
class MainActivity : AppCompatActivity() {
    private val prefs by lazy { ScrobblePrefs(this) }
    private val main = Handler(Looper.getMainLooper())
    private var populating = false
    private var manualElsewhere = false

    private val requestPermissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { }

    private val openTree = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) {
            return@registerForActivityResult
        }
        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        renderFolders()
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
        findViewById<EditText>(R.id.skip_artists).setText(prefs.skipArtists())
        findViewById<EditText>(R.id.skip_titles).setText(prefs.skipTitles())
        findViewById<EditText>(R.id.skip_genres).setText(prefs.skipGenres())
        populating = false
        renderFolders()
    }

    private fun wire() {
        val watch: (android.text.Editable?) -> Unit = { save() }
        listOf(R.id.token, R.id.api_root, R.id.skip_artists, R.id.skip_titles, R.id.skip_genres).forEach { id ->
            findViewById<EditText>(id).addTextChangedListener(SimpleTextWatcher(watch))
        }
        findViewById<SwitchCompat>(R.id.enabled).setOnCheckedChangeListener { _, _ -> save() }
        findViewById<SwitchCompat>(R.id.client_details).setOnCheckedChangeListener { _, _ -> save() }
        findViewById<SwitchCompat>(R.id.show_elsewhere).setOnCheckedChangeListener { _, _ -> save() }
        findViewById<SwitchCompat>(R.id.show_elsewhere_notification).setOnCheckedChangeListener { _, _ -> save() }
        findViewById<Button>(R.id.refresh_elsewhere).setOnClickListener {
            manualElsewhere = true
            startService(Intent(this, ScrobbleService::class.java).setAction(ScrobbleService.ACTION_REFRESH_ELSEWHERE))
        }
        findViewById<Button>(R.id.grant_folder).setOnClickListener { openTree.launch(null) }
        findViewById<Button>(R.id.copy_debug).setOnClickListener { copyDebug() }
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
            skipArtists = findViewById<EditText>(R.id.skip_artists).text.toString(),
            skipTitles = findViewById<EditText>(R.id.skip_titles).text.toString(),
            skipGenres = findViewById<EditText>(R.id.skip_genres).text.toString(),
        )
    }

    private fun render(snapshot: LiveSnapshot) {
        val rules = prefs.rules()
        val elapsed = android.os.SystemClock.elapsedRealtime()
        findViewById<TextView>(R.id.now_playing).text = StatusText.title(this, snapshot.session)
        findViewById<TextView>(R.id.decision).text = StatusText.body(this, snapshot.session, rules, elapsed)
        findViewById<TextView>(R.id.elsewhere).text = StatusText.elsewhere(
            this,
            snapshot.elsewhere,
            prefs.showElsewhereUi() || manualElsewhere,
        )
        val http = listOf(snapshot.lastHttp, snapshot.startError)
            .filter { it.isNotBlank() }
            .joinToString("\n")
        val cached = getString(R.string.cached_line, snapshot.cachedCount)
        findViewById<TextView>(R.id.http_status).text = if (http.isBlank()) cached else "$cached\n$http"
        findViewById<TextView>(R.id.recent).text = snapshot.recentText.ifBlank { getString(R.string.recent_empty) }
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
