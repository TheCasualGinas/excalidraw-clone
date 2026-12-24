package com.excalidraw.android.io

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.max

data class ReleaseUpdateInfo(
    val tagName: String,
    val versionName: String,
    val releaseNotes: String,
    val apkDownloadUrl: String,
    val apkFileName: String,
    val apkSizeBytes: Long
)

sealed class UpdateUiState {
    data object Idle : UpdateUiState()
    data object Checking : UpdateUiState()
    data class Available(val info: ReleaseUpdateInfo) : UpdateUiState()
    data class Downloading(val info: ReleaseUpdateInfo, val progressPercent: Int) : UpdateUiState()
    data class ReadyToInstall(val info: ReleaseUpdateInfo, val apkFilePath: String) : UpdateUiState()
    data class UpToDate(val currentVersion: String) : UpdateUiState()
    data class Error(val message: String) : UpdateUiState()
}

/**
 * Lightweight zero-dependency GitHub Releases in-app updater.
 * Checks releases/latest, downloads the signed APK with progress, and invokes PackageInstaller.
 */
object AppUpdater {

    const val REPO_OWNER = "TheCasualGinas"
    const val REPO_NAME = "excalidraw-clone"
    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases/latest"

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Compares semantic versions (supports leading "v" and pre-release suffixes like "-alpha").
     * Returns true strictly when [remoteTag] is newer than [currentVersion].
     */
    fun isNewerVersion(remoteTag: String, currentVersion: String): Boolean {
        val remote = parseSemVer(remoteTag)
        val current = parseSemVer(currentVersion)
        val len = max(remote.numbers.size, current.numbers.size)
        for (i in 0 until len) {
            val r = remote.numbers.getOrElse(i) { 0 }
            val c = current.numbers.getOrElse(i) { 0 }
            if (r != c) return r > c
        }
        // Same numeric version: final release > pre-release
        if (remote.preRelease == null && current.preRelease != null) return true
        if (remote.preRelease != null && current.preRelease == null) return false
        if (remote.preRelease != null && current.preRelease != null) {
            return remote.preRelease > current.preRelease
        }
        return false
    }

    private data class SemVer(val numbers: List<Int>, val preRelease: String?)

    private fun parseSemVer(raw: String): SemVer {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V")
        val parts = cleaned.split("-", limit = 2)
        val nums = parts[0].split(".").map { it.toIntOrNull() ?: 0 }
        val pre = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
        return SemVer(nums, pre)
    }

    fun checkLatestRelease(currentVersion: String): ReleaseUpdateInfo? {
        val conn = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8_000
            readTimeout = 8_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "ExcalidrawCloneAndroid/$currentVersion")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("GitHub API trả về HTTP $code")
            }
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val root = json.parseToJsonElement(body).jsonObject
            val tagName = root["tag_name"]?.jsonPrimitive?.content ?: return null
            if (!isNewerVersion(tagName, currentVersion)) return null

            val notes = root["body"]?.jsonPrimitive?.content.orEmpty()
            val assets = root["assets"]?.jsonArray ?: return null
            val apkAssets = assets
                .mapNotNull { it.jsonObject }
                .filter { asset ->
                    val name = asset["name"]?.jsonPrimitive?.content.orEmpty()
                    name.endsWith(".apk", ignoreCase = true)
                }
            val apkAsset = apkAssets.firstOrNull { asset ->
                val name = asset["name"]?.jsonPrimitive?.content.orEmpty()
                name.startsWith("excalidraw-clone", ignoreCase = true)
            } ?: apkAssets.firstOrNull() ?: return null

            val downloadUrl = apkAsset["browser_download_url"]?.jsonPrimitive?.content ?: return null
            val fileName = apkAsset["name"]?.jsonPrimitive?.content ?: "update.apk"
            val sizeBytes = apkAsset["size"]?.jsonPrimitive?.longOrNull ?: 0L

            return ReleaseUpdateInfo(
                tagName = tagName,
                versionName = tagName.removePrefix("v").removePrefix("V"),
                releaseNotes = notes,
                apkDownloadUrl = downloadUrl,
                apkFileName = fileName,
                apkSizeBytes = sizeBytes
            )
        } finally {
            conn.disconnect()
        }
    }

    fun downloadApk(
        context: Context,
        info: ReleaseUpdateInfo,
        onProgress: (Int) -> Unit
    ): File {
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        // Clean old cached update APKs
        updatesDir.listFiles()?.forEach { it.delete() }
        val targetFile = File(updatesDir, info.apkFileName.ifBlank { "excalidraw-clone-update.apk" })

        var currentUrl = info.apkDownloadUrl
        var redirects = 0
        var conn: HttpURLConnection
        while (true) {
            conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 12_000
                readTimeout = 20_000
                setRequestProperty("User-Agent", "ExcalidrawCloneAndroid")
            }
            val code = conn.responseCode
            if (code in 300..399 && redirects < 5) {
                val loc = conn.getHeaderField("Location")
                    ?: throw IllegalStateException("Redirect thiếu Location")
                conn.disconnect()
                currentUrl = loc
                redirects++
            } else if (code in 200..299) {
                break
            } else {
                conn.disconnect()
                throw IllegalStateException("Tải APK thất bại (HTTP $code)")
            }
        }

        try {
            val totalBytes = conn.contentLengthLong.takeIf { it > 0L } ?: info.apkSizeBytes
            conn.inputStream.use { input ->
                targetFile.outputStream().use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var downloaded = 0L
                    var lastReported = -1
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (totalBytes > 0L) {
                            val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                            if (pct != lastReported) {
                                lastReported = pct
                                onProgress(pct)
                            }
                        }
                    }
                    output.flush()
                }
            }
            onProgress(100)
            return targetFile
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Launches Android PackageInstaller for [apkFile].
     * Returns true if installer launched, or false if the user was redirected to grant
     * "Install unknown apps" permission first.
     */
    fun installApk(context: Context, apkFile: File): Boolean {
        if (!context.packageManager.canRequestPackageInstalls()) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(permIntent)
            return false
        }

        val apkUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(installIntent)
        return true
    }
}
