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
 * Keeps sideloaded installs current from the project's GitHub releases, inside the app.
 *
 * At most every [CHECK_EVERY_MS], or at once from Setup, the app asks GitHub for the latest release.
 * A newer one is offered in the menu and in Setup. When the player chooses it, the APK downloads with
 * its progress shown, and is kept only if its size and SHA-256 match the release and it is this app,
 * a higher version, and signed with the installed app's key or a key that one handed over to. It then
 * goes to Android's installer, which asks the player to confirm; from Android 12, once the app has
 * updated itself, later updates install without asking. Nothing downloads or installs before the
 * player chooses to, because installing restarts the app and counts are not saved. Nothing about the
 * player or the game is sent.
 */
class Updater(private val context: Context) {
    /** A newer release that can be downloaded: where its APK is and what it must match. */
    data class Release(val version: String, val url: String, val size: Long, val sha256: String)
    /** Why an update stopped, in words for the player. */
    class Problem(message: String) : Exception(message)

    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val folder = File(context.cacheDir, "updates")
    /** This install's version, as shown in Setup. */
    val installedVersion: String = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""

    /** A newer release found by an earlier check, if this install is still older than it. */
    private fun known(): Release? {
        val version = prefs.getString("version", null)?.takeIf { newer(it, installedVersion) } ?: return null
        val url = prefs.getString("url", null) ?: return null
        val sha256 = prefs.getString("sha256", null) ?: return null
        return Release(version, url, prefs.getLong("size", 0), sha256)
    }

    /** What a check found: a newer release, nothing newer, or why it stopped. */
    sealed interface Outcome {
        data class Found(val release: Release) : Outcome
        data class UpToDate(val latest: String) : Outcome
        data class Failed(val reason: String) : Outcome
        /** Checked too recently, with nothing newer known; only automatic checks are skipped like this. */
        data object Skipped : Outcome
    }

    /** Checks GitHub if a check is due, or now when [force]d (the Setup button). */
    suspend fun check(force: Boolean = false): Outcome = withContext(Dispatchers.IO) {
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
        fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
        val version = release?.text("tag_name")?.removePrefix("v")
            ?: return@withContext Outcome.Failed("The latest release has no version.")
        if (!newer(version, installedVersion)) {
            prefs.edit().remove("version").apply()
            folder.deleteRecursively()
            return@withContext Outcome.UpToDate(version)
        }
        val assets = (release["assets"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        fun asset(name: String) = assets.firstOrNull { it.text("name") == name }
        val apk = asset(APK)
        val url = apk?.text("browser_download_url")?.takeIf { it.startsWith(DOWNLOADS) }
            ?: return@withContext Outcome.Failed("Release $version has no Android app attached.")
        // GitHub records each asset's digest; the published .sha256 file is the fallback.
        val sha256 = apk.text("digest")?.removePrefix("sha256:")
            ?: try {
                asset("$APK.sha256")?.text("browser_download_url")?.takeIf { it.startsWith(DOWNLOADS) }
                    ?.let { get(it).decodeToString().trim().substringBefore(' ').trim() }
            } catch (_: Exception) { null }
        if (sha256 == null || !sha256.matches(Regex("[0-9a-fA-F]{64}")))
            return@withContext Outcome.Failed("Release $version has no checksum, so it can't be installed from here.")
        val size = (apk["size"] as? JsonPrimitive)?.longOrNull ?: 0
        prefs.edit().putString("version", version).putString("url", url).putString("sha256", sha256).putLong("size", size).apply()
        Outcome.Found(Release(version, url, size, sha256))
    }

    /**
     * Downloads [release]'s APK, reporting [progress] in percent, and returns it once it has passed
     * every check. Throws [Problem] with the reason otherwise; nothing unverified is kept.
     */
    suspend fun download(release: Release, progress: (Int) -> Unit): File = withContext(Dispatchers.IO) {
        folder.deleteRecursively()
        folder.mkdirs()
        val partial = File(folder, "energy-tracker-${release.version}.apk.part")
        val file = File(folder, "energy-tracker-${release.version}.apk")
        val stopped = Problem("The download of ${release.version} stopped. Check the connection and try again.")
        if (release.size > MAX_APK_BYTES) throw stopped
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            val connection = open(release.url, "application/octet-stream")
            try {
                if (connection.responseCode != 200 || !connection.url.protocol.equals("https", ignoreCase = true)) throw stopped
                val total = release.size.takeIf { it > 0 } ?: connection.contentLength.toLong()
                var done = 0L
                var shown = -1
                connection.inputStream.use { input ->
                    partial.outputStream().use { out ->
                        val buffer = ByteArray(16_384)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            done += n
                            if (done > MAX_APK_BYTES || (release.size > 0 && done > release.size)) throw stopped
                            out.write(buffer, 0, n)
                            digest.update(buffer, 0, n)
                            val percent = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else 0
                            if (percent != shown) { shown = percent; progress(percent) }
                        }
                    }
                }
                if (release.size > 0 && done != release.size) throw stopped
            } finally { connection.disconnect() }
        } catch (e: Problem) {
            partial.delete(); throw e
        } catch (_: Exception) {
            partial.delete(); throw stopped
        }
        if (!digest.digest().joinToString("") { "%02x".format(it) }.equals(release.sha256, ignoreCase = true)) {
            partial.delete()
            throw Problem("The download of ${release.version} didn't match its checksum. Try again.")
        }
        if (!partial.renameTo(file)) { partial.delete(); throw stopped }
        trustProblem(file)?.let { file.delete(); throw Problem(it) }
        file
    }

