package com.aurelia.keyboard.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.aurelia.keyboard.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val changelog: String
)

sealed class UpdateState {
    data object Idle : UpdateState()
    data object Checking : UpdateState()
    data object UpToDate : UpdateState()
    data class Available(val info: UpdateInfo) : UpdateState()
    data class Downloading(val info: UpdateInfo, val progress: Int, val downloadedBytes: Long, val totalBytes: Long) : UpdateState()
    data class ReadyToInstall(val info: UpdateInfo, val apkFile: File) : UpdateState()
    data class NeedsInstallPermission(val info: UpdateInfo, val apkFile: File) : UpdateState()
    data class Error(val message: String) : UpdateState()
}

/**
 * Inbuilt OTA Update Engine for Patrick's Keyboard.
 * Checks version.json directly on GitHub, downloads the compact APK with live progress,
 * requests unknown-source install permission when needed, and opens the Android installer.
 */
object AppUpdateManager {

    private const val VERSION_JSON_URL =
        "https://raw.githubusercontent.com/abhipatrik/patricks-keyboard/main/version.json"

    suspend fun checkForUpdate(): UpdateState = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            val url = URL("$VERSION_JSON_URL?t=${System.currentTimeMillis()}")
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 10_000
                useCaches = false
                setRequestProperty("Cache-Control", "no-cache")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                return@withContext UpdateState.Error("Server returned HTTP $code")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val remoteCode = json.getInt("versionCode")
            val remoteName = json.getString("versionName")
            val apkUrl = json.getString("apkUrl")
            val changelog = json.optString("changelog", "Bug fixes and improvements.")

            if (remoteCode > BuildConfig.VERSION_CODE) {
                UpdateState.Available(
                    UpdateInfo(
                        versionCode = remoteCode,
                        versionName = remoteName,
                        apkUrl = apkUrl,
                        changelog = changelog
                    )
                )
            } else {
                UpdateState.UpToDate
            }
        } catch (e: Exception) {
            UpdateState.Error(e.localizedMessage ?: "Unable to check for updates")
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun downloadUpdate(
        context: Context,
        info: UpdateInfo,
        onProgress: (downloaded: Long, total: Long, percent: Int) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            val updateDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val outFile = File(updateDir, "PatricksKeyboard-${info.versionName}.apk")
            if (outFile.exists()) outFile.delete()

            val currentUrl = followRedirects(info.apkUrl)
            conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                return@withContext Result.failure(Exception("Download failed (HTTP $code)"))
            }

            val total = conn.contentLengthLong.coerceAtLeast(-1L)
            var downloaded = 0L
            val buffer = ByteArray(16 * 1024)

            conn.inputStream.use { input ->
                FileOutputStream(outFile).use { output ->
                    var read = input.read(buffer)
                    var lastPct = -1
                    while (read != -1) {
                        output.write(buffer, 0, read)
                        downloaded += read
                        val pct = if (total > 0) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else -1
                        if (pct != lastPct || total <= 0) {
                            lastPct = pct
                            withContext(Dispatchers.Main) {
                                onProgress(downloaded, total, pct)
                            }
                        }
                        read = input.read(buffer)
                    }
                    output.flush()
                }
            }

            if (outFile.length() < 100_000L) {
                outFile.delete()
                return@withContext Result.failure(Exception("Downloaded APK appears incomplete"))
            }
            Result.success(outFile)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    private fun followRedirects(initialUrl: String): String {
        var urlStr = initialUrl
        repeat(6) {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 10_000
            }
            val code = conn.responseCode
            val loc = conn.getHeaderField("Location")
            conn.disconnect()
            if (code in 300..399 && !loc.isNullOrBlank()) {
                urlStr = URL(URL(urlStr), loc).toString()
            } else {
                return urlStr
            }
        }
        return urlStr
    }

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    fun launchInstaller(context: Context, apkFile: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    }
}
