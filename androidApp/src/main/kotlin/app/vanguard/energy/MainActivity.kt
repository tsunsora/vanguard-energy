package app.vanguard.energy

import android.app.Application
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val model: EnergyViewModel by viewModels()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            val session = model.session
            // While old settings are imported the launch screen simply stays up.
            if (session == null) LaunchScreen() else {
                BackHandler {
                    when {
                        session.setupOpen -> session.showSetup(false)
                        session.menuOpen -> session.showMenu(false)
                        else -> finish()
                    }
                }
                EnergyApp(session, model.updates)
            }
        }
    }
    override fun onResume() { super.onResume(); model.checkForUpdate() }
    override fun onPause() { model.session?.cancelGestures(); super.onPause() }
}

class EnergyViewModel(application: Application) : AndroidViewModel(application) {
    var session by mutableStateOf<TrackerSession?>(null)
        private set
    private val store = AndroidPreferenceStore(application)
    private var cancelMigration: (() -> Unit)? = null
    init {
        if (store.read() != null) session = TrackerSession(store)
        else cancelMigration = readLegacyPreferences(application) { legacy ->
            val preferences = legacy?.let { PreferenceCodec.migrateLegacy(it.first, it.second) } ?: Preferences()
            session = TrackerSession(store, preferences).also {
                if (legacy != null) it.savePreferences() else it.migrationUnavailable()
            }
        }
    }
    override fun onCleared() { cancelMigration?.invoke(); super.onCleared() }

    private val updater = Updater(application)
    private var checking = false
    private var status: String? = null
    private var available: AppUpdate? = null
    /** What Setup and the menu show about updates. */
    var updates by mutableStateOf(AppUpdates(updater.installedVersion, null, false, null) { checkForUpdate(force = true) })
        private set

    /**
     * Called on every return to the app, where the updater limits how often GitHub is asked, and from
     * Setup's button with [force], which always asks and reports what it found.
     */
    fun checkForUpdate(force: Boolean = false) {
        if (checking || available?.working != null) return
        checking = true
        if (force) status = "Checking…"
        publish()
        viewModelScope.launch {
            val outcome = try { updater.check(force) } finally { checking = false }
            when (outcome) {
                // A problem with the last attempt stays shown until a different version is offered.
                is Updater.Outcome.Found -> { status = null; if (available?.version != outcome.release.version) offer(outcome.release) }
                is Updater.Outcome.UpToDate -> status = if (force) "Up to date" else status
                is Updater.Outcome.Failed -> if (force) status = outcome.reason
                Updater.Outcome.Skipped -> Unit
            }
            publish()
        }
    }

    private fun publish() {
        updates = AppUpdates(updater.installedVersion, status, checking, available) { checkForUpdate(force = true) }
    }

    /** Offers [release]; [working] says what an update in progress is doing, [problem] why the last one stopped. */
    private fun offer(release: Updater.Release, working: String? = null, problem: String? = null) {
        available = AppUpdate(release.version, working, problem) { update(release) }
        publish()
    }

    /** Downloads, checks and installs [release], started only by the player from the menu or Setup. */
    private fun update(release: Updater.Release) {
        if (available?.working != null) return
        offer(release, working = "Downloading…")
        viewModelScope.launch {
            val file = try {
                updater.download(release) { percent -> viewModelScope.launch { offer(release, working = "Downloading $percent%") } }
            } catch (e: Updater.Problem) {
                // Queued behind any progress still on its way, so the reason is what stays shown.
                viewModelScope.launch { offer(release, problem = e.message) }
                return@launch
            }
            viewModelScope.launch {
                offer(release, working = "Installing…")
                updater.install(file) { failure -> viewModelScope.launch { offer(release, problem = failure) } }
            }
        }
    }
}