    /**
     * Hands a downloaded update to Android's installer. Android asks the player to confirm (and, the
     * first time, to allow installs from this app), then closes the app while it updates. [done] hears
     * why it stopped, or null if the player cancelled; on success this process is replaced first.
     */
    fun install(file: File, done: (String?) -> Unit) {
        try {
            val installer = context.packageManager.packageInstaller
            // Sessions left by an attempt that was never confirmed.
            installer.mySessions.forEach { try { installer.abandonSession(it.sessionId) } catch (_: Exception) {} }
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                setSize(file.length())
                // From Android 12 an app that installed its own last update may update without a prompt.
                if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            val id = installer.createSession(params)
            installer.openSession(id).use { session ->
                session.openWrite("base.apk", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                InstallResult.listener = done
                // Mutable, because the installer fills in the status.
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val intent = Intent(context, InstallResult::class.java).setPackage(context.packageName)
                session.commit(PendingIntent.getBroadcast(context, id, intent, flags).intentSender)
            }
        } catch (_: Exception) {
            done("The update could not start. Try again later.")
        }
    }

    /**
     * Null when [file] is this app, signed with the installed app's key or one it handed over to, and
     * a higher version code. Android's installer enforces the same; this says why before it is asked.
     */
    internal fun trustProblem(file: File): String? {
        val pm = context.packageManager
        val archive = try { pm.getPackageArchiveInfo(file.path, SIGNER_FLAGS) } catch (_: Exception) { null }
            ?: return "The download isn't a readable Android app."
        if (archive.packageName != context.packageName) return "The download is a different app, so it wasn't kept."
        val installed = pm.getPackageInfo(context.packageName, SIGNER_FLAGS)
        if (!signersMatch(currentSigners(installed), currentSigners(archive), signerHistory(archive)))
            return "The download isn't signed like this app, so it wasn't kept."
        if (archive.longVersionCodeCompat() <= installed.longVersionCodeCompat()) return "The download isn't newer than this version."
        return null
    }

    private fun open(url: String, accept: String): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.setRequestProperty("Accept", accept)
        connection.setRequestProperty("User-Agent", "VanguardEnergy-Android")
        return connection
    }

    private fun get(url: String, limit: Int = 1_048_576): ByteArray {
        val connection = open(url, "application/vnd.github+json, application/octet-stream")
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
        /** Downloads are taken only from this project's own release assets. */
        private const val DOWNLOADS = "https://github.com/tsunsora/vanguard-energy/releases/download/"
        private const val APK = "energy-tracker.apk"
        /** GitHub allows 60 anonymous requests an hour per address; hourly stays well inside that. */
        private const val CHECK_EVERY_MS = 60 * 60 * 1000L
        private const val MAX_APK_BYTES = 64L * 1024 * 1024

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

        /**
         * Whether Android would accept the archive over the installed app: the same signer, or (from
         * Android 9) an archive whose signing history shows the installed key handing over to its own.
         */
        internal fun signersMatch(installed: Set<String>, archive: Set<String>, archiveHistory: Set<String>): Boolean {
            if (installed.isEmpty() || archive.isEmpty()) return false
            if (installed == archive) return true
            return installed.size == 1 && archive.size == 1 && installed.first() in archiveHistory
        }

        private fun sha256(bytes: ByteArray) =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

        // Android 9 and 10 only read an archive's signers when GET_SIGNATURES is also set.
        @Suppress("DEPRECATION")
        private val SIGNER_FLAGS = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
            else PackageManager.GET_SIGNATURES

        @Suppress("DEPRECATION")
        private fun currentSigners(info: PackageInfo): Set<String> {
            val modern = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else null
            return (modern?.takeIf { it.isNotEmpty() } ?: info.signatures).orEmpty().map { sha256(it.toByteArray()) }.toSet()
        }

        /** Every key the app has been signed with; only Android 9 and later record it. */
        private fun signerHistory(info: PackageInfo): Set<String> =
            if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.signingCertificateHistory.orEmpty().map { sha256(it.toByteArray()) }.toSet()
            else emptySet()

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
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                try { context.startActivity(checkNotNull(confirm).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                catch (_: Exception) { listener?.invoke("Android's install screen could not open. Try again.") }
            }
            PackageInstaller.STATUS_SUCCESS -> listener?.invoke(null)
            else -> listener?.invoke(when (status) {
                PackageInstaller.STATUS_FAILURE_ABORTED -> null // The player chose Cancel.
                PackageInstaller.STATUS_FAILURE_STORAGE -> "There isn't enough free space to install the update."
                PackageInstaller.STATUS_FAILURE_BLOCKED -> "This device blocked the update from installing."
                else -> "The update did not install. Try again later."
            })
        }
    }

    companion object {
        /** Set while an install is in progress; this process is replaced once it succeeds. */
        @Volatile var listener: ((String?) -> Unit)? = null
    }
}
