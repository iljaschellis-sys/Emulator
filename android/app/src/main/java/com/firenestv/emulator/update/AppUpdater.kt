package com.firenestv.emulator.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.firenestv.emulator.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseInfo(
    val tagName: String,
    val versionName: String,
    val downloadUrl: String,
    val releaseNotes: String,
    val sizeBytes: Long,
    val isNewer: Boolean
)

/**
 * Checks GitHub Releases for a newer FireNES TV APK, downloads it to app cache,
 * and opens the native Fire TV / Android TV package installer via FileProvider.
 */
object AppUpdater {
    private const val REPO_LATEST_API =
        "https://api.github.com/repos/iljaschellis-sys/Emulator/releases/latest"
    private const val PREFERRED_APK_NAME = "FireNES-TV-release.apk"

    suspend fun checkForUpdate(): Result<ReleaseInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(REPO_LATEST_API).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 10_000
                requestMethod = "GET"
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "FireNES-TV/${BuildConfig.VERSION_NAME}")
            }
            try {
                val code = conn.responseCode
                check(code in 200..299) { "GitHub API Fehler (HTTP $code)" }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)

                val tagName = json.optString("tag_name", "").ifBlank { error("Kein Release-Tag gefunden") }
                val cleanRemote = tagName.removePrefix("v").trim()
                val releaseNotes = json.optString("body", "")
                val assets = json.optJSONArray("assets") ?: error("Keine APK im Release gefunden")

                var downloadUrl: String? = null
                var sizeBytes = 0L
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    val name = asset.optString("name", "")
                    if (name.equals(PREFERRED_APK_NAME, ignoreCase = true) ||
                        (downloadUrl == null && name.endsWith(".apk", ignoreCase = true) && !name.contains("debug", ignoreCase = true))
                    ) {
                        downloadUrl = asset.optString("browser_download_url", "")
                        sizeBytes = asset.optLong("size", 0L)
                        if (name.equals(PREFERRED_APK_NAME, ignoreCase = true)) break
                    }
                }

                check(!downloadUrl.isNullOrBlank()) { "Keine Release-APK gefunden" }

                val currentClean = BuildConfig.VERSION_NAME.removeSuffix("-debug").removePrefix("v").trim()
                val isNewer = compareVersions(cleanRemote, currentClean) > 0

                ReleaseInfo(
                    tagName = tagName,
                    versionName = cleanRemote,
                    downloadUrl = downloadUrl,
                    releaseNotes = releaseNotes,
                    sizeBytes = sizeBytes,
                    isNewer = isNewer
                )
            } finally {
                conn.disconnect()
            }
        }
    }

    suspend fun downloadApk(
        context: Context,
        url: String,
        onProgress: (percent: Int) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val target = File(updatesDir, PREFERRED_APK_NAME)
            if (target.exists()) target.delete()

            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "FireNES-TV/${BuildConfig.VERSION_NAME}")
            }

            try {
                val code = conn.responseCode
                check(code in 200..299) { "Download fehlgeschlagen (HTTP $code)" }
                val total = conn.contentLengthLong.coerceAtLeast(1L)
                var downloaded = 0L
                var lastReported = -1

                conn.inputStream.use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                            if (pct != lastReported) {
                                lastReported = pct
                                onProgress(pct)
                            }
                        }
                    }
                }
                check(target.exists() && target.length() > 100_000L) {
                    "Heruntergeladene APK ist unvollständig"
                }
                target
            } finally {
                conn.disconnect()
            }
        }
    }

    fun canRequestPackageInstalls(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun openInstallPermissionSettings(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                val intent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                true
            }.getOrDefault(false)
        } else {
            true
        }
    }

    fun launchInstaller(context: Context, apkFile: File): Result<Unit> {
        return runCatching {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    internal fun compareVersions(a: String, b: String): Int {
        val partsA = a.split(".").map { it.toIntOrNull() ?: 0 }
        val partsB = b.split(".").map { it.toIntOrNull() ?: 0 }
        val len = maxOf(partsA.size, partsB.size)
        for (i in 0 until len) {
            val va = partsA.getOrElse(i) { 0 }
            val vb = partsB.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }
}
