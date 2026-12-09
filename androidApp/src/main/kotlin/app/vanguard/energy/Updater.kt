package app.vanguard.energy

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Tells sideloaded installs about newer versions in the project's GitHub releases.
 *
 * At most every [CHECK_EVERY_MS], or at once from Setup, the app asks GitHub for the latest release's
 * version. A newer one is offered in the menu and in Setup, and choosing it opens the release page in
 * the browser, where the player downloads and installs it as they would any other file. The app itself
 * never downloads or installs anything, so it needs no permission to install apps. Nothing about the
 * player or the game is sent.
 */
class Updater(private val context: Context) {
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    /** This install's version, as shown in Setup. */
    val installedVersion: String = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""

    /** A newer version found by an earlier check, if this install is still older than it. */
    private fun known(): String? = prefs.getString("version", null)?.takeIf { newer(it, installedVersion) }

    /** What a check found: a newer version, nothing newer, or why it stopped. */
    sealed interface Outcome {
        data class Found(val version: String) : Outcome
        data class UpToDate(val latest: String) : Outcome
        data class Failed(val reason: String) : Outcome
        /** Checked too recently, with nothing newer known; only automatic checks are skipped like this. */
        data object Skipped : Outcome
    }

    /** Checks GitHub if a check is due, or now when [force]d (the Setup button). */
    suspend fun check(force: Boolean = false): Outcome = withContext(Dispatchers.IO) {
        // Versions up to 1.7.9 downloaded updates to install themselves; nothing is kept here any more.
        File(context.cacheDir, "updates").deleteRecursively()
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong("checked", 0) < CHECK_EVERY_MS)
            return@withContext known()?.let { Outcome.Found(it) } ?: Outcome.Skipped
        val release = try {
            Json.parseToJsonElement(get(LATEST).decodeToString()) as? JsonObject
        } catch (e: HttpStatus) {
            return@withContext Outcome.Failed(if (e.code == 403 || e.code == 429) "GitHub is limiting checks. Try again in an hour."
                else "GitHub answered ${e.code}. Try again later.")
        } catch (_: Exception) {
            return@withContext Outcome.Failed("Couldn't reach GitHub. Check the connection.")
        }
        prefs.edit().putLong("checked", now).remove("file").apply()
        // GitHub's answer is read defensively: a field of an unexpected kind is treated as missing.
        val version = (release?.get("tag_name") as? JsonPrimitive)?.contentOrNull?.removePrefix("v")
            ?: return@withContext Outcome.Failed("The latest release has no version.")
        if (!newer(version, installedVersion)) {
            prefs.edit().remove("version").apply()
            return@withContext Outcome.UpToDate(version)
        }
        prefs.edit().putString("version", version).apply()
        Outcome.Found(version)
    }

    /**
     * Opens the latest release's page in the browser. The address is fixed, never one read from the
     * network. Returns why it could not open, or null once it has.
     */
    fun openDownloadPage(): String? = try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(DOWNLOAD_PAGE)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        null
    } catch (_: Exception) {
        "No browser could open the download page. Visit github.com/tsunsora/vanguard-energy/releases."
    }

    private fun get(url: String, limit: Int = 1_048_576): ByteArray {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("User-Agent", "VanguardEnergy-Android")
        try {
            if (connection.responseCode != 200) throw HttpStatus(connection.responseCode)
            if (!connection.url.protocol.equals("https", ignoreCase = true)) error("Insecure redirect")
            return connection.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16_384)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > limit) error("Too large")
                }
                out.toByteArray()
            }
        } finally { connection.disconnect() }
    }

    companion object {
        private const val LATEST = "https://api.github.com/repos/tsunsora/vanguard-energy/releases/latest"
        private const val DOWNLOAD_PAGE = "https://github.com/tsunsora/vanguard-energy/releases/latest"
        /** GitHub allows 60 anonymous requests an hour per address; hourly stays well inside that. */
        private const val CHECK_EVERY_MS = 60 * 60 * 1000L

        /** Compares dotted versions numerically: 1.10.0 is newer than 1.9.2. */
        fun newer(candidate: String, installed: String?): Boolean {
            fun parts(v: String?) = v.orEmpty().substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
            val a = parts(candidate)
            val b = parts(installed)
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = a.getOrElse(i) { 0 }
                val y = b.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return false
        }
    }
}

private class HttpStatus(val code: Int) : Exception("HTTP $code")
