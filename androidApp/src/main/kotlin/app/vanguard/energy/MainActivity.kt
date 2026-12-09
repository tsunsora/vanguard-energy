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
import androidx.compose.material3.Text
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
            if (session == null) Box(Modifier.fillMaxSize().background(Color(0xffffffff)), contentAlignment = Alignment.Center) {
                Text("Vanguard Energy", color = Color(0xff1b1b1f))
            } else {
                BackHandler {
                    when {
                        session.setupOpen -> session.showSetup(false)
                        session.menuOpen -> session.showMenu(false)
                        else -> finish()
                    }
                }
                EnergyApp(session, model.update)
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
    private var ready: Updater.Ready? = null
    private var checking = false
    /** A verified update offered in the menu, with whether it is installing and why it last failed. */
    var update by mutableStateOf<AppUpdate?>(null)
        private set

    /** Called on every return to the app; the updater itself limits how often GitHub is asked. */
    fun checkForUpdate() {
        if (checking || update?.installing == true) return
        checking = true
        viewModelScope.launch {
            try { updater.check()?.let { offer(it, installing = false, problem = null) } } finally { checking = false }
        }
    }

    private fun offer(found: Updater.Ready, installing: Boolean, problem: String?) {
        ready = found
        update = AppUpdate(found.version, installing, problem) {
            val current = ready ?: return@AppUpdate
            offer(current, installing = true, problem = null)
            updater.install(current) { failure ->
                viewModelScope.launch { offer(current, installing = false, problem = failure) }
            }
        }
    }
}
