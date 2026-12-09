package app.vanguard.energy

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Keeps sideloaded installs current from the project's GitHub releases.
 *
 * At most every [CHECK_EVERY_MS], or at once from Setup, the app asks GitHub for the latest release. A newer one is downloaded
 * in the background and kept only if its SHA-256 matches the release and it is signed with the same
 * key as the installed app. It is then offered in the menu; installing waits for the player, because
 * it restarts the app and counts are not saved. Nothing about the player or the game is sent.
 */
class Updater(private val context: Context) {
    /** A verified update waiting to be installed. */
    data class Ready(val version: String, val file: File)

    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val folder = File(context.cacheDir, "updates")
    private val current: PackageInfo = packageInfo(context.packageManager, context.packageName)
    /** This install's version, as shown in Setup. */
    val installedVersion: String get() = current.versionName ?: ""

    /** An update downloaded earlier that is still newer than this install, if any. */
    fun pending(): Ready? {
        val version = prefs.getString("version", null) ?: return null
        val file = File(folder, prefs.getString("file", "") ?: "")
        return if (newer(version, current.versionName) && file.isFile && trustProblem(file) == null) Ready(version, file)
        else { clear(); null }
    }

    /** What a check found: an update ready to install, nothing newer, or why it stopped. */
    sealed interface Outcome {
        data class Found(val update: Ready) : Outcome
        data class UpToDate(val latest: String) : Outcome
        data class Failed(val reason: String) : Outcome
        /** Checked too recently; only automatic checks are skipped like this. */
        data object Skipped : Outcome
    }

    /** Checks GitHub if a check is due, or now when [force]d (the Setup button). */
    suspend fun check(force: Boolean = false): Outcome = withContext(Dispatchers.IO) {
        pending()?.let { return@withContext Outcome.Found(it) }
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong("checked", 0) < CHECK_EVERY_MS) return@withContext Outcome.Skipped
        val release = try {
            Json.parseToJsonElement(get(LATEST).decodeToString()).jsonObject
        } catch (e: HttpStatus) {
            return@withContext Outcome.Failed(if (e.code == 403 || e.code == 429) "GitHub is limiting checks. Try again in an hour."
                else "GitHub answered ${e.code}. Try again later.")
        } catch (_: Exception) {
            return@withContext Outcome.Failed("Couldn't reach GitHub. Check the connection.")
        }
        prefs.edit().putLong("checked", now).apply()
        // GitHub's answer is read defensively: a field of an unexpected kind is treated as missing.
        fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
        val version = release.text("tag_name")?.removePrefix("v")
            ?: return@withContext Outcome.Failed("The latest release has no version.")
        if (!newer(version, current.versionName)) return@withContext Outcome.UpToDate(version)
        val assets = (release["assets"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        fun asset(name: String) = assets.firstOrNull { it.text("name") == name }
        val apk = asset(APK)?.text("browser_download_url")
            ?: return@withContext Outcome.Failed("Release $version has no Android app attached.")
        try {
            // GitHub records each asset's digest; the published .sha256 file is the fallback.
            val expected = asset(APK)?.text("digest")?.removePrefix("sha256:")
                ?: asset("$APK.sha256")?.text("browser_download_url")
                    ?.let { get(it).decodeToString().trim().substringBefore(' ').trim() }
                ?: return@withContext Outcome.Failed("Release $version has no checksum, so it wasn't downloaded.")
            val bytes = get(apk, MAX_APK_BYTES)
            if (!sha256(bytes).equals(expected, ignoreCase = true))
                return@withContext Outcome.Failed("The download of $version didn't match its checksum. Try again.")
            folder.deleteRecursively()
            folder.mkdirs()
            val file = File(folder, "energy-tracker-$version.apk")
            file.writeBytes(bytes)
            trustProblem(file)?.let { file.delete(); return@withContext Outcome.Failed(it) }
            prefs.edit().putString("version", version).putString("file", file.name).apply()
            Outcome.Found(Ready(version, file))
        } catch (_: Exception) {
            Outcome.Failed("The download of $version stopped. Check the connection and try again.")
        }
    }

    /**
     * Hands the update to Android's installer. Android asks the player to confirm (and, the first time,
     * to allow installs from this app), then closes the app while it updates.
     */
    fun install(update: Ready, done: (String?) -> Unit) {
        try {
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            val id = installer.createSession(params)
            installer.openSession(id).use { session ->
                session.openWrite("base.apk", 0, update.file.length()).use { out ->
                    update.file.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                InstallResult.listener = done
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val intent = Intent(context, InstallResult::class.java).setPackage(context.packageName)
                session.commit(PendingIntent.getBroadcast(context, id, intent, flags).intentSender)
            }
        } catch (e: Exception) {
            done("The update could not start. Try again later.")
        }
    }

    private fun clear() {
        prefs.edit().remove("version").remove("file").apply()
        folder.deleteRecursively()
    }

    /** Null when the file is this app, a higher version code, and signed with the installed app's key. */
    private fun trustProblem(file: File): String? {
        val pm = context.packageManager
        val archive = archiveInfo(pm, file.path) ?: return "The download isn't a readable Android app."
        if (archive.packageName != context.packageName) return "The download is a different app, so it wasn't kept."
        if (archive.longVersionCodeCompat() <= current.longVersionCodeCompat()) return "The download isn't newer than this version."
        val mine = signers(current)
        if (mine.isEmpty() || signers(archive) != mine) return "The download isn't signed like this app, so it wasn't kept."
        return null
    }

    private fun get(url: String, limit: Int = 1_048_576): ByteArray {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.setRequestProperty("Accept", "application/vnd.github+json, application/octet-stream")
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
        private const val APK = "energy-tracker.apk"
        /** GitHub allows 60 anonymous requests an hour per address; hourly stays well inside that. */
        private const val CHECK_EVERY_MS = 60 * 60 * 1000L
        private const val MAX_APK_BYTES = 64 * 1024 * 1024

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

        private fun sha256(bytes: ByteArray) =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

        @Suppress("DEPRECATION")
        private fun packageInfo(pm: PackageManager, name: String): PackageInfo =
            if (Build.VERSION.SDK_INT >= 28) pm.getPackageInfo(name, PackageManager.GET_SIGNING_CERTIFICATES)
            else pm.getPackageInfo(name, PackageManager.GET_SIGNATURES)

        @Suppress("DEPRECATION")
        private fun archiveInfo(pm: PackageManager, path: String): PackageInfo? =
            if (Build.VERSION.SDK_INT >= 28) pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNING_CERTIFICATES)
            else pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNATURES)

        @Suppress("DEPRECATION")
        private fun signers(info: PackageInfo): Set<String> {
            val signatures = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.let {
                if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory
            } else info.signatures
            return signatures.orEmpty().map { sha256(it.toByteArray()) }.toSet()
        }

        @Suppress("DEPRECATION")
        private fun PackageInfo.longVersionCodeCompat(): Long =
            if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()
    }
}

private class HttpStatus(val code: Int) : Exception("HTTP $code")

/** Receives the installer's progress: shows Android's confirmation, or reports why it stopped. */
class InstallResult : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> listener?.invoke(null)
            else -> listener?.invoke(
                if (status == PackageInstaller.STATUS_FAILURE_ABORTED) null // The player chose Cancel.
                else "The update did not install. Try again later.")
        }
    }

    companion object {
        /** Set while an install is in progress; this process is replaced once it succeeds. */
        @Volatile var listener: ((String?) -> Unit)? = null
    }
}
